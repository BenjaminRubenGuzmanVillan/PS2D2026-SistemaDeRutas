package com.example.mapbox

import android.Manifest
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.graphics.*
import android.location.Location
import android.os.*
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.mapbox.common.MapboxOptions
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.Style
import com.mapbox.maps.plugin.annotation.annotations
import com.mapbox.maps.plugin.annotation.generated.*
import java.util.Date

class DriverActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var tvHeaderName: TextView
    private lateinit var tvRouteName: TextView
    private lateinit var tvStatus: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var btnLogout: Button
    private lateinit var btnReroute: Button
    private lateinit var tvAlertBanner: TextView

    private lateinit var pointAnnotationManager: PointAnnotationManager
    private lateinit var polylineManager: PolylineAnnotationManager
    private var myMarker: PointAnnotation? = null
    private val otherMarkers = mutableMapOf<String, PointAnnotation>()
    private var myRouteLine: PolylineAnnotation? = null
    private var myRouteBorder: PolylineAnnotation? = null

    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private var locationsListener: ListenerRegistration? = null
    private var assignmentListener: ListenerRegistration? = null

    private var driverId = ""
    private var driverName = ""
    private var assignedRouteId = ""
    private var adminId = ""
    private var routeNameStr = ""
    private var routePoints: List<Point> = emptyList()

    private var lastLat = 0.0
    private var lastLng = 0.0

    private var isOutsideRoute = false

    companion object {
        private const val MAPBOX_TOKEN =
            "pk.eyJ1IjoibG92ZXN0ZWluIiwiYSI6ImNtbmN3OG5hNTE5bDkycG41eDB5cGQxMzIifQ.Nbsmk_dK4AJMrNmbqKTvgw"
        private const val LOCATION_PERMISSION_REQUEST = 101
    }

    private val serviceReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                LocationTrackingService.ACTION_LOCATION_UPDATE -> {
                    val lat = intent.getDoubleExtra(LocationTrackingService.EXTRA_LAT, 0.0)
                    val lng = intent.getDoubleExtra(LocationTrackingService.EXTRA_LNG, 0.0)
                    lastLat = lat; lastLng = lng
                    updateMyMarkerFromService(lat, lng)
                    val eta = calcEtaToDestination(lat, lng)
                    tvStatus.text = if (eta != null)
                        "${String.format("%.4f", lat)}, ${String.format("%.4f", lng)}  ·  $eta"
                    else
                        "${String.format("%.5f", lat)}, ${String.format("%.5f", lng)}"
                }

                LocationTrackingService.ACTION_GEOFENCE_EXIT -> {
                    val dist = intent.getIntExtra(LocationTrackingService.EXTRA_DISTANCE, 0)
                    isOutsideRoute = true
                    btnReroute.isEnabled = true
                    btnReroute.text = "Recalcular ruta"
                    showAlert("Te desviaste ${dist}m de la ruta", "#D2691E")
                }

                LocationTrackingService.ACTION_GEOFENCE_ENTRY -> {
                    isOutsideRoute = false
                    btnReroute.isEnabled = false
                    btnReroute.text = "En ruta"
                    showAlert("Regresaste a la ruta", "#2E7D32")
                }

                LocationTrackingService.ACTION_ROUTE_CHANGED -> {
                    val newName = intent.getStringExtra(LocationTrackingService.EXTRA_NEW_ROUTE_NAME) ?: ""
                    routeNameStr = newName
                    tvRouteName.text = "Ruta: $newName"
                    showAlert("El administrador cambió tu ruta a: $newName", "#1565C0")
                    loadAssignedRoute()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapboxOptions.accessToken = MAPBOX_TOKEN
        setContentView(R.layout.activity_driver)

        driverId = intent.getStringExtra("user_uid") ?: auth.currentUser?.uid ?: ""
        driverName = intent.getStringExtra("driver_name") ?: "Chofer"

        bindViews()
        tvHeaderName.text = "Chofer: $driverName"
        findViewById<LinearLayout>(R.id.layout_driver_setup).visibility = View.GONE

        btnReroute.isEnabled = false
        btnReroute.text = "En ruta"

        btnLogout.setOnClickListener { logout() }
        btnReroute.setOnClickListener { showRerouteReasonDialog() }

        configureMap()
        checkPermissions()
        listenAssignmentChanges()
    }

    private fun bindViews() {
        mapView = findViewById(R.id.mapView_driver)
        tvHeaderName = findViewById(R.id.tv_driver_header_name)
        tvRouteName = findViewById(R.id.tv_driver_route_name)
        tvStatus = findViewById(R.id.tv_driver_status)
        progressBar = findViewById(R.id.progress_driver)
        btnLogout = findViewById(R.id.btn_driver_logout)
        btnReroute = findViewById(R.id.btn_driver_reroute)
        tvAlertBanner = findViewById(R.id.tv_driver_alert_banner)
    }

    private fun configureMap() {
        mapView.mapboxMap.loadStyleUri(Style.DARK) {
            pointAnnotationManager = mapView.annotations.createPointAnnotationManager()
            polylineManager = mapView.annotations.createPolylineAnnotationManager()
            mapView.mapboxMap.setCamera(
                CameraOptions.Builder()
                    .center(Point.fromLngLat(-68.1193, -16.4897))
                    .zoom(14.0).build()
            )
            loadAssignedRoute()
            listenToOtherDrivers()
        }
    }

    private fun loadAssignedRoute() {
        if (driverId.isEmpty()) return
        progressBar.visibility = View.VISIBLE
        db.collection("users").document(driverId).get()
            .addOnSuccessListener { doc ->
                assignedRouteId = doc.getString("assignedRouteId") ?: ""
                if (assignedRouteId.isEmpty()) {
                    progressBar.visibility = View.GONE
                    tvRouteName.text = "Sin ruta asignada"
                    startTrackingService()
                    return@addOnSuccessListener
                }
                db.collection("routes").document(assignedRouteId).get()
                    .addOnSuccessListener { rDoc ->
                        progressBar.visibility = View.GONE
                        routeNameStr = rDoc.getString("name") ?: "Mi ruta"
                        adminId = rDoc.getString("userId") ?: ""
                        tvRouteName.text = "Ruta: $routeNameStr"
                        @Suppress("UNCHECKED_CAST")
                        val rawPts = rDoc.get("points") as? List<Map<String, Double>> ?: emptyList()
                        routePoints = rawPts.mapNotNull { m ->
                            val lat = m["lat"]; val lng = m["lng"]
                            if (lat != null && lng != null) Point.fromLngLat(lng, lat) else null
                        }
                        drawMyRoute(routePoints)
                        startTrackingService()
                        showAlert("Ruta cargada: $routeNameStr", "#FF6D00")
                    }
                    .addOnFailureListener {
                        progressBar.visibility = View.GONE
                        startTrackingService()
                    }
            }
            .addOnFailureListener {
                progressBar.visibility = View.GONE
                startTrackingService()
            }
    }

    private fun drawMyRoute(points: List<Point>) {
        if (points.size < 2) return
        myRouteBorder?.let { polylineManager.delete(it) }
        myRouteLine?.let { polylineManager.delete(it) }
        myRouteBorder = polylineManager.create(
            PolylineAnnotationOptions().withPoints(points)
                .withLineColor("#7B1A00").withLineWidth(12.0).withLineOpacity(0.8)
        )
        myRouteLine = polylineManager.create(
            PolylineAnnotationOptions().withPoints(points)
                .withLineColor("#FF6D00").withLineWidth(6.0).withLineOpacity(1.0)
        )
        var minLat = points[0].latitude(); var maxLat = minLat
        var minLng = points[0].longitude(); var maxLng = minLng
        for (p in points) {
            if (p.latitude() < minLat) minLat = p.latitude()
            if (p.latitude() > maxLat) maxLat = p.latitude()
            if (p.longitude() < minLng) minLng = p.longitude()
            if (p.longitude() > maxLng) maxLng = p.longitude()
        }
        mapView.mapboxMap.setCamera(
            CameraOptions.Builder()
                .center(Point.fromLngLat((minLng + maxLng) / 2, (minLat + maxLat) / 2))
                .zoom(12.0 - maxOf(maxLat - minLat, maxLng - minLng).coerceIn(0.0, 10.0)).build()
        )
    }

    private fun startTrackingService() {
        val svcIntent = Intent(this, LocationTrackingService::class.java).apply {
            putExtra(LocationTrackingService.EXTRA_DRIVER_ID, driverId)
            putExtra(LocationTrackingService.EXTRA_DRIVER_NAME, driverName)
            putExtra(LocationTrackingService.EXTRA_ROUTE_ID, assignedRouteId)
            putExtra(LocationTrackingService.EXTRA_ADMIN_ID, adminId)
            putExtra(LocationTrackingService.EXTRA_ROUTE_NAME, routeNameStr)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            startForegroundService(svcIntent)
        else
            startService(svcIntent)
    }

    private fun showRerouteReasonDialog() {
        if (lastLat == 0.0 && lastLng == 0.0) {
            Toast.makeText(this, "Ubicación GPS no disponible aún", Toast.LENGTH_SHORT).show()
            return
        }
        val reasons = arrayOf(
            "Bloqueo de calle imprevisto",
            "Accidente de tráfico",
            "Manifestación o evento",
            "Otro (especificar)"
        )
        AlertDialog.Builder(this)
            .setTitle("¿Por qué necesitas reruteo?")
            .setItems(reasons) { _, which ->
                if (which == reasons.size - 1) {
                    showCustomReasonDialog()
                } else {
                    executeReroute(reasons[which])
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showCustomReasonDialog() {
        val etReason = EditText(this).apply {
            hint = "Describe el problema"
            setPadding(48, 24, 48, 24)
        }
        AlertDialog.Builder(this)
            .setTitle("Describe el motivo")
            .setView(etReason)
            .setPositiveButton("Confirmar") { _, _ ->
                val reason = etReason.text.toString().trim()
                if (reason.isEmpty()) {
                    Toast.makeText(this, "Escribe la razón", Toast.LENGTH_SHORT).show()
                } else {
                    executeReroute(reason)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun executeReroute(reason: String) {
        btnReroute.isEnabled = false
        showAlert("Enviando solicitud de reruteo...", "#1565C0")

        RerouteManager.requestReroute(
            driverId = driverId,
            driverName = driverName,
            routeId = assignedRouteId,
            routeName = routeNameStr,
            adminId = adminId,
            reason = reason,
            blockLat = lastLat,
            blockLng = lastLng,
            currentRoutePoints = routePoints,
            onResult = { requestId ->
                runOnUiThread {
                    showAlert("Solicitud enviada. Calculando ruta alternativa...", "#1565C0")
                }
                listenRerouteResponse(requestId)
            },
            onError = { err ->
                runOnUiThread {
                    btnReroute.isEnabled = isOutsideRoute
                    btnReroute.text = if (isOutsideRoute) "Recalcular ruta" else "En ruta"
                    showAlert("Error al enviar solicitud: $err", "#D50000")
                }
            }
        )
    }

    private fun listenRerouteResponse(requestId: String) {
        db.collection("reroute_requests").document(requestId)
            .addSnapshotListener { snap, _ ->
                val status = snap?.getString("status") ?: return@addSnapshotListener
                when (status) {
                    "approved" -> {
                        @Suppress("UNCHECKED_CAST")
                        val newPtsRaw = snap.get("newPoints") as? List<Map<String, Double>> ?: return@addSnapshotListener
                        val newPoints = newPtsRaw.mapNotNull { m ->
                            val lat = m["lat"]; val lng = m["lng"]
                            if (lat != null && lng != null) Point.fromLngLat(lng, lat) else null
                        }
                        if (newPoints.size >= 2) {
                            routePoints = newPoints
                            runOnUiThread {
                                drawMyRoute(newPoints)
                                isOutsideRoute = false
                                btnReroute.isEnabled = false
                                btnReroute.text = "En ruta"
                                showAlert("Admin aprobó el reruteo. Nueva ruta cargada.", "#2E7D32")
                                stopService(Intent(this, LocationTrackingService::class.java))
                                startTrackingService()
                            }
                        }
                    }
                    "rejected" -> {
                        runOnUiThread {
                            btnReroute.isEnabled = isOutsideRoute
                            btnReroute.text = if (isOutsideRoute) "Recalcular ruta" else "En ruta"
                            showAlert("Admin rechazó la solicitud. Sigue la ruta", "#D50000")
                        }
                    }
                }
            }
    }

    private fun listenAssignmentChanges() {
        if (driverId.isEmpty()) return
        assignmentListener = db.collection("users").document(driverId)
            .addSnapshotListener { snap, _ ->
                val newRouteId = snap?.getString("assignedRouteId") ?: return@addSnapshotListener
                if (newRouteId == assignedRouteId || newRouteId.isEmpty()) return@addSnapshotListener
                assignedRouteId = newRouteId
                db.collection("routes").document(newRouteId).get()
                    .addOnSuccessListener { rDoc ->
                        val newName = rDoc.getString("name") ?: "Nueva ruta"
                        routeNameStr = newName
                        adminId = rDoc.getString("userId") ?: adminId
                        tvRouteName.text = "Ruta: $newName"
                        @Suppress("UNCHECKED_CAST")
                        val rawPts = rDoc.get("points") as? List<Map<String, Double>> ?: emptyList()
                        routePoints = rawPts.mapNotNull { m ->
                            val lat = m["lat"]; val lng = m["lng"]
                            if (lat != null && lng != null) Point.fromLngLat(lng, lat) else null
                        }
                        drawMyRoute(routePoints)
                        isOutsideRoute = false
                        btnReroute.isEnabled = false
                        btnReroute.text = "En ruta"
                        showAlert("Nueva ruta asignada: $newName", "#1565C0")
                        stopService(Intent(this, LocationTrackingService::class.java))
                        startTrackingService()
                    }
            }
    }

    private fun listenToOtherDrivers() {
        locationsListener = db.collection("locations")
            .addSnapshotListener { snaps, _ ->
                if (snaps == null) return@addSnapshotListener
                for (doc in snaps) {
                    val otherId = doc.getString("driverId") ?: doc.id
                    if (otherId == driverId) continue
                    val lat = doc.getDouble("lat") ?: continue
                    val lng = doc.getDouble("lng") ?: continue
                    val name = doc.getString("driverName") ?: "?"
                    val point = Point.fromLngLat(lng, lat)
                    val existing = otherMarkers[otherId]
                    if (existing != null) {
                        existing.point = point
                        pointAnnotationManager.update(existing)
                    } else {
                        otherMarkers[otherId] = pointAnnotationManager.create(
                            PointAnnotationOptions()
                                .withPoint(point)
                                .withIconImage(createOtherBitmap(name))
                                .withIconSize(1.0)
                        )
                    }
                }
                val activeIds = snaps.documents.map { it.getString("driverId") ?: it.id }.toSet()
                otherMarkers.keys.filter { it !in activeIds }.forEach { id ->
                    otherMarkers[id]?.let { pointAnnotationManager.delete(it) }
                    otherMarkers.remove(id)
                }
            }
    }

    private fun updateMyMarkerFromService(lat: Double, lng: Double) {
        val point = Point.fromLngLat(lng, lat)
        if (myMarker != null) {
            myMarker!!.point = point
            pointAnnotationManager.update(myMarker!!)
        } else {
            myMarker = pointAnnotationManager.create(
                PointAnnotationOptions()
                    .withPoint(point)
                    .withIconImage(createMyBitmap())
                    .withIconSize(1.2)
            )
            mapView.mapboxMap.setCamera(CameraOptions.Builder().center(point).zoom(15.0).build())
        }
    }

    private fun calcEtaToDestination(lat: Double, lng: Double): String? {
        if (routePoints.size < 2) return null
        var closestIdx = 0; var minDist = Float.MAX_VALUE
        routePoints.forEachIndexed { i, p ->
            val r = FloatArray(1)
            Location.distanceBetween(lat, lng, p.latitude(), p.longitude(), r)
            if (r[0] < minDist) { minDist = r[0]; closestIdx = i }
        }
        var remaining = 0.0
        for (i in closestIdx until routePoints.size - 1) {
            val r = FloatArray(1)
            Location.distanceBetween(
                routePoints[i].latitude(), routePoints[i].longitude(),
                routePoints[i + 1].latitude(), routePoints[i + 1].longitude(), r
            )
            remaining += r[0]
        }
        if (remaining < 50) return "¡Llegaste! 🎉"
        val etaSec = (remaining / 40_000.0 * 3600).toInt()
        return "Llega en ${formatDuration(etaSec)}"
    }

    private fun formatDuration(s: Int): String {
        val h = s / 3600; val m = (s % 3600) / 60
        return when {
            h > 0 -> "${h}h ${m}min"
            m > 0 -> "${m} min"
            else -> "< 1 min"
        }
    }

    private fun showAlert(msg: String, hexColor: String) {
        runOnUiThread {
            tvAlertBanner.text = msg
            tvAlertBanner.setBackgroundColor(Color.parseColor(hexColor))
            tvAlertBanner.visibility = View.VISIBLE
        }
    }


    private fun logout() {
        stopService(Intent(this, LocationTrackingService::class.java))
        db.collection("locations").document(driverId).delete()
        auth.signOut()
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }


    private fun createMyBitmap(): Bitmap {
        val size = 80; val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val c = Canvas(bmp)
        c.drawCircle(size / 2f, size / 2f, size / 2f - 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2979FF") })
        c.drawCircle(size / 2f, size / 2f, size / 2f - 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 4f })
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 14f; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        }
        c.drawText("YO", size / 2f, size / 2f - (tp.descent() + tp.ascent()) / 2f, tp)
        return bmp
    }

    private fun createOtherBitmap(name: String): Bitmap {
        val size = 64; val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val c = Canvas(bmp)
        c.drawCircle(size / 2f, size / 2f, size / 2f - 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF6D00") })
        c.drawCircle(size / 2f, size / 2f, size / 2f - 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2.5f })
        val init = name.split(" ").mapNotNull { it.firstOrNull()?.toString() }
            .take(2).joinToString("").uppercase().ifEmpty { "?" }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; textSize = 18f; textAlign = Paint.Align.CENTER; isFakeBoldText = true
        }
        c.drawText(init, size / 2f, size / 2f - (tp.descent() + tp.ascent()) / 2f, tp)
        return bmp
    }

    private fun checkPermissions() {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.ACCESS_FINE_LOCATION),
                LOCATION_PERMISSION_REQUEST
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == LOCATION_PERMISSION_REQUEST
            && grantResults.isNotEmpty()
            && grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
            loadAssignedRoute()
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction(LocationTrackingService.ACTION_LOCATION_UPDATE)
            addAction(LocationTrackingService.ACTION_GEOFENCE_EXIT)
            addAction(LocationTrackingService.ACTION_GEOFENCE_ENTRY)
            addAction(LocationTrackingService.ACTION_ROUTE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(serviceReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(serviceReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(serviceReceiver) } catch (_: Exception) {}
    }

    override fun onStart() { super.onStart(); mapView.onStart() }
    override fun onStop() { super.onStop(); mapView.onStop() }
    override fun onDestroy() {
        super.onDestroy()
        locationsListener?.remove()
        assignmentListener?.remove()
        mapView.onDestroy()
    }
}
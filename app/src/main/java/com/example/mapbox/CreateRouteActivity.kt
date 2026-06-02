package com.example.mapbox

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.mapbox.common.MapboxOptions
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.Style
import com.mapbox.maps.plugin.annotation.annotations
import com.mapbox.maps.plugin.annotation.generated.*
import com.mapbox.maps.plugin.gestures.OnMapClickListener
import com.mapbox.maps.plugin.gestures.gestures
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.*
import kotlin.math.max
import kotlin.math.min

class CreateRouteActivity : AppCompatActivity(), OnMapClickListener {

    private lateinit var mapView: MapView
    private lateinit var btnSave: TextView
    private lateinit var btnAddPoint: TextView
    private lateinit var btnClearAll: TextView
    private lateinit var btnCalculateRoute: TextView
    private lateinit var btnFastMode: Button
    private lateinit var btnDetailedMode: Button
    private lateinit var btnVehicleAuto: Button
    private lateinit var btnVehicleTruck: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var tvDuracion: TextView

    private lateinit var pointAnnotationManager: PointAnnotationManager
    private lateinit var polylineManager: PolylineAnnotationManager

    private var borderRouteLine: PolylineAnnotation? = null
    private var mainRouteLine: PolylineAnnotation? = null

    private enum class Mode { FAST, DETAILED }
    private enum class VehicleType(val label: String, val emoji: String, val factor: Double, val description: String) {
        AUTO("Auto", "", 1.5, "Tiempo con tráfico real"),
        TRUCK("Camión", "", 1.7, "Tiempo estimado para camión")
    }

    private var currentMode = Mode.DETAILED
    private var currentVehicle = VehicleType.AUTO

    private var originPoint: Point? = null
    private var destinationPoint: Point? = null
    private var originMarker: PointAnnotation? = null
    private var destinationMarker: PointAnnotation? = null
    private val waypoints = mutableListOf<Point>()
    private val waypointMarkers = mutableListOf<PointAnnotation>()

    private var currentRoutePoints: List<Point> = emptyList()
    private var currentRouteDuration: Int = 0
    private var lastRawDuration: Int = 0

    private val db = FirebaseFirestore.getInstance()
    private lateinit var auth: FirebaseAuth
    private var currentUserUid: String? = null
    private var segmentDurations: List<Int> = emptyList()

    companion object {
        private const val MAPBOX_ACCESS_TOKEN = "pk.eyJ1IjoibG92ZXN0ZWluIiwiYSI6ImNtbmN3OG5hNTE5bDkycG41eDB5cGQxMzIifQ.Nbsmk_dK4AJMrNmbqKTvgw"
        private const val ROUTE_BORDER_COLOR = "#7B1A00"
        private const val ROUTE_BORDER_WIDTH = 12.0
        private const val ROUTE_MAIN_COLOR = "#FF6D00"
        private const val ROUTE_MAIN_WIDTH = 7.0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapboxOptions.accessToken = MAPBOX_ACCESS_TOKEN
        setContentView(R.layout.activity_create_route)

        auth = FirebaseAuth.getInstance()
        currentUserUid = auth.currentUser?.uid ?: intent.getStringExtra("user_uid")

        if (currentUserUid.isNullOrEmpty()) {
            Toast.makeText(this, "Usuario no autenticado", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        initViews()
        configureMap()
        configureListeners()

        findViewById<ImageView>(R.id.btn_back).setOnClickListener {
            finish()
        }
    }

    private fun initViews() {
        mapView = findViewById(R.id.mapView)
        btnSave = findViewById(R.id.btn_save_route)
        btnAddPoint = findViewById(R.id.btn_add_point)
        btnClearAll = findViewById(R.id.btn_clear_all)
        btnCalculateRoute = findViewById(R.id.btn_calculate_route)
        btnFastMode = findViewById(R.id.btn_fast_mode)
        btnDetailedMode = findViewById(R.id.btn_detailed_mode)
        btnVehicleAuto = findViewById(R.id.btn_vehicle_auto)
        btnVehicleTruck = findViewById(R.id.btn_vehicle_truck)
        progressBar = findViewById(R.id.progressBar)
        tvDuracion = findViewById(R.id.tv_duracion)

        updateVehicleUI()
    }

    private fun configureMap() {
        mapView.mapboxMap.loadStyleUri(Style.DARK) {
            pointAnnotationManager = mapView.annotations.createPointAnnotationManager()
            polylineManager = mapView.annotations.createPolylineAnnotationManager()
            mapView.gestures.addOnMapClickListener(this)
            mapView.mapboxMap.setCamera(
                CameraOptions.Builder()
                    .center(Point.fromLngLat(-68.1193, -16.4897))
                    .zoom(15.0).build()
            )
        }
    }

    private fun configureListeners() {
        btnFastMode.setOnClickListener { setMode(Mode.FAST) }
        btnDetailedMode.setOnClickListener { setMode(Mode.DETAILED) }
        btnAddPoint.setOnClickListener {
            Toast.makeText(this, "Toca el mapa para agregar punto", Toast.LENGTH_SHORT).show()
        }
        btnClearAll.setOnClickListener { clearAll() }
        btnCalculateRoute.setOnClickListener { calculateRouteWithCallback(null) }
        btnSave.setOnClickListener { handleSave() }

        btnVehicleAuto.setOnClickListener {
            if (currentVehicle != VehicleType.AUTO) {
                currentVehicle = VehicleType.AUTO
                updateVehicleUI()
                if (lastRawDuration > 0) showDuration(lastRawDuration)
            }
        }

        btnVehicleTruck.setOnClickListener {
            if (currentVehicle != VehicleType.TRUCK) {
                currentVehicle = VehicleType.TRUCK
                updateVehicleUI()
                if (lastRawDuration > 0) showDuration(lastRawDuration)
            }
        }
    }

    private fun updateVehicleUI() {
        when (currentVehicle) {
            VehicleType.AUTO -> {
                btnVehicleAuto.backgroundTintList = ContextCompat.getColorStateList(this, R.color.btn_primary)
                btnVehicleAuto.setTextColor(getColor(R.color.text_light))
                btnVehicleTruck.backgroundTintList = ContextCompat.getColorStateList(this, R.color.btn_secondary)
                btnVehicleTruck.setTextColor(getColor(R.color.text_primary_dark))
            }
            VehicleType.TRUCK -> {
                btnVehicleTruck.backgroundTintList = ContextCompat.getColorStateList(this, R.color.btn_primary)
                btnVehicleTruck.setTextColor(getColor(R.color.text_light))
                btnVehicleAuto.backgroundTintList = ContextCompat.getColorStateList(this, R.color.btn_secondary)
                btnVehicleAuto.setTextColor(getColor(R.color.text_primary_dark))
            }
        }
    }

    private fun setMode(mode: Mode) {
        currentMode = mode
        clearAll()
        when (mode) {
            Mode.FAST -> {
                btnFastMode.backgroundTintList = ContextCompat.getColorStateList(this, R.color.btn_primary)
                btnFastMode.setTextColor(getColor(R.color.text_light))
                btnDetailedMode.backgroundTintList = ContextCompat.getColorStateList(this, R.color.btn_secondary)
                btnDetailedMode.setTextColor(getColor(R.color.text_primary_dark))
                Toast.makeText(this, "Modo Rápido: toca ORIGEN luego DESTINO", Toast.LENGTH_LONG).show()
            }
            Mode.DETAILED -> {
                btnDetailedMode.backgroundTintList = ContextCompat.getColorStateList(this, R.color.btn_primary)
                btnDetailedMode.setTextColor(getColor(R.color.text_light))
                btnFastMode.backgroundTintList = ContextCompat.getColorStateList(this, R.color.btn_secondary)
                btnFastMode.setTextColor(getColor(R.color.text_primary_dark))
                Toast.makeText(this, "Modo Detallado: toca para agregar waypoints", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun clearAll() {
        when (currentMode) {
            Mode.FAST -> {
                originMarker?.let { pointAnnotationManager.delete(it) }
                destinationMarker?.let { pointAnnotationManager.delete(it) }
                originPoint = null
                destinationPoint = null
                originMarker = null
                destinationMarker = null
            }
            Mode.DETAILED -> {
                waypointMarkers.forEach { pointAnnotationManager.delete(it) }
                waypoints.clear()
                waypointMarkers.clear()
            }
        }
        deleteRouteLines()
        currentRoutePoints = emptyList()
        currentRouteDuration = 0
        lastRawDuration = 0
        tvDuracion.visibility = View.GONE
        tvDuracion.text = ""
        Toast.makeText(this, "Limpiado", Toast.LENGTH_SHORT).show()
    }

    private fun deleteRouteLines() {
        borderRouteLine?.let { polylineManager.delete(it) }
        mainRouteLine?.let { polylineManager.delete(it) }
        borderRouteLine = null
        mainRouteLine = null
    }

    override fun onMapClick(point: Point): Boolean {
        when (currentMode) {
            Mode.FAST -> {
                if (originPoint == null) {
                    originPoint = point
                    originMarker = pointAnnotationManager.create(
                        PointAnnotationOptions().withPoint(point)
                            .withIconImage(createMarkerBitmap(Color.parseColor("#00C853"), "A"))
                            .withIconSize(1.0)
                    )
                    Toast.makeText(this, "Origen seleccionado", Toast.LENGTH_SHORT).show()
                } else if (destinationPoint == null) {
                    destinationPoint = point
                    destinationMarker = pointAnnotationManager.create(
                        PointAnnotationOptions().withPoint(point)
                            .withIconImage(createMarkerBitmap(Color.parseColor("#D50000"), "B"))
                            .withIconSize(1.0)
                    )
                    Toast.makeText(this, "Destino seleccionado. Calculando...", Toast.LENGTH_SHORT).show()
                    calculateRouteWithCallback(null)
                } else {
                    Toast.makeText(this, "Usa 'Limpiar' para reiniciar", Toast.LENGTH_SHORT).show()
                }
            }
            Mode.DETAILED -> {
                waypoints.add(point)
                val marker = pointAnnotationManager.create(
                    PointAnnotationOptions().withPoint(point)
                        .withIconImage(createMarkerBitmap(Color.parseColor("#FF6D00"), waypoints.size.toString()))
                        .withIconSize(1.0)
                )
                waypointMarkers.add(marker)
                Toast.makeText(this, "Waypoint ${waypoints.size} agregado", Toast.LENGTH_SHORT).show()
            }
        }
        return true
    }

    private fun buildUrl(): String? {
        val perfil = "driving-traffic"
        return if (currentMode == Mode.FAST) {
            if (originPoint == null || destinationPoint == null) {
                Toast.makeText(this, "Selecciona origen y destino", Toast.LENGTH_SHORT).show()
                null
            } else {
                "https://api.mapbox.com/directions/v5/mapbox/$perfil/${originPoint!!.longitude()},${originPoint!!.latitude()};${destinationPoint!!.longitude()},${destinationPoint!!.latitude()}?geometries=polyline&overview=full&access_token=$MAPBOX_ACCESS_TOKEN"
            }
        } else {
            if (waypoints.size < 2) {
                Toast.makeText(this, "Agrega al menos 2 puntos", Toast.LENGTH_SHORT).show()
                null
            } else {
                "https://api.mapbox.com/directions/v5/mapbox/$perfil/${waypoints.joinToString(";") { "${it.longitude()},${it.latitude()}" }}?geometries=polyline&overview=full&access_token=$MAPBOX_ACCESS_TOKEN"
            }
        }
    }

    private fun calculateRouteWithCallback(onSuccess: (() -> Unit)?) {
        val urlString = buildUrl() ?: return
        val urlWithSteps = urlString.replace(
            "?geometries=polyline&overview=full",
            "?geometries=polyline&overview=full&steps=false&annotations=false&legs=true"
        )
        progressBar.visibility = View.VISIBLE
        btnCalculateRoute.isEnabled = false
        btnSave.isEnabled = false

        Thread {
            try {
                val conn = (URL(urlWithSteps).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val json = JSONObject(body)
                    val routes = json.getJSONArray("routes")
                    if (routes.length() > 0) {
                        val r = routes.getJSONObject(0)
                        val totalDuration = r.optInt("duration", 0)
                        val legs = r.optJSONArray("legs")
                        val segs = mutableListOf<Int>()
                        if (legs != null) {
                            for (i in 0 until legs.length()) {
                                segs.add(legs.getJSONObject(i).optInt("duration", 0))
                            }
                        }
                        runOnUiThread {
                            segmentDurations = segs
                            drawRoute(r.getString("geometry"))
                            showDuration(totalDuration, segs)
                            onSuccess?.invoke()
                        }
                    }
                } else {
                    runOnUiThread { fallbackRoute(onSuccess) }
                }
                conn.disconnect()
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Error de red: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    btnCalculateRoute.isEnabled = true
                    btnSave.isEnabled = true
                }
            }
        }.start()
    }

    private fun fallbackRoute(onSuccess: (() -> Unit)?) {
        val perfil = "driving"
        val urlString = if (currentMode == Mode.FAST) {
            "https://api.mapbox.com/directions/v5/mapbox/$perfil/${originPoint!!.longitude()},${originPoint!!.latitude()};${destinationPoint!!.longitude()},${destinationPoint!!.latitude()}?geometries=polyline&overview=full&access_token=$MAPBOX_ACCESS_TOKEN"
        } else {
            "https://api.mapbox.com/directions/v5/mapbox/$perfil/${waypoints.joinToString(";") { "${it.longitude()},${it.latitude()}" }}?geometries=polyline&overview=full&access_token=$MAPBOX_ACCESS_TOKEN"
        }
        Thread {
            try {
                val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15000
                    readTimeout = 15000
                }
                if (conn.responseCode == 200) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val routes = JSONObject(body).getJSONArray("routes")
                    if (routes.length() > 0) {
                        val r = routes.getJSONObject(0)
                        val totalDur = r.optInt("duration", 0)
                        val legs = r.optJSONArray("legs")
                        val segs = mutableListOf<Int>()
                        if (legs != null) {
                            for (i in 0 until legs.length()) {
                                segs.add(legs.getJSONObject(i).optInt("duration", 0))
                            }
                        }
                        runOnUiThread {
                            segmentDurations = segs
                            drawRoute(r.getString("geometry"))
                            showDurationNoTraffic(totalDur, segs)
                            onSuccess?.invoke()
                        }
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    btnCalculateRoute.isEnabled = true
                    btnSave.isEnabled = true
                }
            }
        }.start()
    }

    private fun drawRoute(geometry: String) {
        deleteRouteLines()
        val points = decodePolyline(geometry)
        if (points.isEmpty()) return
        borderRouteLine = polylineManager.create(
            PolylineAnnotationOptions().withPoints(points)
                .withLineColor(ROUTE_BORDER_COLOR).withLineWidth(ROUTE_BORDER_WIDTH).withLineOpacity(0.85)
        )
        mainRouteLine = polylineManager.create(
            PolylineAnnotationOptions().withPoints(points)
                .withLineColor(ROUTE_MAIN_COLOR).withLineWidth(ROUTE_MAIN_WIDTH).withLineOpacity(1.0)
        )
        currentRoutePoints = points
        adjustCamera(points)
        Toast.makeText(this, "Ruta calculada correctamente", Toast.LENGTH_SHORT).show()
    }

    private fun formatDuration(s: Int): String {
        val h = s / 3600
        val m = (s % 3600) / 60
        return when {
            h > 0 -> "${h}h ${m}min"
            m > 0 -> "${m} min"
            else -> "< 1 min"
        }
    }

    private fun showDuration(s: Int, segs: List<Int> = emptyList()) {
        lastRawDuration = s
        val adj = (s * currentVehicle.factor).toInt()
        currentRouteDuration = adj
        val sb = StringBuilder("${currentVehicle.emoji} ${currentVehicle.label} · ${currentVehicle.description}: ${formatDuration(adj)}")
        if (segs.size > 1) {
            sb.append("\n")
            segs.forEachIndexed { i, seg ->
                val adjSeg = (seg * currentVehicle.factor).toInt()
                sb.append("  Tramo ${i + 1}→${i + 2}: ${formatDuration(adjSeg)}  ")
            }
        }
        tvDuracion.text = sb.toString()
        tvDuracion.visibility = View.VISIBLE
    }

    private fun showDurationNoTraffic(s: Int, segs: List<Int> = emptyList()) {
        lastRawDuration = s
        val adj = (s * currentVehicle.factor).toInt()
        currentRouteDuration = adj
        val sb = StringBuilder("${currentVehicle.emoji} ${currentVehicle.label} · Est. sin tráfico: ${formatDuration(adj)}")
        if (segs.size > 1) {
            sb.append("\n")
            segs.forEachIndexed { i, seg ->
                val adjSeg = (seg * currentVehicle.factor).toInt()
                sb.append("  Tramo ${i + 1}→${i + 2}: ${formatDuration(adjSeg)}  ")
            }
        }
        tvDuracion.text = sb.toString()
        tvDuracion.visibility = View.VISIBLE
    }

    private fun adjustCamera(points: List<Point>) {
        if (points.isEmpty()) return
        var minLat = points[0].latitude()
        var maxLat = minLat
        var minLng = points[0].longitude()
        var maxLng = minLng
        for (p in points) {
            minLat = min(minLat, p.latitude())
            maxLat = max(maxLat, p.latitude())
            minLng = min(minLng, p.longitude())
            maxLng = max(maxLng, p.longitude())
        }
        val center = Point.fromLngLat((minLng + maxLng) / 2, (minLat + maxLat) / 2)
        val zoom = 12.0 - max(maxLat - minLat, maxLng - minLng).coerceIn(0.0, 10.0)
        mapView.mapboxMap.setCamera(CameraOptions.Builder().center(center).zoom(zoom).build())
    }

    private fun handleSave() {
        if (currentRoutePoints.isNotEmpty()) {
            showSaveDialog()
            return
        }
        val ok = when (currentMode) {
            Mode.FAST -> originPoint != null && destinationPoint != null
            Mode.DETAILED -> waypoints.size >= 2
        }
        if (!ok) {
            Toast.makeText(this, "Primero agrega puntos y calcula una ruta", Toast.LENGTH_SHORT).show()
            return
        }
        calculateRouteWithCallback { showSaveDialog() }
    }

    private fun showSaveDialog() {
        if (currentRoutePoints.isEmpty()) {
            Toast.makeText(this, "Primero calcula una ruta", Toast.LENGTH_SHORT).show()
            return
        }
        val input = EditText(this).apply { hint = "Nombre de la ruta" }
        AlertDialog.Builder(this)
            .setTitle("Guardar ruta")
            .setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, "El nombre no puede estar vacío", Toast.LENGTH_SHORT).show()
                } else {
                    saveRoute(name)
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun saveRoute(nombre: String) {
        progressBar.visibility = View.VISIBLE
        btnSave.isEnabled = false
        val pointsList = currentRoutePoints.map {
            hashMapOf("lat" to it.latitude(), "lng" to it.longitude())
        }
        val data = hashMapOf(
            "userId" to currentUserUid!!,
            "name" to nombre,
            "client" to "----",
            "status" to "activa",
            "fecha" to Date(),
            "points" to pointsList,
            "totalPoints" to currentRoutePoints.size,
            "mode" to currentMode.name,
            "vehicleType" to currentVehicle.name,
            "durationSeconds" to currentRouteDuration,
            "durationRawSeconds" to lastRawDuration,
            "segmentDurations" to segmentDurations.map { it.toLong() },
            "assignedDriverIds" to emptyList<String>(),
            "assignedDriverId" to ""
        )
        db.collection("routes").add(data)
            .addOnSuccessListener { documentReference ->
                progressBar.visibility = View.GONE
                btnSave.isEnabled = true
                Toast.makeText(this, "Ruta '$nombre' guardada", Toast.LENGTH_SHORT).show()
                val intent = Intent(this, RouteDetailActivity::class.java)
                intent.putExtra("route_id", documentReference.id)
                intent.putExtra("user_uid", currentUserUid)
                startActivity(intent)
                finish()
            }
            .addOnFailureListener { e ->
                progressBar.visibility = View.GONE
                btnSave.isEnabled = true
                Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun decodePolyline(encoded: String): List<Point> {
        val pts = mutableListOf<Point>()
        var i = 0
        val len = encoded.length
        var lat = 0
        var lng = 0
        while (i < len) {
            var b: Int
            var shift = 0
            var result = 0
            do {
                b = encoded[i++].code - 63
                result = result or (b and 0x1f shl shift)
                shift += 5
            } while (b >= 0x20)
            lat += if (result and 1 != 0) (result shr 1).inv() else result shr 1
            shift = 0
            result = 0
            do {
                b = encoded[i++].code - 63
                result = result or (b and 0x1f shl shift)
                shift += 5
            } while (b >= 0x20)
            lng += if (result and 1 != 0) (result shr 1).inv() else result shr 1
            pts.add(Point.fromLngLat(lng / 1e5, lat / 1e5))
        }
        return pts
    }

    private fun createMarkerBitmap(bgColor: Int, label: String): Bitmap {
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawCircle(size / 2f + 2, size / 2f + 2, size / 2f - 4,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(80, 0, 0, 0) })
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - 3,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        canvas.drawCircle(size / 2f, size / 2f, size / 2f - 6,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor })
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = if (label.length > 1) 18f else 24f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.drawText(label, size / 2f, size / 2f - (tp.descent() + tp.ascent()) / 2f, tp)
        return bmp
    }

    private fun setupBottomNav() {
        val navInicio = findViewById<LinearLayout>(R.id.nav_inicio)
        val navMapa = findViewById<LinearLayout>(R.id.nav_mapa)
        val navRutas = findViewById<LinearLayout>(R.id.nav_rutas)
        val navAlertas = findViewById<FrameLayout>(R.id.nav_alertas)
        val navConductores = findViewById<LinearLayout>(R.id.nav_conductores)

        highlightNavItem(navRutas, true)
        navInicio.setOnClickListener {
            startActivity(Intent(this, DashboardActivity::class.java).putExtra("user_uid", currentUserUid))
            finish()
        }
        navMapa.setOnClickListener {
            startActivity(Intent(this, MapActivity::class.java).putExtra("user_uid", currentUserUid))
            finish()
        }
        navRutas.setOnClickListener { Toast.makeText(this, "Ya estás en rutas", Toast.LENGTH_SHORT).show() }
        navAlertas.setOnClickListener {
            startActivity(Intent(this, AlertsActivity::class.java).putExtra("user_uid", currentUserUid))
        }
        navConductores.setOnClickListener {
            startActivity(Intent(this, DriversActivity::class.java).putExtra("user_uid", currentUserUid))
        }
    }

    private fun highlightNavItem(view: View, isActive: Boolean) {
        val color = if (isActive) ContextCompat.getColor(this, R.color.nav_active)
        else ContextCompat.getColor(this, R.color.nav_inactive)
        when (view.id) {
            R.id.nav_inicio -> {
                view.findViewById<ImageView>(R.id.ic_nav_inicio).setColorFilter(color)
                view.findViewById<TextView>(R.id.tv_nav_inicio).setTextColor(color)
            }
            R.id.nav_mapa -> {
                view.findViewById<ImageView>(R.id.ic_nav_mapa).setColorFilter(color)
                view.findViewById<TextView>(R.id.tv_nav_mapa).setTextColor(color)
            }
            R.id.nav_rutas -> {
                view.findViewById<ImageView>(R.id.ic_nav_rutas).setColorFilter(color)
                view.findViewById<TextView>(R.id.tv_nav_rutas).setTextColor(color)
            }
            R.id.nav_alertas -> {
                view.findViewById<ImageView>(R.id.ic_nav_alertas).setColorFilter(color)
                view.findViewById<TextView>(R.id.tv_nav_alertas).setTextColor(color)
            }
            R.id.nav_conductores -> {
                view.findViewById<ImageView>(R.id.ic_nav_conductores).setColorFilter(color)
                view.findViewById<TextView>(R.id.tv_nav_conductores).setTextColor(color)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        mapView.onStart()
    }

    override fun onStop() {
        super.onStop()
        mapView.onStop()
    }

    override fun onDestroy() {
        super.onDestroy()
        mapView.onDestroy()
    }
}
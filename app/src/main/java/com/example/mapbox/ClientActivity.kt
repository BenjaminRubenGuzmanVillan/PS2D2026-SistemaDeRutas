package com.example.mapbox

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.snackbar.Snackbar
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
import com.mapbox.maps.plugin.gestures.OnMapClickListener
import com.mapbox.maps.plugin.gestures.gestures
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.max
import kotlin.math.min

data class ClientRoute(
    val id: String,
    val name: String,
    val client: String,
    val durationSeconds: Int,
    val vehicleType: String,
    val status: String,
    val fecha: Date?,
    val points: List<Point>,
    val assignedDriverName: String,
    val assignedDriverId: String
)

class ClientRouteAdapter(
    private val routes: MutableList<ClientRoute>,
    private val onRouteClick: (ClientRoute) -> Unit
) : RecyclerView.Adapter<ClientRouteAdapter.VH>() {

    private var selectedPos = -1

    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvName: TextView     = v.findViewById(R.id.tv_cr_name)
        val tvDriver: TextView   = v.findViewById(R.id.tv_cr_driver)
        val tvDuration: TextView = v.findViewById(R.id.tv_cr_duration)
        val tvStatus: TextView   = v.findViewById(R.id.tv_cr_status)
        val tvDate: TextView     = v.findViewById(R.id.tv_cr_date)
        val indicator: View      = v.findViewById(R.id.view_cr_indicator)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_client_route, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val r = routes[position]; val sel = position == selectedPos
        holder.tvName.text   = r.name
        holder.tvDriver.text = "${r.assignedDriverName}"
        val h = r.durationSeconds / 3600; val m = (r.durationSeconds % 3600) / 60
        holder.tvDuration.text = "${if (h>0) "${h}h ${m}min" else if (m>0) "${m} min" else "< 1 min"}"
        holder.tvStatus.text = r.status.replaceFirstChar { it.uppercase() }
        holder.tvStatus.setTextColor(statusColor(r.status))
        holder.tvDate.text = r.fecha?.let { SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(it) } ?: "—"
        holder.indicator.visibility = if (sel) View.VISIBLE else View.INVISIBLE
        holder.itemView.setBackgroundColor(if (sel) Color.parseColor("#FFF3E0") else Color.WHITE)
        holder.tvName.setTextColor(if (sel) Color.parseColor("#5C3317") else Color.parseColor("#3B2010"))
        holder.itemView.setOnClickListener {
            val prev = selectedPos; selectedPos = holder.adapterPosition
            notifyItemChanged(prev); notifyItemChanged(selectedPos); onRouteClick(r)
        }
    }

    override fun getItemCount() = routes.size

    fun selectById(id: String) {
        val idx = routes.indexOfFirst { it.id == id }
        if (idx >= 0) { val prev = selectedPos; selectedPos = idx; notifyItemChanged(prev); notifyItemChanged(idx) }
    }

    fun clearSelection() { val prev = selectedPos; selectedPos = -1; if (prev >= 0) notifyItemChanged(prev) }

    private fun statusColor(status: String) = when (status.lowercase()) {
        "retrasada"  -> Color.parseColor("#D2691E")
        "completada" -> Color.parseColor("#2E7D32")
        else         -> Color.parseColor("#5C3317")
    }
}

class ClientActivity : AppCompatActivity(), OnMapClickListener {

    private lateinit var mapView: MapView
    private lateinit var tvClientName: TextView
    private lateinit var tvDriverCount: TextView
    private lateinit var rvRoutes: RecyclerView
    private lateinit var tvEmptyRoutes: TextView
    private lateinit var progressRoutes: ProgressBar
    private lateinit var btnReroute: Button
    private lateinit var rootLayout: View
    private lateinit var btnLogout: ImageButton

    private lateinit var layoutDriverInfo: LinearLayout
    private lateinit var tvInfoName: TextView
    private lateinit var tvInfoPhone: TextView
    private lateinit var tvInfoRoute: TextView
    private lateinit var tvInfoDuration: TextView
    private lateinit var tvInfoStatus: TextView
    private lateinit var btnCloseInfo: ImageButton

    private lateinit var layoutRouteDetail: LinearLayout
    private lateinit var tvDetailName: TextView
    private lateinit var tvDetailDriver: TextView
    private lateinit var tvDetailDuration: TextView
    private lateinit var tvDetailStatus: TextView
    private lateinit var tvDetailDate: TextView
    private lateinit var tvDetailClient: TextView
    private lateinit var btnCloseDetail: ImageButton

    private lateinit var pointAnnotationManager: PointAnnotationManager
    private lateinit var polylineManager: PolylineAnnotationManager

    private val driverMarkers   = mutableMapOf<String, PointAnnotation>()
    private val routePolylines  = mutableMapOf<String, PolylineAnnotation>()
    private val driverSnaps     = mutableMapOf<String, DriverSnap>()
    private var highlightBorder: PolylineAnnotation? = null
    private var highlightLine:   PolylineAnnotation? = null

    private val routeList = mutableListOf<ClientRoute>()
    private lateinit var routeAdapter: ClientRouteAdapter

    private val db   = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private var locationsListener: ListenerRegistration? = null
    private var routesListener:    ListenerRegistration? = null
    private var currentUserUid = ""

    private var selectedRoute: ClientRoute? = null
    private var rerouteInProgress = false

    companion object {
        private const val MAPBOX_TOKEN =
            "pk.eyJ1IjoibG92ZXN0ZWluIiwiYSI6ImNtbmN3OG5hNTE5bDkycG41eDB5cGQxMzIifQ.Nbsmk_dK4AJMrNmbqKTvgw"
    }

    data class DriverSnap(
        val driverId: String, val driverName: String, val phone: String,
        val routeId: String, val routeName: String,
        val durationSeconds: Int, val status: String, val vehicle: String,
        val lat: Double, val lng: Double
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapboxOptions.accessToken = MAPBOX_TOKEN
        setContentView(R.layout.activity_client)
        btnLogout.setOnClickListener { logout() }
        currentUserUid = auth.currentUser?.uid ?: intent.getStringExtra("user_uid") ?: ""
        val clientName = intent.getStringExtra("client_name") ?: "Cliente"

        bindViews()
        tvClientName.text = "Hola, $clientName"
        btnLogout = findViewById(R.id.btn_client_logout)
        routeAdapter = ClientRouteAdapter(routeList) { route -> onRouteSelected(route) }
        rvRoutes.layoutManager = LinearLayoutManager(this)
        rvRoutes.adapter = routeAdapter
        rvRoutes.isNestedScrollingEnabled = false

        btnCloseInfo.setOnClickListener   { closeDriverPanel() }
        btnCloseDetail.setOnClickListener { closeRouteDetail() }

        btnReroute.setOnClickListener {
            val route = selectedRoute ?: run {
                showSnack("Selecciona una ruta de la lista primero", true); return@setOnClickListener
            }
            if (rerouteInProgress) return@setOnClickListener
            if (route.points.size < 2) { showSnack("La ruta no tiene puntos suficientes", true); return@setOnClickListener }
            rerouteInProgress = true
            btnReroute.isEnabled = false
            btnReroute.text = "Recalculando..."
            showSnack("🔄 Buscando ruta más óptima para \"${route.name}\"...", false)
            recalculateRoute(route)
        }

        configureMap()
    }

    private fun bindViews() {
        mapView          = findViewById(R.id.mapView_client)
        tvClientName     = findViewById(R.id.tv_client_name)
        tvDriverCount    = findViewById(R.id.tv_client_driver_count)
        rvRoutes         = findViewById(R.id.rv_client_routes)
        tvEmptyRoutes    = findViewById(R.id.tv_client_routes_empty)
        progressRoutes   = findViewById(R.id.progress_client_routes)
        btnReroute       = findViewById(R.id.btn_client_reroute)
        rootLayout       = findViewById(android.R.id.content)
        layoutDriverInfo = findViewById(R.id.layout_driver_info)
        tvInfoName       = findViewById(R.id.tv_info_driver_name)
        tvInfoPhone      = findViewById(R.id.tv_info_driver_phone)
        tvInfoRoute      = findViewById(R.id.tv_info_route_name)
        tvInfoDuration   = findViewById(R.id.tv_info_route_duration)
        tvInfoStatus     = findViewById(R.id.tv_info_route_status)
        btnCloseInfo     = findViewById(R.id.btn_close_info)
        layoutRouteDetail = findViewById(R.id.layout_route_detail)
        tvDetailName     = findViewById(R.id.tv_detail_name)
        tvDetailDriver   = findViewById(R.id.tv_detail_driver)
        tvDetailDuration = findViewById(R.id.tv_detail_duration)
        tvDetailStatus   = findViewById(R.id.tv_detail_status)
        tvDetailDate     = findViewById(R.id.tv_detail_date)
        tvDetailClient   = findViewById(R.id.tv_detail_client)
        btnCloseDetail   = findViewById(R.id.btn_close_detail)
    }

    private fun configureMap() {
        mapView.mapboxMap.loadStyleUri(Style.DARK) {
            pointAnnotationManager = mapView.annotations.createPointAnnotationManager()
            polylineManager        = mapView.annotations.createPolylineAnnotationManager()
            mapView.gestures.addOnMapClickListener(this)
            mapView.mapboxMap.setCamera(CameraOptions.Builder().center(Point.fromLngLat(-68.1193, -16.4897)).zoom(15.0).build())
            listenRoutes()
            listenDriverLocations()
        }
    }

    private fun listenRoutes() {
        progressRoutes.visibility = View.VISIBLE
        routesListener = db.collection("routes")
            .orderBy("fecha", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .addSnapshotListener { snaps, err ->
                progressRoutes.visibility = View.GONE
                if (err != null || snaps == null) return@addSnapshotListener
                routeList.clear()
                routePolylines.values.forEach { polylineManager.delete(it) }
                routePolylines.clear()
                val docs = snaps.documents
                if (docs.isEmpty()) { showEmpty(true); return@addSnapshotListener }
                var pending = docs.size
                for (doc in docs) {
                    @Suppress("UNCHECKED_CAST")
                    val rawPts = doc.get("points") as? List<Map<String, Double>> ?: emptyList()
                    val pts = rawPts.mapNotNull { m ->
                        val lat = m["lat"]; val lng = m["lng"]
                        if (lat != null && lng != null) Point.fromLngLat(lng, lat) else null
                    }
                    val assignedId = doc.getString("assignedDriverId") ?: ""
                    val status     = doc.getString("status") ?: "activa"

                    fun addRoute(driverName: String) {
                        routeList.add(ClientRoute(
                            id = doc.id, name = doc.getString("name") ?: "Sin nombre",
                            client = doc.getString("client") ?: "----",
                            durationSeconds = doc.getLong("durationSeconds")?.toInt() ?: 0,
                            vehicleType = doc.getString("vehicleType") ?: "AUTO",
                            status = status, fecha = doc.getTimestamp("fecha")?.toDate(),
                            points = pts, assignedDriverName = driverName,
                            assignedDriverId = assignedId
                        ))
                        if (pts.size >= 2) {
                            val color = when (status.lowercase()) {
                                "retrasada" -> "#FF1744"; "completada" -> "#00C853"; else -> "#FF6D00"
                            }
                            routePolylines[doc.id] = polylineManager.create(
                                PolylineAnnotationOptions().withPoints(pts)
                                    .withLineColor(color).withLineWidth(4.0).withLineOpacity(0.65)
                            )
                        }
                        pending--
                        if (pending == 0) { showEmpty(routeList.isEmpty()); routeAdapter.notifyDataSetChanged() }
                    }

                    if (assignedId.isNotEmpty()) {
                        db.collection("users").document(assignedId).get()
                            .addOnSuccessListener { d -> addRoute(d.getString("name") ?: "Chofer") }
                            .addOnFailureListener { addRoute("Sin asignar") }
                    } else addRoute("Sin asignar")
                }
            }
    }

    private fun listenDriverLocations() {
        locationsListener = db.collection("locations").addSnapshotListener { snaps, err ->
            if (err != null || snaps == null) return@addSnapshotListener
            val activeIds = mutableSetOf<String>()
            for (doc in snaps) {
                val driverId   = doc.getString("driverId")   ?: doc.id
                val driverName = doc.getString("driverName") ?: "Chofer"
                val lat        = doc.getDouble("lat")        ?: continue
                val lng        = doc.getDouble("lng")        ?: continue
                val routeId    = doc.getString("assignedRouteId") ?: ""
                activeIds.add(driverId)
                val point = Point.fromLngLat(lng, lat)
                val existing = driverMarkers[driverId]
                if (existing != null) { existing.point = point; pointAnnotationManager.update(existing) }
                else driverMarkers[driverId] = pointAnnotationManager.create(
                    PointAnnotationOptions().withPoint(point).withIconImage(createDriverBitmap(driverName)).withIconSize(1.0)
                )
                fetchDriverSnap(driverId, driverName, lat, lng, routeId)
            }
            tvDriverCount.text = "${activeIds.size} choferes activos"
            val toRemove = driverMarkers.keys.filter { it !in activeIds }
            toRemove.forEach { id ->
                driverMarkers[id]?.let { pointAnnotationManager.delete(it) }
                driverMarkers.remove(id); driverSnaps.remove(id)
            }
        }
    }

    private fun fetchDriverSnap(driverId: String, driverName: String, lat: Double, lng: Double, routeId: String) {
        db.collection("users").document(driverId).get().addOnSuccessListener { uDoc ->
            val phone = uDoc.getString("phone") ?: "—"
            if (routeId.isEmpty()) {
                driverSnaps[driverId] = DriverSnap(driverId, driverName, phone, "", "Sin ruta", 0, "", "", lat, lng)
                return@addOnSuccessListener
            }
            db.collection("routes").document(routeId).get().addOnSuccessListener { rDoc ->
                driverSnaps[driverId] = DriverSnap(
                    driverId, driverName, phone, routeId,
                    rDoc.getString("name") ?: "Sin nombre",
                    rDoc.getLong("durationSeconds")?.toInt() ?: 0,
                    rDoc.getString("status") ?: "activa",
                    rDoc.getString("vehicleType") ?: "AUTO", lat, lng
                )
            }
        }
    }

    override fun onMapClick(point: Point): Boolean {
        val THRESHOLD = 0.003
        var closestId: String? = null; var minDist = Double.MAX_VALUE
        for ((id, marker) in driverMarkers) {
            val dx = marker.point.longitude() - point.longitude()
            val dy = marker.point.latitude()  - point.latitude()
            val dist = Math.sqrt(dx * dx + dy * dy)
            if (dist < THRESHOLD && dist < minDist) { minDist = dist; closestId = id }
        }
        return if (closestId != null) {
            layoutRouteDetail.visibility = View.GONE
            showDriverPanel(closestId!!); true
        } else {
            closeDriverPanel(); false
        }
    }

    private fun onRouteSelected(route: ClientRoute) {
        selectedRoute = route
        closeDriverPanel()
        showRouteDetail(route)
        highlightRoute(route.points)
        zoomToPoints(route.points)
        btnReroute.isEnabled = true
        btnReroute.text = "🔄 Recalcular ruta"
    }

    private fun showDriverPanel(driverId: String) {
        val snap = driverSnaps[driverId] ?: run {
            Toast.makeText(this, "Cargando información...", Toast.LENGTH_SHORT).show(); return
        }
        tvInfoName.text  = snap.driverName
        tvInfoPhone.text = "${snap.phone}"
        tvInfoRoute.text = "${snap.routeName}"
        val h = snap.durationSeconds / 3600; val m = (snap.durationSeconds % 3600) / 60
        tvInfoDuration.text = if (snap.durationSeconds > 0) "${if (h>0) "${h}h ${m}min" else "${m} min"}" else ""
        tvInfoDuration.visibility = if (snap.durationSeconds > 0) View.VISIBLE else View.GONE
        val stText = when (snap.status.lowercase()) { "activa"->"● Activa"; "retrasada"->"● Retrasada"; "completada"->"● Completada"; else->"" }
        tvInfoStatus.text = stText; tvInfoStatus.visibility = if (stText.isNotEmpty()) View.VISIBLE else View.GONE
        tvInfoStatus.setTextColor(statusColor(snap.status))
        layoutDriverInfo.visibility = View.VISIBLE
        mapView.mapboxMap.setCamera(CameraOptions.Builder().center(Point.fromLngLat(snap.lng, snap.lat)).zoom(15.0).build())
        if (snap.routeId.isNotEmpty()) {
            routeAdapter.selectById(snap.routeId)
            val route = routeList.find { it.id == snap.routeId }
            if (route != null) { selectedRoute = route; highlightRoute(route.points); btnReroute.isEnabled = true; btnReroute.text = "🔄 Recalcular ruta" }
        }
    }

    private fun showRouteDetail(route: ClientRoute) {
        tvDetailName.text   = route.name
        tvDetailDriver.text = "${route.assignedDriverName}"
        tvDetailClient.text = "Cliente: ${route.client}"
        val h = route.durationSeconds / 3600; val m = (route.durationSeconds % 3600) / 60
        tvDetailDuration.text = "${if (h>0) "${h}h ${m}min" else if (m>0) "${m} min" else "< 1 min"}"
        tvDetailStatus.text = route.status.replaceFirstChar { it.uppercase() }
        tvDetailStatus.setTextColor(statusColor(route.status))
        tvDetailDate.text = route.fecha?.let { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(it) } ?: "—"
        layoutRouteDetail.visibility = View.VISIBLE
    }

    private fun closeDriverPanel()  { layoutDriverInfo.visibility  = View.GONE; routeAdapter.clearSelection(); clearHighlight(); selectedRoute = null; btnReroute.isEnabled = false }
    private fun closeRouteDetail()  { layoutRouteDetail.visibility = View.GONE; routeAdapter.clearSelection(); clearHighlight(); selectedRoute = null; btnReroute.isEnabled = false }

    private fun highlightRoute(points: List<Point>) {
        clearHighlight(); if (points.size < 2) return
        highlightBorder = polylineManager.create(PolylineAnnotationOptions().withPoints(points).withLineColor("#7B1A00").withLineWidth(12.0).withLineOpacity(0.85))
        highlightLine   = polylineManager.create(PolylineAnnotationOptions().withPoints(points).withLineColor("#FF6D00").withLineWidth(7.0).withLineOpacity(1.0))
    }

    private fun clearHighlight() {
        highlightBorder?.let { polylineManager.delete(it) }; highlightLine?.let { polylineManager.delete(it) }
        highlightBorder = null; highlightLine = null
    }

    private fun recalculateRoute(route: ClientRoute) {
        if (route.points.size < 2) { rerouteInProgress = false; resetRerouteBtn(); return }
        val pts = route.points
        val sampled = if (pts.size > 25) {
            val step = pts.size / 23
            pts.filterIndexed { i, _ -> i % step == 0 || i == pts.size - 1 }.take(25)
        } else pts

        val coordsStr = sampled.joinToString(";") { "${it.longitude()},${it.latitude()}" }
        val url = "https://api.mapbox.com/directions/v5/mapbox/driving-traffic/$coordsStr" +
                "?geometries=polyline&overview=full&access_token=$MAPBOX_TOKEN"

        Thread {
            try {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"; connectTimeout = 15_000; readTimeout = 15_000
                }
                val code = conn.responseCode
                if (code == 200) {
                    val body   = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                    val routes = JSONObject(body).getJSONArray("routes")
                    if (routes.length() > 0) {
                        val geometry = routes.getJSONObject(0).getString("geometry")
                        val duration = routes.getJSONObject(0).optInt("duration", 0)
                        val newPoints = decodePolyline(geometry)
                        runOnUiThread {
                            clearHighlight()
                            if (newPoints.size >= 2) {
                                highlightBorder = polylineManager.create(PolylineAnnotationOptions().withPoints(newPoints).withLineColor("#7B1A00").withLineWidth(12.0).withLineOpacity(0.85))
                                highlightLine   = polylineManager.create(PolylineAnnotationOptions().withPoints(newPoints).withLineColor("#00E676").withLineWidth(7.0).withLineOpacity(1.0))
                                zoomToPoints(newPoints)
                            }
                            val h = duration / 3600; val m = (duration % 3600) / 60
                            showSnack("Ruta óptima encontrada: ${if (h>0) "${h}h ${m}min" else "${m} min"}", false)
                            if (route.assignedDriverId.isNotEmpty()) {
                                val newPtsList = newPoints.map { hashMapOf("lat" to it.latitude(), "lng" to it.longitude()) }
                                db.collection("routes").document(route.id).update(
                                    mapOf(
                                        "points"          to newPtsList,
                                        "totalPoints"     to newPoints.size,
                                        "durationSeconds" to duration,
                                        "reroutedAt"      to Date()
                                    )
                                )
                            }
                            rerouteInProgress = false; resetRerouteBtn()
                        }
                    } else {
                        runOnUiThread { showSnack("No se encontró ruta alternativa", true); rerouteInProgress = false; resetRerouteBtn() }
                    }
                } else {
                    runOnUiThread { showSnack("Error de conexión ($code)", true); rerouteInProgress = false; resetRerouteBtn() }
                }
                conn.disconnect()
            } catch (e: Exception) {
                runOnUiThread { showSnack("Error: ${e.message}", true); rerouteInProgress = false; resetRerouteBtn() }
            }
        }.start()
    }

    private fun resetRerouteBtn() {
        btnReroute.isEnabled = true; btnReroute.text = "Recalcular ruta"
    }

    private fun decodePolyline(encoded: String): List<Point> {
        val pts = mutableListOf<Point>(); var i = 0; val len = encoded.length; var lat = 0; var lng = 0
        while (i < len) {
            var b: Int; var shift = 0; var result = 0
            do { b = encoded[i++].code - 63; result = result or (b and 0x1f shl shift); shift += 5 } while (b >= 0x20)
            lat += if (result and 1 != 0) (result shr 1).inv() else result shr 1
            shift = 0; result = 0
            do { b = encoded[i++].code - 63; result = result or (b and 0x1f shl shift); shift += 5 } while (b >= 0x20)
            lng += if (result and 1 != 0) (result shr 1).inv() else result shr 1
            pts.add(Point.fromLngLat(lng / 1e5, lat / 1e5))
        }
        return pts
    }

    private fun zoomToPoints(points: List<Point>) {
        if (points.isEmpty()) return
        var minLat = points[0].latitude(); var maxLat = minLat
        var minLng = points[0].longitude(); var maxLng = minLng
        for (p in points) { minLat = min(minLat, p.latitude()); maxLat = max(maxLat, p.latitude()); minLng = min(minLng, p.longitude()); maxLng = max(maxLng, p.longitude()) }
        mapView.mapboxMap.setCamera(CameraOptions.Builder().center(Point.fromLngLat((minLng+maxLng)/2, (minLat+maxLat)/2)).zoom(12.0 - max(maxLat-minLat, maxLng-minLng).coerceIn(0.0,10.0)).build())
    }

    private fun showSnack(msg: String, isError: Boolean) {
        Snackbar.make(rootLayout, msg, if (isError) Snackbar.LENGTH_LONG else Snackbar.LENGTH_SHORT)
            .setBackgroundTint(if (isError) Color.parseColor("#D50000") else Color.parseColor("#1E1E2E"))
            .setTextColor(Color.WHITE).show()
    }

    private fun showEmpty(empty: Boolean) {
        tvEmptyRoutes.visibility = if (empty) View.VISIBLE else View.GONE
        rvRoutes.visibility      = if (empty) View.GONE   else View.VISIBLE
    }

    private fun statusColor(s: String) = when (s.lowercase()) {
        "retrasada" -> Color.parseColor("#D2691E"); "completada" -> Color.parseColor("#2E7D32"); else -> Color.parseColor("#5C3317")
    }

    private fun createDriverBitmap(name: String): Bitmap {
        val size = 72; val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888); val c = Canvas(bmp)
        c.drawCircle(size/2f+2, size/2f+2, size/2f-4, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(80,0,0,0) })
        c.drawCircle(size/2f, size/2f, size/2f-3, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF6D00") })
        c.drawCircle(size/2f, size/2f, size/2f-3, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f })
        val init = name.split(" ").mapNotNull { it.firstOrNull()?.toString() }.take(2).joinToString("").uppercase().ifEmpty { "?" }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 22f; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
        c.drawText(init, size/2f, size/2f-(tp.descent()+tp.ascent())/2f, tp)
        return bmp
    }

    private fun logout() {
        locationsListener?.remove()
        routesListener?.remove()
        FirebaseAuth.getInstance().signOut()
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        })
        finish()
    }

    override fun onStart()   { super.onStart();   mapView.onStart() }
    override fun onStop()    { super.onStop();    mapView.onStop() }
    override fun onDestroy() {
        super.onDestroy()
        locationsListener?.remove(); routesListener?.remove()
        mapView.onDestroy()
    }

}
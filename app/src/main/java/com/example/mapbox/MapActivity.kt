package com.example.mapbox

import android.content.Intent
import android.graphics.*
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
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
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.max
import kotlin.math.min

data class RouteItem(
    val id: String,
    val name: String,
    val durationSeconds: Int,
    val vehicleType: String,
    val fecha: Date?,
    val points: List<Point>,
    val assignedDriverName: String = "Sin asignar"
)

class RouteAdapter(
    private val routes: MutableList<RouteItem>,
    private val onRouteClick: (RouteItem, Int) -> Unit
) : RecyclerView.Adapter<RouteAdapter.VH>() {

    private var selectedPosition = -1

    inner class VH(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tv_route_name)
        val tvDuration: TextView = view.findViewById(R.id.tv_route_duration)
        val tvDate: TextView = view.findViewById(R.id.tv_route_date)
        val tvDriver: TextView = view.findViewById(R.id.tv_route_driver)
        val indicator: View = view.findViewById(R.id.view_selected_indicator)
        val card: com.google.android.material.card.MaterialCardView = view.findViewById(R.id.card_route)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_route_card, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val route = routes[position]
        val isSelected = position == selectedPosition

        holder.tvName.text = route.name
        holder.tvDriver.text = route.assignedDriverName

        val h = route.durationSeconds / 3600
        val m = (route.durationSeconds % 3600) / 60
        holder.tvDuration.text = "${if (h > 0) "${h}h ${m}min" else if (m > 0) "${m} min" else "< 1 min"}"

        holder.tvDate.text = route.fecha?.let {
            SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(it)
        } ?: "—"

        if (isSelected) {
            holder.card.setCardBackgroundColor(Color.parseColor("#FFF3E0"))
            holder.card.strokeColor = Color.parseColor("#FF6D00")
            holder.card.strokeWidth = 3
            holder.indicator.visibility = View.VISIBLE
            holder.tvName.setTextColor(Color.parseColor("#FF6D00"))
        } else {
            holder.card.setCardBackgroundColor(Color.parseColor("#FFFFFF"))
            holder.card.strokeColor = Color.TRANSPARENT
            holder.card.strokeWidth = 0
            holder.indicator.visibility = View.INVISIBLE
            holder.tvName.setTextColor(Color.parseColor("#3B2010"))
        }

        holder.card.setOnClickListener {
            val prev = selectedPosition
            selectedPosition = holder.adapterPosition
            notifyItemChanged(prev)
            notifyItemChanged(selectedPosition)
            onRouteClick(route, selectedPosition)
        }
    }

    override fun getItemCount() = routes.size

    fun clearSelection() {
        val prev = selectedPosition
        selectedPosition = -1
        if (prev >= 0) notifyItemChanged(prev)
    }
}

class MapActivity : AppCompatActivity(), OnMapClickListener {

    private lateinit var mapView: MapView
    private lateinit var tvUnitsCount: TextView
    private lateinit var fabAddRoute: FloatingActionButton
    private lateinit var rvRoutes: RecyclerView
    private lateinit var tvRoutesEmpty: TextView
    private lateinit var progressRoutes: ProgressBar

    private lateinit var layoutDriverInfo: LinearLayout
    private lateinit var tvInfoName: TextView
    private lateinit var tvInfoPhone: TextView
    private lateinit var tvInfoRoute: TextView
    private lateinit var tvInfoDuration: TextView
    private lateinit var tvInfoStatus: TextView
    private lateinit var btnCloseInfo: ImageButton

    private lateinit var pointAnnotationManager: PointAnnotationManager
    private lateinit var polylineManager: PolylineAnnotationManager

    private val driverMarkers = mutableMapOf<String, PointAnnotation>()
    private val driverSnaps = mutableMapOf<String, DriverSnapMap>()

    private val routeList = mutableListOf<RouteItem>()
    private lateinit var routeAdapter: RouteAdapter
    private var highlightBorder: PolylineAnnotation? = null
    private var highlightLine: PolylineAnnotation? = null

    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private var currentUserUid: String? = null
    private var locationsListener: ListenerRegistration? = null
    private var routesListener: ListenerRegistration? = null

    data class DriverSnapMap(
        val driverId: String, val driverName: String, val phone: String,
        val routeId: String, val routeName: String,
        val durationSeconds: Int, val status: String, val vehicle: String,
        val lat: Double, val lng: Double
    )

    companion object {
        private const val MAPBOX_TOKEN =
            "pk.eyJ1IjoibG92ZXN0ZWluIiwiYSI6ImNtbmN3OG5hNTE5bDkycG41eDB5cGQxMzIifQ.Nbsmk_dK4AJMrNmbqKTvgw"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapboxOptions.accessToken = MAPBOX_TOKEN
        setContentView(R.layout.activity_map)

        currentUserUid = auth.currentUser?.uid ?: intent.getStringExtra("user_uid")
        if (currentUserUid.isNullOrEmpty()) {
            Toast.makeText(this, "Usuario no autenticado. Redirigiendo...", Toast.LENGTH_SHORT).show()
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        bindViews()

        routeAdapter = RouteAdapter(routeList) { route, _ ->
            highlightRoute(route.points)
            zoomToPoints(route.points)
        }
        rvRoutes.layoutManager = LinearLayoutManager(this)
        rvRoutes.adapter = routeAdapter
        rvRoutes.isNestedScrollingEnabled = false

        fabAddRoute.setOnClickListener {
            startActivity(
                Intent(this, CreateRouteActivity::class.java)
                    .putExtra("user_uid", currentUserUid)
                    .putExtra("mode", "create_only")
            )
        }

        btnCloseInfo.setOnClickListener { closeDriverPanel() }
        setupBottomNav()
        configureMap()
    }

    private fun bindViews() {
        mapView = findViewById(R.id.mapView)
        tvUnitsCount = findViewById(R.id.tv_map_units_count)
        fabAddRoute = findViewById(R.id.fab_add_route)
        rvRoutes = findViewById(R.id.rv_vehicles)
        tvRoutesEmpty = findViewById(R.id.tv_map_routes_empty)
        progressRoutes = findViewById(R.id.progress_map_routes)
        layoutDriverInfo = findViewById(R.id.layout_driver_info_map)
        tvInfoName = findViewById(R.id.tv_info_driver_name_map)
        tvInfoPhone = findViewById(R.id.tv_info_driver_phone_map)
        tvInfoRoute = findViewById(R.id.tv_info_route_name_map)
        tvInfoDuration = findViewById(R.id.tv_info_route_duration_map)
        tvInfoStatus = findViewById(R.id.tv_info_route_status_map)
        btnCloseInfo = findViewById(R.id.btn_close_info_map)
    }

    private fun configureMap() {
        mapView.mapboxMap.loadStyleUri(Style.DARK) {
            pointAnnotationManager = mapView.annotations.createPointAnnotationManager()
            polylineManager = mapView.annotations.createPolylineAnnotationManager()
            mapView.gestures.addOnMapClickListener(this)
            mapView.mapboxMap.setCamera(
                CameraOptions.Builder().center(Point.fromLngLat(-68.1193, -16.4897)).zoom(12.0).build()
            )
            listenRoutes()
            listenDriverLocations()
        }
    }

    private fun listenRoutes() {
        progressRoutes.visibility = View.VISIBLE
        routesListener = db.collection("routes")
            .whereEqualTo("userId", currentUserUid)
            .orderBy("fecha", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .addSnapshotListener { snaps, err ->
                progressRoutes.visibility = View.GONE
                if (err != null || snaps == null) return@addSnapshotListener

                routeList.clear()
                val docs = snaps.documents
                if (docs.isEmpty()) {
                    tvRoutesEmpty.visibility = View.VISIBLE
                    rvRoutes.visibility = View.GONE
                    routeAdapter.notifyDataSetChanged()
                    return@addSnapshotListener
                }

                tvRoutesEmpty.visibility = View.GONE
                rvRoutes.visibility = View.VISIBLE

                var pending = docs.size
                for (doc in docs) {
                    @Suppress("UNCHECKED_CAST")
                    val rawPts = doc.get("points") as? List<Map<String, Double>> ?: emptyList()
                    val points = rawPts.mapNotNull { m ->
                        val lat = m["lat"]; val lng = m["lng"]
                        if (lat != null && lng != null) Point.fromLngLat(lng, lat) else null
                    }
                    val assignedId = doc.getString("assignedDriverId") ?: ""

                    fun addItem(driverName: String) {
                        routeList.add(
                            RouteItem(
                                id = doc.id,
                                name = doc.getString("name") ?: "Sin nombre",
                                durationSeconds = doc.getLong("durationSeconds")?.toInt() ?: 0,
                                vehicleType = doc.getString("vehicleType") ?: "AUTO",
                                fecha = doc.getTimestamp("fecha")?.toDate(),
                                points = points,
                                assignedDriverName = driverName
                            )
                        )
                        pending--
                        if (pending == 0) {
                            routeAdapter.notifyDataSetChanged()
                        }
                    }

                    if (assignedId.isNotEmpty()) {
                        db.collection("users").document(assignedId).get()
                            .addOnSuccessListener { d -> addItem(d.getString("name") ?: "Chofer") }
                            .addOnFailureListener { addItem("Sin asignar") }
                    } else {
                        addItem("Sin asignar")
                    }
                }
            }
    }

    private fun listenDriverLocations() {
        locationsListener = db.collection("locations").addSnapshotListener { snaps, err ->
            if (err != null || snaps == null) return@addSnapshotListener
            val activeIds = mutableSetOf<String>()
            for (doc in snaps) {
                val driverId = doc.getString("driverId") ?: doc.id
                val driverName = doc.getString("driverName") ?: "Chofer"
                val lat = doc.getDouble("lat") ?: continue
                val lng = doc.getDouble("lng") ?: continue
                val routeId = doc.getString("assignedRouteId") ?: ""
                activeIds.add(driverId)
                val point = Point.fromLngLat(lng, lat)
                val existing = driverMarkers[driverId]
                if (existing != null) {
                    existing.point = point
                    pointAnnotationManager.update(existing)
                } else {
                    driverMarkers[driverId] = pointAnnotationManager.create(
                        PointAnnotationOptions().withPoint(point)
                            .withIconImage(createDriverBitmap(driverName)).withIconSize(1.0)
                    )
                }
                fetchDriverSnap(driverId, driverName, lat, lng, routeId)
            }
            tvUnitsCount.text = "${activeIds.size} choferes activos"
            val toRemove = driverMarkers.keys.filter { it !in activeIds }
            toRemove.forEach { id ->
                driverMarkers[id]?.let { pointAnnotationManager.delete(it) }
                driverMarkers.remove(id)
                driverSnaps.remove(id)
            }
        }
    }

    private fun fetchDriverSnap(driverId: String, driverName: String, lat: Double, lng: Double, routeId: String) {
        db.collection("users").document(driverId).get().addOnSuccessListener { uDoc ->
            val phone = uDoc.getString("phone") ?: "—"
            if (routeId.isEmpty()) {
                driverSnaps[driverId] = DriverSnapMap(driverId, driverName, phone, "", "Sin ruta", 0, "", "", lat, lng)
                return@addOnSuccessListener
            }
            db.collection("routes").document(routeId).get().addOnSuccessListener { rDoc ->
                driverSnaps[driverId] = DriverSnapMap(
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
        var closestId: String? = null
        var minDist = Double.MAX_VALUE
        for ((id, marker) in driverMarkers) {
            val dx = marker.point.longitude() - point.longitude()
            val dy = marker.point.latitude() - point.latitude()
            val dist = Math.sqrt(dx * dx + dy * dy)
            if (dist < THRESHOLD && dist < minDist) {
                minDist = dist
                closestId = id
            }
        }
        return if (closestId != null) {
            showDriverPanel(closestId!!)
            true
        } else {
            closeDriverPanel()
            false
        }
    }

    private fun showDriverPanel(driverId: String) {
        val snap = driverSnaps[driverId] ?: run {
            Toast.makeText(this, "Cargando info...", Toast.LENGTH_SHORT).show()
            return
        }
        tvInfoName.text = snap.driverName
        tvInfoPhone.text = snap.phone
        tvInfoRoute.text = snap.routeName
        val h = snap.durationSeconds / 3600
        val m = (snap.durationSeconds % 3600) / 60
        val emoji = if (snap.vehicle == "TRUCK") "🚛" else "🚗"
        tvInfoDuration.text = if (snap.durationSeconds > 0) "$emoji ${if (h > 0) "${h}h ${m}min" else "${m} min"}" else ""
        tvInfoDuration.visibility = if (snap.durationSeconds > 0) View.VISIBLE else View.GONE
        val stText = when (snap.status.lowercase()) {
            "activa" -> "● Activa"
            "retrasada" -> "● Retrasada"
            "completada" -> "● Completada"
            else -> ""
        }
        tvInfoStatus.text = stText
        tvInfoStatus.visibility = if (stText.isNotEmpty()) View.VISIBLE else View.GONE
        tvInfoStatus.setTextColor(
            when (snap.status.lowercase()) {
                "retrasada" -> Color.parseColor("#D2691E")
                "completada" -> Color.parseColor("#2E7D32")
                else -> Color.parseColor("#5C3317")
            }
        )
        layoutDriverInfo.visibility = View.VISIBLE
        mapView.mapboxMap.setCamera(
            CameraOptions.Builder().center(Point.fromLngLat(snap.lng, snap.lat)).zoom(15.0).build()
        )
        if (snap.routeId.isNotEmpty()) {
            val route = routeList.find { it.id == snap.routeId }
            route?.let { highlightRoute(it.points) }
        }
    }

    private fun closeDriverPanel() {
        layoutDriverInfo.visibility = View.GONE
        clearHighlight()
        routeAdapter.clearSelection()
    }

    private fun highlightRoute(points: List<Point>) {
        clearHighlight()
        if (points.size < 2) return
        highlightBorder = polylineManager.create(
            PolylineAnnotationOptions().withPoints(points)
                .withLineColor("#7B1A00").withLineWidth(12.0).withLineOpacity(0.85)
        )
        highlightLine = polylineManager.create(
            PolylineAnnotationOptions().withPoints(points)
                .withLineColor("#FF6D00").withLineWidth(7.0).withLineOpacity(1.0)
        )
    }

    private fun clearHighlight() {
        highlightBorder?.let { polylineManager.delete(it) }
        highlightLine?.let { polylineManager.delete(it) }
        highlightBorder = null
        highlightLine = null
    }

    private fun zoomToPoints(points: List<Point>) {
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
        mapView.mapboxMap.setCamera(
            CameraOptions.Builder()
                .center(Point.fromLngLat((minLng + maxLng) / 2, (minLat + maxLat) / 2))
                .zoom(12.0 - max(maxLat - minLat, maxLng - minLng).coerceIn(0.0, 10.0))
                .build()
        )
    }

    private fun createDriverBitmap(name: String): Bitmap {
        val size = 72
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawCircle(size / 2f + 2, size / 2f + 2, size / 2f - 4,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(80, 0, 0, 0) })
        c.drawCircle(size / 2f, size / 2f, size / 2f - 3,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF6D00") })
        c.drawCircle(size / 2f, size / 2f, size / 2f - 3,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f })
        val init = name.split(" ")
            .mapNotNull { it.firstOrNull()?.toString() }
            .take(2)
            .joinToString("")
            .uppercase()
            .ifEmpty { "?" }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        c.drawText(init, size / 2f, size / 2f - (tp.descent() + tp.ascent()) / 2f, tp)
        return bmp
    }

    private fun setupBottomNav() {
        val navInicio = findViewById<LinearLayout>(R.id.nav_inicio)
        val navMapa = findViewById<LinearLayout>(R.id.nav_mapa)
        val navActivos = findViewById<LinearLayout>(R.id.nav_rutas)
        val navAlertas = findViewById<FrameLayout>(R.id.nav_alertas)
        val navConductores = findViewById<LinearLayout>(R.id.nav_conductores)

        highlightNav(navMapa, true)
        navInicio.setOnClickListener {
            startActivity(Intent(this, DashboardActivity::class.java).putExtra("user_uid", currentUserUid))
            finish()
        }
        navMapa.setOnClickListener { Toast.makeText(this, "Ya estás en el mapa", Toast.LENGTH_SHORT).show() }
        navActivos.setOnClickListener {
            startActivity(Intent(this, ActiveDriversActivity::class.java).putExtra("user_uid", currentUserUid))
        }
        navAlertas.setOnClickListener {
            startActivity(Intent(this, AlertsActivity::class.java).putExtra("user_uid", currentUserUid))
        }
        navConductores.setOnClickListener {
            startActivity(Intent(this, DriversActivity::class.java).putExtra("user_uid", currentUserUid))
        }
    }

    private fun highlightNav(view: View, active: Boolean) {
        val color = if (active) ContextCompat.getColor(this, R.color.nav_active)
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
        locationsListener?.remove()
        routesListener?.remove()
        mapView.onDestroy()
    }
}
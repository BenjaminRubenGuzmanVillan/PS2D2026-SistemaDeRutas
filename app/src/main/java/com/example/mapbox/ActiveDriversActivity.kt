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
import kotlin.math.max
import kotlin.math.min

class ActiveDriversActivity : AppCompatActivity() {

    private lateinit var mapView: MapView
    private lateinit var rvDrivers: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var tvActiveCount: TextView

    private lateinit var pointAnnotationManager: PointAnnotationManager
    private lateinit var polylineManager: PolylineAnnotationManager

    private val driverMarkers = mutableMapOf<String, PointAnnotation>()
    private var routeLine: PolylineAnnotation? = null
    private var routeBorder: PolylineAnnotation? = null

    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private var currentUserUid: String? = null
    private var locationsListener: ListenerRegistration? = null

    data class ActiveDriver(
        val driverId: String,
        val driverName: String,
        val phone: String,
        val routeId: String,
        val routeName: String,
        val routeStatus: String,
        val durationSeconds: Int,
        val vehicleType: String,
        val lat: Double,
        val lng: Double,
        val routePoints: List<Point>
    )

    private val driverList = mutableListOf<ActiveDriver>()
    private lateinit var driverAdapter: ActiveDriverAdapter

    companion object {
        private const val MAPBOX_TOKEN =
            "pk.eyJ1IjoibG92ZXN0ZWluIiwiYSI6ImNtbmN3OG5hNTE5bDkycG41eDB5cGQxMzIifQ.Nbsmk_dK4AJMrNmbqKTvgw"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapboxOptions.accessToken = MAPBOX_TOKEN
        setContentView(R.layout.activity_active_drivers)

        currentUserUid = auth.currentUser?.uid ?: intent.getStringExtra("user_uid")

        mapView = findViewById(R.id.mapView_active)
        rvDrivers = findViewById(R.id.rv_active_drivers)
        tvEmpty = findViewById(R.id.tv_active_empty)
        tvActiveCount = findViewById(R.id.tv_active_count)

        driverAdapter = ActiveDriverAdapter(driverList) { driver -> focusDriver(driver) }
        rvDrivers.layoutManager = LinearLayoutManager(this)
        rvDrivers.adapter = driverAdapter

        configureMap()
        setupBottomNav()
    }

    private fun configureMap() {
        mapView.mapboxMap.loadStyleUri(Style.DARK) {
            pointAnnotationManager = mapView.annotations.createPointAnnotationManager()
            polylineManager = mapView.annotations.createPolylineAnnotationManager()
            mapView.mapboxMap.setCamera(
                CameraOptions.Builder().center(Point.fromLngLat(-68.1193, -16.4897)).zoom(12.0).build()
            )
            listenDrivers()
        }
    }

    private fun listenDrivers() {
        locationsListener = db.collection("locations").addSnapshotListener { snaps, err ->
            if (err != null || snaps == null) return@addSnapshotListener
            val activeIds = mutableSetOf<String>()
            val newList = mutableListOf<ActiveDriver>()
            var pending = snaps.size()
            if (pending == 0) {
                updateList(newList, activeIds)
                return@addSnapshotListener
            }

            for (doc in snaps) {
                val driverId = doc.getString("driverId") ?: doc.id
                val driverName = doc.getString("driverName") ?: "Chofer"
                val lat = doc.getDouble("lat")
                val lng = doc.getDouble("lng")
                val routeId = doc.getString("assignedRouteId") ?: ""

                if (lat == null || lng == null) {
                    pending--
                    if (pending == 0) updateList(newList, activeIds)
                    continue
                }

                activeIds.add(driverId)

                val point = Point.fromLngLat(lng, lat)
                val existing = driverMarkers[driverId]
                if (existing != null) {
                    existing.point = point
                    pointAnnotationManager.update(existing)
                } else {
                    driverMarkers[driverId] = pointAnnotationManager.create(
                        PointAnnotationOptions().withPoint(point)
                            .withIconImage(createBitmap(driverName))
                            .withIconSize(1.0)
                    )
                }

                // Cargar datos del chofer + ruta
                db.collection("users").document(driverId).get()
                    .addOnSuccessListener { uDoc ->
                        val phone = uDoc.getString("phone") ?: "—"
                        if (routeId.isEmpty()) {
                            newList.add(
                                ActiveDriver(
                                    driverId, driverName, phone, "", "Sin ruta", "", 0, "", lat, lng, emptyList()
                                )
                            )
                            pending--
                            if (pending == 0) updateList(newList, activeIds)
                        } else {
                            db.collection("routes").document(routeId).get()
                                .addOnSuccessListener { rDoc ->
                                    @Suppress("UNCHECKED_CAST")
                                    val rawPts = rDoc.get("points") as? List<Map<String, Double>> ?: emptyList()
                                    val pts = rawPts.mapNotNull { m ->
                                        val pLat = m["lat"]
                                        val pLng = m["lng"]
                                        if (pLat != null && pLng != null) Point.fromLngLat(pLng, pLat) else null
                                    }
                                    newList.add(
                                        ActiveDriver(
                                            driverId, driverName, phone, routeId,
                                            rDoc.getString("name") ?: "Sin nombre",
                                            rDoc.getString("status") ?: "activa",
                                            rDoc.getLong("durationSeconds")?.toInt() ?: 0,
                                            rDoc.getString("vehicleType") ?: "AUTO",
                                            lat, lng, pts
                                        )
                                    )
                                    pending--
                                    if (pending == 0) updateList(newList, activeIds)
                                }
                                .addOnFailureListener {
                                    newList.add(
                                        ActiveDriver(
                                            driverId, driverName, phone, routeId, "Sin nombre", "", 0, "", lat, lng, emptyList()
                                        )
                                    )
                                    pending--
                                    if (pending == 0) updateList(newList, activeIds)
                                }
                        }
                    }
                    .addOnFailureListener {
                        newList.add(
                            ActiveDriver(
                                driverId, driverName, "", routeId, "", "", 0, "", lat, lng, emptyList()
                            )
                        )
                        pending--
                        if (pending == 0) updateList(newList, activeIds)
                    }
            }
        }
    }

    private fun updateList(newList: List<ActiveDriver>, activeIds: Set<String>) {
        driverList.clear()
        driverList.addAll(newList)
        tvActiveCount.text = "${activeIds.size} conductores activos"
        tvEmpty.visibility = if (driverList.isEmpty()) View.VISIBLE else View.GONE
        rvDrivers.visibility = if (driverList.isEmpty()) View.GONE else View.VISIBLE
        driverAdapter.notifyDataSetChanged()

        val toRemove = driverMarkers.keys.filter { it !in activeIds }
        toRemove.forEach { id ->
            driverMarkers[id]?.let { pointAnnotationManager.delete(it) }
            driverMarkers.remove(id)
        }
    }

    private fun focusDriver(driver: ActiveDriver) {
        mapView.mapboxMap.setCamera(
            CameraOptions.Builder()
                .center(Point.fromLngLat(driver.lng, driver.lat))
                .zoom(15.0)
                .build()
        )
        routeBorder?.let { polylineManager.delete(it) }
        routeLine?.let { polylineManager.delete(it) }
        if (driver.routePoints.size >= 2) {
            routeBorder = polylineManager.create(
                PolylineAnnotationOptions().withPoints(driver.routePoints)
                    .withLineColor("#7B1A00").withLineWidth(12.0).withLineOpacity(0.85)
            )
            routeLine = polylineManager.create(
                PolylineAnnotationOptions().withPoints(driver.routePoints)
                    .withLineColor("#FF6D00").withLineWidth(7.0).withLineOpacity(1.0)
            )
            var minLat = driver.routePoints[0].latitude()
            var maxLat = minLat
            var minLng = driver.routePoints[0].longitude()
            var maxLng = minLng
            for (p in driver.routePoints) {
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
    }

    private fun createBitmap(name: String): Bitmap {
        val size = 72
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawCircle(
            size / 2f, size / 2f, size / 2f - 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF6D00") }
        )
        c.drawCircle(
            size / 2f, size / 2f, size / 2f - 2,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f }
        )
        val init = name.split(" ")
            .mapNotNull { it.firstOrNull()?.toString() }
            .take(2)
            .joinToString("")
            .uppercase()
            .ifEmpty { "?" }
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 20f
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

        highlightNav(navActivos, true)
        navInicio.setOnClickListener {
            startActivity(Intent(this, DashboardActivity::class.java).putExtra("user_uid", currentUserUid))
            finish()
        }
        navMapa.setOnClickListener {
            startActivity(Intent(this, MapActivity::class.java).putExtra("user_uid", currentUserUid))
            finish()
        }
        navActivos.setOnClickListener {
            Toast.makeText(this, "Ya estás en Activos", Toast.LENGTH_SHORT).show()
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
        mapView.onDestroy()
    }
}

// ──────────────────────────────────────────────────────────────────────────
// ADAPTADOR PARA LA LISTA DE CONDUCTORES ACTIVOS
// ──────────────────────────────────────────────────────────────────────────
class ActiveDriverAdapter(
    private val items: MutableList<ActiveDriversActivity.ActiveDriver>,
    private val onClick: (ActiveDriversActivity.ActiveDriver) -> Unit
) : RecyclerView.Adapter<ActiveDriverAdapter.VH>() {

    private var selectedPos = -1

    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvInitials: TextView = v.findViewById(R.id.tv_active_initials)
        val tvName: TextView = v.findViewById(R.id.tv_active_name)
        val tvPhone: TextView = v.findViewById(R.id.tv_active_phone)
        val tvRoute: TextView = v.findViewById(R.id.tv_active_route)
        val tvStatus: TextView = v.findViewById(R.id.tv_active_status)
        val tvDuration: TextView = v.findViewById(R.id.tv_active_duration)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_active_driver, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val d = items[position]
        val sel = position == selectedPos
        val init = d.driverName.split(" ")
            .mapNotNull { it.firstOrNull()?.toString() }
            .take(2)
            .joinToString("")
            .uppercase()
            .ifEmpty { "?" }
        holder.tvInitials.text = init
        holder.tvName.text = d.driverName
        holder.tvPhone.text = " ${d.phone}"
        holder.tvRoute.text = if (d.routeName.isNotEmpty()) "${d.routeName}" else "Sin ruta asignada"
        val h = d.durationSeconds / 3600
        val m = (d.durationSeconds % 3600) / 60
        val emoji = if (d.vehicleType == "TRUCK") "" else ""
        holder.tvDuration.text = if (d.durationSeconds > 0) "$emoji ${if (h > 0) "${h}h ${m}min" else "${m} min"}" else ""
        holder.tvDuration.visibility = if (d.durationSeconds > 0) View.VISIBLE else View.GONE
        val stText = when (d.routeStatus.lowercase()) {
            "activa" -> "● Activa"
            "retrasada" -> "● Retrasada"
            "completada" -> "● Completada"
            else -> "● En línea"
        }
        holder.tvStatus.text = stText
        holder.tvStatus.setTextColor(
            when (d.routeStatus.lowercase()) {
                "retrasada" -> Color.parseColor("#D2691E")
                "completada" -> Color.parseColor("#2E7D32")
                else -> Color.parseColor("#2979FF")
            }
        )
        holder.itemView.setBackgroundColor(if (sel) Color.parseColor("#FFF3E0") else Color.WHITE)
        holder.itemView.setOnClickListener {
            val prev = selectedPos
            selectedPos = holder.adapterPosition
            notifyItemChanged(prev)
            notifyItemChanged(selectedPos)
            onClick(d)
        }
    }

    override fun getItemCount() = items.size
}
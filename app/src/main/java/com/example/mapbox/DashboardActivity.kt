package com.example.mapbox

import android.content.Intent
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.text.SimpleDateFormat
import java.util.*

data class DashboardRoute(
    val id: String,
    val name: String,
    val client: String,
    val status: String,
    val fecha: Date,
    val durationSeconds: Int,
    val vehicleType: String,
    val assignedDriverName: String
)

class DashboardActivity : AppCompatActivity() {

    private lateinit var tvTitle: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvAvatar: TextView
    private lateinit var tvStatEnRuta: TextView
    private lateinit var tvStatRetrasados: TextView
    private lateinit var tvStatCompletadas: TextView
    private lateinit var tvStatDrivers: TextView
    private lateinit var rvRoutes: RecyclerView
    private lateinit var tvEmptyRoutes: TextView

    private lateinit var navInicio: LinearLayout
    private lateinit var navMapa: LinearLayout
    private lateinit var navRutas: LinearLayout
    private lateinit var navAlertas: FrameLayout
    private lateinit var navConductores: LinearLayout
    private lateinit var tvAlertBadge: TextView

    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private var currentUserUid: String? = null

    private val routesList = mutableListOf<DashboardRoute>()
    private lateinit var routesAdapter: DashboardRouteAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dashboard)

        if (auth.currentUser == null) { goToLogin(); return }
        currentUserUid = auth.currentUser?.uid

        initViews()
        loadUserData()
        loadRoutes()
        updateDate()
        setupBottomNav()
    }

    private fun initViews() {
        tvTitle = findViewById(R.id.tv_dashboard_title)
        tvDate = findViewById(R.id.tv_dashboard_date)
        tvAvatar = findViewById(R.id.tv_admin_avatar)
        tvStatEnRuta = findViewById(R.id.tv_stat_en_ruta)
        tvStatRetrasados = findViewById(R.id.tv_stat_retrasados)
        tvStatCompletadas = findViewById(R.id.tv_stat_completadas)
        tvStatDrivers = findViewById(R.id.tv_stat_eficiencia)
        rvRoutes = findViewById(R.id.rv_routes)
        tvEmptyRoutes = findViewById(R.id.tv_routes_empty_dashboard)
        navInicio = findViewById(R.id.nav_inicio)
        navMapa = findViewById(R.id.nav_mapa)
        navRutas = findViewById(R.id.nav_rutas)
        navAlertas = findViewById(R.id.nav_alertas)
        navConductores = findViewById(R.id.nav_conductores)
        tvAlertBadge = findViewById(R.id.tv_alert_badge)

        routesAdapter = DashboardRouteAdapter(routesList) { route ->
            startActivity(Intent(this, RouteDetailActivity::class.java)
                .putExtra("route_id", route.id)
                .putExtra("user_uid", currentUserUid))
        }
        rvRoutes.layoutManager = LinearLayoutManager(this)
        rvRoutes.adapter = routesAdapter
    }

    private fun loadUserData() {
        val intentName = intent.getStringExtra("user_name")
        if (!intentName.isNullOrEmpty()) {
            tvTitle.text = "Hola, $intentName"
            tvAvatar.text = intentName.split(" ").mapNotNull { it.firstOrNull()?.toString() }.take(2).joinToString("").ifEmpty { "U" }
        } else {
            db.collection("users").document(currentUserUid!!).get()
                .addOnSuccessListener { doc ->
                    val name = doc.getString("name") ?: "Usuario"
                    tvTitle.text = "Hola, $name"
                    tvAvatar.text = name.split(" ").mapNotNull { it.firstOrNull()?.toString() }.take(2).joinToString("").ifEmpty { "U" }
                }
        }
        tvAvatar.setOnLongClickListener { auth.signOut(); goToLogin(); true }
    }

    private fun loadRoutes() {
        db.collection("routes")
            .whereEqualTo("userId", currentUserUid)
            .orderBy("fecha", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .addSnapshotListener { snaps, err ->
                if (err != null) { Toast.makeText(this, "Error: ${err.message}", Toast.LENGTH_SHORT).show(); return@addSnapshotListener }
                routesList.clear()
                var activas = 0; var retrasadas = 0; var completadas = 0

                val docs = snaps?.documents ?: emptyList()
                if (docs.isEmpty()) {
                    updateStats(0, 0, 0)
                    showEmpty(true)
                    return@addSnapshotListener
                }

                var pending = docs.size
                for (doc in docs) {
                    val assignedDriverId = doc.getString("assignedDriverId") ?: ""
                    val status = doc.getString("status") ?: "activa"
                    when (status.lowercase()) {
                        "activa" -> activas++
                        "retrasada" -> retrasadas++
                        "completada" -> completadas++
                    }

                    fun addRoute(driverName: String) {
                        routesList.add(DashboardRoute(
                            id = doc.id,
                            name = doc.getString("name") ?: "Sin nombre",
                            client = doc.getString("client") ?: "----",
                            status = status,
                            fecha = doc.getTimestamp("fecha")?.toDate() ?: Date(),
                            durationSeconds = doc.getLong("durationSeconds")?.toInt() ?: 0,
                            vehicleType = doc.getString("vehicleType") ?: "AUTO",
                            assignedDriverName = driverName
                        ))
                        pending--
                        if (pending == 0) {
                            updateStats(activas, retrasadas, completadas)
                            tvAlertBadge.text = retrasadas.toString()
                            tvAlertBadge.visibility = if (retrasadas > 0) android.view.View.VISIBLE else android.view.View.GONE
                            showEmpty(routesList.isEmpty())
                            routesAdapter.notifyDataSetChanged()
                        }
                    }

                    if (assignedDriverId.isNotEmpty()) {
                        db.collection("users").document(assignedDriverId).get()
                            .addOnSuccessListener { d -> addRoute(d.getString("name") ?: "Chofer") }
                            .addOnFailureListener { addRoute("Sin asignar") }
                    } else {
                        addRoute("Sin asignar")
                    }
                }
            }
    }

    private fun updateStats(activas: Int, retrasadas: Int, completadas: Int) {
        tvStatEnRuta.text = activas.toString()
        tvStatRetrasados.text = retrasadas.toString()
        tvStatCompletadas.text = completadas.toString()
        db.collection("users").whereEqualTo("role", "driver").get()
            .addOnSuccessListener { tvStatDrivers.text = it.size().toString() }
    }

    private fun showEmpty(empty: Boolean) {
        tvEmptyRoutes.visibility = if (empty) android.view.View.VISIBLE else android.view.View.GONE
        rvRoutes.visibility = if (empty) android.view.View.GONE else android.view.View.VISIBLE
    }

    private fun updateDate() {
        val fmt = SimpleDateFormat("EEEE, d MMM yyyy", Locale("es", "BO"))
        tvDate.text = fmt.format(Date()).replaceFirstChar { it.uppercase() }
    }

    private fun setupBottomNav() {
        highlightNav(navInicio, true)
        navInicio.setOnClickListener { Toast.makeText(this, "Ya estás en inicio", Toast.LENGTH_SHORT).show() }
        navMapa.setOnClickListener { startActivity(Intent(this, MapActivity::class.java).putExtra("user_uid", currentUserUid)) }
        navRutas.setOnClickListener { startActivity(Intent(this, ActiveDriversActivity::class.java).putExtra("user_uid", currentUserUid)) }
        navAlertas.setOnClickListener { startActivity(Intent(this, AlertsActivity::class.java).putExtra("user_uid", currentUserUid)) }
        navConductores.setOnClickListener { startActivity(Intent(this, DriversActivity::class.java).putExtra("user_uid", currentUserUid)) }
    }

    private fun highlightNav(view: android.view.View, active: Boolean) {
        val color = if (active) ContextCompat.getColor(this, R.color.nav_active) else ContextCompat.getColor(this, R.color.nav_inactive)
        when (view.id) {
            R.id.nav_inicio -> { view.findViewById<ImageView>(R.id.ic_nav_inicio).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_inicio).setTextColor(color) }
            R.id.nav_mapa -> { view.findViewById<ImageView>(R.id.ic_nav_mapa).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_mapa).setTextColor(color) }
            R.id.nav_rutas -> { view.findViewById<ImageView>(R.id.ic_nav_rutas).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_rutas).setTextColor(color) }
            R.id.nav_alertas -> { view.findViewById<ImageView>(R.id.ic_nav_alertas).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_alertas).setTextColor(color) }
            R.id.nav_conductores -> { view.findViewById<ImageView>(R.id.ic_nav_conductores).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_conductores).setTextColor(color) }
        }
    }

    private fun goToLogin() {
        startActivity(Intent(this, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }); finish()
    }
}

class DashboardRouteAdapter(
    private val items: MutableList<DashboardRoute>,
    private val onClick: (DashboardRoute) -> Unit
) : RecyclerView.Adapter<DashboardRouteAdapter.VH>() {

    inner class VH(v: android.view.View) : RecyclerView.ViewHolder(v) {
        val tvName: TextView = v.findViewById(R.id.tv_route_name)
        val tvDriver: TextView = v. findViewById(R.id.tv_route_driver_dash)
        val tvStatus: TextView = v.findViewById(R.id.tv_route_status_dash)
        val tvDuration: TextView = v.findViewById(R.id.tv_route_duration_dash)
        val tvDate: TextView = v.findViewById(R.id.tv_route_date_dash)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_dashboard_route, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val r = items[position]
        holder.tvName.text = r.name
        holder.tvDriver.text = "${r.assignedDriverName}"
        holder.tvStatus.text = r.status.replaceFirstChar { it.uppercase() }
        val h = r.durationSeconds / 3600; val m = (r.durationSeconds % 3600) / 60

        holder.tvDuration.text = "${if (h > 0) "${h}h ${m}min" else "${m} min"}"
        holder.tvDate.text = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(r.fecha)
        val statusColor = when (r.status.lowercase()) {
            "retrasada" -> android.graphics.Color.parseColor("#D2691E")
            "completada" -> android.graphics.Color.parseColor("#2E7D32")
            else -> android.graphics.Color.parseColor("#5C3317")
        }
        holder.tvStatus.setTextColor(statusColor)
        holder.itemView.setOnClickListener { onClick(r) }
    }

    override fun getItemCount() = items.size
}
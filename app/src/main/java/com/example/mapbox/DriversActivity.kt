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

data class DriverInfo(
    val uid: String,
    val name: String,
    val email: String,
    val phone: String,
    val assignedRouteId: String,
    val assignedRouteName: String,
    val assignedRouteDuration: Int,
    val assignedRouteStatus: String
)

class DriversActivity : AppCompatActivity() {

    private lateinit var rvDrivers: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvDriverCount: TextView

    private val db = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private var currentUserUid: String? = null

    private val driverList = mutableListOf<DriverInfo>()
    private lateinit var driverAdapter: DriverAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_drivers)

        currentUserUid = auth.currentUser?.uid ?: intent.getStringExtra("user_uid")

        rvDrivers = findViewById(R.id.rv_drivers)
        tvEmpty = findViewById(R.id.tv_drivers_empty)
        progressBar = findViewById(R.id.progress_drivers)
        tvDriverCount = findViewById(R.id.tv_driver_count)

        driverAdapter = DriverAdapter(driverList) { driver ->
            if (driver.assignedRouteId.isNotEmpty()) {
                startActivity(Intent(this, RouteDetailActivity::class.java)
                    .putExtra("route_id", driver.assignedRouteId)
                    .putExtra("user_uid", currentUserUid))
            } else {
                Toast.makeText(this, "${driver.name} no tiene ruta asignada", Toast.LENGTH_SHORT).show()
            }
        }
        rvDrivers.layoutManager = LinearLayoutManager(this)
        rvDrivers.adapter = driverAdapter

        setupBottomNav()
        loadDrivers()
    }

    private fun loadDrivers() {
        progressBar.visibility = View.VISIBLE
        db.collection("users").whereEqualTo("role", "driver").get()
            .addOnSuccessListener { docs ->
                driverList.clear()
                if (docs.isEmpty) {
                    progressBar.visibility = View.GONE
                    tvEmpty.visibility = View.VISIBLE
                    tvDriverCount.text = "0 conductores registrados"
                    return@addOnSuccessListener
                }
                tvDriverCount.text = "${docs.size()} conductores registrados"
                var pending = docs.size()
                for (doc in docs) {
                    val assignedRouteId = doc.getString("assignedRouteId") ?: ""
                    fun addDriver(routeName: String, routeDuration: Int, routeStatus: String) {
                        driverList.add(DriverInfo(
                            uid = doc.id,
                            name = doc.getString("name") ?: "Sin nombre",
                            email = doc.getString("email") ?: "",
                            phone = doc.getString("phone") ?: "",
                            assignedRouteId = assignedRouteId,
                            assignedRouteName = routeName,
                            assignedRouteDuration = routeDuration,
                            assignedRouteStatus = routeStatus
                        ))
                        pending--
                        if (pending == 0) {
                            progressBar.visibility = View.GONE
                            if (driverList.isEmpty()) tvEmpty.visibility = View.VISIBLE
                            else { rvDrivers.visibility = View.VISIBLE; driverAdapter.notifyDataSetChanged() }
                        }
                    }

                    if (assignedRouteId.isNotEmpty()) {
                        db.collection("routes").document(assignedRouteId).get()
                            .addOnSuccessListener { r -> addDriver(r.getString("name") ?: "Sin nombre", r.getLong("durationSeconds")?.toInt() ?: 0, r.getString("status") ?: "activa") }
                            .addOnFailureListener { addDriver("Sin ruta", 0, "") }
                    } else {
                        addDriver("Sin asignar", 0, "")
                    }
                }
            }
            .addOnFailureListener { e ->
                progressBar.visibility = View.GONE
                Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun setupBottomNav() {
        val navInicio = findViewById<LinearLayout>(R.id.nav_inicio)
        val navMapa = findViewById<LinearLayout>(R.id.nav_mapa)
        val navRutas = findViewById<LinearLayout>(R.id.nav_rutas)
        val navAlertas = findViewById<FrameLayout>(R.id.nav_alertas)
        val navConductores = findViewById<LinearLayout>(R.id.nav_conductores)
        highlightNavItem(navConductores, true)
        navInicio.setOnClickListener { startActivity(Intent(this, DashboardActivity::class.java).putExtra("user_uid", currentUserUid)); finish() }
        navMapa.setOnClickListener { startActivity(Intent(this, MapActivity::class.java).putExtra("user_uid", currentUserUid)) }
        navRutas.setOnClickListener {
            startActivity(Intent(this, ActiveDriversActivity::class.java).putExtra("user_uid", currentUserUid))
        }
        navAlertas.setOnClickListener { startActivity(Intent(this, AlertsActivity::class.java).putExtra("user_uid", currentUserUid)) }
        navConductores.setOnClickListener { Toast.makeText(this, "Ya estás en conductores", Toast.LENGTH_SHORT).show() }
    }

    private fun highlightNavItem(view: View, isActive: Boolean) {
        val color = if (isActive) ContextCompat.getColor(this, R.color.nav_active) else ContextCompat.getColor(this, R.color.nav_inactive)
        when (view.id) {
            R.id.nav_inicio -> { view.findViewById<ImageView>(R.id.ic_nav_inicio).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_inicio).setTextColor(color) }
            R.id.nav_mapa -> { view.findViewById<ImageView>(R.id.ic_nav_mapa).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_mapa).setTextColor(color) }
            R.id.nav_rutas -> { view.findViewById<ImageView>(R.id.ic_nav_rutas).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_rutas).setTextColor(color) }
            R.id.nav_alertas -> { view.findViewById<ImageView>(R.id.ic_nav_alertas).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_alertas).setTextColor(color) }
            R.id.nav_conductores -> { view.findViewById<ImageView>(R.id.ic_nav_conductores).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_conductores).setTextColor(color) }
        }
    }
}

class DriverAdapter(
    private val items: MutableList<DriverInfo>,
    private val onClick: (DriverInfo) -> Unit
) : RecyclerView.Adapter<DriverAdapter.VH>() {

    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvName: TextView = v.findViewById(R.id.tv_driver_name)
        val tvEmail: TextView = v.findViewById(R.id.tv_driver_email)
        val tvPhone: TextView = v.findViewById(R.id.tv_driver_phone)
        val tvRoute: TextView = v.findViewById(R.id.tv_driver_route)
        val tvRouteStatus: TextView = v.findViewById(R.id.tv_driver_route_status)
        val tvDuration: TextView = v.findViewById(R.id.tv_driver_route_duration)
        val tvInitials: TextView = v.findViewById(R.id.tv_driver_initials)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_driver, parent, false)
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val d = items[position]
        val initials = d.name.split(" ").mapNotNull { it.firstOrNull()?.toString() }.take(2).joinToString("").uppercase().ifEmpty { "?" }
        holder.tvInitials.text = initials
        holder.tvName.text = d.name
        holder.tvEmail.text = d.email
        holder.tvPhone.text = "${d.phone}"
        holder.tvRoute.text = if (d.assignedRouteName == "Sin asignar") "Sin ruta asignada" else "${d.assignedRouteName}"
        val h = d.assignedRouteDuration / 3600; val m = (d.assignedRouteDuration % 3600) / 60
        holder.tvDuration.text = if (d.assignedRouteDuration > 0) "${if (h > 0) "${h}h ${m}min" else "${m} min"}" else ""
        holder.tvDuration.visibility = if (d.assignedRouteDuration > 0) View.VISIBLE else View.GONE
        val statusText = when (d.assignedRouteStatus.lowercase()) {
            "activa" -> "Activa"; "retrasada" -> "Retrasada"; "completada" -> "Completada"; else -> ""
        }
        holder.tvRouteStatus.text = statusText
        holder.tvRouteStatus.visibility = if (statusText.isNotEmpty()) View.VISIBLE else View.GONE
        val statusColor = when (d.assignedRouteStatus.lowercase()) {
            "retrasada" -> android.graphics.Color.parseColor("#D2691E")
            "completada" -> android.graphics.Color.parseColor("#2E7D32")
            "activa" -> android.graphics.Color.parseColor("#5C3317")
            else -> android.graphics.Color.GRAY
        }
        holder.tvRouteStatus.setTextColor(statusColor)
        holder.itemView.setOnClickListener { onClick(d) }
    }

    override fun getItemCount() = items.size
}
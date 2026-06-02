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
import com.google.firebase.firestore.ListenerRegistration
import java.text.SimpleDateFormat
import java.util.*

data class AlertItem(
    val id: String,
    val driverName: String,
    val routeId: String,
    val routeName: String,
    val message: String,
    val timestamp: Date,
    val type: String,
    val resolved: Boolean,
    val rerouteRequestId: String
)

class AlertsActivity : AppCompatActivity() {

    private lateinit var rvAlerts: RecyclerView
    private lateinit var tvEmpty: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvUnresolved: TextView

    private val db   = FirebaseFirestore.getInstance()
    private val auth = FirebaseAuth.getInstance()
    private var currentUserUid: String? = null
    private var listener: ListenerRegistration? = null

    private val alertList = mutableListOf<AlertItem>()
    private lateinit var alertAdapter: AlertsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_alerts)

        currentUserUid = auth.currentUser?.uid ?: intent.getStringExtra("user_uid")

        tvUnresolved = findViewById(R.id.tv_alerts_unresolved)
        rvAlerts     = findViewById(R.id.rv_alerts)
        tvEmpty      = findViewById(R.id.tv_alerts_empty)
        progressBar  = findViewById(R.id.progress_alerts)

        alertAdapter = AlertsAdapter(alertList,
            onResolve    = { alert -> resolveAlert(alert) },
            onViewRoute  = { alert -> openRouteDetail(alert) }
        )
        rvAlerts.layoutManager = LinearLayoutManager(this)
        rvAlerts.adapter = alertAdapter

        setupBottomNav()
        listenAlerts()
    }

    private fun listenAlerts() {
        progressBar.visibility = View.VISIBLE
        listener = db.collection("alerts")
            .whereEqualTo("adminId", currentUserUid)
            .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .addSnapshotListener { snaps, err ->
                progressBar.visibility = View.GONE
                if (err != null) { Toast.makeText(this, "Error: ${err.message}", Toast.LENGTH_SHORT).show(); return@addSnapshotListener }
                alertList.clear()
                var unresolved = 0
                for (doc in snaps ?: return@addSnapshotListener) {
                    val resolved = doc.getBoolean("resolved") ?: false
                    if (!resolved) unresolved++
                    alertList.add(AlertItem(
                        id               = doc.id,
                        driverName       = doc.getString("driverName") ?: "Chofer",
                        routeId          = doc.getString("routeId")    ?: "",
                        routeName        = doc.getString("routeName")  ?: "Ruta",
                        message          = doc.getString("message")    ?: "Alerta",
                        timestamp        = doc.getTimestamp("timestamp")?.toDate() ?: Date(),
                        type             = doc.getString("type")       ?: "info",
                        resolved         = resolved,
                        rerouteRequestId = doc.getString("rerouteRequestId") ?: ""
                    ))
                }
                tvUnresolved.text = if (unresolved > 0) "$unresolved alertas sin resolver" else "Sin alertas pendientes"
                tvUnresolved.setTextColor(if (unresolved > 0) getColor(android.R.color.holo_red_light) else getColor(android.R.color.holo_green_dark))
                tvEmpty.visibility = if (alertList.isEmpty()) View.VISIBLE else View.GONE
                rvAlerts.visibility = if (alertList.isEmpty()) View.GONE else View.VISIBLE
                alertAdapter.notifyDataSetChanged()
            }
    }

    private fun resolveAlert(alert: AlertItem) {
        db.collection("alerts").document(alert.id).update("resolved", true)
            .addOnSuccessListener {
                val index = alertList.indexOfFirst { it.id == alert.id }
                if (index != -1) {
                    alertList[index] = alert.copy(resolved = true)
                    alertAdapter.notifyItemChanged(index)
                }
                Toast.makeText(this, "Alerta resuelta", Toast.LENGTH_SHORT).show()
            }
    }

    private fun openRouteDetail(alert: AlertItem) {
        if (alert.routeId.isEmpty()) return
        val intent = Intent(this, RouteDetailActivity::class.java).apply {
            putExtra("route_id",           alert.routeId)
            putExtra("user_uid",           currentUserUid)
            putExtra("reroute_request_id", alert.rerouteRequestId)   // puede estar vacío
            putExtra("highlight_reroute",  alert.type == "reroute_request")
        }
        startActivity(intent)
    }

    private fun setupBottomNav() {
        val navInicio      = findViewById<LinearLayout>(R.id.nav_inicio)
        val navMapa        = findViewById<LinearLayout>(R.id.nav_mapa)
        val navActivos     = findViewById<LinearLayout>(R.id.nav_rutas)
        val navAlertas     = findViewById<FrameLayout>(R.id.nav_alertas)
        val navConductores = findViewById<LinearLayout>(R.id.nav_conductores)
        highlightNav(navAlertas, true)
        navInicio.setOnClickListener { startActivity(Intent(this, DashboardActivity::class.java).putExtra("user_uid", currentUserUid)); finish() }
        navMapa.setOnClickListener { startActivity(Intent(this, MapActivity::class.java).putExtra("user_uid", currentUserUid)) }
        navActivos.setOnClickListener { startActivity(Intent(this, ActiveDriversActivity::class.java).putExtra("user_uid", currentUserUid)) }
        navAlertas.setOnClickListener { Toast.makeText(this, "Ya estás en alertas", Toast.LENGTH_SHORT).show() }
        navConductores.setOnClickListener { startActivity(Intent(this, DriversActivity::class.java).putExtra("user_uid", currentUserUid)) }
    }

    private fun highlightNav(view: View, active: Boolean) {
        val color = if (active) ContextCompat.getColor(this, R.color.nav_active) else ContextCompat.getColor(this, R.color.nav_inactive)
        when (view.id) {
            R.id.nav_inicio -> { view.findViewById<ImageView>(R.id.ic_nav_inicio).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_inicio).setTextColor(color) }
            R.id.nav_mapa -> { view.findViewById<ImageView>(R.id.ic_nav_mapa).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_mapa).setTextColor(color) }
            R.id.nav_rutas -> { view.findViewById<ImageView>(R.id.ic_nav_rutas).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_rutas).setTextColor(color) }
            R.id.nav_alertas -> { view.findViewById<ImageView>(R.id.ic_nav_alertas).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_alertas).setTextColor(color) }
            R.id.nav_conductores -> { view.findViewById<ImageView>(R.id.ic_nav_conductores).setColorFilter(color); view.findViewById<TextView>(R.id.tv_nav_conductores).setTextColor(color) }
        }
    }

    override fun onDestroy() { super.onDestroy(); listener?.remove() }
}

class AlertsAdapter(
    private val items: MutableList<AlertItem>,
    private val onResolve:   (AlertItem) -> Unit,
    private val onViewRoute: (AlertItem) -> Unit
) : RecyclerView.Adapter<AlertsAdapter.VH>() {

    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvType:      TextView  = v.findViewById(R.id.tv_alert_type)
        val tvDriver:    TextView  = v.findViewById(R.id.tv_alert_driver)
        val tvRoute:     TextView  = v.findViewById(R.id.tv_alert_route)
        val tvMessage:   TextView  = v.findViewById(R.id.tv_alert_message)
        val tvTime:      TextView  = v.findViewById(R.id.tv_alert_time)
        val btnResolve:  Button    = v.findViewById(R.id.btn_resolve_alert)
        val btnView:     Button    = v.findViewById(R.id.btn_view_route_alert)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_alert, parent, false))

    override fun onBindViewHolder(holder: VH, pos: Int) {
        val alert = items[pos]
        holder.tvDriver.text  = alert.driverName
        holder.tvRoute.text   = "Ruta: ${alert.routeName}"
        holder.tvMessage.text = alert.message
        holder.tvTime.text    = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()).format(alert.timestamp)
        holder.tvType.text = when (alert.type) {
            "geofence_exit"     -> "Salió de geocerca"
            "geofence_entry"    -> "Regresó a la ruta"
            "reroute_request"   -> "Solicitud de reruteo"
            "reroute_approved"  -> "Reruteo aprobado"
            "reroute_rejected"  -> "Reruteo rechazado"
            "reroute_manual"    -> "Reruteo manual"
            else                -> "Alerta"
        }

        val bgColor = if (alert.resolved) {
            android.graphics.Color.parseColor("#C8E6C9")
        } else {
            android.graphics.Color.parseColor("#FFCDD2")
        }
        holder.itemView.setBackgroundColor(bgColor)

        holder.btnResolve.visibility = if (alert.resolved) View.GONE else View.VISIBLE
        holder.btnResolve.setOnClickListener { onResolve(alert) }
        holder.btnView.visibility = if (alert.routeId.isNotEmpty()) View.VISIBLE else View.GONE
        holder.btnView.text = if (alert.type == "reroute_request") "Ver reruteo" else "Ver ruta"
        holder.btnView.setOnClickListener { onViewRoute(alert) }
    }

    override fun getItemCount() = items.size
}
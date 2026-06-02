package com.example.mapbox

import android.os.Bundle
import android.os.CountDownTimer
import android.util.Log
import android.view.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.mapbox.geojson.Point
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import android.location.Location as AndroidLocation

class RouteDetailActivity : AppCompatActivity() {

    private lateinit var tvRouteName: TextView
    private lateinit var tvRouteDuration: TextView
    private lateinit var tvRouteDate: TextView
    private lateinit var tvRouteStatus: TextView
    private lateinit var tvRouteVehicle: TextView
    private lateinit var tvRoutePoints: TextView
    private lateinit var tvEtaInfo: TextView
    private lateinit var tvCountdown: TextView
    private lateinit var spinnerDrivers: Spinner
    private lateinit var btnAssign: Button
    private lateinit var btnChangeStatus: Button
    private lateinit var btnDeleteRoute: Button
    private lateinit var progressBar: ProgressBar
    private lateinit var rvAssignedDrivers: RecyclerView
    private lateinit var tvNoDrivers: TextView

    private lateinit var layoutReroutePanel: LinearLayout
    private lateinit var tvRerouteReason: TextView
    private lateinit var tvRerouteAiAnalysis: TextView
    private lateinit var tvRerouteDriver: TextView
    private lateinit var tvRerouteLocation: TextView
    private lateinit var btnApproveReroute: Button
    private lateinit var btnRejectReroute: Button
    private lateinit var progressReroute: ProgressBar
    private lateinit var btnCloseReroute: Button

    private lateinit var rvHistory: RecyclerView
    private lateinit var tvNoHistory: TextView

    private val db = FirebaseFirestore.getInstance()
    private var routeId = ""
    private var currentUserUid = ""
    private var rerouteRequestId = ""
    private var highlightReroute = false
    private var routeDocumentListener: ListenerRegistration? = null
    private var countdownTimer: CountDownTimer? = null

    private val allDrivers        = mutableListOf<Pair<String, String>>()
    private val assignedDriverIds = mutableListOf<String>()
    private val assignedMap       = LinkedHashMap<String, String>()
    private val historyList       = mutableListOf<HistoryItem>()

    private var selectedDriverUid = ""
    private lateinit var assignedAdapter: AssignedDriverAdapter
    private lateinit var historyAdapter: HistoryAdapter
    private var historyListener: ListenerRegistration? = null

    data class HistoryItem(val type: String, val message: String, val timestamp: Date)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("RouteDetail", "onCreate")
        setContentView(R.layout.activity_route_detail)

        routeId          = intent.getStringExtra("route_id") ?: run { finish(); return }
        currentUserUid   = intent.getStringExtra("user_uid") ?: ""
        rerouteRequestId = intent.getStringExtra("reroute_request_id") ?: ""
        highlightReroute = intent.getBooleanExtra("highlight_reroute", false)

        bindViews()
        setupAssignedList()
        setupHistoryList()
        loadRouteData()
        loadAllDrivers()
        listenHistory()
        listenRerouteStatusChanges()

        if (highlightReroute && rerouteRequestId.isNotEmpty()) loadRerouteRequest()
        else layoutReroutePanel.visibility = View.GONE

        btnAssign.setOnClickListener        { assignDriver() }
        btnChangeStatus.setOnClickListener  { showStatusDialog() }
        btnDeleteRoute.setOnClickListener   { confirmDeleteRoute() }
        btnApproveReroute.setOnClickListener { approveReroute() }
        btnRejectReroute.setOnClickListener  { rejectReroute() }
        btnCloseReroute.setOnClickListener  { layoutReroutePanel.visibility = View.GONE }
        findViewById<ImageView>(R.id.btn_back).setOnClickListener { finish() }
    }

    private fun bindViews() {
        tvRouteName        = findViewById(R.id.tv_detail_route_name)
        tvRouteDuration    = findViewById(R.id.tv_detail_route_duration)
        tvRouteDate        = findViewById(R.id.tv_detail_route_date)
        tvRouteStatus      = findViewById(R.id.tv_detail_route_status)
        tvRouteVehicle     = findViewById(R.id.tv_detail_route_vehicle)
        tvRoutePoints      = findViewById(R.id.tv_detail_route_points)
        tvEtaInfo          = findViewById(R.id.tv_detail_eta_info)
        tvCountdown        = findViewById(R.id.tv_countdown)
        spinnerDrivers     = findViewById(R.id.spinner_drivers)
        btnAssign          = findViewById(R.id.btn_assign_driver)
        btnChangeStatus    = findViewById(R.id.btn_change_status)
        btnDeleteRoute     = findViewById(R.id.btn_delete_route)
        progressBar        = findViewById(R.id.progress_detail)
        rvAssignedDrivers  = findViewById(R.id.rv_assigned_drivers)
        tvNoDrivers        = findViewById(R.id.tv_no_drivers_assigned)
        layoutReroutePanel = findViewById(R.id.layout_reroute_panel)
        tvRerouteReason    = findViewById(R.id.tv_reroute_reason)
        tvRerouteAiAnalysis= findViewById(R.id.tv_reroute_ai_analysis)
        tvRerouteDriver    = findViewById(R.id.tv_reroute_driver)
        tvRerouteLocation  = findViewById(R.id.tv_reroute_location)
        btnApproveReroute  = findViewById(R.id.btn_approve_reroute)
        btnRejectReroute   = findViewById(R.id.btn_reject_reroute)
        progressReroute    = findViewById(R.id.progress_reroute)
        btnCloseReroute    = findViewById(R.id.btn_close_reroute)
        rvHistory          = findViewById(R.id.rv_route_history)
        tvNoHistory        = findViewById(R.id.tv_no_history)
    }

    private fun setupAssignedList() {
        assignedAdapter = AssignedDriverAdapter(
            items    = mutableListOf(),
            onRemove = { uid -> removeDriver(uid) }
        )
        rvAssignedDrivers.layoutManager = LinearLayoutManager(this)
        rvAssignedDrivers.adapter = assignedAdapter
    }

    private fun setupHistoryList() {
        historyAdapter = HistoryAdapter(historyList)
        rvHistory.layoutManager = LinearLayoutManager(this)
        rvHistory.adapter = historyAdapter
        rvHistory.isNestedScrollingEnabled = false
    }

    private fun loadRouteData() {
        progressBar.visibility = View.VISIBLE
        db.collection("routes").document(routeId).get()
            .addOnSuccessListener { doc ->
                progressBar.visibility = View.GONE
                tvRouteName.text    = doc.getString("name") ?: "Sin nombre"
                val dur     = doc.getLong("durationSeconds")?.toInt() ?: 0
                val vehicle = doc.getString("vehicleType") ?: "AUTO"
                tvRouteDuration.text = "${formatDuration(dur)}"
                tvRouteDate.text = doc.getTimestamp("fecha")?.toDate()?.let {
                    SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(it) } ?: "—"
                tvRouteStatus.text  = "Estado: ${(doc.getString("status") ?: "activa").replaceFirstChar { it.uppercase() }}"
                tvRouteVehicle.text = "Vehículo: $vehicle"
                tvRoutePoints.text  = "Puntos de ruta: ${doc.getLong("totalPoints") ?: 0}"

                @Suppress("UNCHECKED_CAST")
                val segs = doc.get("segmentDurations") as? List<Long>
                if (segs != null && segs.isNotEmpty()) {
                    val sb = StringBuilder("ETA por tramos:\n")
                    segs.forEachIndexed { i, s -> sb.append("  Tramo ${i+1}→${i+2}: ${formatDuration(s.toInt())}\n") }
                    sb.append("  Total: ${formatDuration(dur)}")
                    tvEtaInfo.text = sb.toString(); tvEtaInfo.visibility = View.VISIBLE
                } else tvEtaInfo.visibility = View.GONE

                @Suppress("UNCHECKED_CAST")
                val ids = (doc.get("assignedDriverIds") as? List<String>)?.toMutableList()
                    ?: run {
                        val legacy = doc.getString("assignedDriverId") ?: ""
                        if (legacy.isNotEmpty()) mutableListOf(legacy) else mutableListOf()
                    }
                assignedDriverIds.clear(); assignedDriverIds.addAll(ids)
                loadAssignedDriverNames()

                val rerouteActive = doc.getBoolean("rerouteActive") ?: false
                val expiresAt     = doc.getTimestamp("rerouteExpiresAt")?.toDate()
                if (rerouteActive && expiresAt != null && expiresAt.after(Date())) {
                    startCountdown(expiresAt)
                } else {
                    tvCountdown.visibility = View.GONE; countdownTimer?.cancel()
                }
            }
            .addOnFailureListener { progressBar.visibility = View.GONE }
    }

    private fun loadAssignedDriverNames() {
        assignedMap.clear()

        if (assignedDriverIds.isEmpty()) {
            tvNoDrivers.visibility    = View.VISIBLE
            rvAssignedDrivers.visibility = View.GONE
            refreshAssignedAdapter()
            return
        }

        var completed = 0
        val total     = assignedDriverIds.size

        for (uid in assignedDriverIds.toList()) {
            db.collection("users").document(uid).get()
                .addOnCompleteListener { task ->
                    val name = if (task.isSuccessful)
                        task.result?.getString("name") ?: "Chofer"
                    else "Chofer"

                    assignedMap[uid] = name
                    completed++

                    if (completed == total) {
                        tvNoDrivers.visibility    = View.GONE
                        rvAssignedDrivers.visibility = View.VISIBLE
                        refreshAssignedAdapter()
                    }
                }
        }
    }

    private fun refreshAssignedAdapter() {
        val list = assignedMap.entries.map { (uid, name) -> uid to name }.toMutableList()
        (rvAssignedDrivers.adapter as? AssignedDriverAdapter)?.updateItems(list)
    }

    private fun loadAllDrivers() {
        db.collection("users").whereEqualTo("role", "driver").get()
            .addOnSuccessListener { docs ->
                allDrivers.clear(); allDrivers.add("" to "Seleccionar chofer…")
                for (doc in docs) allDrivers.add(doc.id to (doc.getString("name") ?: "Chofer"))
                spinnerDrivers.adapter = ArrayAdapter(
                    this, android.R.layout.simple_spinner_dropdown_item,
                    allDrivers.map { it.second }
                )
                spinnerDrivers.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                        selectedDriverUid = allDrivers[pos].first
                    }
                    override fun onNothingSelected(p: AdapterView<*>?) {}
                }
            }
    }

    private fun listenHistory() {
        historyListener = db.collection("alerts")
            .whereEqualTo("routeId", routeId)
            .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .addSnapshotListener { snaps, _ ->
                historyList.clear()
                for (doc in snaps ?: return@addSnapshotListener) {
                    historyList.add(HistoryItem(
                        type      = doc.getString("type")    ?: "info",
                        message   = doc.getString("message") ?: "",
                        timestamp = doc.getTimestamp("timestamp")?.toDate() ?: Date()
                    ))
                }
                tvNoHistory.visibility = if (historyList.isEmpty()) View.VISIBLE else View.GONE
                rvHistory.visibility   = if (historyList.isEmpty()) View.GONE   else View.VISIBLE
                historyAdapter.notifyDataSetChanged()
            }
    }

    private fun startCountdown(expirationDate: Date) {
        val diff = expirationDate.time - Date().time
        if (diff <= 0) { tvCountdown.text = "Restaurando ruta original..."; return }
        countdownTimer?.cancel()
        countdownTimer = object : CountDownTimer(diff, 1_000) {
            override fun onTick(msLeft: Long) {
                val s = msLeft / 1000
                val d = s / 86400; val h = (s % 86400) / 3600; val m = (s % 3600) / 60; val sec = s % 60
                tvCountdown.text = if (d > 0) "Vuelve a original en: ${d}d ${h}h ${m}m ${sec}s"
                else        "Vuelve a original en: ${h}h ${m}m ${sec}s"
                tvCountdown.visibility = View.VISIBLE
            }
            override fun onFinish() { tvCountdown.text = "Restaurando ruta original..." }
        }.start()
    }

    private fun listenRerouteStatusChanges() {
        routeDocumentListener = db.collection("routes").document(routeId)
            .addSnapshotListener { snap, _ ->
                val active  = snap?.getBoolean("rerouteActive") ?: false
                val expires = snap?.getTimestamp("rerouteExpiresAt")?.toDate()
                if (!active) { tvCountdown.visibility = View.GONE; countdownTimer?.cancel() }
                else if (expires != null && expires.after(Date())) startCountdown(expires)
            }
    }

    private fun loadRerouteRequest() {
        layoutReroutePanel.visibility = View.VISIBLE
        progressReroute.visibility    = View.VISIBLE
        db.collection("reroute_requests").document(rerouteRequestId).get()
            .addOnSuccessListener { req ->
                progressReroute.visibility = View.GONE
                val status = req.getString("status") ?: "pending"
                if (status != "pending") { showFinalRerouteMessage(status, req); return@addOnSuccessListener }

                btnApproveReroute.visibility = View.VISIBLE
                btnRejectReroute.visibility  = View.VISIBLE
                btnCloseReroute.visibility   = View.GONE
                tvRerouteAiAnalysis.visibility = View.VISIBLE
                tvRerouteDriver.text   = "Chofer: ${req.getString("driverName") ?: "—"}"
                tvRerouteReason.text   = "Motivo: ${req.getString("reason") ?: "—"}"
                val bLat = req.getDouble("blockLat"); val bLng = req.getDouble("blockLng")
                tvRerouteLocation.text = if (bLat != null && bLng != null)
                    "Bloqueo: ${String.format("%.4f", bLat)}, ${String.format("%.4f", bLng)}" else "Ubicación no disponible"
                val aiText = req.getString("aiAnalysis") ?: ""
                tvRerouteAiAnalysis.text = if (aiText.isEmpty()) "Analizando con IA..." else "🤖 Análisis IA:\n$aiText"

                @Suppress("UNCHECKED_CAST")
                val hasRoute = (req.get("newPoints") as? List<*>)?.isNotEmpty() == true
                btnApproveReroute.isEnabled = hasRoute
                if (!hasRoute) {
                    btnApproveReroute.text = "Calculando ruta..."
                    db.collection("reroute_requests").document(rerouteRequestId)
                        .addSnapshotListener { snap, _ ->
                            @Suppress("UNCHECKED_CAST")
                            if ((snap?.get("newPoints") as? List<*>)?.isNotEmpty() == true) {
                                btnApproveReroute.isEnabled = true
                                btnApproveReroute.text = "Aceptar reruteo"
                                val ai = snap?.getString("aiAnalysis") ?: ""
                                if (ai.isNotEmpty()) tvRerouteAiAnalysis.text = "Análisis IA:\n$ai"
                            }
                        }
                }
            }
            .addOnFailureListener { progressReroute.visibility = View.GONE; layoutReroutePanel.visibility = View.GONE }
    }

    private fun showFinalRerouteMessage(status: String, req: com.google.firebase.firestore.DocumentSnapshot) {
        val msg = when (status) {
            "approved" -> "Reruteo aprobado. La ruta se ha actualizado."
            "rejected" -> "Reruteo rechazado. El chofer continuará con la ruta original."
            else -> "Solicitud procesada."
        }
        btnApproveReroute.visibility = View.GONE; btnRejectReroute.visibility = View.GONE
        progressReroute.visibility   = View.GONE; tvRerouteAiAnalysis.visibility = View.VISIBLE
        btnCloseReroute.visibility   = View.VISIBLE
        tvRerouteDriver.text   = "Chofer: ${req.getString("driverName") ?: "—"}"
        tvRerouteReason.text   = "Motivo: ${req.getString("reason") ?: "—"}"
        tvRerouteLocation.text = "Bloqueo: ${req.getDouble("blockLat")}, ${req.getDouble("blockLng")}"
        tvRerouteAiAnalysis.text = "Resultado: $msg"
    }

    private fun approveReroute() {
        progressReroute.visibility = View.VISIBLE
        btnApproveReroute.isEnabled = false; btnRejectReroute.isEnabled = false

        db.collection("reroute_requests").document(rerouteRequestId).get()
            .addOnSuccessListener { req ->
                val blockLat = req.getDouble("blockLat") ?: 0.0
                val blockLng = req.getDouble("blockLng") ?: 0.0
                @Suppress("UNCHECKED_CAST")
                val newPtsRaw = req.get("newPoints") as? List<Map<String, Double>> ?: emptyList()

                db.collection("routes").document(routeId).get().addOnSuccessListener { routeDoc ->
                    @Suppress("UNCHECKED_CAST")
                    val originalPts = (routeDoc.get("points") as? List<Map<String, Double>>) ?: emptyList()
                    val originalPoints = originalPts.mapNotNull { m ->
                        val lat = m["lat"]; val lng = m["lng"]
                        if (lat != null && lng != null) Point.fromLngLat(lng, lat) else null
                    }

                    var blockIdx = 0; var minDist = Float.MAX_VALUE
                    originalPoints.forEachIndexed { i, p ->
                        val r = FloatArray(1)
                        AndroidLocation.distanceBetween(blockLat, blockLng, p.latitude(), p.longitude(), r)
                        if (r[0] < minDist) { minDist = r[0]; blockIdx = i }
                    }
                    val previousSegment = originalPts.take(blockIdx + 1)
                    val expireAt = Date(System.currentTimeMillis() + 24 * 60 * 60 * 1000)

                    val updates = HashMap<String, Any>().apply {
                        put("points",               newPtsRaw)
                        put("totalPoints",          newPtsRaw.size)
                        put("reroutedAt",           Date())
                        put("rerouteReason",        req.getString("reason") ?: "")
                        put("previousSegment",      previousSegment)
                        put("rerouteExpiresAt",     expireAt)
                        put("rerouteActive",        true)
                        put("originalPointsBackup", originalPts)
                    }

                    db.collection("routes").document(routeId).update(updates)
                        .addOnSuccessListener {
                            db.collection("reroute_requests").document(rerouteRequestId)
                                .update("status", "approved", "resolvedAt", Date())

                            val driverId   = req.getString("driverId")   ?: ""
                            val driverName = req.getString("driverName") ?: "Chofer"
                            val adminId    = req.getString("adminId")    ?: ""

                            for (uid in assignedDriverIds) {
                                db.collection("alerts").add(hashMapOf(
                                    "adminId"    to adminId, "driverId" to uid, "driverName" to driverName,
                                    "routeId"    to routeId, "routeName" to tvRouteName.text.toString(),
                                    "message"    to if (uid == driverId) "Admin aprobó tu reruteo. Nueva ruta disponible por 24 horas." else "La ruta fue actualizada temporalmente.",
                                    "type"       to "reroute_approved", "timestamp" to Date(), "resolved" to false
                                ))
                            }
                            db.collection("alerts").add(hashMapOf(
                                "adminId" to adminId, "driverId" to driverId, "driverName" to driverName,
                                "routeId" to routeId, "routeName" to tvRouteName.text.toString(),
                                "message" to "Admin aprobó reruteo solicitado por $driverName. Ruta válida por 24 horas.",
                                "type" to "history_reroute_approved", "timestamp" to Date(), "resolved" to true
                            ))

                            WorkManager.getInstance(this).enqueue(
                                OneTimeWorkRequestBuilder<RestoreOriginalRouteWorker>()
                                    .setInitialDelay(24, TimeUnit.HOURS)
                                    .setInputData(androidx.work.Data.Builder().putString("routeId", routeId).build())
                                    .build()
                            )

                            progressReroute.visibility = View.GONE
                            loadRerouteRequest()
                            Toast.makeText(this, "Reruteo aprobado. Ruta válida por 24 horas.", Toast.LENGTH_LONG).show()
                            loadRouteData()
                        }
                        .addOnFailureListener {
                            progressReroute.visibility = View.GONE
                            btnApproveReroute.isEnabled = true; btnRejectReroute.isEnabled = true
                            Toast.makeText(this, "Error: ${it.message}", Toast.LENGTH_SHORT).show()
                        }
                }
            }
            .addOnFailureListener {
                progressReroute.visibility = View.GONE
                btnApproveReroute.isEnabled = true; btnRejectReroute.isEnabled = true
            }
    }

    private fun rejectReroute() {
        progressReroute.visibility = View.VISIBLE
        btnApproveReroute.isEnabled = false; btnRejectReroute.isEnabled = false
        RerouteManager.rejectReroute(rerouteRequestId,
            onSuccess = {
                progressReroute.visibility = View.GONE
                loadRerouteRequest()
                Toast.makeText(this, "Reruteo rechazado", Toast.LENGTH_SHORT).show()
            },
            onError = { err ->
                progressReroute.visibility = View.GONE
                btnApproveReroute.isEnabled = true; btnRejectReroute.isEnabled = true
                Toast.makeText(this, "Error: $err", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun assignDriver() {
        if (selectedDriverUid.isEmpty()) { Toast.makeText(this, "Selecciona un chofer", Toast.LENGTH_SHORT).show(); return }
        if (assignedDriverIds.contains(selectedDriverUid)) { Toast.makeText(this, "Ya está asignado a esta ruta", Toast.LENGTH_SHORT).show(); return }
        progressBar.visibility = View.VISIBLE
        assignedDriverIds.add(selectedDriverUid)
        db.collection("routes").document(routeId)
            .update("assignedDriverIds", assignedDriverIds, "assignedDriverId", assignedDriverIds.first(), "assignedAt", Date())
            .addOnSuccessListener {
                db.collection("users").document(selectedDriverUid).update("assignedRouteId", routeId)
                val name = allDrivers.find { it.first == selectedDriverUid }?.second ?: "Chofer"
                db.collection("alerts").add(hashMapOf(
                    "adminId" to currentUserUid, "driverId" to selectedDriverUid, "driverName" to name,
                    "routeId" to routeId, "routeName" to tvRouteName.text.toString(),
                    "message" to "Admin asignó a $name a esta ruta",
                    "type" to "history_assign", "timestamp" to Date(), "resolved" to true
                ))
                progressBar.visibility = View.GONE
                Toast.makeText(this, "$name asignado correctamente", Toast.LENGTH_SHORT).show()
                loadAssignedDriverNames()
            }
            .addOnFailureListener {
                assignedDriverIds.remove(selectedDriverUid)
                progressBar.visibility = View.GONE
                Toast.makeText(this, "Error: ${it.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun removeDriver(uid: String) {
        android.app.AlertDialog.Builder(this).setTitle("¿Quitar chofer?")
            .setMessage("El chofer perderá acceso a esta ruta.")
            .setPositiveButton("Quitar") { _, _ ->
                progressBar.visibility = View.VISIBLE
                assignedDriverIds.remove(uid)
                db.collection("routes").document(routeId)
                    .update("assignedDriverIds", assignedDriverIds, "assignedDriverId", assignedDriverIds.firstOrNull() ?: "")
                    .addOnSuccessListener {
                        db.collection("users").document(uid).update("assignedRouteId", "")
                        progressBar.visibility = View.GONE
                        loadAssignedDriverNames()
                    }
                    .addOnFailureListener {
                        assignedDriverIds.add(uid); progressBar.visibility = View.GONE
                        Toast.makeText(this, "Error: ${it.message}", Toast.LENGTH_SHORT).show()
                    }
            }
            .setNegativeButton("Cancelar", null).show()
    }

    private fun confirmDeleteRoute() {
        android.app.AlertDialog.Builder(this)
            .setTitle("⚠️ Borrar ruta")
            .setMessage("Esta acción eliminará la ruta permanentemente y desasignará a todos los choferes. ¿Continuar?")
            .setPositiveButton("Borrar") { _, _ -> deleteRoute() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun deleteRoute() {
        progressBar.visibility = View.VISIBLE
        btnDeleteRoute.isEnabled = false

        for (uid in assignedDriverIds) {
            db.collection("users").document(uid).update("assignedRouteId", "")
        }

        db.collection("routes").document(routeId).delete()
            .addOnSuccessListener {
                progressBar.visibility = View.GONE
                Toast.makeText(this, "Ruta eliminada correctamente", Toast.LENGTH_SHORT).show()
                finish()
            }
            .addOnFailureListener { e ->
                progressBar.visibility = View.GONE
                btnDeleteRoute.isEnabled = true
                Toast.makeText(this, "Error al borrar: ${e.message}", Toast.LENGTH_LONG).show()
            }
    }

    private fun showStatusDialog() {
        val options = arrayOf("activa", "retrasada", "completada")
        android.app.AlertDialog.Builder(this).setTitle("Cambiar estado")
            .setItems(options) { _, which ->
                db.collection("routes").document(routeId).update("status", options[which])
                    .addOnSuccessListener {
                        tvRouteStatus.text = "Estado: ${options[which].replaceFirstChar { it.uppercase() }}"
                        db.collection("alerts").add(hashMapOf(
                            "adminId" to currentUserUid, "driverId" to "", "driverName" to "Admin",
                            "routeId" to routeId, "routeName" to tvRouteName.text.toString(),
                            "message" to "Estado cambiado a: ${options[which]}",
                            "type" to "history_status", "timestamp" to Date(), "resolved" to true
                        ))
                        Toast.makeText(this, "Estado actualizado", Toast.LENGTH_SHORT).show()
                    }
            }.show()
    }

    private fun formatDuration(s: Int): String {
        val h = s / 3600; val m = (s % 3600) / 60
        return when { h > 0 -> "${h}h ${m}min"; m > 0 -> "${m} min"; else -> "< 1 min" }
    }

    override fun onDestroy() {
        super.onDestroy()
        historyListener?.remove()
        routeDocumentListener?.remove()
        countdownTimer?.cancel()
    }
}

class HistoryAdapter(
    private val items: MutableList<RouteDetailActivity.HistoryItem>
) : RecyclerView.Adapter<HistoryAdapter.VH>() {

    inner class VH(v: View) : RecyclerView.ViewHolder(v) {
        val tvType: TextView = v.findViewById(R.id.tv_history_type)
        val tvMsg: TextView  = v.findViewById(R.id.tv_history_message)
        val tvTime: TextView = v.findViewById(R.id.tv_history_time)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_route_history, parent, false))

    override fun onBindViewHolder(holder: VH, pos: Int) {
        val item = items[pos]
        holder.tvType.text = when (item.type) {
            "geofence_exit"            -> "Desviación"
            "geofence_entry"           -> "Regreso"
            "reroute_request"          -> "Reruteo solicitado"
            "reroute_approved"         -> "Reruteo aprobado"
            "reroute_rejected"         -> "Reruteo rechazado"
            "history_assign"           -> "Chofer asignado"
            "history_status"           -> "Estado cambiado"
            "history_reroute_approved" -> "Ruta actualizada (24h)"
            "history_route_restored"   -> "Ruta original restaurada"
            else                       -> "Evento"
        }
        holder.tvMsg.text  = item.message
        holder.tvTime.text = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(item.timestamp)
    }

    override fun getItemCount() = items.size
}
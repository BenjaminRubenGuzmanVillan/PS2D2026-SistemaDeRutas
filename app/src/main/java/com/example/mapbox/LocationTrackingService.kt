package com.example.mapbox

import android.app.*
import android.content.Intent
import android.location.Location
import android.os.*
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.android.gms.location.*
import com.google.firebase.firestore.FirebaseFirestore
import com.mapbox.geojson.Point
import java.util.Date

class LocationTrackingService : Service() {

    companion object {
        const val CHANNEL_ID      = "location_tracking_channel"
        const val NOTIFICATION_ID = 1001
        const val TAG             = "LocationTrackingService"
        const val GEOFENCE_METERS = 20.0

        const val EXTRA_DRIVER_ID   = "driver_id"
        const val EXTRA_DRIVER_NAME = "driver_name"
        const val EXTRA_ROUTE_ID    = "route_id"
        const val EXTRA_ADMIN_ID    = "admin_id"
        const val EXTRA_ROUTE_NAME  = "route_name"

        const val ACTION_LOCATION_UPDATE = "com.example.mapbox.LOCATION_UPDATE"
        const val ACTION_ROUTE_CHANGED   = "com.example.mapbox.ROUTE_CHANGED"
        const val ACTION_GEOFENCE_EXIT   = "com.example.mapbox.GEOFENCE_EXIT"
        const val ACTION_GEOFENCE_ENTRY  = "com.example.mapbox.GEOFENCE_ENTRY"

        const val EXTRA_LAT            = "lat"
        const val EXTRA_LNG            = "lng"
        const val EXTRA_NEW_ROUTE_NAME = "new_route_name"
        const val EXTRA_DISTANCE       = "distance"

        private const val MAPBOX_TOKEN =
            "pk.eyJ1IjoibG92ZXN0ZWluIiwiYSI6ImNtbmN3OG5hNTE5bDkycG41eDB5cGQxMzIifQ.Nbsmk_dK4AJMrNmbqKTvgw"
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private val db = FirebaseFirestore.getInstance()

    var driverId   = ""; var driverName = ""
    var routeId    = ""; var adminId    = ""; var routeName  = ""
    var routePoints: List<Point> = emptyList()

    var wasOutside = false
    private var routeListener: com.google.firebase.firestore.ListenerRegistration? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        driverId   = intent?.getStringExtra(EXTRA_DRIVER_ID)   ?: driverId
        driverName = intent?.getStringExtra(EXTRA_DRIVER_NAME) ?: driverName
        routeId    = intent?.getStringExtra(EXTRA_ROUTE_ID)    ?: routeId
        adminId    = intent?.getStringExtra(EXTRA_ADMIN_ID)    ?: adminId
        routeName  = intent?.getStringExtra(EXTRA_ROUTE_NAME)  ?: routeName

        startForeground(NOTIFICATION_ID, buildNotification("Tracking activo"))
        startLocationUpdates()
        listenRouteChanges()
        return START_STICKY
    }

    private fun startLocationUpdates() {
        val req = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
            .setMinUpdateIntervalMillis(3_000L).build()
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(r: LocationResult) {
                val loc = r.lastLocation ?: return
                uploadLocation(loc)
                sendBroadcast(Intent(ACTION_LOCATION_UPDATE).apply {
                    putExtra(EXTRA_LAT, loc.latitude); putExtra(EXTRA_LNG, loc.longitude)
                    `package` = packageName
                })
                checkGeofence(loc)
                updateNotification(
                    if (routeName.isNotEmpty()) "Ruta: $routeName"
                    else "${String.format("%.4f", loc.latitude)}, ${String.format("%.4f", loc.longitude)}"
                )
            }
        }
        try { fusedLocationClient.requestLocationUpdates(req, locationCallback, Looper.getMainLooper()) }
        catch (e: SecurityException) { Log.e(TAG, "Sin permiso GPS", e) }
    }

    private fun uploadLocation(loc: Location) {
        if (driverId.isEmpty()) return
        db.collection("locations").document(driverId).set(
            HashMap<String, Any>().apply {
                put("driverId",        driverId)
                put("driverName",      driverName)
                put("lat",             loc.latitude)
                put("lng",             loc.longitude)
                put("accuracy",        loc.accuracy.toDouble())
                put("timestamp",       Date())
                put("assignedRouteId", routeId)
            }
        )
    }

    fun checkGeofence(loc: Location) {
        if (routePoints.isEmpty()) return
        val minDist = routePoints.minOf { p ->
            val r = FloatArray(1)
            Location.distanceBetween(loc.latitude, loc.longitude, p.latitude(), p.longitude(), r)
            r[0].toDouble()
        }
        if (minDist > GEOFENCE_METERS && !wasOutside) {
            wasOutside = true
            writeAlert("El chofer $driverName se desvió ${minDist.toInt()} m de \"$routeName\"", "geofence_exit", loc)
            sendBroadcast(Intent(ACTION_GEOFENCE_EXIT).apply {
                putExtra(EXTRA_DISTANCE, minDist.toInt()); `package` = packageName
            })
        } else if (minDist <= GEOFENCE_METERS && wasOutside) {
            wasOutside = false
            writeAlert("$driverName regresó a la ruta \"$routeName\"", "geofence_entry", loc)
            sendBroadcast(Intent(ACTION_GEOFENCE_ENTRY).apply { `package` = packageName })
        }
    }

    private fun listenRouteChanges() {
        if (driverId.isEmpty()) return
        if (routeId.isNotEmpty()) loadRoutePoints(routeId)

        routeListener = db.collection("users").document(driverId)
            .addSnapshotListener { snap, _ ->
                val newId = snap?.getString("assignedRouteId") ?: return@addSnapshotListener
                if (newId == routeId || newId.isEmpty()) return@addSnapshotListener
                routeId = newId
                db.collection("routes").document(newId).get().addOnSuccessListener { rDoc ->
                    val newName = rDoc.getString("name") ?: "Nueva ruta"
                    routeName = newName; adminId = rDoc.getString("userId") ?: adminId
                    loadRoutePoints(newId)
                    wasOutside = false
                    updateNotification("Nueva ruta: $newName")
                    sendBroadcast(Intent(ACTION_ROUTE_CHANGED).apply {
                        putExtra(EXTRA_NEW_ROUTE_NAME, newName); `package` = packageName
                    })
                }
            }
    }

    fun loadRoutePoints(rId: String) {
        db.collection("routes").document(rId).get().addOnSuccessListener { rDoc ->
            @Suppress("UNCHECKED_CAST")
            routePoints = (rDoc.get("points") as? List<Map<String, Double>> ?: emptyList())
                .mapNotNull { m ->
                    val lat = m["lat"]; val lng = m["lng"]
                    if (lat != null && lng != null) Point.fromLngLat(lng, lat) else null
                }
        }
    }

    fun writeAlert(message: String, type: String, loc: Location? = null) {
        if (adminId.isEmpty()) return
        val data = HashMap<String, Any>().apply {
            put("adminId",    adminId)
            put("driverId",   driverId)
            put("driverName", driverName)
            put("routeId",    routeId)
            put("routeName",  routeName)
            put("message",    message)
            put("type",       type)
            put("timestamp",  Date())
            put("resolved",   false)
            if (loc != null) {
                put("alertLat", loc.latitude)
                put("alertLng", loc.longitude)
            }
        }
        db.collection("alerts").add(data)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Tracking de ubicación", NotificationManager.IMPORTANCE_LOW)
                    .apply { description = "Monitoreo de ruta activo" }
            )
        }
    }

    private fun buildNotification(content: String): Notification {
        val pi = PendingIntent.getActivity(this, 0,
            Intent(this, DriverActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("user_uid", driverId); putExtra("driver_name", driverName)
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("4 Brothers — En ruta").setContentText(content)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentIntent(pi).setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW).build()
    }

    fun updateNotification(content: String) {
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, buildNotification(content))
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        try { fusedLocationClient.removeLocationUpdates(locationCallback) } catch (_: Exception) {}
        routeListener?.remove()
        if (driverId.isNotEmpty()) db.collection("locations").document(driverId).delete()
    }
}
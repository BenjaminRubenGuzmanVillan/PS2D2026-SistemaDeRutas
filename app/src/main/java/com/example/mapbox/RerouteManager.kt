package com.example.mapbox

import android.location.Location
import android.util.Log
import com.google.firebase.firestore.FirebaseFirestore
import com.mapbox.geojson.Point
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Date

object RerouteManager {

    private const val TAG = "RerouteManager"

    private const val GEMINI_API_KEY = "AIzaSyD3pKVR9XbKSauy5ccKOT-DN0F82qpHJak"

    private const val MAPBOX_TOKEN =
        "pk.eyJ1IjoibG92ZXN0ZWluIiwiYSI6ImNtbmN3OG5hNTE5bDkycG41eDB5cGQxMzIifQ.Nbsmk_dK4AJMrNmbqKTvgw"

    private val db = FirebaseFirestore.getInstance()

    fun requestReroute(
        driverId: String,
        driverName: String,
        routeId: String,
        routeName: String,
        adminId: String,
        reason: String,
        blockLat: Double,
        blockLng: Double,
        currentRoutePoints: List<Point>,
        onResult: (requestId: String) -> Unit,
        onError: (String) -> Unit
    ) {
        val requestData = HashMap<String, Any>().apply {
            put("driverId",    driverId)
            put("driverName",  driverName)
            put("routeId",     routeId)
            put("routeName",   routeName)
            put("adminId",     adminId)
            put("reason",      reason)
            put("blockLat",    blockLat)
            put("blockLng",    blockLng)
            put("status",      "pending")
            put("timestamp",   Date())
            put("newPoints",   emptyList<Any>())
            put("aiAnalysis",  "Analizando con IA...")
            put("newDuration", 0)
        }

        db.collection("reroute_requests").add(requestData)
            .addOnSuccessListener { ref ->
                val requestId = ref.id
                onResult(requestId)

                db.collection("alerts").add(HashMap<String, Any>().apply {
                    put("adminId",           adminId)
                    put("driverId",          driverId)
                    put("driverName",        driverName)
                    put("routeId",           routeId)
                    put("routeName",         routeName)
                    put("message",           "$driverName solicita reruteo: \"$reason\" (bloqueo en ${String.format("%.4f", blockLat)}, ${String.format("%.4f", blockLng)})")
                    put("type",              "reroute_request")
                    put("rerouteRequestId",  requestId)
                    put("alertLat",          blockLat)
                    put("alertLng",          blockLng)
                    put("timestamp",         Date())
                    put("resolved",          false)
                })

                Thread {
                    analyzeWithGeminiAndReroute(
                        requestId, routeId, reason,
                        blockLat, blockLng, currentRoutePoints
                    )
                }.start()
            }
            .addOnFailureListener { onError(it.message ?: "Error desconocido") }
    }

    private fun analyzeWithGeminiAndReroute(
        requestId: String,
        routeId: String,
        reason: String,
        blockLat: Double,
        blockLng: Double,
        currentPoints: List<Point>
    ) {
        try {
            db.collection("reroute_requests").document(requestId)
                .update("aiAnalysis", "Paso 1/3: Cargando historial de alertas...")

            val alertDocs = com.google.android.gms.tasks.Tasks.await(
                db.collection("alerts")
                    .whereEqualTo("routeId", routeId)
                    .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
                    .limit(30)
                    .get()
            )

            val alertHistory = buildString {
                for (doc in alertDocs) {
                    val type = doc.getString("type") ?: ""
                    val msg  = doc.getString("message") ?: ""
                    val lat  = doc.getDouble("alertLat")
                    val lng  = doc.getDouble("alertLng")
                    append("- [$type] $msg")
                    if (lat != null && lng != null) append(" (coords: $lat,$lng)")
                    append("\n")
                }
            }

            db.collection("reroute_requests").document(requestId)
                .update("aiAnalysis", "Paso 2/3: Consultando IA (Gemini)...")

            val routeWaypoints = currentPoints.take(10).joinToString(" → ") {
                "${String.format("%.4f", it.latitude())},${String.format("%.4f", it.longitude())}"
            }

            val prompt = """
                Eres un asistente de optimización de rutas de entrega para una empresa de logística.
                
                SITUACIÓN ACTUAL:
                - Ruta actual (primeros puntos): $routeWaypoints
                - Razón del reruteo solicitado: "$reason"
                - Ubicación del bloqueo: lat=$blockLat, lng=$blockLng
                - Total de puntos en la ruta: ${currentPoints.size}
                
                HISTORIAL DE ALERTAS (últimas 30) de esta ruta:
                ${if (alertHistory.isBlank()) "Sin alertas previas." else alertHistory}
                
                TAREA:
                1. Analiza los patrones de los problemas recurrentes en esta ruta.
                2. Identifica las zonas problemáticas.
                3. Proporciona un análisis conciso (máximo 4 líneas).
                4. Sugiere si el bloqueo es puntual o recurrente.
                5. Recomienda si la ruta debe ajustarse permanentemente o es un desvío temporal.
                
                Responde en español, directo y útil para el administrador de la flota.
            """.trimIndent()

            val aiAnalysis = callGemini(prompt)

            db.collection("reroute_requests").document(requestId)
                .update("aiAnalysis", "Paso 3/3: Calculando ruta alternativa...")

            val newRouteResult = calculateAlternativeRoute(currentPoints, blockLat, blockLng)

            val updates = hashMapOf<String, Any>(
                "aiAnalysis"  to aiAnalysis,
                "aiTimestamp" to Date()
            )
            if (newRouteResult != null) {
                val (newPoints, newDuration) = newRouteResult
                updates["newPoints"]   = newPoints.map { hashMapOf("lat" to it.latitude(), "lng" to it.longitude()) }
                updates["newDuration"] = newDuration
            }

            db.collection("reroute_requests").document(requestId).update(updates)

        } catch (e: Exception) {
            val errorMsg = "ERROR: ${e.javaClass.simpleName}: ${e.message}"
            Log.e(TAG, errorMsg, e)
            db.collection("reroute_requests").document(requestId)
                .update("aiAnalysis", errorMsg)
        }
    }

    private fun callGemini(prompt: String): String {
        val maxRetries = 3
        val waitSeconds = 20_000L // 20 segundos entre intentos

        for (intento in 0 until maxRetries) {
            val resultado = intentarLlamarGemini(prompt)
            if (resultado != null) return resultado

            if (intento < maxRetries - 1) {
                Log.d(TAG, "Gemini falló, reintentando en ${waitSeconds/1000}s (intento ${intento+1}/$maxRetries)")
                Thread.sleep(waitSeconds)
            }
        }
        return "Gemini no disponible tras $maxRetries intentos (límite de requests o error de red). Intenta en 1 minuto."
    }

    private fun intentarLlamarGemini(prompt: String): String? {
        val model = "gemini-2.0-flash"
        val urlString = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$GEMINI_API_KEY"

        return try {
            val connection = URL(urlString).openConnection() as HttpURLConnection
            connection.apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
                connectTimeout = 30_000
                readTimeout = 30_000
            }

            val requestBody = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", prompt) })
                        })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.7)
                    put("maxOutputTokens", 500)
                })
            }.toString()

            OutputStreamWriter(connection.outputStream).use { it.write(requestBody) }

            val responseCode = connection.responseCode
            Log.d(TAG, "Gemini HTTP status: $responseCode")

            when (responseCode) {
                HttpURLConnection.HTTP_OK -> {
                    val response = BufferedReader(InputStreamReader(connection.inputStream)).use { it.readText() }
                    JSONObject(response)
                        .getJSONArray("candidates")
                        .getJSONObject(0)
                        .getJSONObject("content")
                        .getJSONArray("parts")
                        .getJSONObject(0)
                        .getString("text")
                        .trim()
                }
                429 -> {
                    Log.w(TAG, "Gemini 429 - Rate limit alcanzado, reintentando...")
                    null
                }
                else -> {
                    val errorBody = connection.errorStream?.let {
                        BufferedReader(InputStreamReader(it)).use { r -> r.readText() }
                    } ?: "Sin cuerpo de error"
                    val errorMsg = try {
                        JSONObject(errorBody).getJSONObject("error").getString("message")
                    } catch (_: Exception) { errorBody }
                    Log.e(TAG, "Gemini error $responseCode: $errorMsg")
                    // Para errores que no son 429 devolver mensaje directo (no reintentar)
                    "Gemini HTTP $responseCode: $errorMsg"
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Excepción en Gemini: ${e.message}", e)
            null
        }
    }

    private fun calculateAlternativeRoute(
        originalPoints: List<Point>,
        blockLat: Double,
        blockLng: Double
    ): Pair<List<Point>, Int>? {
        if (originalPoints.size < 2) return null

        val BLOCK_RADIUS = 300.0
        val filtered = originalPoints.filter { p ->
            val r = FloatArray(1)
            Location.distanceBetween(p.latitude(), p.longitude(), blockLat, blockLng, r)
            r[0] > BLOCK_RADIUS
        }
        if (filtered.size < 2) return null

        val sampled = if (filtered.size > 25) {
            val step = filtered.size / 23
            filtered.filterIndexed { i, _ -> i % step == 0 || i == filtered.size - 1 }.take(25)
        } else filtered

        val coords = sampled.joinToString(";") { "${it.longitude()},${it.latitude()}" }
        val url = "https://api.mapbox.com/directions/v5/mapbox/driving-traffic/" +
                "$coords?geometries=polyline&overview=full&access_token=$MAPBOX_TOKEN"

        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 15_000
            }
            if (conn.responseCode == 200) {
                val body = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val routes = JSONObject(body).getJSONArray("routes")
                if (routes.length() > 0) {
                    val r = routes.getJSONObject(0)
                    Pair(decodePolyline(r.getString("geometry")), r.optInt("duration", 0))
                } else null
            } else null
        } catch (e: Exception) {
            Log.e(TAG, "Error calculando ruta alternativa: ${e.message}", e)
            null
        }
    }

    fun approveReroute(
        requestId: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        db.collection("reroute_requests").document(requestId).get()
            .addOnSuccessListener { req ->
                val routeId    = req.getString("routeId")    ?: run { onError("routeId vacío"); return@addOnSuccessListener }
                val driverId   = req.getString("driverId")   ?: ""
                val driverName = req.getString("driverName") ?: ""
                val adminId    = req.getString("adminId")    ?: ""
                val routeName  = req.getString("routeName")  ?: ""
                val newDur     = req.getLong("newDuration")?.toInt() ?: 0

                @Suppress("UNCHECKED_CAST")
                val newPtsList = req.get("newPoints") as? List<Map<String, Double>> ?: emptyList()

                if (newPtsList.isEmpty()) { onError("No hay nueva ruta calculada aún"); return@addOnSuccessListener }

                val updates = hashMapOf<String, Any>(
                    "points"          to newPtsList,
                    "totalPoints"     to newPtsList.size,
                    "durationSeconds" to newDur,
                    "reroutedAt"      to Date(),
                    "rerouteReason"   to (req.getString("reason") ?: "")
                )
                db.collection("routes").document(routeId).update(updates)
                    .addOnSuccessListener {
                        db.collection("reroute_requests").document(requestId)
                            .update("status", "approved", "resolvedAt", Date())
                        db.collection("alerts").add(HashMap<String, Any>().apply {
                            put("adminId",          adminId)
                            put("driverId",         driverId)
                            put("driverName",       driverName)
                            put("routeId",          routeId)
                            put("routeName",        routeName)
                            put("message",          "Admin aprobó el reruteo. Nueva ruta disponible.")
                            put("type",             "reroute_approved")
                            put("rerouteRequestId", requestId)
                            put("timestamp",        Date())
                            put("resolved",         false)
                        })
                        onSuccess()
                    }
                    .addOnFailureListener { onError(it.message ?: "Error") }
            }
            .addOnFailureListener { onError(it.message ?: "Error") }
    }

    fun rejectReroute(requestId: String, onSuccess: () -> Unit, onError: (String) -> Unit) {
        db.collection("reroute_requests").document(requestId)
            .update("status", "rejected", "resolvedAt", Date())
            .addOnSuccessListener {
                db.collection("reroute_requests").document(requestId).get()
                    .addOnSuccessListener { req ->
                        val driverId   = req.getString("driverId")   ?: return@addOnSuccessListener
                        val adminId    = req.getString("adminId")    ?: return@addOnSuccessListener
                        val routeId    = req.getString("routeId")    ?: ""
                        val routeName  = req.getString("routeName")  ?: ""
                        val driverName = req.getString("driverName") ?: ""
                        db.collection("alerts").add(HashMap<String, Any>().apply {
                            put("adminId",          adminId)
                            put("driverId",         driverId)
                            put("driverName",       driverName)
                            put("routeId",          routeId)
                            put("routeName",        routeName)
                            put("message",          "Admin rechazó el reruteo. Continúa con la ruta original.")
                            put("type",             "reroute_rejected")
                            put("rerouteRequestId", requestId)
                            put("timestamp",        Date())
                            put("resolved",         false)
                        })
                    }
                onSuccess()
            }
            .addOnFailureListener { onError(it.message ?: "Error") }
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
}
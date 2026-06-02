package com.example.mapbox

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.firebase.firestore.FirebaseFirestore
import java.util.*

class RestoreOriginalRouteWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val routeId = inputData.getString("routeId") ?: return Result.failure()
        val db = FirebaseFirestore.getInstance()

        db.collection("routes").document(routeId).get()
            .addOnSuccessListener { doc ->
                val originalPoints = doc.get("previousSegment") as? List<Map<String, Double>> ?: return@addOnSuccessListener
                val updates = hashMapOf(
                    "points" to originalPoints,
                    "totalPoints" to originalPoints.size,
                    "rerouteExpiresAt" to null,
                    "rerouteActive" to false
                )
                db.collection("routes").document(routeId).update(updates)
                    .addOnSuccessListener {
                        val alertData = hashMapOf(
                            "routeId" to routeId,
                            "routeName" to (doc.getString("name") ?: "Ruta"),
                            "message" to "Ruta original restaurada automáticamente después de 24 horas",
                            "type" to "history_route_restored",
                            "timestamp" to Date(),
                            "resolved" to true
                        )
                        db.collection("alerts").add(alertData)
                    }
            }
        return Result.success()
    }
}
package com.example.mapbox

import android.app.Application
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

class MyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        Log.d("FirebaseInit", "MyApplication.onCreate iniciado")
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                val options = FirebaseOptions.Builder()
                    .setProjectId("mapbox-tracker")
                    .setApplicationId("1:1058456217783:android:dd1798462f8d93fff30532")
                    .setApiKey("AIzaSyC4R0ErgWhtcLAL5_1aJ1cCKBfxZZR-Zjc")
                    .setStorageBucket("mapbox-tracker.firebasestorage.app")
                    .build()
                FirebaseApp.initializeApp(this, options)
                Log.d("FirebaseInit", "FirebaseApp inicializado manualmente")
            } else {
                Log.d("FirebaseInit", "FirebaseApp ya estaba inicializado")
            }
        } catch (e: Exception) {
            Log.e("FirebaseInit", "Error al inicializar Firebase", e)
        }
    }
}
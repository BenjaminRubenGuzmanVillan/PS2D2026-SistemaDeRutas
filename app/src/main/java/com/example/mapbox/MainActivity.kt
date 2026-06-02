package com.example.mapbox

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : AppCompatActivity() {

    private lateinit var auth: FirebaseAuth
    private val db = FirebaseFirestore.getInstance()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        auth = FirebaseAuth.getInstance()

        if (auth.currentUser != null) {
            checkRoleAndRedirect(auth.currentUser!!.uid)
            return
        }

        findViewById<Button>(R.id.btnWelcomeLogin).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }
        findViewById<Button>(R.id.btnWelcomeRegister).setOnClickListener {
            startActivity(Intent(this, SignupActivity::class.java))
        }
    }

    private fun checkRoleAndRedirect(uid: String) {
        db.collection("users").document(uid).get()
            .addOnSuccessListener { doc ->
                val role = doc.getString("role") ?: "admin"
                val name = doc.getString("name") ?: "Usuario"
                val intent = when (role) {
                    "driver" -> Intent(this, DriverActivity::class.java)
                        .putExtra("user_uid", uid)
                        .putExtra("driver_name", name)
                    "client" -> Intent(this, ClientActivity::class.java)
                        .putExtra("user_uid", uid)
                        .putExtra("client_name", name)
                    else -> Intent(this, DashboardActivity::class.java)
                        .putExtra("user_uid", uid)
                        .putExtra("user_name", name)
                }
                startActivity(intent)
                finish()
            }
            .addOnFailureListener {
                startActivity(Intent(this, DashboardActivity::class.java).putExtra("user_uid", uid))
                finish()
            }
    }
}
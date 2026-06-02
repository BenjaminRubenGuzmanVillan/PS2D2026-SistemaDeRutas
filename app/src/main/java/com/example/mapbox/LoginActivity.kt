package com.example.mapbox

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

class LoginActivity : AppCompatActivity() {

    private lateinit var etEmail: EditText
    private lateinit var etPassword: EditText
    private lateinit var btnLogin: Button
    private lateinit var btnGoToSignup: Button
    private lateinit var tvForgotPassword: TextView
    private lateinit var tvGoToSignup: TextView

    private lateinit var auth: FirebaseAuth
    private val db = FirebaseFirestore.getInstance()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)

        auth = FirebaseAuth.getInstance()

        if (auth.currentUser != null) {
            routeByRole(auth.currentUser!!.uid)
            return
        }

        etEmail          = findViewById(R.id.etEmail)
        etPassword       = findViewById(R.id.etPassword)
        btnLogin         = findViewById(R.id.btnLogin)
        btnGoToSignup    = findViewById(R.id.btnGoToSignup)
        tvForgotPassword = findViewById(R.id.tvForgotPassword)
        tvGoToSignup     = findViewById(R.id.tvGoToSignup)

        btnLogin.setOnClickListener {
            val email    = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                toast("Completa todos los campos"); return@setOnClickListener
            }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                toast("Correo electrónico inválido"); return@setOnClickListener
            }

            btnLogin.isEnabled = false
            auth.signInWithEmailAndPassword(email, password)
                .addOnCompleteListener { task ->
                    btnLogin.isEnabled = true
                    if (task.isSuccessful) {
                        val uid = auth.currentUser?.uid
                        if (uid != null) routeByRole(uid)
                    } else {
                        toast("Error: ${task.exception?.message}")
                    }
                }
        }

        btnGoToSignup.setOnClickListener    { startActivity(Intent(this, SignupActivity::class.java)) }
        tvGoToSignup.setOnClickListener     { startActivity(Intent(this, SignupActivity::class.java)) }
        tvForgotPassword.setOnClickListener { toast("Función en desarrollo") }
    }

    private fun routeByRole(uid: String) {
        db.collection("users").document(uid).get()
            .addOnSuccessListener { doc ->
                val role = doc.getString("role") ?: "admin"
                val name = doc.getString("name") ?: "Usuario"
                when (role) {
                    "driver" -> startActivity(
                        Intent(this, DriverActivity::class.java)
                            .putExtra("user_uid", uid)
                            .putExtra("driver_name", name)
                    )
                    "client" -> startActivity(
                        Intent(this, ClientActivity::class.java)
                            .putExtra("user_uid", uid)
                            .putExtra("client_name", name)
                    )
                    else ->
                        startActivity(
                            Intent(this, DashboardActivity::class.java)
                                .putExtra("user_name", name)
                                .putExtra("user_uid", uid)
                        )
                }
                finish()
            }
            .addOnFailureListener {
                startActivity(
                    Intent(this, DashboardActivity::class.java)
                        .putExtra("user_uid", uid)
                )
                finish()
            }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
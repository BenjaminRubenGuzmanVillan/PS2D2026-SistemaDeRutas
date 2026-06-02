package com.example.mapbox

import android.content.Intent
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import java.util.Date
import java.util.regex.Pattern

class SignupActivity : AppCompatActivity() {

    private lateinit var etName: EditText
    private lateinit var etEmail: EditText
    private lateinit var etPhone: EditText
    private lateinit var etPassword: EditText
    private lateinit var spinnerRole: Spinner
    private lateinit var btnSignup: Button
    private lateinit var btnGoToLogin: Button
    private lateinit var tvGoToLogin: TextView

    private lateinit var auth: FirebaseAuth
    private val db = FirebaseFirestore.getInstance()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_signup)

        auth = FirebaseAuth.getInstance()

        etName       = findViewById(R.id.etName)
        etEmail      = findViewById(R.id.etEmail)
        etPhone      = findViewById(R.id.etPhone)
        etPassword   = findViewById(R.id.etPassword)
        spinnerRole  = findViewById(R.id.spinner_role)
        btnSignup    = findViewById(R.id.btnSignup)
        btnGoToLogin = findViewById(R.id.btnGoToLogin)
        tvGoToLogin  = findViewById(R.id.tvGoToLogin)

        val roles = listOf("admin", "driver", "client")
        spinnerRole.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            roles
        )

        btnSignup.setOnClickListener {
            val name     = etName.text.toString().trim()
            val email    = etEmail.text.toString().trim()
            val phone    = etPhone.text.toString().trim()
            val password = etPassword.text.toString().trim()
            val role     = spinnerRole.selectedItem.toString()

            if (name.isEmpty() || email.isEmpty() || phone.isEmpty() || password.isEmpty()) {
                toast("Completa todos los campos"); return@setOnClickListener
            }
            if (!Pattern.matches("^[A-Za-záéíóúñÁÉÍÓÚÑ\\s]{3,}$", name)) {
                toast("Nombre inválido. Solo letras (mínimo 3 caracteres)."); return@setOnClickListener
            }
            if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                toast("Correo electrónico inválido"); return@setOnClickListener
            }
            if (!Pattern.matches("^[0-9]{8}$", phone)) {
                toast("Número de teléfono inválido (8 dígitos numéricos)"); return@setOnClickListener
            }
            if (password.length < 6) {
                toast("La contraseña debe tener al menos 6 caracteres"); return@setOnClickListener
            }

            btnSignup.isEnabled = false
            auth.createUserWithEmailAndPassword(email, password)
                .addOnCompleteListener { task ->
                    btnSignup.isEnabled = true
                    if (task.isSuccessful) {
                        val uid = auth.currentUser?.uid ?: return@addOnCompleteListener
                        val userMap = hashMapOf(
                            "name"            to name,
                            "email"           to email,
                            "phone"           to phone,
                            "role"            to role,
                            "createdAt"       to Date(),
                            "uid"             to uid,
                            "assignedRouteId" to ""
                        )
                        db.collection("users").document(uid).set(userMap)
                            .addOnSuccessListener {
                                toast("¡Registro exitoso! Ahora inicia sesión.")
                                startActivity(Intent(this, LoginActivity::class.java))
                                finish()
                            }
                            .addOnFailureListener { e ->
                                toast("Error al guardar perfil: ${e.message}")
                            }
                    } else {
                        toast("Error de registro: ${task.exception?.message}")
                    }
                }
        }

        btnGoToLogin.setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java)); finish()
        }
        tvGoToLogin.setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java)); finish()
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
}
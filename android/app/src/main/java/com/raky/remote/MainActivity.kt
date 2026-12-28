package com.raky.remote

import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private val captureConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val service = Intent(this, ScreenCaptureService::class.java).apply {
                putExtra("resultCode", result.resultCode)
                putExtra("resultData", result.data)
            }
            startForegroundService(service)
            status.text = "Permissão concedida. O serviço local de captura foi iniciado. A transmissão pelo site ainda não está integrada."
        } else {
            status.text = "Permissão não concedida. A captura não foi iniciada."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 40, 32, 40)
            setBackgroundColor(0xFFF2F7F3.toInt())
        }
        val title = TextView(this).apply {
            text = "Raky Remote"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(0xFF20583D.toInt())
        }
        status = TextView(this).apply {
            text = "Primeira versão de testes. O APK ainda não transmite a tela para o computador."
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 24)
        }
        val capture = Button(this).apply {
            text = "Autorizar captura da tela"
            setOnClickListener {
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                captureConsent.launch(manager.createScreenCaptureIntent())
            }
        }
        val accessibility = Button(this).apply {
            text = "Configurar acessibilidade"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val stop = Button(this).apply {
            text = "Parar captura"
            setOnClickListener {
                stopService(Intent(this@MainActivity, ScreenCaptureService::class.java))
                status.text = "Captura interrompida."
            }
        }
        layout.addView(title)
        layout.addView(status)
        layout.addView(capture)
        layout.addView(accessibility)
        layout.addView(stop)
        setContentView(layout)
    }
}
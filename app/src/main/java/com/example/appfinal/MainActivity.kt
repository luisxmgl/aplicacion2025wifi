package com.example.appfinal

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.view.MotionEvent
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {

    private lateinit var textViewDistancia: TextView
    private lateinit var textViewRaw: TextView
    private lateinit var btnEditarPass: Button
    private lateinit var btnEliminarUser: Button
    private lateinit var editEliminarUser: EditText
    private lateinit var btnAlarmaManual: Button
    private lateinit var btnVolverLogin: Button
    private lateinit var textViewUsuarios: TextView

    private var port: UsbSerialPort? = null
    private var lecturaActiva = false
    private lateinit var db: DBHelper
    private lateinit var usuarioActual: String

    private val ACTION_USB_PERMISSION = "com.example.appfinal.USB_PERMISSION"

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_USB_PERMISSION) {
                synchronized(this) {
                    val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                    val usbManager = getSystemService(USB_SERVICE) as UsbManager
                    if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                        conectarArduino(device, usbManager)
                    } else {
                        Toast.makeText(context, "Permiso USB denegado", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        db = DBHelper(this)
        usuarioActual = intent.getStringExtra("usuario") ?: ""

        textViewDistancia = findViewById(R.id.textViewDistancia)
        textViewRaw = findViewById(R.id.textViewRaw)
        textViewUsuarios = findViewById(R.id.textViewUsuarios)

        btnEditarPass = findViewById(R.id.btnEditarPass)
        btnEliminarUser = findViewById(R.id.btnEliminarUser)
        editEliminarUser = findViewById(R.id.editEliminarUser)
        btnAlarmaManual = findViewById(R.id.btnAlarmaManual)
        btnVolverLogin = findViewById(R.id.btnVolverLogin)

        btnEditarPass.setOnClickListener {
            val intent = Intent(this, EditPasswordActivity::class.java)
            intent.putExtra("usuario", usuarioActual)
            startActivity(intent)
        }

        btnEliminarUser.setOnClickListener {
            val usuarioEliminar = editEliminarUser.text.toString()
            if (usuarioEliminar.isNotEmpty()) {
                if (db.eliminarUsuario(usuarioEliminar)) {
                    Toast.makeText(this, "Usuario eliminado", Toast.LENGTH_SHORT).show()
                    mostrarUsuarios()
                } else {
                    Toast.makeText(this, "Usuario no encontrado", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this, "Ingresa un usuario", Toast.LENGTH_SHORT).show()
            }
        }

        // 🔔 Botón alarma manual (WiFi)
        btnAlarmaManual.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> enviarComandoWiFi("BUZZER_ON")
                MotionEvent.ACTION_UP -> enviarComandoWiFi("BUZZER_OFF")
            }
            true
        }

        btnVolverLogin.setOnClickListener {
            val intent = Intent(this, LoginActivity::class.java)
            startActivity(intent)
            finish()
        }

        mostrarUsuarios()

        // --- Conexión USB ---
        val usbManager = getSystemService(USB_SERVICE) as UsbManager
        val device = usbManager.deviceList.values.firstOrNull()

        if (device != null && !usbManager.hasPermission(device)) {
            val permissionIntent = PendingIntent.getBroadcast(
                this, 0, Intent(ACTION_USB_PERMISSION), PendingIntent.FLAG_IMMUTABLE
            )
            val filter = IntentFilter(ACTION_USB_PERMISSION)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(usbReceiver, filter)
            }

            usbManager.requestPermission(device, permissionIntent)
        } else {
            conectarArduino(device, usbManager)
        }

        // --- Lecturas periódicas WiFi ---
        Thread {
            while (true) {
                try {
                    val url = URL("http://10.242.24.60/") // ⚠️ IP actual del Arduino
                    val connection = url.openConnection() as HttpURLConnection
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 2000
                    connection.readTimeout = 2000
                    connection.setRequestProperty("Connection", "close")

                    val reader = BufferedReader(InputStreamReader(connection.inputStream))
                    val ultimaLinea = reader.readLine()
                    reader.close()
                    connection.disconnect()

                    runOnUiThread {
                        textViewRaw.text = "Recibido WiFi: $ultimaLinea"
                        val distanciaInt = ultimaLinea?.toIntOrNull() ?: -1
                        if (distanciaInt in 1..15) {
                            textViewDistancia.text = "Distancia: $distanciaInt cm | Alarma sonando"
                        } else {
                            textViewDistancia.text = "Distancia: $distanciaInt cm"
                        }
                    }

                    Thread.sleep(300)
                } catch (e: Exception) {
                    e.printStackTrace()
                    Thread.sleep(800) // seguir intentando, no detener
                }

            }
        }.start()
    }

    // --- Función para enviar comandos por WiFi ---
    fun enviarComandoWiFi(comando: String) {
        Thread {
            try {
                val url = URL("http://10.242.24.60/?cmd=$comando")
                val connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 2000
                connection.readTimeout = 2000
                connection.setRequestProperty("Connection", "close")
                connection.inputStream.close()
                connection.disconnect()
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }.start()
    }

    private fun conectarArduino(device: UsbDevice?, usbManager: UsbManager) {
        try {
            val driver = UsbSerialProber.getDefaultProber().probeDevice(device)
            if (driver != null) {
                val connection = usbManager.openDevice(driver.device)
                port = driver.ports[0]
                port?.open(connection)
                port?.setParameters(9600, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)

                lecturaActiva = true
                iniciarLectura()
            } else {
                Toast.makeText(this, "Driver no encontrado", Toast.LENGTH_LONG).show()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            // 🔹 Quitamos el Toast molesto
            // Toast.makeText(this, "Error al conectar con Arduino", Toast.LENGTH_LONG).show()
        }
    }

    private fun iniciarLectura() {
        Thread {
            val buffer = ByteArray(1024)
            while (lecturaActiva) {
                try {
                    val len = port?.read(buffer, 1000) ?: 0
                    if (len > 0) {
                        val linea = String(buffer, 0, len).trim()
                        runOnUiThread {
                            textViewRaw.text = "Recibido USB: $linea"
                            val distanciaInt = linea.toIntOrNull() ?: -1
                            if (distanciaInt in 1..15) {
                                textViewDistancia.text = "Distancia: $distanciaInt cm | Alarma sonando"
                            } else {
                                textViewDistancia.text = "Distancia: $distanciaInt cm"
                            }
                        }
                    }
                } catch (e: Exception) {
                    e.printStackTrace()
                    lecturaActiva = false
                }
            }
        }.start()
    }

    private fun enviarComando(cmd: String) {
        try {
            port?.write(cmd.toByteArray(), 1000)
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "No se pudo enviar el comando", Toast.LENGTH_SHORT).show()
        }
    }

    private fun mostrarUsuarios() {
        val usuarios = db.obtenerUsuarios()
        if (usuarios.isNotEmpty()) {
            textViewUsuarios.text = "Usuarios registrados:\n${usuarios.joinToString("\n")}"
        } else {
            textViewUsuarios.text = "No hay usuarios registrados"
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        lecturaActiva = false
        try {
            port?.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        try {
            unregisterReceiver(usbReceiver)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
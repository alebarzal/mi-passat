package com.mipassat.app.data.obd

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/**
 * Conexión con un adaptador OBD2 ELM327 por Bluetooth clásico (perfil serie SPP). Envía comandos
 * AT/OBD y lee hasta el ">" del ELM327. Se usa desde una corrutina en Dispatchers.IO.
 */
class ObdClient private constructor(private val socket: BluetoothSocket) {
    private val input: InputStream = socket.inputStream
    private val output: OutputStream = socket.outputStream

    /** Envía un comando y devuelve la respuesta sin el eco ni el ">" final. */
    suspend fun send(cmd: String, timeoutMs: Long = 4_000): String = withContext(Dispatchers.IO) {
        output.write("$cmd\r".toByteArray())
        output.flush()
        val sb = StringBuilder()
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (input.available() > 0) {
                val c = input.read()
                if (c < 0 || c == '>'.code) break
                sb.append(c.toChar())
            } else Thread.sleep(10)
        }
        // Quita el eco del comando si el adaptador lo devuelve (solo al principio: el dato puede contenerlo).
        sb.toString().replace("\r", "\n").trim().removePrefix(cmd).trim()
    }

    /** Prepara el ELM327: sin eco ni espacios ni cabeceras, protocolo automático. */
    suspend fun init(): String {
        send("ATZ", 3_000)
        listOf("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0").forEach { send(it) }
        // La primera petición busca el protocolo y tarda más.
        send("0100", 10_000)
        return send("ATDPN")
    }

    fun close() = runCatching { socket.close() }

    companion object {
        private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        @SuppressLint("MissingPermission")
        suspend fun connect(context: Context, address: String): ObdClient = withContext(Dispatchers.IO) {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: throw IOException("Este móvil no tiene Bluetooth")
            if (!adapter.isEnabled) throw IOException("Activa el Bluetooth")
            val device = adapter.getRemoteDevice(address)
            runCatching { adapter.cancelDiscovery() }
            val socket = try {
                device.createRfcommSocketToServiceRecord(SPP).also { it.connect() }
            } catch (e: IOException) {
                // Algunos adaptadores baratos solo aceptan la conexión "insegura".
                device.createInsecureRfcommSocketToServiceRecord(SPP).also { it.connect() }
            }
            ObdClient(socket)
        }
    }
}

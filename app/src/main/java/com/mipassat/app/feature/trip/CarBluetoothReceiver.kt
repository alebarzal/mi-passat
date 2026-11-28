package com.mipassat.app.feature.trip

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.mipassat.app.data.local.TripEntity
import com.mipassat.app.data.location.Locator
import com.mipassat.app.data.repository.GarageRepository
import com.mipassat.app.data.settings.SettingsRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Un dispositivo Bluetooth emparejado (para elegir el del coche). */
data class BtDevice(val address: String, val name: String)

/**
 * Bluetooth del coche: al conectarse empieza un viaje y al desconectarse lo cierra y guarda dónde
 * se ha aparcado. Con la app cerrada, la ubicación necesita "Permitir todo el tiempo".
 */
@AndroidEntryPoint
class CarBluetoothReceiver : BroadcastReceiver() {
    @Inject lateinit var repo: GarageRepository
    @Inject lateinit var settings: SettingsRepository

    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val device: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }) ?: return
        val address = runCatching { device.address }.getOrNull() ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (settings.settings.first().carBtAddress != address) return@launch
                val now = System.currentTimeMillis()
                when (intent.action) {
                    BluetoothDevice.ACTION_ACL_CONNECTED -> {
                        if (repo.openBluetoothTrip() != null) return@launch
                        val loc = withTimeoutOrNull(7_000) { Locator.current(context, 6_000) }
                        repo.saveTrip(TripEntity("", "", now, null, null, loc?.latitude, loc?.longitude, source = "BLUETOOTH", updatedAt = 0))
                    }
                    BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                        val loc = withTimeoutOrNull(8_000) { Locator.current(context, 7_000) }
                        repo.openBluetoothTrip()?.let { t ->
                            repo.saveTrip(t.copy(endedAt = now, endLat = loc?.latitude, endLng = loc?.longitude))
                        }
                        if (loc != null) repo.saveParking(loc.latitude, loc.longitude, loc.accuracy.toDouble(), "BLUETOOTH", at = now)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun hasPermission(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        /** Dispositivos emparejados, con el que parezca del coche primero. */
        @SuppressLint("MissingPermission")
        fun bonded(context: Context): List<BtDevice> {
            if (!hasPermission(context)) return emptyList()
            val adapter: BluetoothAdapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
            return runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
                .map { BtDevice(it.address, runCatching { it.name }.getOrNull() ?: it.address) }
                .sortedByDescending { d -> listOf("vw", "volkswagen", "passat", "car", "mib", "discover").any { d.name.lowercase().contains(it) } }
        }
    }
}

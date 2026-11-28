package com.mipassat.app.data.backup

import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.MaintenanceIntervalEntity
import com.mipassat.app.data.local.RefuelEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class BackupFormatTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val sample = Backup(
        exportedAt = 1_764_000_000_000,
        garageId = "g1",
        settings = BackupSettings("1829 JHP", "DIESEL", 66.0, 0.5, 20_400),
        refuels = listOf(RefuelEntity("r1", "g1", 20_400, 45.3, 1.459, 66.12, "Repsol", 148_000, true, updatedAt = 1)),
        maintenance = listOf(MaintenanceEntity("m1", "g1", "ACEITE", 20_300, 147_000, 189.0, "Taller", "5W-30", updatedAt = 2)),
        intervals = listOf(MaintenanceIntervalEntity("g1", "ACEITE", 15_000, 12, 3)),
        expenses = emptyList(),
        odometer = emptyList(),
        tickets = mapOf("t.jpg" to "AAEC"),
    )

    @Test fun ida_y_vuelta_sin_perder_nada() {
        val text = json.encodeToString(Backup.serializer(), sample)
        assertEquals(sample, json.decodeFromString(Backup.serializer(), text))
    }

    @Test fun una_copia_con_campos_nuevos_se_sigue_leyendo() {
        val text = json.encodeToString(Backup.serializer(), sample).replaceFirst("{", "{\"campoFuturo\":42,")
        assertEquals(sample.maintenance, json.decodeFromString(Backup.serializer(), text).maintenance)
    }
}

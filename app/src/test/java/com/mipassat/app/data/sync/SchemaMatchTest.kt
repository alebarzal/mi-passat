package com.mipassat.app.data.sync

import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.MaintenanceIntervalEntity
import com.mipassat.app.data.local.OdometerEntity
import com.mipassat.app.data.local.ParkingEntity
import com.mipassat.app.data.local.TripEntity
import com.mipassat.app.data.local.DocumentEntity
import com.mipassat.app.data.local.RefuelEntity
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Lo que sube la app (JSON en snake_case) tiene que coincidir con las columnas de supabase/schema.sql. */
class SchemaMatchTest {
    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json { encodeDefaults = true; explicitNulls = true; namingStrategy = JsonNamingStrategy.SnakeCase }

    private val schema = listOf(File("../supabase/schema.sql"), File("supabase/schema.sql")).first { it.exists() }.readText()

    private fun columns(table: String): Set<String> {
        val body = Regex("""create table if not exists public\.$table \((.*?)\r?\n\);""", RegexOption.DOT_MATCHES_ALL).find(schema)!!.groupValues[1]
        return body.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("primary key") }
            .map { it.substringBefore(' ') }.toSet()
    }

    private fun <T> check(table: String, ser: KSerializer<T>, sample: T) {
        val keys = json.encodeToJsonElement(ser, sample).jsonObject.keys
        assertEquals(table, columns(table), keys)
    }

    @Test fun columnas_iguales() {
        check("refuels", RefuelEntity.serializer(), RefuelEntity("a", "g", 1, 1.0, 1.0, 1.0, null, null, true, updatedAt = 1))
        check("maintenance", MaintenanceEntity.serializer(), MaintenanceEntity("a", "g", "ACEITE", 1, null, null, null, null, updatedAt = 1))
        check("expenses", ExpenseEntity.serializer(), ExpenseEntity("a", "g", "PARKING", 1, 1.0, null, null, updatedAt = 1))
        check("odometer", OdometerEntity.serializer(), OdometerEntity("a", "g", 1, 1, updatedAt = 1))
        check("trips", TripEntity.serializer(), TripEntity("a", "g", 1, null, null, updatedAt = 1))
        check("parking", ParkingEntity.serializer(), ParkingEntity("a", "g", 1, 0.0, 0.0, updatedAt = 1))
        check("documents", DocumentEntity.serializer(), DocumentEntity("a", "g", "SEGURO", "t", null, null, updatedAt = 1))
        check("maintenance_intervals", MaintenanceIntervalEntity.serializer(), MaintenanceIntervalEntity("g", "ACEITE", null, null, 1))
    }
}

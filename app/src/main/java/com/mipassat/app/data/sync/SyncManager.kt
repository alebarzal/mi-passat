package com.mipassat.app.data.sync

import androidx.room.withTransaction
import com.mipassat.app.data.local.AppDatabase
import com.mipassat.app.data.local.ExpenseEntity
import com.mipassat.app.data.local.MaintenanceEntity
import com.mipassat.app.data.local.MaintenanceIntervalEntity
import com.mipassat.app.data.local.OdometerEntity
import com.mipassat.app.data.local.ParkingEntity
import com.mipassat.app.data.local.DocumentEntity
import com.mipassat.app.data.local.TripEntity
import com.mipassat.app.data.local.RefuelEntity
import com.mipassat.app.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNamingStrategy
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** Error de Supabase con un mensaje que se puede enseñar. */
class SyncException(message: String) : IOException(message)

/**
 * Sincronización con Supabase por su API REST (PostgREST), sin cuentas: cada petición lleva el
 * garaje en la cabecera x-garage-id y las políticas RLS de supabase/schema.sql solo dejan tocar ese
 * garaje. Gana el cambio más reciente (updatedAt); los borrados viajan como deleted = true.
 *
 * 1. Sube lo cambiado en el móvil desde la última subida (upsert por id).
 * 2. Baja lo cambiado en el servidor desde la última bajada, según server_at (hora del servidor,
 *    así no importa que los relojes de los móviles no cuadren) y lo guarda si es más reciente.
 */
@Singleton
class SyncManager @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
) {
    private val mutex = Mutex()

    @OptIn(ExperimentalSerializationApi::class)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = true
        namingStrategy = JsonNamingStrategy.SnakeCase   // garageId -> garage_id, como las columnas
    }

    suspend fun isConfigured(): Boolean = settings.settings.first().let { it.supabaseUrl.isNotBlank() && it.supabaseKey.isNotBlank() }

    /** Comprueba la conexión y que el esquema está creado. */
    suspend fun test(url: String, key: String, garage: String) = withContext(Dispatchers.IO) {
        Api(url, key, garage).request("GET", "garages?select=id&limit=1")
        Api(url, key, garage).request("GET", "refuels?select=server_at&limit=1")
    }

    /** ¿Existe ese garaje en el servidor? (antes de unirse con un código). */
    suspend fun garageExists(code: String): Boolean = withContext(Dispatchers.IO) {
        val s = settings.settings.first()
        val body = Api(s.supabaseUrl, s.supabaseKey, code).request("GET", "garages?select=id&id=eq.$code")
        json.parseToJsonElement(body).jsonArray.isNotEmpty()
    }

    suspend fun sync(): Unit = mutex.withLock {
        withContext(Dispatchers.IO) {
            val s = settings.settings.first()
            check(s.supabaseUrl.isNotBlank() && s.supabaseKey.isNotBlank()) { "Sin configurar" }
            val g = settings.ensureGarageId()
            val api = Api(s.supabaseUrl, s.supabaseKey, g)
            try {
                // El garaje tiene que existir antes que sus filas (clave ajena).
                api.request("POST", "garages?on_conflict=id", """[{"id":"$g","plate":${json.encodeToString(kotlinx.serialization.serializer<String>(), s.plate)}}]""",
                    prefer = "resolution=ignore-duplicates,return=minimal")
                push(api, g)
                pull(api, g)
                // Archivos al final: si fallan (sin espacio, archivo enorme...) los datos ya están al día.
                runCatching { pushFiles(api, g) }
                pullFiles(api, g)
                settings.setSyncResult(true, null)
            } catch (e: Exception) {
                settings.setSyncResult(false, e.message ?: e.javaClass.simpleName)
                throw e
            }
        }
    }

    // --- Archivos (tickets y guantera) ------------------------------------------------------------

    @kotlinx.serialization.Serializable
    private data class FileRow(
        @kotlinx.serialization.SerialName("garage_id") val garageId: String,
        val path: String,
        val mime: String? = null,
        val data: String,
        @kotlinx.serialization.SerialName("updated_at") val updatedAt: Long,
        val deleted: Boolean = false,
    )

    /** Carpetas sincronizadas dentro de filesDir. */
    private val folders = listOf("tickets", "guantera")

    /** Lo que ya está en el servidor (subido o bajado), por garaje: no se vuelve a subir. */
    private fun knownFile(g: String) = java.io.File(context.filesDir, "sync-archivos-$g.txt")
    private fun known(g: String): MutableSet<String> = knownFile(g).takeIf { it.exists() }?.readLines()?.toMutableSet() ?: mutableSetOf()

    private suspend fun pushFiles(api: Api, g: String) {
        val done = known(g)
        for (folder in folders) {
            val dir = java.io.File(context.filesDir, folder)
            for (f in dir.listFiles().orEmpty().filter { it.isFile && it.length() in 1..MAX_FILE }) {
                val path = "$folder/${f.name}"
                if (path in done) continue
                val mime = if (f.extension.equals("pdf", true)) "application/pdf" else if (f.extension.equals("png", true)) "image/png" else "image/jpeg"
                val row = FileRow(g, path, mime, android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP), System.currentTimeMillis())
                api.request("POST", "files?on_conflict=garage_id,path", json.encodeToString(ListSerializer(FileRow.serializer()), listOf(row)),
                    prefer = "resolution=merge-duplicates,return=minimal")
                done += path
                knownFile(g).writeText(done.joinToString("\n"))
            }
        }
    }

    private suspend fun pullFiles(api: Api, g: String) {
        var mark = settings.syncMark("pull_files")
        val done = known(g)
        while (true) {
            val body = api.request("GET", "files?garage_id=eq.$g&server_at=gt.$mark&order=server_at.asc&limit=$FILE_PAGE&select=garage_id,path,mime,data,updated_at,deleted,server_at")
            val arr = json.parseToJsonElement(body).jsonArray
            if (arr.isEmpty()) break
            for (el in arr) {
                val row = json.decodeFromJsonElement(FileRow.serializer(), el)
                val folder = row.path.substringBefore('/'); val name = row.path.substringAfter('/')
                // Solo carpetas conocidas y nombres simples (nada de salir de la carpeta de la app).
                if (folder !in folders || name.isBlank() || name.contains('/') || name.contains('\\') || name == "..") continue
                val out = java.io.File(java.io.File(context.filesDir, folder).apply { mkdirs() }, name)
                if (!row.deleted && !out.exists()) out.writeBytes(android.util.Base64.decode(row.data, android.util.Base64.NO_WRAP))
                done += row.path
            }
            knownFile(g).writeText(done.joinToString("\n"))
            mark = arr.maxOf { (it as JsonObject)["server_at"]!!.jsonPrimitive.long }
            settings.setSyncMark("pull_files", mark)
            if (arr.size < FILE_PAGE) break
        }
    }

    // --- Subida -----------------------------------------------------------------------------------

    private suspend fun push(api: Api, g: String) {
        val since = settings.syncMark("push")
        val started = System.currentTimeMillis()
        var max = since
        suspend fun <T> up(table: String, rows: List<T>, ser: KSerializer<T>, updated: (T) -> Long, conflict: String = "id") {
            rows.chunked(500).forEach { chunk ->
                api.request("POST", "$table?on_conflict=$conflict", json.encodeToString(ListSerializer(ser), chunk),
                    prefer = "resolution=merge-duplicates,return=minimal")
            }
            rows.maxOfOrNull(updated)?.let { if (it > max) max = it }
        }
        up("refuels", db.refuelDao().changedSince(g, since), RefuelEntity.serializer(), { it.updatedAt })
        up("maintenance", db.maintenanceDao().changedSince(g, since), MaintenanceEntity.serializer(), { it.updatedAt })
        up("expenses", db.expenseDao().changedSince(g, since), ExpenseEntity.serializer(), { it.updatedAt })
        up("odometer", db.odometerDao().changedSince(g, since), OdometerEntity.serializer(), { it.updatedAt })
        up("trips", db.tripDao().changedSince(g, since), TripEntity.serializer(), { it.updatedAt })
        up("parking", db.parkingDao().changedSince(g, since), ParkingEntity.serializer(), { it.updatedAt })
        up("documents", db.documentDao().changedSince(g, since), DocumentEntity.serializer(), { it.updatedAt })
        up("maintenance_intervals", db.maintenanceDao().intervalsChangedSince(g, since), MaintenanceIntervalEntity.serializer(),
            { it.updatedAt }, conflict = "garage_id,type")
        // Hasta lo subido, sin pasar de ahora (un reloj adelantado no debe saltarse cambios futuros).
        settings.setSyncMark("push", minOf(max, started))
    }

    // --- Bajada -----------------------------------------------------------------------------------

    private suspend fun pull(api: Api, g: String) {
        pullTable(api, g, "refuels", RefuelEntity.serializer()) { rows ->
            val local = rows.mapNotNull { r -> db.refuelDao().byId(r.id)?.let { r.id to it.updatedAt } }.toMap()
            db.refuelDao().upsertAll(rows.filter { (local[it.id] ?: Long.MIN_VALUE) < it.updatedAt })
        }
        pullTable(api, g, "maintenance", MaintenanceEntity.serializer()) { rows ->
            val local = db.maintenanceDao().changedSince(g, -1).associate { it.id to it.updatedAt }
            db.maintenanceDao().upsertAll(rows.filter { (local[it.id] ?: Long.MIN_VALUE) < it.updatedAt })
        }
        pullTable(api, g, "expenses", ExpenseEntity.serializer()) { rows ->
            val local = db.expenseDao().changedSince(g, -1).associate { it.id to it.updatedAt }
            db.expenseDao().upsertAll(rows.filter { (local[it.id] ?: Long.MIN_VALUE) < it.updatedAt })
        }
        pullTable(api, g, "odometer", OdometerEntity.serializer()) { rows ->
            val local = db.odometerDao().changedSince(g, -1).associate { it.id to it.updatedAt }
            db.odometerDao().upsertAll(rows.filter { (local[it.id] ?: Long.MIN_VALUE) < it.updatedAt })
        }
        pullTable(api, g, "trips", TripEntity.serializer()) { rows ->
            val local = db.tripDao().changedSince(g, -1).associate { it.id to it.updatedAt }
            db.tripDao().upsertAll(rows.filter { (local[it.id] ?: Long.MIN_VALUE) < it.updatedAt })
        }
        pullTable(api, g, "parking", ParkingEntity.serializer()) { rows ->
            val local = db.parkingDao().changedSince(g, -1).associate { it.id to it.updatedAt }
            db.parkingDao().upsertAll(rows.filter { (local[it.id] ?: Long.MIN_VALUE) < it.updatedAt })
        }
        pullTable(api, g, "documents", DocumentEntity.serializer()) { rows ->
            val local = db.documentDao().changedSince(g, -1).associate { it.id to it.updatedAt }
            db.documentDao().upsertAll(rows.filter { (local[it.id] ?: Long.MIN_VALUE) < it.updatedAt })
        }
        pullTable(api, g, "maintenance_intervals", MaintenanceIntervalEntity.serializer()) { rows ->
            val local = db.maintenanceDao().observeIntervals(g).first().associate { it.type to it.updatedAt }
            rows.filter { (local[it.type] ?: Long.MIN_VALUE) < it.updatedAt }.forEach { db.maintenanceDao().upsertInterval(it) }
        }
    }

    private suspend fun <T> pullTable(api: Api, g: String, table: String, ser: KSerializer<T>, save: suspend (List<T>) -> Unit) {
        var mark = settings.syncMark("pull_$table")
        while (true) {
            val body = api.request("GET", "$table?garage_id=eq.$g&server_at=gt.$mark&order=server_at.asc&limit=$PAGE")
            val arr = json.parseToJsonElement(body).jsonArray
            if (arr.isEmpty()) break
            val rows = arr.map { json.decodeFromJsonElement(ser, it) }
            db.withTransaction { save(rows) }
            mark = arr.maxOf { (it as JsonObject)["server_at"]!!.jsonPrimitive.long }
            settings.setSyncMark("pull_$table", mark)
            if (arr.size < PAGE) break
        }
    }

    /** Peticiones a la API REST de Supabase con la clave anónima y el garaje en la cabecera. */
    private class Api(base: String, private val key: String, private val garage: String) {
        private val root = base.trimEnd('/') + "/rest/v1/"

        fun request(method: String, path: String, body: String? = null, prefer: String? = null): String {
            val conn = URL(root + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.setRequestProperty("apikey", key)
                conn.setRequestProperty("Authorization", "Bearer $key")
                conn.setRequestProperty("x-garage-id", garage)
                conn.setRequestProperty("Accept", "application/json")
                prefer?.let { conn.setRequestProperty("Prefer", it) }
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.outputStream.use { it.write(body.toByteArray()) }
                }
                val code = conn.responseCode
                val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                if (code >= 400) throw SyncException(explain(code, text))
                return text
            } finally {
                conn.disconnect()
            }
        }

        private fun explain(code: Int, text: String): String {
            val msg = runCatching { Json.parseToJsonElement(text).let { (it as JsonObject)["message"]?.jsonPrimitive?.content } }.getOrNull()
            return when {
                code == 401 || code == 403 -> "Clave de Supabase no válida o sin permiso ($code)."
                code == 404 || msg?.contains("does not exist") == true || msg?.contains("schema cache") == true ->
                    "Falta crear las tablas: ejecuta supabase/schema.sql en el SQL Editor."
                else -> "Supabase respondió $code${msg?.let { ": $it" } ?: ""}"
            }
        }
    }

    companion object {
        private const val PAGE = 1000
        private const val FILE_PAGE = 10
        /** Archivos de más de 8 MB no se suben (se quedan en el móvil y en la copia). */
        private const val MAX_FILE = 8L * 1024 * 1024
        /** Código de garaje válido (UUID). */
        val CODE = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}

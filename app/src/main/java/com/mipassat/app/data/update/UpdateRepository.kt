package com.mipassat.app.data.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.mipassat.app.BuildConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/** Versión publicada en las releases de GitHub. */
data class AppRelease(
    val version: String,
    val title: String,
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
)

/** Entrada del changelog incluido en la app (assets/changelog.json). */
@Serializable
data class ChangelogEntry(val version: String, val date: String, val changes: List<String>)

/**
 * Actualizaciones desde las releases de GitHub del repositorio (BuildConfig.GITHUB_REPO):
 * comprueba si hay una versión más nueva, descarga el APK y abre el instalador de Android.
 *
 * Para publicar una versión: sube versionCode/versionName en app/build.gradle.kts, añade la
 * entrada en assets/changelog.json, compila y crea una release con la etiqueta vX.Y.Z y el APK
 * adjunto (ver README, "Publicar una actualización").
 */
@Singleton
class UpdateRepository @Inject constructor(@ApplicationContext private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true }
    private val prefs = context.getSharedPreferences("actualizaciones", Context.MODE_PRIVATE)

    @Serializable
    private data class GhAsset(val name: String, @SerialName("browser_download_url") val url: String, val size: Long = 0)

    @Serializable
    private data class GhRelease(
        @SerialName("tag_name") val tag: String,
        val name: String? = null,
        val body: String? = null,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        val assets: List<GhAsset> = emptyList(),
    )

    /** La release más reciente si es más nueva que la instalada; null si no hay o no hay conexión. */
    suspend fun checkForUpdate(): AppRelease? = runCatching { fetchUpdate() }.getOrNull()

    /** Como [checkForUpdate], pero lanza una excepción si no se puede consultar GitHub. */
    suspend fun fetchUpdate(): AppRelease? = withContext(Dispatchers.IO) {
        val conn = URL("https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest").openConnection() as HttpURLConnection
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "MiPassat-Android")
        conn.connectTimeout = 10_000; conn.readTimeout = 10_000
        check(conn.responseCode == 200) { "GitHub respondió ${conn.responseCode}" }
        val r = json.decodeFromString(GhRelease.serializer(), conn.inputStream.bufferedReader().use { it.readText() })
        val apk = r.assets.firstOrNull { it.name.endsWith(".apk") } ?: return@withContext null
        val version = r.tag.removePrefix("v")
        if (r.draft || r.prerelease || !isNewer(version, BuildConfig.VERSION_NAME)) return@withContext null
        AppRelease(version, r.name ?: "Versión $version", r.body.orEmpty(), apk.url, apk.size)
    }

    /** Descarga el APK informando del progreso (0..1). Devuelve el archivo descargado. */
    suspend fun download(release: AppRelease, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "mi-passat-${release.version}.apk")
        var url = URL(release.apkUrl)
        var conn: HttpURLConnection
        // GitHub redirige a su CDN: seguimos las redirecciones a mano (cambian de host).
        while (true) {
            conn = url.openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "MiPassat-Android")
            conn.connectTimeout = 15_000; conn.readTimeout = 30_000
            if (conn.responseCode in 300..399) { url = URL(url, conn.getHeaderField("Location")); conn.disconnect() } else break
        }
        check(conn.responseCode == 200) { "Error ${conn.responseCode} al descargar" }
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
        conn.inputStream.use { input ->
            out.outputStream().use { output ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    output.write(buf, 0, n); done += n
                    if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                }
            }
        }
        out
    }

    /** Abre el instalador de Android con el APK descargado (Android pide confirmación al usuario). */
    fun install(apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Si se ha pospuesto el aviso de esta versión, no se vuelve a mostrar al abrir (sí por notificación). */
    fun isDismissed(version: String) = prefs.getString("pospuesta", null) == version
    fun dismiss(version: String) = prefs.edit().putString("pospuesta", version).apply()
    fun wasNotified(version: String) = prefs.getString("notificada", null) == version
    fun markNotified(version: String) = prefs.edit().putString("notificada", version).apply()

    /** Changelog completo, de la versión más nueva a la más antigua. */
    fun changelog(): List<ChangelogEntry> = runCatching {
        json.decodeFromString<List<ChangelogEntry>>(context.assets.open("changelog.json").bufferedReader().use { it.readText() })
    }.getOrDefault(emptyList())

    /**
     * True la primera vez que se abre esta versión tras actualizar (no en la primera instalación).
     * Marca la versión como vista.
     */
    fun consumeJustUpdated(): Boolean {
        val last = prefs.getString("ultima_vista", null)
        prefs.edit().putString("ultima_vista", BuildConfig.VERSION_NAME).apply()
        return last != null && last != BuildConfig.VERSION_NAME
    }

    companion object {
        /** Compara "1.2.10" con "1.2.9" número a número. */
        fun isNewer(candidate: String, current: String): Boolean {
            val a = candidate.split('.', '-').map { it.toIntOrNull() ?: 0 }
            val b = current.split('.', '-').map { it.toIntOrNull() ?: 0 }
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}

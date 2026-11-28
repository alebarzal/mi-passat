package com.mipassat.app.data.importer

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Facturas que llegan de fuera (botón "Importar", "Abrir con" o "Compartir" desde otra app). */
object ImportRequests {
    val pending = MutableStateFlow<Uri?>(null)
}

/** Lee el texto de una factura en PDF (en el propio móvil, sin enviarla a ningún sitio) y la analiza. */
@Singleton
class InvoiceImporter @Inject constructor(@ApplicationContext private val context: Context) {

    private var initialized = false

    suspend fun read(uri: Uri): Result<ParsedInvoice> = withContext(Dispatchers.IO) {
        runCatching {
            if (!initialized) { PDFBoxResourceLoader.init(context); initialized = true }
            val text = context.contentResolver.openInputStream(uri)!!.use { input ->
                PDDocument.load(input).use { doc ->
                    // Orden visual (de arriba abajo y de izquierda a derecha), como se lee la factura.
                    PDFTextStripper().apply { sortByPosition = true }.getText(doc)
                }
            }
            check(text.isNotBlank()) { "El PDF no tiene texto (puede ser una foto escaneada)." }
            InvoiceParser.parse(text)
        }
    }
}

package com.mipassat.app.core.util

import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Formatos en español de España. */
object Format {
    private val es = Locale("es", "ES")
    private val euro = NumberFormat.getCurrencyInstance(es)
    private val int = NumberFormat.getIntegerInstance(es)
    private val dateShort = DateTimeFormatter.ofPattern("d MMM yyyy", es)

    fun km(value: Int?): String = value?.let { int.format(it) } ?: "—"
    fun eur(value: Double?): String = value?.let { euro.format(it) } ?: "—"
    fun one(value: Double?): String = value?.let { String.format(es, "%.1f", it) } ?: "—"
    fun date(epochDay: Long?): String = epochDay?.let { LocalDate.ofEpochDay(it).format(dateShort) } ?: "—"
    fun date(d: LocalDate?): String = d?.format(dateShort) ?: "—"
}

package com.mipassat.app.data.prices

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FuelPricesTest {
    // Recorte real de la API del Ministerio (provincia 47), con campos de sobra y precios vacíos.
    private val sample = """
        {"Fecha":"28\/11\/2026 14:06:50","ListaEESSPrecio":[
        {"C.P.":"47510","Dirección":"CARRETERA N 620 KM. 181,700","Horario":"L-D: 06:00-22:00","Latitud":"41,303361","Localidad":"ALAEJOS","Longitud (WGS84)":"-5,215556","Margen":"N","Municipio":"Alaejos","Precio Adblue":"","Precio Gasoleo A":"1,839","Precio Gasoleo Premium":"1,904","Precio Gasolina 95 E5":"1,579","Provincia":"VALLADOLID","Rótulo":"VALCARCE","Tipo Venta":"P","IDEESS":"6279","IDMunicipio":"7235","IDProvincia":"47","IDCCAA":"08"},
        {"C.P.":"47162","Dirección":"CALLE CALVARIO, 18","Horario":"L-D: 24H","Latitud":"41,511056","Localidad":"ALDEAMAYOR DE SAN MARTIN","Longitud (WGS84)":"-4,636333","Precio Gasoleo A":"","Precio Gasolina 95 E5":"1,499","Rótulo":"PLENOIL","IDEESS":"1234"}
        ],"Nota":"Archivo de todos los productos","ResultadoConsulta":"OK"}
    """.trimIndent()

    @Test fun lee_precios_y_coordenadas_con_coma() {
        val s = FuelPrices.parse(sample)
        assertEquals(2, s.size)
        assertEquals("VALCARCE", s[0].brand)
        assertEquals(41.303361, s[0].lat, 1e-6)
        assertEquals(-5.215556, s[0].lng, 1e-6)
        assertEquals(1.839, s[0].diesel!!, 1e-6)
        assertEquals(1.579, s[0].gasoline95!!, 1e-6)
        assertNull(s[1].diesel)
        assertEquals(1.904, s[0].prices[Fuel.DIESEL_PREMIUM]!!, 1e-6)
    }

    @Test fun provincias_cercanas() {
        // Valladolid capital: la primera es la suya.
        assertEquals("47", FuelPrices.nearestProvinces(41.65, -4.72, 3).first())
    }
}

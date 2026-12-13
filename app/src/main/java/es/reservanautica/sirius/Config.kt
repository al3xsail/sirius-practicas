package es.reservanautica.sirius

/** Ajustes que se cambian desde la propia app (nunca en el código). */
data class Config(
    val urlBase: String = "https://sirius.reservanautica.es",
    val clave: String = "",
    val elfinIp: String = "10.10.100.254",
    val elfinPuerto: Int = 9999,
    val barco: String = "Sirius",
    val mmsi: String = "225998740",
    val puerto: String = "Cullera",
    val patrones: String = "",
    val patronActual: String = "",
    val pantallaEncendida: Boolean = true,
) {
    val listaPatrones: List<String>
        get() = patrones.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
}

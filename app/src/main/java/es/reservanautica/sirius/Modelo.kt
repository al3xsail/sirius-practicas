package es.reservanautica.sirius

data class Fix(val t: Long, val lat: Double, val lon: Double, val sog: Double, val cog: Double?)

data class Barco(
    val mmsi: Long,
    val nombre: String?,
    val lat: Double,
    val lon: Double,
    val sog: Double?,
    val cog: Double?,
    val rumboProa: Int?,
    val visto: Long,
)

data class PracticaActiva(
    val uid: String,
    val inicio: Long,
    val auto: Boolean,
    val patron: String,
    val ultimoMovimiento: Long?,
    val millas: Double,
    val vmax: Double,
)

data class Practica(
    val uid: String,
    val inicio: Long,
    val fin: Long,
    val millas: Double,
    val vmax: Double,
    val auto: Boolean,
    val estado: String, // "pendiente", "enviada", "error"
    val idServidor: Long?,
    val mensaje: String?,
    val intentos: Int,
    val proximoIntento: Long,
    val enviadaEn: Long?,
    val reintentoManual: Boolean,
)

data class EstadoUi(
    val elfinConectado: Boolean = false,
    val ultimaFrase: Long = 0,
    val frasesMinuto: Int = 0,
    val ultimasLineas: List<String> = emptyList(),
    val bytesRecibidos: Long = 0,
    val propio: Fix? = null,
    val barcos: List<Barco> = emptyList(),
    val activa: PracticaActiva? = null,
    val ruta: List<Fix> = emptyList(),
    val practicas: List<Practica> = emptyList(),
    val internet: Boolean = false,
    val enviando: Boolean = false,
)

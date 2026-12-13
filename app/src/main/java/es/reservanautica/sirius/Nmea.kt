package es.reservanautica.sirius

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Utilidades NMEA 0183 y decodificación de los mensajes AIS que necesitamos. */
object Nmea {

    fun checksumOk(frase: String): Boolean {
        if (frase.length < 6) return false
        if (frase[0] != '!' && frase[0] != '$') return false
        val asterisco = frase.lastIndexOf('*')
        if (asterisco < 1 || asterisco + 3 > frase.length) return false
        var calc = 0
        for (i in 1 until asterisco) calc = calc xor frase[i].code
        return frase.substring(asterisco + 1, asterisco + 3).toIntOrNull(16) == calc
    }

    /** $xxRMC -> posición, velocidad (nudos) y rumbo. */
    fun rmc(frase: String): PosicionGps? {
        val c = frase.substringBefore('*').split(',')
        if (c.size < 9 || c[2] != "A" || c[3].length < 4 || c[5].length < 5) return null
        return try {
            var lat = c[3].substring(0, 2).toInt() + c[3].substring(2).toDouble() / 60.0
            var lon = c[5].substring(0, 3).toInt() + c[5].substring(3).toDouble() / 60.0
            if (c[4] == "S") lat = -lat
            if (c[6] == "W") lon = -lon
            PosicionGps(lat, lon, c[7].toDoubleOrNull() ?: 0.0, c[8].toDoubleOrNull())
        } catch (e: Exception) {
            null
        }
    }

    /** Distancia en millas náuticas. */
    fun millas(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 3440.065
        val la1 = Math.toRadians(lat1)
        val la2 = Math.toRadians(lat2)
        val dLa = la2 - la1
        val dLo = Math.toRadians(lon2 - lon1)
        val h = sin(dLa / 2) * sin(dLa / 2) + cos(la1) * cos(la2) * sin(dLo / 2) * sin(dLo / 2)
        return 2 * r * asin(sqrt(h))
    }
}

data class PosicionGps(val lat: Double, val lon: Double, val sog: Double, val cog: Double?)

sealed class MensajeAis {
    data class Posicion(
        val mmsi: Long,
        val lat: Double,
        val lon: Double,
        val sog: Double?,
        val cog: Double?,
        val rumboProa: Int?,
        val propio: Boolean,
    ) : MensajeAis()

    data class Nombre(val mmsi: Long, val nombre: String) : MensajeAis()
}

/** Decodifica !AIVDM / !AIVDO, juntando los mensajes de varias partes. */
class DecodificadorAis {
    private val fragmentos = HashMap<String, Array<String?>>()

    fun procesar(frase: String): List<MensajeAis> {
        if (frase.length < 7 || frase[0] != '!') return emptyList()
        val c = frase.substringBefore('*').split(',')
        if (c.size < 7) return emptyList()
        val total = c[1].toIntOrNull() ?: return emptyList()
        val numero = c[2].toIntOrNull() ?: return emptyList()
        val propio = frase.substring(3, 6) == "VDO"
        val carga: String = if (total == 1) {
            c[5]
        } else {
            val clave = frase.substring(1, 6) + "|" + c[3] + "|" + c[4]
            val partes = fragmentos.getOrPut(clave) { arrayOfNulls(total) }
            if (partes.size != total || numero < 1 || numero > total) {
                fragmentos.remove(clave)
                return emptyList()
            }
            partes[numero - 1] = c[5]
            if (partes.any { it == null }) {
                if (fragmentos.size > 100) fragmentos.clear()
                return emptyList()
            }
            fragmentos.remove(clave)
            partes.joinToString("")
        }
        if (carga.isEmpty()) return emptyList()
        return try {
            decodificar(Bits(carga), propio)
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun decodificar(b: Bits, propio: Boolean): List<MensajeAis> {
        if (b.largo < 38) return emptyList()
        val tipo = b.u(0, 6)
        val mmsi = b.uLargo(8, 30)
        val res = ArrayList<MensajeAis>(2)
        when (tipo) {
            1, 2, 3 -> if (b.largo >= 137) {
                posicion(mmsi, b.u(50, 10), b.s(61, 28), b.s(89, 27), b.u(116, 12), b.u(128, 9), propio)?.let { res.add(it) }
            }
            18 -> if (b.largo >= 133) {
                posicion(mmsi, b.u(46, 10), b.s(57, 28), b.s(85, 27), b.u(112, 12), b.u(124, 9), propio)?.let { res.add(it) }
            }
            19 -> if (b.largo >= 263) {
                posicion(mmsi, b.u(46, 10), b.s(57, 28), b.s(85, 27), b.u(112, 12), b.u(124, 9), propio)?.let { res.add(it) }
                nombre(b.texto(143, 20))?.let { res.add(MensajeAis.Nombre(mmsi, it)) }
            }
            5 -> if (b.largo >= 232) {
                nombre(b.texto(112, 20))?.let { res.add(MensajeAis.Nombre(mmsi, it)) }
            }
            24 -> if (b.largo >= 160 && b.u(38, 2) == 0) {
                nombre(b.texto(40, 20))?.let { res.add(MensajeAis.Nombre(mmsi, it)) }
            }
        }
        return res
    }

    private fun posicion(
        mmsi: Long, sog: Int, lon: Int, lat: Int, cog: Int, proa: Int, propio: Boolean,
    ): MensajeAis.Posicion? {
        val la = lat / 600000.0
        val lo = lon / 600000.0
        if (kotlin.math.abs(la) > 90 || kotlin.math.abs(lo) > 180) return null // 91/181 = sin posición
        return MensajeAis.Posicion(
            mmsi = mmsi,
            lat = la,
            lon = lo,
            sog = if (sog == 1023) null else sog / 10.0,
            cog = if (cog >= 3600) null else cog / 10.0,
            rumboProa = if (proa >= 360) null else proa,
            propio = propio,
        )
    }

    private fun nombre(t: String): String? {
        val limpio = t.replace('@', ' ').trim()
        return limpio.ifEmpty { null }
    }
}

/** Carga útil AIS en 6 bits por carácter. */
private class Bits(carga: String) {
    private val bits: BooleanArray
    val largo: Int

    init {
        bits = BooleanArray(carga.length * 6)
        var i = 0
        for (ch in carga) {
            var v = ch.code - 48
            if (v > 40) v -= 8
            v = v and 0x3F
            for (k in 5 downTo 0) {
                bits[i++] = (v shr k) and 1 == 1
            }
        }
        largo = bits.size
    }

    fun u(desde: Int, n: Int): Int {
        var v = 0L
        for (i in desde until desde + n) v = (v shl 1) or (if (bits[i]) 1L else 0L)
        return v.toInt()
    }

    /** MMSI: 30 bits sin signo, cabe en Int pero lo devolvemos como Long por claridad. */
    fun uLargo(desde: Int, n: Int): Long {
        var v = 0L
        for (i in desde until desde + n) v = (v shl 1) or (if (bits[i]) 1L else 0L)
        return v
    }

    fun s(desde: Int, n: Int): Int {
        val v = uLargo(desde, n)
        return if (bits[desde]) (v - (1L shl n)).toInt() else v.toInt()
    }

    fun texto(desde: Int, caracteres: Int): String {
        val sb = StringBuilder()
        for (k in 0 until caracteres) {
            val v = u(desde + k * 6, 6)
            sb.append((if (v < 32) v + 64 else v).toChar())
        }
        return sb.toString()
    }
}

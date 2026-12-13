package es.reservanautica.sirius

import android.net.Network
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Resultado de un envío al servidor de ReservaNáutica. */
sealed class ResultadoEnvio {
    data class Ok(val id: Long?) : ResultadoEnvio()
    /** Error que no se arregla reintentando (clave, datos, tamaño): necesita intervención. */
    data class ErrorDefinitivo(val mensaje: String) : ResultadoEnvio()
    /** Error temporal (sin cobertura, servidor caído): se reintenta más tarde. */
    data class ErrorTemporal(val mensaje: String) : ResultadoEnvio()
}

object Envio {

    fun enviar(dir: File, config: Config, red: Network?): ResultadoEnvio {
        if (config.clave.isBlank()) return ResultadoEnvio.ErrorDefinitivo("Falta la clave AIS en Ajustes")
        val url = URL(config.urlBase.trimEnd('/') + "/api/ais/salidas")
        val bruto = File(dir, "bruto.nmea")
        val ruta = File(dir, "ruta.gpx")
        val resumen = File(dir, "resumen.json")
        if (!bruto.exists() || !ruta.exists() || !resumen.exists()) {
            return ResultadoEnvio.ErrorDefinitivo("Faltan ficheros de la práctica en la tablet")
        }
        val limite = "----SiriusPracticas" + UUID.randomUUID().toString().replace("-", "")
        var con: HttpURLConnection? = null
        return try {
            con = ((red?.openConnection(url) ?: url.openConnection()) as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 20_000
                readTimeout = 60_000
                doOutput = true
                useCaches = false
                setRequestProperty("Authorization", "Bearer ${config.clave}")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Content-Type", "multipart/form-data; boundary=$limite")
            }
            val resumenBytes = resumen.readText(Charsets.UTF_8).toByteArray(Charsets.UTF_8)
            val partes = listOf(
                cabecera(limite, "bruto", "bruto.nmea", "text/plain") to Contenido.DeFichero(bruto),
                cabecera(limite, "ruta", "ruta.gpx", "application/gpx+xml") to Contenido.DeFichero(ruta),
                cabecera(limite, "resumen", null, "application/json; charset=utf-8") to Contenido.DeBytes(resumenBytes),
            )
            val cierre = "--$limite--\r\n".toByteArray(Charsets.US_ASCII)
            val crlf = "\r\n".toByteArray(Charsets.US_ASCII)
            // Longitud exacta: PHP detrás de un proxy no siempre acepta envíos "chunked"
            val total = partes.sumOf { (cab, cont) -> cab.size.toLong() + cont.largo + crlf.size } + cierre.size
            con.setFixedLengthStreamingMode(total)
            DataOutputStream(con.outputStream).use { out ->
                for ((cab, cont) in partes) {
                    out.write(cab)
                    when (cont) {
                        is Contenido.DeFichero -> cont.f.inputStream().use { it.copyTo(out, 64 * 1024) }
                        is Contenido.DeBytes -> out.write(cont.b)
                    }
                    out.write(crlf)
                }
                out.write(cierre)
            }
            val codigo = con.responseCode
            val cuerpo = try {
                (if (codigo >= 400) con.errorStream else con.inputStream)?.bufferedReader()?.use { it.readText() } ?: ""
            } catch (_: Exception) {
                ""
            }
            interpretar(codigo, cuerpo)
        } catch (e: Exception) {
            ResultadoEnvio.ErrorTemporal("Sin conexión con el servidor (${e.javaClass.simpleName})")
        } finally {
            con?.disconnect()
        }
    }

    fun interpretar(codigo: Int, cuerpo: String): ResultadoEnvio {
        val resumen = cuerpo.replace(Regex("\\s+"), " ").take(160)
        return when {
            codigo == 200 || codigo == 201 -> {
                val id = Regex("\"id\"\\s*:\\s*(\\d+)").find(cuerpo)?.groupValues?.get(1)?.toLongOrNull()
                ResultadoEnvio.Ok(id)
            }
            codigo == 401 || codigo == 403 -> ResultadoEnvio.ErrorDefinitivo("Clave AIS no válida ($codigo). Revisa Ajustes")
            codigo == 413 -> ResultadoEnvio.ErrorDefinitivo("La práctica es demasiado grande para el servidor (413)")
            codigo in 400..499 -> ResultadoEnvio.ErrorDefinitivo("El servidor rechazó la práctica ($codigo): $resumen")
            else -> ResultadoEnvio.ErrorTemporal("Error del servidor ($codigo)")
        }
    }

    private sealed class Contenido {
        abstract val largo: Long
        class DeFichero(val f: File) : Contenido() {
            override val largo: Long get() = f.length()
        }
        class DeBytes(val b: ByteArray) : Contenido() {
            override val largo: Long get() = b.size.toLong()
        }
    }

    private fun cabecera(limite: String, campo: String, nombre: String?, tipo: String): ByteArray {
        val disp = if (nombre != null) "form-data; name=\"$campo\"; filename=\"$nombre\"" else "form-data; name=\"$campo\""
        return ("--$limite\r\nContent-Disposition: $disp\r\nContent-Type: $tipo\r\n\r\n").toByteArray(Charsets.UTF_8)
    }
}

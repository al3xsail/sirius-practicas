package es.reservanautica.sirius

import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/**
 * Núcleo de la app: guarda todo lo que llega del AIS, lleva la posición del barco,
 * los barcos de alrededor y detecta / cierra las prácticas.
 * Todos los métodos se llaman desde un único hilo.
 */
class Registro(
    private val base: File,
    private val config: () -> Config,
    private val guardarActiva: (String?) -> Unit,
) {
    companion object {
        const val NUDOS_MOVIMIENTO = 1.5
        const val MS_MOVIMIENTO_PARA_INICIAR = 60_000L
        const val MS_PARADO_PARA_TERMINAR = 20 * 60_000L
        const val MS_MARGEN = 2 * 60_000L
        const val MS_SIN_MOVER_MAX = 3 * 3600_000L
        const val MINUTOS_MINIMOS_AUTO = 10
        const val MILLAS_MINIMAS_AUTO = 0.3
        const val DIAS_BRUTO = 90L
        const val MS_BARCO_CADUCA = 15 * 60_000L

        private val FMT_LINEA = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT)
            .withZone(ZoneOffset.UTC)
        private val FMT_DIA = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT).withZone(ZoneOffset.UTC)
        private val FMT_CLAVE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT)
            .withZone(ZoneOffset.UTC)

        fun iso(t: Long): String = Instant.ofEpochMilli(t).truncatedTo(ChronoUnit.SECONDS).toString()
    }

    private val dirBruto = File(base, "bruto").apply { mkdirs() }
    private val dirRuta = File(base, "ruta").apply { mkdirs() }
    val dirPracticas = File(base, "practicas").apply { mkdirs() }

    private val decodificador = DecodificadorAis()
    private var escritorBruto: BufferedWriter? = null
    private var diaBruto = ""
    private var ultimoSegundoRuta = -1L
    private var ultimoVdo = 0L

    var propio: Fix? = null
        private set
    val barcos = HashMap<Long, Barco>()
    private val nombres = HashMap<Long, String>()
    var activa: PracticaActiva? = null
        private set
    val rutaActiva = ArrayList<Fix>()
    private var movimientoDesde: Long? = null
    private val tiemposFrases = ArrayDeque<Long>()

    // ------------------------------------------------------------------ entrada

    fun linea(texto: String, ahora: Long) {
        val frase = texto.trim()
        if (frase.length > 120 || !Nmea.checksumOk(frase)) return
        escribirBruto(frase, ahora)
        tiemposFrases.addLast(ahora)
        while (tiemposFrases.isNotEmpty() && ahora - tiemposFrases.first() > 60_000) tiemposFrases.removeFirst()

        if (frase[0] == '!') {
            for (m in decodificador.procesar(frase)) {
                when (m) {
                    is MensajeAis.Posicion -> posicionAis(m, ahora)
                    is MensajeAis.Nombre -> {
                        nombres[m.mmsi] = m.nombre
                        barcos[m.mmsi]?.let { barcos[m.mmsi] = it.copy(nombre = m.nombre) }
                    }
                }
            }
        } else if (frase.length > 6 && frase.substring(3, 6) == "RMC" && ahora - ultimoVdo > 30_000) {
            Nmea.rmc(frase)?.let { nuevaPosicion(Fix(ahora, it.lat, it.lon, it.sog, it.cog), "RMC") }
        }
    }

    val frasesMinuto: Int get() = tiemposFrases.size

    private fun posicionAis(m: MensajeAis.Posicion, ahora: Long) {
        val esPropio = m.propio || m.mmsi.toString() == config().mmsi
        if (esPropio) {
            ultimoVdo = ahora
            nuevaPosicion(Fix(ahora, m.lat, m.lon, m.sog ?: 0.0, m.cog), "AIVDO")
        } else {
            barcos[m.mmsi] = Barco(m.mmsi, nombres[m.mmsi], m.lat, m.lon, m.sog, m.cog, m.rumboProa, ahora)
        }
    }

    private fun nuevaPosicion(f: Fix, fuente: String) {
        val anterior = propio
        propio = f
        val segundo = f.t / 1000
        if (segundo != ultimoSegundoRuta) {
            ultimoSegundoRuta = segundo
            escribirRuta(f, fuente)
        }
        val a = activa ?: return
        rutaActiva.add(f)
        var millas = a.millas
        if (anterior != null && (f.sog >= 0.5 || anterior.sog >= 0.5)) {
            millas += Nmea.millas(anterior.lat, anterior.lon, f.lat, f.lon)
        }
        activa = a.copy(
            millas = millas,
            vmax = maxOf(a.vmax, f.sog),
            ultimoMovimiento = if (f.sog >= NUDOS_MOVIMIENTO) f.t else a.ultimoMovimiento,
        )
    }

    // ------------------------------------------------------------------ ficheros

    private fun escribirBruto(frase: String, ahora: Long) {
        val dia = FMT_DIA.format(Instant.ofEpochMilli(ahora))
        if (dia != diaBruto || escritorBruto == null) {
            escritorBruto?.close()
            diaBruto = dia
            escritorBruto = BufferedWriter(
                OutputStreamWriter(FileOutputStream(File(dirBruto, "$dia.nmea"), true), Charsets.US_ASCII)
            )
        }
        escritorBruto?.apply {
            write(FMT_LINEA.format(Instant.ofEpochMilli(ahora)))
            write("\t")
            write(frase)
            write("\n")
            flush()
        }
    }

    private fun escribirRuta(f: Fix, fuente: String) {
        val fichero = File(dirRuta, FMT_DIA.format(Instant.ofEpochMilli(f.t)) + ".csv")
        val nuevo = !fichero.exists()
        fichero.appendText(
            (if (nuevo) "utc,lat,lon,sog,cog,fuente\n" else "") +
                "${f.t},${f.lat},${f.lon},${f.sog},${f.cog ?: ""},$fuente\n",
            Charsets.US_ASCII,
        )
    }

    fun cerrar() {
        escritorBruto?.close()
        escritorBruto = null
    }

    // ------------------------------------------------------------------ prácticas

    fun restaurarActiva(json: String?) {
        if (json.isNullOrBlank()) return
        try {
            val o = JSONObject(json)
            val a = PracticaActiva(
                uid = o.getString("uid"),
                inicio = o.getLong("inicio"),
                auto = o.optBoolean("auto", false),
                patron = o.optString("patron", ""),
                ultimoMovimiento = if (o.has("ultimoMovimiento")) o.getLong("ultimoMovimiento") else null,
                millas = 0.0,
                vmax = 0.0,
            )
            val pts = leerRuta(a.inicio, Long.MAX_VALUE)
            rutaActiva.clear()
            rutaActiva.addAll(pts)
            val (millas, vmax) = calcular(pts)
            activa = a.copy(millas = millas, vmax = vmax)
        } catch (e: Exception) {
            activa = null
        }
    }

    private fun persistirActiva() {
        val a = activa
        if (a == null) {
            guardarActiva(null)
            return
        }
        val o = JSONObject()
            .put("uid", a.uid)
            .put("inicio", a.inicio)
            .put("auto", a.auto)
            .put("patron", a.patron)
        a.ultimoMovimiento?.let { o.put("ultimoMovimiento", it) }
        guardarActiva(o.toString())
    }

    fun iniciar(ahora: Long, patron: String, auto: Boolean, inicio: Long = ahora) {
        if (activa != null) return
        rutaActiva.clear()
        rutaActiva.addAll(leerRuta(inicio, ahora))
        val (millas, vmax) = calcular(rutaActiva)
        activa = PracticaActiva(
            uid = UUID.randomUUID().toString(),
            inicio = inicio,
            auto = auto,
            patron = patron,
            ultimoMovimiento = rutaActiva.lastOrNull { it.sog >= NUDOS_MOVIMIENTO }?.t,
            millas = millas,
            vmax = vmax,
        )
        movimientoDesde = null
        persistirActiva()
    }

    /** Se llama cada pocos segundos: inicio y fin automáticos. Devuelve la práctica cerrada, si la hay. */
    fun revisar(ahora: Long, patron: String): Practica? {
        val f = propio?.takeIf { ahora - it.t < 60_000 }
        barcos.entries.removeAll { ahora - it.value.visto > MS_BARCO_CADUCA }

        val a = activa
        if (a == null) {
            if (f != null && f.sog >= NUDOS_MOVIMIENTO) {
                val desde = movimientoDesde ?: f.t.also { movimientoDesde = it }
                if (ahora - desde >= MS_MOVIMIENTO_PARA_INICIAR) {
                    iniciar(ahora, patron, auto = true, inicio = desde - MS_MARGEN)
                }
            } else {
                movimientoDesde = null
            }
            return null
        }
        persistirActiva()
        val ultimo = a.ultimoMovimiento
        if (ultimo != null && ahora - ultimo > MS_PARADO_PARA_TERMINAR) {
            return terminar(ultimo + MS_MARGEN, ahora)
        }
        if (ultimo == null && ahora - a.inicio > MS_SIN_MOVER_MAX) {
            return terminar(ahora, ahora)
        }
        return null
    }

    /** Cierra la práctica: genera bruto.nmea, ruta.gpx y resumen.json y la deja en cola. */
    fun terminar(fin: Long, ahora: Long): Practica? {
        val a = activa ?: return null
        activa = null
        rutaActiva.clear()
        persistirActiva()
        escritorBruto?.flush()

        val pts = leerRuta(a.inicio, fin)
        val (millas, vmax) = calcular(pts)
        val duracionMin = (fin - a.inicio) / 60_000
        if (a.auto && (duracionMin < MINUTOS_MINIMOS_AUTO || millas < MILLAS_MINIMAS_AUTO)) {
            return null // maniobra en el puerto, no es una práctica
        }

        val dir = File(dirPracticas, a.uid).apply { mkdirs() }
        val bruto = File(dir, "bruto.nmea")
        val ruta = File(dir, "ruta.gpx")
        copiarBruto(a.inicio, fin, bruto)
        escribirGpx(ruta, pts, a.uid)

        val c = config()
        val resumen = JSONObject()
            .put("barco", c.barco)
            .put("mmsi", c.mmsi)
            .put("inicio", iso(a.inicio))
            .put("fin", iso(fin))
            .put("millas", Math.round(millas * 100) / 100.0)
            .put("vel_max", Math.round(vmax * 10) / 10.0)
            .put("puerto", c.puerto)
            .put("patron", a.patron)
            .put("uid", a.uid)
            .put("sha256_bruto", sha256(bruto))
            .put("sha256_ruta", sha256(ruta))
            .put("deteccion", if (a.auto) "automatica" else "manual")
            .put("puntos_ruta", pts.size)
        File(dir, "resumen.json").writeText(resumen.toString(2), Charsets.UTF_8)

        val p = Practica(
            uid = a.uid, inicio = a.inicio, fin = fin, millas = millas, vmax = vmax, auto = a.auto,
            estado = "pendiente", idServidor = null, mensaje = null, intentos = 0,
            proximoIntento = ahora, enviadaEn = null, reintentoManual = false,
        )
        guardarEstado(p)
        return p
    }

    private fun calcular(pts: List<Fix>): Pair<Double, Double> {
        var millas = 0.0
        var vmax = 0.0
        for (i in 1 until pts.size) {
            val x = pts[i - 1]
            val y = pts[i]
            if (x.sog >= 0.5 || y.sog >= 0.5) millas += Nmea.millas(x.lat, x.lon, y.lat, y.lon)
            vmax = maxOf(vmax, y.sog)
        }
        return millas to vmax
    }

    private fun dias(desde: Long, hasta: Long): List<String> {
        val res = ArrayList<String>()
        var t = desde - desde % 86_400_000L
        val fin = minOf(hasta, System.currentTimeMillis() + 86_400_000L)
        while (t <= fin) {
            res.add(FMT_DIA.format(Instant.ofEpochMilli(t)))
            t += 86_400_000L
        }
        return res
    }

    fun leerRuta(desde: Long, hasta: Long): List<Fix> {
        val todos = ArrayList<Pair<Fix, String>>()
        for (d in dias(desde, hasta)) {
            val f = File(dirRuta, "$d.csv")
            if (!f.exists()) continue
            f.forEachLine(Charsets.US_ASCII) { l ->
                val c = l.split(',')
                if (c.size >= 6 && c[0] != "utc") {
                    val t = c[0].toLongOrNull() ?: return@forEachLine
                    if (t in desde..hasta) {
                        todos.add(
                            Fix(t, c[1].toDouble(), c[2].toDouble(), c[3].toDoubleOrNull() ?: 0.0, c[4].toDoubleOrNull()) to c[5]
                        )
                    }
                }
            }
        }
        todos.sortBy { it.first.t }
        // Si en ese tramo hay posiciones del propio AIS, se usan solo esas
        val vdo = todos.filter { it.second == "AIVDO" }
        return (if (vdo.isNotEmpty()) vdo else todos).map { it.first }
    }

    private fun copiarBruto(desde: Long, hasta: Long, destino: File) {
        val a = FMT_CLAVE.format(Instant.ofEpochMilli(desde))
        val b = FMT_CLAVE.format(Instant.ofEpochMilli(hasta))
        destino.bufferedWriter(Charsets.US_ASCII).use { out ->
            for (d in dias(desde, hasta)) {
                val f = File(dirBruto, "$d.nmea")
                if (!f.exists()) continue
                f.forEachLine(Charsets.US_ASCII) { l ->
                    if (l.length > 19) {
                        val clave = l.substring(0, 19)
                        if (clave >= a && clave <= b) {
                            out.write(l)
                            out.write("\n")
                        }
                    }
                }
            }
        }
    }

    private fun escribirGpx(f: File, pts: List<Fix>, nombre: String) {
        f.bufferedWriter(Charsets.UTF_8).use { w ->
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
            w.write("<gpx version=\"1.1\" creator=\"Sirius Practicas\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
            w.write("<trk><name>${config().barco} $nombre</name><trkseg>\n")
            for (p in pts) {
                w.write("<trkpt lat=\"${p.lat}\" lon=\"${p.lon}\"><time>${iso(p.t)}</time></trkpt>\n")
            }
            w.write("</trkseg></trk>\n</gpx>\n")
        }
    }

    // ------------------------------------------------------------------ cola

    fun guardarEstado(p: Practica) {
        val o = JSONObject()
            .put("uid", p.uid).put("inicio", p.inicio).put("fin", p.fin)
            .put("millas", p.millas).put("vmax", p.vmax).put("auto", p.auto)
            .put("estado", p.estado).put("intentos", p.intentos)
            .put("proximoIntento", p.proximoIntento).put("reintentoManual", p.reintentoManual)
        p.idServidor?.let { o.put("idServidor", it) }
        p.mensaje?.let { o.put("mensaje", it) }
        p.enviadaEn?.let { o.put("enviadaEn", it) }
        File(File(dirPracticas, p.uid).apply { mkdirs() }, "estado.json").writeText(o.toString(), Charsets.UTF_8)
    }

    fun practicas(): List<Practica> {
        val res = ArrayList<Practica>()
        dirPracticas.listFiles()?.forEach { d ->
            val f = File(d, "estado.json")
            if (!f.exists()) return@forEach
            try {
                val o = JSONObject(f.readText(Charsets.UTF_8))
                res.add(
                    Practica(
                        uid = o.getString("uid"),
                        inicio = o.getLong("inicio"),
                        fin = o.getLong("fin"),
                        millas = o.optDouble("millas", 0.0),
                        vmax = o.optDouble("vmax", 0.0),
                        auto = o.optBoolean("auto", false),
                        estado = o.optString("estado", "pendiente"),
                        idServidor = if (o.has("idServidor")) o.getLong("idServidor") else null,
                        mensaje = if (o.has("mensaje")) o.getString("mensaje") else null,
                        intentos = o.optInt("intentos", 0),
                        proximoIntento = o.optLong("proximoIntento", 0),
                        enviadaEn = if (o.has("enviadaEn")) o.getLong("enviadaEn") else null,
                        reintentoManual = o.optBoolean("reintentoManual", false),
                    )
                )
            } catch (_: Exception) {
            }
        }
        return res.sortedByDescending { it.inicio }
    }

    /** Borra los ficheros en bruto diarios antiguos (las prácticas se conservan). */
    fun limpiar(ahora: Long) {
        val limite = FMT_DIA.format(Instant.ofEpochMilli(ahora - DIAS_BRUTO * 86_400_000L))
        listOf(dirBruto, dirRuta).forEach { dir ->
            dir.listFiles()?.forEach { f -> if (f.name.take(10) < limite) f.delete() }
        }
    }
}

fun sha256(f: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { inp ->
        val buf = ByteArray(65536)
        while (true) {
            val n = inp.read(buf)
            if (n <= 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

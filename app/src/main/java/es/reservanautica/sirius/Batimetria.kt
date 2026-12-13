package es.reservanautica.sirius

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import org.json.JSONArray
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import java.io.DataInputStream
import kotlin.math.floor

/**
 * Batimetría EMODnet (UE, CC BY 4.0) de Cullera y alrededores:
 * isobatas vectoriales y rejilla de profundidad (1/16 de minuto, unos 115 m).
 */
class Batimetria private constructor(
    val isobatas: List<Isobata>,
    private val ancho: Int,
    private val alto: Int,
    private val lon0: Double,
    private val lat0: Double,
    private val paso: Double,
    private val dm: ShortArray,
) {
    class Isobata(val metros: Int, val lat: DoubleArray, val lon: DoubleArray)

    /** Profundidad aproximada en metros (positiva = agua). null fuera de la zona o en tierra. */
    fun profundidad(lat: Double, lon: Double): Double? {
        val x = (lon - lon0) / paso - 0.5
        val y = (lat0 - lat) / paso - 0.5
        if (x < 0 || y < 0 || x >= ancho - 1 || y >= alto - 1) return null
        val i = floor(x).toInt()
        val j = floor(y).toInt()
        val fx = x - i
        val fy = y - j
        fun v(c: Int, f: Int) = dm[f * ancho + c] / 10.0
        val p = v(i, j) * (1 - fx) * (1 - fy) + v(i + 1, j) * fx * (1 - fy) +
            v(i, j + 1) * (1 - fx) * fy + v(i + 1, j + 1) * fx * fy
        return if (p > 0.3) p else null
    }

    companion object {
        fun cargar(ctx: Context): Batimetria? = try {
            val lineas = ArrayList<Isobata>()
            val arr = JSONArray(ctx.assets.open("isobatas.json").bufferedReader().use { it.readText() })
            for (k in 0 until arr.length()) {
                val o = arr.getJSONObject(k)
                val p = o.getJSONArray("p")
                val la = DoubleArray(p.length())
                val lo = DoubleArray(p.length())
                for (n in 0 until p.length()) {
                    val q = p.getJSONArray(n)
                    la[n] = q.getDouble(0)
                    lo[n] = q.getDouble(1)
                }
                lineas.add(Isobata(o.getInt("z"), la, lo))
            }
            DataInputStream(ctx.assets.open("profundidad.bin").buffered()).use { d ->
                val w = d.readInt()
                val h = d.readInt()
                val lon0 = d.readDouble()
                val lat0 = d.readDouble()
                val paso = d.readDouble()
                val dm = ShortArray(w * h)
                for (n in dm.indices) dm[n] = d.readShort()
                Batimetria(lineas, w, h, lon0, lat0, paso, dm)
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** Dibuja las isobatas con su cota, al estilo de una carta náutica. */
class IsobatasOverlay(private val b: Batimetria, private val densidad: Float) : Overlay() {
    private val linea = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val cota = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11f * densidad
        textAlign = Paint.Align.CENTER
    }
    private val fondo = Paint().apply { color = Color.argb(200, 255, 255, 255) }
    private val p = Point()
    private val geo = GeoPoint(0.0, 0.0)

    override fun draw(c: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val pj = mapView.projection
        val zoom = mapView.zoomLevelDouble
        for (iso in b.isobatas) {
            if (zoom < 11 && iso.metros < 20) continue
            estilo(iso.metros)
            val path = Path()
            for (n in iso.lat.indices) {
                geo.setCoords(iso.lat[n], iso.lon[n])
                pj.toPixels(geo, p)
                if (n == 0) path.moveTo(p.x.toFloat(), p.y.toFloat()) else path.lineTo(p.x.toFloat(), p.y.toFloat())
            }
            c.drawPath(path, linea)
            // cota cada ~25 puntos de la línea
            if (zoom >= 11) {
                var n = iso.lat.size / 2
                val pasoEtiqueta = maxOf(25, iso.lat.size / 3)
                while (n < iso.lat.size) {
                    geo.setCoords(iso.lat[n], iso.lon[n])
                    pj.toPixels(geo, p)
                    val t = iso.metros.toString()
                    val w = cota.measureText(t) / 2 + 3
                    c.drawRect(p.x - w, p.y - cota.textSize, p.x + w, p.y + 4f, fondo)
                    c.drawText(t, p.x.toFloat(), p.y.toFloat(), cota)
                    n += pasoEtiqueta
                }
            }
        }
    }

    private fun estilo(m: Int) {
        val (color, grosor, discontinua) = when {
            m <= 2 -> Triple(Color.parseColor("#A32D2D"), 2.0f, true)
            m <= 5 -> Triple(Color.parseColor("#D85A30"), 2.0f, false)
            m <= 10 -> Triple(Color.parseColor("#0C447C"), 1.6f, false)
            m <= 20 -> Triple(Color.parseColor("#185FA5"), 1.3f, false)
            else -> Triple(Color.parseColor("#5F5E5A"), 1.0f, false)
        }
        linea.color = color
        linea.strokeWidth = grosor * densidad
        linea.pathEffect = if (discontinua) DashPathEffect(floatArrayOf(8f * densidad, 5f * densidad), 0f) else null
        cota.color = color
    }
}

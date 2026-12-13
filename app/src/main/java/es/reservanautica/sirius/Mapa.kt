package es.reservanautica.sirius

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File
import kotlin.math.cos

object Mapa {
    fun configurar(ctx: Context) {
        val c = Configuration.getInstance()
        c.userAgentValue = "SiriusPracticas/1.0 (" + ctx.packageName + ")"
        c.osmdroidBasePath = File(ctx.filesDir, "osmdroid")
        c.osmdroidTileCache = File(ctx.cacheDir, "teselas")
        c.tileFileSystemCacheMaxBytes = 600L * 1024 * 1024
        c.tileFileSystemCacheTrimBytes = 500L * 1024 * 1024
    }

    fun crear(ctx: Context): Triple<MapView, BarcosOverlay, Polyline> {
        val mapa = MapView(ctx)
        mapa.setTileSource(TileSourceFactory.MAPNIK)
        mapa.setMultiTouchControls(true)
        mapa.controller.setZoom(14.0)
        mapa.controller.setCenter(GeoPoint(39.1573, -0.2517)) // Cullera
        mapa.setMinZoomLevel(5.0)
        mapa.setMaxZoomLevel(18.0)

        // Marcas náuticas de OpenSeaMap encima del mapa
        val marcas = XYTileSource(
            "OpenSeaMap", 6, 18, 256, ".png", arrayOf("https://tiles.openseamap.org/seamark/"),
        )
        val proveedor = MapTileProviderBasic(ctx.applicationContext, marcas)
        val capaMarcas = TilesOverlay(proveedor, ctx.applicationContext)
        capaMarcas.setLoadingBackgroundColor(Color.TRANSPARENT)
        capaMarcas.setLoadingLineColor(Color.TRANSPARENT)
        mapa.overlays.add(capaMarcas)

        val ruta = Polyline(mapa).apply {
            outlinePaint.color = Color.parseColor("#185FA5")
            outlinePaint.strokeWidth = 6f
        }
        mapa.overlays.add(ruta)

        val barcos = BarcosOverlay(ctx.resources.displayMetrics.density)
        mapa.overlays.add(barcos)
        return Triple(mapa, barcos, ruta)
    }
}

/** Dibuja el propio barco y los barcos AIS con su rumbo y vector de 6 minutos. */
class BarcosOverlay(private val densidad: Float) : Overlay() {
    var propio: Fix? = null
    var nombrePropio: String = "Sirius"
    var barcos: List<Barco> = emptyList()

    private val relleno = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borde = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * densidad
        color = Color.parseColor("#2C2C2A")
    }
    private val vector = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * densidad
    }
    private val texto = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * densidad
        color = Color.parseColor("#2C2C2A")
    }
    private val fondoTexto = Paint().apply { color = Color.argb(190, 255, 255, 255) }
    private val p = Point()
    private val q = Point()

    override fun draw(c: Canvas, mapView: MapView, shadow: Boolean) {
        if (shadow) return
        val pj = mapView.projection
        val ahora = System.currentTimeMillis()
        for (b in barcos) {
            val viejo = ahora - b.visto > 6 * 60_000
            val color = if (viejo) Color.parseColor("#B4B2A9") else Color.parseColor("#1D9E75")
            pj.toPixels(GeoPoint(b.lat, b.lon), p)
            val rumbo = b.rumboProa?.toDouble() ?: b.cog ?: 0.0
            dibujarVector(c, mapView, b.lat, b.lon, b.sog, b.cog, color)
            dibujarBarco(c, rumbo, color, 9f * densidad)
            etiqueta(c, b.nombre ?: b.mmsi.toString(), b.sog)
        }
        propio?.let { f ->
            pj.toPixels(GeoPoint(f.lat, f.lon), p)
            dibujarVector(c, mapView, f.lat, f.lon, f.sog, f.cog, Color.parseColor("#185FA5"))
            dibujarBarco(c, f.cog ?: 0.0, Color.parseColor("#185FA5"), 13f * densidad)
            etiqueta(c, nombrePropio, f.sog)
        }
    }

    private fun dibujarBarco(c: Canvas, rumbo: Double, color: Int, tam: Float) {
        val forma = Path().apply {
            moveTo(0f, -tam)
            lineTo(tam * 0.6f, tam)
            lineTo(0f, tam * 0.55f)
            lineTo(-tam * 0.6f, tam)
            close()
        }
        c.save()
        c.translate(p.x.toFloat(), p.y.toFloat())
        c.rotate(rumbo.toFloat())
        relleno.color = color
        c.drawPath(forma, relleno)
        c.drawPath(forma, borde)
        c.restore()
    }

    private fun dibujarVector(c: Canvas, mv: MapView, lat: Double, lon: Double, sog: Double?, cog: Double?, color: Int) {
        if (sog == null || cog == null || sog < 0.5) return
        val d = sog * 0.1 // millas en 6 minutos
        val lat2 = lat + d * cos(Math.toRadians(cog)) / 60.0
        val lon2 = lon + d * kotlin.math.sin(Math.toRadians(cog)) / 60.0 / cos(Math.toRadians(lat))
        mv.projection.toPixels(GeoPoint(lat2, lon2), q)
        vector.color = color
        c.drawLine(p.x.toFloat(), p.y.toFloat(), q.x.toFloat(), q.y.toFloat(), vector)
    }

    private fun etiqueta(c: Canvas, nombre: String, sog: Double?) {
        val t = if (sog != null) "$nombre  %.1f kn".format(sog) else nombre
        val x = p.x + 14f * densidad
        val y = p.y + 4f * densidad
        val ancho = texto.measureText(t)
        c.drawRect(x - 3, y - texto.textSize, x + ancho + 3, y + 4, fondoTexto)
        c.drawText(t, x, y, texto)
    }
}

package es.reservanautica.sirius

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.view.MotionEvent
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.cachemanager.CacheManager
import org.osmdroid.util.BoundingBox
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.modules.OfflineTileProvider
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.tileprovider.tilesource.XYTileSource
import org.osmdroid.tileprovider.util.SimpleRegisterReceiver
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Overlay
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.io.File
import kotlin.math.cos
import kotlin.math.hypot

class PartesMapa(
    val mapa: MapView,
    val barcos: BarcosOverlay,
    val ruta: Polyline,
    val carta: TilesOverlay?,
    val isobatas: IsobatasOverlay?,
)

/** 0 = batimetría EMODnet (UE), 1 = carta 475 del IHM, 2 = mapa de calles OSM. */
enum class ModoMapa(val texto: String) {
    BATIMETRIA("Batimetría UE"),
    CARTA("Carta"),
    CALLES("Mapa de calles");

    fun siguiente(): ModoMapa = entries[(ordinal + 1) % entries.size]
}

object Mapa {
    private const val CARTA = "carta_cullera.mbtiles"

    /** Batimetría oficial de la UE (EMODnet, licencia CC BY 4.0), con tierra. */
    val EMODNET = XYTileSource(
        "EMODnet", 3, 15, 256, ".png",
        arrayOf("https://tiles.emodnet-bathymetry.eu/latest/mean_atlas_land/web_mercator/"),
        "© EMODnet Bathymetry Consortium",
    )

    /** Zona que se guarda para navegar sin internet (Cullera y alrededores). */
    val ZONA = BoundingBox(39.35, 0.50, 38.80, -0.45)

    fun aplicarModo(p: PartesMapa, modo: ModoMapa) {
        val base = if (modo == ModoMapa.CALLES) TileSourceFactory.MAPNIK else EMODNET
        if (p.mapa.tileProvider.tileSource.name() != base.name()) p.mapa.setTileSource(base)
        p.carta?.isEnabled = modo == ModoMapa.CARTA
        p.isobatas?.isEnabled = modo != ModoMapa.CARTA
    }

    /** Descarga la batimetría y las marcas de la zona hasta zoom 14 para usarla sin internet. */
    fun descargarZona(ctx: Context, p: PartesMapa, alTerminar: (Boolean) -> Unit) {
        val anterior = p.mapa.tileProvider.tileSource
        p.mapa.setTileSource(EMODNET)
        CacheManager(p.mapa).downloadAreaAsync(ctx, ZONA, 8, 14, object : CacheManager.CacheManagerCallback {
            override fun onTaskComplete() {
                p.mapa.setTileSource(anterior)
                alTerminar(true)
            }
            override fun onTaskFailed(errors: Int) {
                p.mapa.setTileSource(anterior)
                alTerminar(errors == 0)
            }
            override fun updateProgress(progress: Int, currentZoomLevel: Int, zoomMin: Int, zoomMax: Int) {}
            override fun downloadStarted() {}
            override fun setPossibleTilesInArea(total: Int) {}
        })
    }

    fun configurar(ctx: Context) {
        val c = Configuration.getInstance()
        c.userAgentValue = "SiriusPracticas/1.0 (" + ctx.packageName + ")"
        c.osmdroidBasePath = File(ctx.filesDir, "osmdroid")
        c.osmdroidTileCache = File(ctx.cacheDir, "teselas")
        c.tileFileSystemCacheMaxBytes = 600L * 1024 * 1024
        c.tileFileSystemCacheTrimBytes = 500L * 1024 * 1024
    }

    /** Copia la carta de Cullera (teselas MBTiles) de la app a la memoria de la tablet la primera vez. */
    fun prepararCarta(ctx: Context): File? = try {
        File(ctx.filesDir, "carta475.mbtiles").delete() // carta escaneada antigua
        val destino = File(ctx.filesDir, CARTA)
        val largo = ctx.assets.openFd(CARTA).use { it.length }
        if (!destino.exists() || destino.length() != largo) {
            ctx.assets.open(CARTA).use { inp -> destino.outputStream().use { inp.copyTo(it) } }
        }
        destino
    } catch (e: Exception) {
        null
    }

    fun crear(ctx: Context, batimetria: Batimetria?, alTocarBarco: (Long?) -> Unit): PartesMapa {
        val app = ctx.applicationContext
        val mapa = MapView(ctx)
        mapa.setTileSource(EMODNET)
        mapa.setMultiTouchControls(true)
        mapa.controller.setZoom(14.0)
        mapa.controller.setCenter(GeoPoint(39.1573, -0.2517)) // Cullera
        mapa.setMinZoomLevel(5.0)
        mapa.setMaxZoomLevel(16.0)

        // Marcas náuticas de OpenSeaMap (se ven fuera de la carta)
        val marcas = XYTileSource("OpenSeaMap", 6, 18, 256, ".png", arrayOf("https://tiles.openseamap.org/seamark/"))
        val capaMarcas = TilesOverlay(MapTileProviderBasic(app, marcas), app)
        capaMarcas.setLoadingBackgroundColor(Color.TRANSPARENT)
        capaMarcas.setLoadingLineColor(Color.TRANSPARENT)
        mapa.overlays.add(capaMarcas)

        // Carta vectorial de Cullera georreferenciada, sin conexión
        val carta = prepararCarta(ctx)?.let { f ->
            val proveedor = OfflineTileProvider(SimpleRegisterReceiver(app), arrayOf(f))
            proveedor.setTileSource(XYTileSource("cartaCullera", 10, 16, 256, ".webp", arrayOf()))
            TilesOverlay(proveedor, app).apply {
                setLoadingBackgroundColor(Color.TRANSPARENT)
                setLoadingLineColor(Color.TRANSPARENT)
            }
        }
        carta?.let { mapa.overlays.add(it) }

        // Isobatas vectoriales calculadas de la batimetría EMODnet
        val isobatas = batimetria?.let { IsobatasOverlay(it, ctx.resources.displayMetrics.density) }
        isobatas?.let { mapa.overlays.add(it) }

        val ruta = Polyline(mapa).apply {
            outlinePaint.color = Color.parseColor("#185FA5")
            outlinePaint.strokeWidth = 6f
        }
        mapa.overlays.add(ruta)

        val barcos = BarcosOverlay(ctx.resources.displayMetrics.density, alTocarBarco)
        mapa.overlays.add(barcos)
        return PartesMapa(mapa, barcos, ruta, carta, isobatas)
    }
}

/** Dibuja el propio barco y los barcos AIS con su rumbo y vector de 6 minutos. Al tocar uno, lo selecciona. */
class BarcosOverlay(private val densidad: Float, private val alTocar: (Long?) -> Unit) : Overlay() {
    var propio: Fix? = null
    var nombrePropio: String = "Sirius"
    var barcos: List<Barco> = emptyList()
    var seleccionado: Long? = null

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
    private val anillo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * densidad
        color = Color.parseColor("#D85A30")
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
            if (b.mmsi == seleccionado) c.drawCircle(p.x.toFloat(), p.y.toFloat(), 20f * densidad, anillo)
            etiqueta(c, b.nombre ?: b.mmsi.toString(), b.sog)
        }
        propio?.let { f ->
            pj.toPixels(GeoPoint(f.lat, f.lon), p)
            dibujarVector(c, mapView, f.lat, f.lon, f.sog, f.cog, Color.parseColor("#185FA5"))
            dibujarBarco(c, f.cog ?: 0.0, Color.parseColor("#185FA5"), 13f * densidad)
            etiqueta(c, nombrePropio, f.sog)
        }
    }

    override fun onSingleTapConfirmed(e: MotionEvent, mapView: MapView): Boolean {
        val pj = mapView.projection
        var mejor: Long? = null
        var dist = 32f * densidad
        for (b in barcos) {
            pj.toPixels(GeoPoint(b.lat, b.lon), p)
            val d = hypot(p.x - e.x, p.y - e.y)
            if (d < dist) {
                dist = d
                mejor = b.mmsi
            }
        }
        alTocar(mejor)
        return mejor != null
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

package es.reservanautica.sirius

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors

/**
 * Servicio en primer plano: siempre conectado al Elfin, grabando, y enviando
 * las prácticas a ReservaNáutica cuando hay internet.
 */
class RegistroService : Service() {

    companion object {
        const val ACCION_INICIAR = "iniciar"
        const val ACCION_TERMINAR = "terminar"
        const val ACCION_ENVIAR = "enviar"
        const val ACCION_AJUSTES = "ajustes"
        private const val CANAL = "registro"
        private const val ID_NOTIF = 1

        fun ordenar(ctx: Context, accion: String? = null) {
            val i = Intent(ctx, RegistroService::class.java)
            if (accion != null) i.action = accion
            ContextCompat.startForegroundService(ctx, i)
        }
    }

    private val hilo = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val alcance = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var registro: Registro
    private lateinit var cm: ConnectivityManager
    @Volatile private var redWifi: Network? = null
    @Volatile private var redMovil: Network? = null
    @Volatile private var socket: Socket? = null
    @Volatile private var conectado = false
    private val ultimas = ArrayDeque<String>()
    @Volatile private var bytesRecibidos = 0L
    @Volatile private var enviando = false
    @Volatile private var practicasCache: List<Practica> = emptyList()
    private var bloqueo: PowerManager.WakeLock? = null
    private val callbacks = ArrayList<ConnectivityManager.NetworkCallback>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Ajustes.cargar(this)
        crearCanal()
        empezarPrimerPlano("Arrancando…")
        cm = getSystemService(ConnectivityManager::class.java)
        registro = Registro(filesDir, { Ajustes.config.value }, { Ajustes.guardarActiva(this, it) })
        registro.restaurarActiva(Ajustes.leerActiva(this))
        refrescarPracticas()
        bloqueo = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sirius:registro").apply { acquire() }
        pedirRedes()
        alcance.launch { bucleElfin() }
        alcance.launch { bucleRevision() }
        alcance.launch { bucleEnvio() }
        alcance.launch { withContext(hilo) { registro.limpiar(System.currentTimeMillis()) } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        empezarPrimerPlano(textoNotificacion())
        when (intent?.action) {
            ACCION_INICIAR -> alcance.launch(hilo) {
                registro.iniciar(System.currentTimeMillis(), Ajustes.config.value.patronActual, auto = false)
                publicar()
            }
            ACCION_TERMINAR -> alcance.launch(hilo) {
                val ahora = System.currentTimeMillis()
                registro.terminar(ahora, ahora)
                refrescarPracticas()
                publicar()
                alcance.launch { enviarPendientes(forzar = true) }
            }
            ACCION_ENVIAR -> alcance.launch { enviarPendientes(forzar = true) }
            ACCION_AJUSTES -> alcance.launch {
                Ajustes.cargar(this@RegistroService)
                socket?.close() // reconecta con la IP / puerto nuevos
                enviarPendientes(forzar = true)
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        alcance.cancel()
        socket?.close()
        callbacks.forEach { runCatching { cm.unregisterNetworkCallback(it) } }
        registro.cerrar()
        bloqueo?.let { if (it.isHeld) it.release() }
        hilo.close()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ redes

    /** WiFi del Elfin (sin internet) para el AIS y datos móviles para enviar. */
    private fun pedirRedes() {
        val wifi = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cbWifi = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                redWifi = network
            }
            override fun onLost(network: Network) {
                if (redWifi == network) redWifi = null
                socket?.close()
            }
        }
        cm.requestNetwork(wifi, cbWifi)
        callbacks.add(cbWifi)

        val movil = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        val cbMovil = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                redMovil = network
            }
            override fun onLost(network: Network) {
                if (redMovil == network) redMovil = null
            }
        }
        cm.requestNetwork(movil, cbMovil)
        callbacks.add(cbMovil)
    }

    /** Red para enviar: datos móviles si hay; si no, la red por defecto si tiene internet. */
    private fun redParaEnviar(): Network? {
        redMovil?.let { return it }
        val activa = cm.activeNetwork ?: return null
        val cap = cm.getNetworkCapabilities(activa) ?: return null
        return if (cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) activa else null
    }

    private fun hayInternet(): Boolean = redParaEnviar() != null

    // ------------------------------------------------------------------ bucles

    private suspend fun bucleElfin() {
        while (alcance.isActive) {
            val c = Ajustes.config.value
            val red = redWifi
            try {
                val s = red?.socketFactory?.createSocket() ?: Socket()
                socket = s
                s.connect(InetSocketAddress(c.elfinIp, c.elfinPuerto), 5_000)
                s.soTimeout = 60_000
                conectado = true
                val lector = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.US_ASCII))
                while (alcance.isActive) {
                    val l = lector.readLine() ?: break
                    bytesRecibidos += l.length + 2
                    synchronized(ultimas) {
                        ultimas.addLast(hora(System.currentTimeMillis()) + "  " + l.take(90))
                        while (ultimas.size > 25) ultimas.removeFirst()
                    }
                    withContext(hilo) { registro.linea(l, System.currentTimeMillis()) }
                }
            } catch (_: Exception) {
            } finally {
                conectado = false
                runCatching { socket?.close() }
                socket = null
            }
            delay(5_000)
        }
    }

    private suspend fun bucleRevision() {
        var vueltas = 0
        while (alcance.isActive) {
            val cerrada = withContext(hilo) {
                registro.revisar(System.currentTimeMillis(), Ajustes.config.value.patronActual)
            }
            withContext(hilo) { publicar() }
            if (cerrada != null || vueltas % 15 == 0) refrescarPracticas()
            if (cerrada != null) alcance.launch { enviarPendientes(forzar = true) }
            if (++vueltas % 30 == 0) actualizarNotificacion()
            if (vueltas % 8640 == 0) withContext(hilo) { registro.limpiar(System.currentTimeMillis()) }
            delay(2_000)
        }
    }

    private suspend fun bucleEnvio() {
        delay(15_000)
        while (alcance.isActive) {
            enviarPendientes(forzar = false)
            delay(60_000)
        }
    }

    @Synchronized
    private fun enviarPendientes(forzar: Boolean) {
        if (enviando) return
        enviando = true
        try {
            val ahora = System.currentTimeMillis()
            val lista = registro.practicas().filter { p ->
                p.estado != "enviada" && (forzar || (!p.reintentoManual && p.proximoIntento <= ahora))
            }
            for (p in lista.sortedBy { it.inicio }) {
                val red = redParaEnviar() ?: break
                val dir = java.io.File(registro.dirPracticas, p.uid)
                val r = Envio.enviar(dir, Ajustes.config.value, red)
                val t = System.currentTimeMillis()
                val nuevo = when (r) {
                    is ResultadoEnvio.Ok -> p.copy(
                        estado = "enviada", idServidor = r.id, mensaje = null, enviadaEn = t,
                        intentos = p.intentos + 1, reintentoManual = false,
                    )
                    is ResultadoEnvio.ErrorDefinitivo -> p.copy(
                        estado = "error", mensaje = r.mensaje, intentos = p.intentos + 1, reintentoManual = true,
                    )
                    is ResultadoEnvio.ErrorTemporal -> {
                        val espera = minOf(30L * 60_000L, 60_000L shl minOf(p.intentos, 5))
                        p.copy(
                            estado = "pendiente", mensaje = r.mensaje, intentos = p.intentos + 1,
                            proximoIntento = t + espera, reintentoManual = false,
                        )
                    }
                }
                registro.guardarEstado(nuevo)
                refrescarPracticas()
                if (r is ResultadoEnvio.ErrorDefinitivo && r.mensaje.startsWith("Clave")) break
            }
        } finally {
            enviando = false
            refrescarPracticas()
        }
    }

    private fun refrescarPracticas() {
        practicasCache = registro.practicas()
    }

    private fun publicar() {
        val ahora = System.currentTimeMillis()
        Estado.ui.value = EstadoUi(
            elfinConectado = conectado,
            frasesMinuto = registro.frasesMinuto,
            ultimasLineas = synchronized(ultimas) { ultimas.toList() },
            bytesRecibidos = bytesRecibidos,
            propio = registro.propio?.takeIf { ahora - it.t < 5 * 60_000 },
            barcos = registro.barcos.values.toList(),
            activa = registro.activa,
            ruta = registro.rutaActiva.toList(),
            practicas = practicasCache,
            internet = hayInternet(),
            enviando = enviando,
        )
    }

    // ------------------------------------------------------------------ notificación

    private fun crearCanal() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CANAL, "Registro AIS", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun textoNotificacion(): String {
        if (!::registro.isInitialized) return "Grabando AIS"
        val a = registro.activa ?: return if (conectado) "Grabando AIS · sin práctica en curso" else "Buscando el AIS (WiFi del Elfin)…"
        val min = (System.currentTimeMillis() - a.inicio) / 60_000
        return "Práctica en curso · ${min / 60} h ${min % 60} min · %.1f mn".format(a.millas)
    }

    private fun notificacion(texto: String): Notification {
        val abrir = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CANAL)
            .setContentTitle("Sirius · registro de prácticas")
            .setContentText(texto)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setContentIntent(abrir)
            .build()
    }

    private fun empezarPrimerPlano(texto: String) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID_NOTIF, notificacion(texto), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ID_NOTIF, notificacion(texto))
        }
    }

    private fun actualizarNotificacion() {
        getSystemService(NotificationManager::class.java).notify(ID_NOTIF, notificacion(textoNotificacion()))
    }
}

package es.reservanautica.sirius

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import org.osmdroid.util.GeoPoint
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val AZUL = Color(0xFF185FA5)
private val VERDE = Color(0xFF0F6E56)
private val ROJO = Color(0xFFA32D2D)
private val AMBAR = Color(0xFF854F0B)
private val GRIS = Color(0xFF5F5E5A)
private val FONDO = Color(0xFFF5F4EF)

class MainActivity : ComponentActivity() {

    private val pedirNotificaciones = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Mapa.configurar(this)
        Ajustes.cargar(this)
        RegistroService.ordenar(this)
        if (Build.VERSION.SDK_INT >= 33) pedirNotificaciones.launch(Manifest.permission.POST_NOTIFICATIONS)
        pedirSinAhorroBateria()

        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = AZUL)) {
                Surface(Modifier.fillMaxSize(), color = FONDO) {
                    Pantalla(
                        alPantallaEncendida = { encendida ->
                            if (encendida) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        },
                    )
                }
            }
        }
    }

    @SuppressLint("BatteryLife")
    private fun pedirSinAhorroBateria() {
        val pm = getSystemService(PowerManager::class.java)
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            runCatching {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
                )
            }
        }
    }
}

@Composable
fun Pantalla(alPantallaEncendida: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val e by Estado.ui.collectAsStateWithLifecycle()
    val c by Ajustes.config.collectAsStateWithLifecycle()
    var verAjustes by remember { mutableStateOf(false) }
    var confirmarFin by remember { mutableStateOf(false) }
    var seguir by remember { mutableStateOf(true) }
    var modo by remember { mutableStateOf(ModoMapa.CARTA) }
    var descargando by remember { mutableStateOf<String?>(null) }
    val partesMapa = remember { mutableStateOf<PartesMapa?>(null) }
    val batimetria = remember { Batimetria.cargar(ctx) }
    var seleccionado by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(c.pantallaEncendida) { alPantallaEncendida(c.pantallaEncendida) }

    Row(Modifier.fillMaxSize()) {
        Box(Modifier.weight(0.64f).fillMaxHeight().clipToBounds()) {
            VistaMapa(e, c.barco, batimetria, seguir, modo, seleccionado, { seleccionado = it }, { partesMapa.value = it }, Modifier.fillMaxSize())
            val yo = e.propio
            val sonda = yo?.let { batimetria?.profundidad(it.lat, it.lon) }
            if (yo != null && yo.sog >= 1.5 && sonda != null && sonda < 3.0) {
                Text(
                    "Poco fondo según la batimetría: unos %.1f m".format(sonda),
                    color = Color.White, fontWeight = FontWeight.Medium,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp)
                        .background(ROJO, RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            Row(Modifier.align(Alignment.TopStart).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { seguir = !seguir },
                    colors = ButtonDefaults.buttonColors(containerColor = if (seguir) AZUL else GRIS),
                ) { Text(if (seguir) "Centrado en el ${c.barco}" else "Mapa libre") }
                Button(onClick = { modo = modo.siguiente() }) { Text(modo.texto) }
            }
            Text(
                if (modo == ModoMapa.CALLES) "© OpenStreetMap" else "Batimetría © EMODnet · marcas © OpenSeaMap",
                fontSize = 11.sp,
                color = GRIS,
                modifier = Modifier.align(Alignment.BottomEnd).background(Color(0xCCFFFFFF)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            val sel = e.barcos.firstOrNull { it.mmsi == seleccionado }
            if (sel != null) {
                FichaBarco(sel, e.propio, { seleccionado = null }, Modifier.align(Alignment.BottomStart).padding(12.dp))
            }
        }
        Panel(
            e = e,
            c = c,
            batimetria = batimetria,
            modifier = Modifier.weight(0.36f).fillMaxHeight().background(FONDO).padding(16.dp),
            alIniciar = { RegistroService.ordenar(ctx, RegistroService.ACCION_INICIAR) },
            alTerminar = { confirmarFin = true },
            alEnviar = { RegistroService.ordenar(ctx, RegistroService.ACCION_ENVIAR) },
            alAjustes = { verAjustes = true },
            alElegirPatron = { p -> Ajustes.guardar(ctx, Ajustes.config.value.copy(patronActual = p)) },
        )
    }

    if (confirmarFin) {
        AlertDialog(
            onDismissRequest = { confirmarFin = false },
            title = { Text("¿Terminar la práctica?") },
            text = { Text("Se guardará y se enviará a ReservaNáutica en cuanto haya internet.") },
            confirmButton = {
                Button(onClick = {
                    confirmarFin = false
                    RegistroService.ordenar(ctx, RegistroService.ACCION_TERMINAR)
                }) { Text("Terminar") }
            },
            dismissButton = { TextButton(onClick = { confirmarFin = false }) { Text("Seguir navegando") } },
        )
    }

    if (verAjustes) {
        DialogoAjustes(
            inicial = c,
            descarga = descargando,
            alDescargar = {
                val p = partesMapa.value
                if (p != null) {
                    descargando = "Descargando mapas…"
                    Mapa.descargarZona(ctx, p) { ok ->
                        descargando = if (ok) "Mapas guardados para usar sin internet" else "La descarga no terminó. Inténtalo con buena cobertura."
                    }
                }
            },
            alCerrar = { verAjustes = false },
            alGuardar = { nueva ->
                Ajustes.guardar(ctx, nueva)
                RegistroService.ordenar(ctx, RegistroService.ACCION_AJUSTES)
                verAjustes = false
            },
        )
    }
}

@Composable
fun VistaMapa(
    e: EstadoUi,
    nombre: String,
    batimetria: Batimetria?,
    seguir: Boolean,
    modo: ModoMapa,
    seleccionado: Long?,
    alSeleccionar: (Long?) -> Unit,
    alCrear: (PartesMapa) -> Unit,
    modifier: Modifier,
) {
    val ctx = LocalContext.current
    val partes = remember { Mapa.crear(ctx, batimetria) { alSeleccionar(it) } }
    LaunchedEffect(partes) { alCrear(partes) }
    DisposableEffect(Unit) {
        partes.mapa.onResume()
        onDispose {
            partes.mapa.onPause()
            partes.mapa.onDetach()
        }
    }
    AndroidView(
        factory = { partes.mapa },
        modifier = modifier,
        update = { mapa ->
            partes.barcos.propio = e.propio
            partes.barcos.barcos = e.barcos
            partes.barcos.nombrePropio = nombre
            partes.barcos.seleccionado = seleccionado
            Mapa.aplicarModo(partes, modo)
            partes.ruta.setPoints(e.ruta.map { GeoPoint(it.lat, it.lon) })
            if (seguir) e.propio?.let { mapa.controller.setCenter(GeoPoint(it.lat, it.lon)) }
            mapa.invalidate()
        },
    )
}

@Composable
fun FichaBarco(b: Barco, propio: Fix?, alCerrar: () -> Unit, modifier: Modifier = Modifier) {
    val r = propio?.let { Navegacion.relativo(it, b) }
    Card(
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.width(380.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(b.nombre ?: "Sin nombre", fontSize = 18.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                TextButton(onClick = alCerrar) { Text("Cerrar") }
            }
            Text("MMSI ${b.mmsi}", fontSize = 14.sp, color = GRIS)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Dato("Velocidad", b.sog?.let { "%.1f kn".format(it) } ?: "–", Modifier.weight(1f))
                Dato("Rumbo", b.cog?.let { "%03.0f°".format(it) } ?: "–", Modifier.weight(1f))
            }
            if (r != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Dato("Distancia", "%.2f mn".format(r.distancia), Modifier.weight(1f))
                    Dato("Demora", "%03.0f°".format(r.demora), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Dato("CPA", r.cpa?.let { "%.2f mn".format(it) } ?: "–", Modifier.weight(1f))
                    Dato(
                        "TCPA",
                        when {
                            r.tcpaMin == null -> "–"
                            r.tcpaMin < 0 -> "Se aleja"
                            else -> "%.0f min".format(r.tcpaMin)
                        },
                        Modifier.weight(1f),
                    )
                }
                val peligro = r.cpa != null && r.cpa < 0.5 && r.tcpaMin != null && r.tcpaMin in 0.0..20.0
                if (peligro) Text("Atención: pasará a menos de 0,5 mn", color = ROJO, fontWeight = FontWeight.Medium)
            } else {
                Text("Sin posición propia: no se puede calcular distancia ni CPA.", fontSize = 13.sp, color = GRIS)
            }
            Text("Visto hace ${(System.currentTimeMillis() - b.visto) / 1000} s", fontSize = 12.sp, color = GRIS)
        }
    }
}

@Composable
fun Panel(
    e: EstadoUi,
    c: Config,
    batimetria: Batimetria?,
    modifier: Modifier,
    alIniciar: () -> Unit,
    alTerminar: () -> Unit,
    alEnviar: () -> Unit,
    alAjustes: () -> Unit,
    alElegirPatron: (String) -> Unit,
) {
    var ahora by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            ahora = System.currentTimeMillis()
            delay(1_000)
        }
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${c.barco} · prácticas", fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(hora(ahora), fontSize = 18.sp, color = GRIS)
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = alAjustes) { Text("Ajustes") }
        }

        // Estado de las conexiones
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            var verDatos by remember { mutableStateOf(false) }
            Etiqueta(
                when {
                    !e.elfinConectado -> "Sin AIS (WiFi Elfin)"
                    e.frasesMinuto == 0 -> "AIS sin datos · ver"
                    else -> "AIS · ${e.frasesMinuto} frases/min"
                },
                when {
                    !e.elfinConectado -> ROJO
                    e.frasesMinuto == 0 -> AMBAR
                    else -> VERDE
                },
                Modifier.weight(1f).clickable { verDatos = true },
            )
            if (verDatos) DialogoDatos(e) { verDatos = false }
            Etiqueta(
                if (e.propio != null) "Posición OK" else "Sin posición",
                if (e.propio != null) VERDE else AMBAR, Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val sonda = e.propio?.let { batimetria?.profundidad(it.lat, it.lon) }
            Etiqueta(
                if (sonda != null) "Fondo aprox. %.0f m".format(sonda) else "Fondo: –",
                if (sonda != null && sonda < 3) ROJO else AZUL, Modifier.weight(1f),
            )
            Etiqueta("${e.barcos.size} barcos AIS", GRIS, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Etiqueta(
                if (e.internet) "Internet OK" else "Sin internet",
                if (e.internet) VERDE else AMBAR, Modifier.weight(1f),
            )
            Spacer(Modifier.weight(1f))
        }

        // Patrón
        if (c.listaPatrones.isNotEmpty()) {
            Text("Patrón", fontSize = 14.sp, color = GRIS)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                c.listaPatrones.take(4).forEach { p ->
                    if (p == c.patronActual) {
                        Button(onClick = { alElegirPatron(p) }) { Text(p) }
                    } else {
                        OutlinedButton(onClick = { alElegirPatron(p) }) { Text(p) }
                    }
                }
            }
        }

        // Práctica en curso
        Card(
            colors = CardDefaults.cardColors(containerColor = Color.White),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val a = e.activa
                if (a != null) {
                    Text(
                        if (a.auto) "Práctica en curso (detectada al navegar)" else "Práctica en curso",
                        fontSize = 16.sp, fontWeight = FontWeight.Medium,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Dato("Salida", hora(a.inicio), Modifier.weight(1f))
                        Dato("Duración", duracion(ahora - a.inicio), Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Dato("Millas", "%.1f".format(a.millas), Modifier.weight(1f))
                        Dato("Velocidad", e.propio?.let { "%.1f kn".format(it.sog) } ?: "–", Modifier.weight(1f))
                    }
                    Button(
                        onClick = alTerminar,
                        modifier = Modifier.fillMaxWidth().height(64.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ROJO),
                    ) { Text("Práctica terminada", fontSize = 20.sp) }
                } else {
                    Text("Sin práctica en curso", fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "Empieza sola al navegar a más de 1,5 nudos, o púlsala al salir.",
                        fontSize = 14.sp, color = GRIS,
                    )
                    Button(
                        onClick = alIniciar,
                        modifier = Modifier.fillMaxWidth().height(64.dp),
                    ) { Text("Iniciar práctica", fontSize = 20.sp) }
                }
            }
        }

        // Lista de prácticas
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Prácticas guardadas", fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            TextButton(onClick = alEnviar) { Text(if (e.enviando) "Enviando…" else "Enviar ahora") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (e.practicas.isEmpty()) {
                item { Text("Todavía no hay prácticas.", color = GRIS, fontSize = 14.sp) }
            }
            items(e.practicas, key = { it.uid }) { p ->
                FilaPractica(p)
                HorizontalDivider(color = Color(0x14000000))
            }
        }
    }
}

@Composable
fun FilaPractica(p: Practica) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(
            "${fecha(p.inicio)}  ${hora(p.inicio)}–${hora(p.fin)}  ·  %.1f mn".format(p.millas),
            fontSize = 15.sp,
        )
        val (texto, color) = when (p.estado) {
            "enviada" -> ("Enviada " + (p.enviadaEn?.let { "${fecha(it)} ${hora(it)}" } ?: "") +
                (p.idServidor?.let { " · nº $it" } ?: "")) to VERDE
            "error" -> ("Error: " + (p.mensaje ?: "")) to ROJO
            else -> (if (p.mensaje != null) "Pendiente · ${p.mensaje}" else "Pendiente de envío") to AMBAR
        }
        Text(texto, fontSize = 13.sp, color = color)
    }
}

@Composable
fun DialogoDatos(e: EstadoUi, alCerrar: () -> Unit) {
    AlertDialog(
        onDismissRequest = alCerrar,
        confirmButton = { TextButton(onClick = alCerrar) { Text("Cerrar") } },
        title = { Text("Datos que llegan del AIS") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    (if (e.elfinConectado) "Conectado al Elfin" else "No conectado al Elfin") +
                        " · ${e.frasesMinuto} frases válidas/min · ${e.bytesRecibidos} bytes recibidos",
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(8.dp))
                if (e.ultimasLineas.isEmpty()) {
                    Text("No ha llegado nada todavía. Comprueba que el AIS esté encendido.", fontSize = 14.sp, color = GRIS)
                } else {
                    e.ultimasLineas.asReversed().forEach {
                        Text(it, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                    }
                }
            }
        },
    )
}

@Composable
fun Etiqueta(texto: String, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .background(color.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) { Text(texto, color = color, fontSize = 14.sp) }
}

@Composable
fun Dato(titulo: String, valor: String, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(Color(0x0D000000), RoundedCornerShape(8.dp))
            .padding(10.dp),
    ) {
        Text(titulo, fontSize = 12.sp, color = GRIS)
        Text(valor, fontSize = 24.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun DialogoAjustes(
    inicial: Config,
    descarga: String?,
    alDescargar: () -> Unit,
    alCerrar: () -> Unit,
    alGuardar: (Config) -> Unit,
) {
    var url by remember { mutableStateOf(inicial.urlBase) }
    var clave by remember { mutableStateOf(inicial.clave) }
    var ip by remember { mutableStateOf(inicial.elfinIp) }
    var puertoElfin by remember { mutableStateOf(inicial.elfinPuerto.toString()) }
    var barco by remember { mutableStateOf(inicial.barco) }
    var mmsi by remember { mutableStateOf(inicial.mmsi) }
    var puerto by remember { mutableStateOf(inicial.puerto) }
    var patrones by remember { mutableStateOf(inicial.patrones) }
    var pantalla by remember { mutableStateOf(inicial.pantallaEncendida) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = alCerrar,
        title = { Text("Ajustes · versión ${BuildInfo.version(LocalContext.current)}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).width(520.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(url, { url = it }, label = { Text("Dirección de ReservaNáutica") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(clave, { clave = it }, label = { Text("Clave AIS (empieza por rna_)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(ip, { ip = it }, label = { Text("IP del Elfin") }, singleLine = true, modifier = Modifier.weight(2f))
                    OutlinedTextField(
                        puertoElfin, { puertoElfin = it }, label = { Text("Puerto") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(barco, { barco = it }, label = { Text("Barco") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(
                        mmsi, { mmsi = it }, label = { Text("MMSI") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(puerto, { puerto = it }, label = { Text("Puerto base") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(patrones, { patrones = it }, label = { Text("Patrones (separados por comas)") }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Mantener la pantalla encendida", modifier = Modifier.weight(1f))
                    Switch(checked = pantalla, onCheckedChange = { pantalla = it })
                }
                HorizontalDivider()
                Text("Mapas sin internet", fontWeight = FontWeight.Medium)
                Text(
                    "Guarda la batimetría de Cullera y alrededores (unos 50–100 MB, una sola vez). Mejor con WiFi o buena cobertura.",
                    fontSize = 13.sp, color = GRIS,
                )
                OutlinedButton(onClick = alDescargar) { Text("Descargar mapas de la zona") }
                descarga?.let { Text(it, fontSize = 13.sp) }
                error?.let { Text(it, color = ROJO, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            Button(onClick = {
                val p = puertoElfin.trim().toIntOrNull()
                when {
                    p == null || p !in 1..65535 -> error = "El puerto del Elfin tiene que ser un número (normalmente 9999)."
                    !url.trim().startsWith("https://") -> error = "La dirección tiene que empezar por https://"
                    else -> {
                        val lista = patrones.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
                        val actual = if (inicial.patronActual in lista) inicial.patronActual else lista.firstOrNull() ?: ""
                        alGuardar(
                            inicial.copy(
                                urlBase = url, clave = clave, elfinIp = ip, elfinPuerto = p, barco = barco,
                                mmsi = mmsi, puerto = puerto, patrones = patrones, patronActual = actual,
                                pantallaEncendida = pantalla,
                            )
                        )
                    }
                }
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = alCerrar) { Text("Cancelar") } },
    )
}

object BuildInfo {
    fun version(ctx: android.content.Context): String =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }.getOrDefault("")
}

private val FMT_HORA = DateTimeFormatter.ofPattern("HH:mm")
private val FMT_FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy")

fun hora(t: Long): String = FMT_HORA.format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))
fun fecha(t: Long): String = FMT_FECHA.format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))
fun duracion(ms: Long): String {
    val min = maxOf(0L, ms / 60_000)
    return "${min / 60} h ${"%02d".format(min % 60)}"
}

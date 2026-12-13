package es.reservanautica.sirius

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow

object Ajustes {
    private const val NOMBRE = "ajustes"
    val config = MutableStateFlow(Config())

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(NOMBRE, Context.MODE_PRIVATE)

    fun cargar(ctx: Context): Config {
        val p = prefs(ctx)
        val d = Config()
        val c = Config(
            urlBase = p.getString("urlBase", d.urlBase) ?: d.urlBase,
            clave = p.getString("clave", d.clave) ?: d.clave,
            elfinIp = p.getString("elfinIp", d.elfinIp) ?: d.elfinIp,
            elfinPuerto = p.getInt("elfinPuerto", d.elfinPuerto),
            barco = p.getString("barco", d.barco) ?: d.barco,
            mmsi = p.getString("mmsi", d.mmsi) ?: d.mmsi,
            puerto = p.getString("puerto", d.puerto) ?: d.puerto,
            patrones = p.getString("patrones", d.patrones) ?: d.patrones,
            patronActual = p.getString("patronActual", d.patronActual) ?: d.patronActual,
            pantallaEncendida = p.getBoolean("pantallaEncendida", d.pantallaEncendida),
        )
        config.value = c
        return c
    }

    fun guardar(ctx: Context, c: Config) {
        prefs(ctx).edit()
            .putString("urlBase", c.urlBase.trim().trimEnd('/'))
            .putString("clave", c.clave.trim())
            .putString("elfinIp", c.elfinIp.trim())
            .putInt("elfinPuerto", c.elfinPuerto)
            .putString("barco", c.barco.trim())
            .putString("mmsi", c.mmsi.trim())
            .putString("puerto", c.puerto.trim())
            .putString("patrones", c.patrones)
            .putString("patronActual", c.patronActual)
            .putBoolean("pantallaEncendida", c.pantallaEncendida)
            .apply()
        cargar(ctx)
    }

    // Práctica en curso: se guarda para que sobreviva a reinicios de la tablet.
    fun guardarActiva(ctx: Context, json: String?) {
        prefs(ctx).edit().putString("activa", json).apply()
    }

    fun leerActiva(ctx: Context): String? = prefs(ctx).getString("activa", null)
}

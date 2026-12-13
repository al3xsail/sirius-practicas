package es.reservanautica.sirius

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Datos de un blanco AIS respecto al propio barco. */
data class Relativo(
    val distancia: Double, // millas
    val demora: Double, // grados verdaderos desde el propio barco
    val cpa: Double?, // millas
    val tcpaMin: Double?, // minutos; negativo = ya pasó
)

object Navegacion {

    /**
     * Distancia, demora, CPA y TCPA en plano local (válido para las distancias de una carta costera).
     * Si falta el rumbo o la velocidad de alguno, se toma como parado.
     */
    fun relativo(propio: Fix, b: Barco): Relativo {
        val latMedia = Math.toRadians((propio.lat + b.lat) / 2)
        val dx = (b.lon - propio.lon) * 60.0 * cos(latMedia) // millas hacia el este
        val dy = (b.lat - propio.lat) * 60.0 // millas hacia el norte
        val dist = hypot(dx, dy)
        val demora = (Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0

        val (vox, voy) = velocidad(propio.sog, propio.cog)
        val (vbx, vby) = velocidad(b.sog ?: 0.0, b.cog)
        val vx = vbx - vox
        val vy = vby - voy
        val v2 = vx * vx + vy * vy
        if (v2 < 1e-6) return Relativo(dist, demora, dist, null) // misma velocidad: la distancia no cambia
        val tcpaH = -(dx * vx + dy * vy) / v2
        val cpa = hypot(dx + vx * tcpaH, dy + vy * tcpaH)
        return Relativo(dist, demora, if (tcpaH < 0) dist else cpa, tcpaH * 60.0)
    }

    private fun velocidad(sog: Double, cog: Double?): Pair<Double, Double> {
        if (cog == null || sog < 0.1) return 0.0 to 0.0
        val r = Math.toRadians(cog)
        return sog * sin(r) to sog * cos(r)
    }
}

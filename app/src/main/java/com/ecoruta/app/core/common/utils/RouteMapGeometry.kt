package com.ecoruta.app.core.common.utils

// Utilidades geodésicas puras para construir círculos de geocerca (radar) en metros reales
// sobre mapas vectoriales sin depender de clases de Android

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private const val EARTH_RADIUS_METERS = 6_371_000.0

// Genera un anillo cerrado (lat, lng) que aproxima un círculo geodésico real de radio en metros
fun buildGeodesicCircleRing(
    centerLat: Double,
    centerLng: Double,
    radiusMeters: Int,
    segments: Int = 64,
): List<Pair<Double, Double>> {
    if (radiusMeters <= 0 || segments < 8) return emptyList()

    val latRad = Math.toRadians(centerLat)
    val lngRad = Math.toRadians(centerLng)
    val angularDistance = radiusMeters.toDouble() / EARTH_RADIUS_METERS

    val ring = ArrayList<Pair<Double, Double>>(segments + 1)
    for (step in 0..segments) {
        val bearing = (2.0 * PI * step) / segments
        val destLat = asin(
            sin(latRad) * cos(angularDistance) +
                cos(latRad) * sin(angularDistance) * cos(bearing),
        )
        val destLng = lngRad + atan2(
            sin(bearing) * sin(angularDistance) * cos(latRad),
            cos(angularDistance) - sin(latRad) * sin(destLat),
        )
        ring.add(Math.toDegrees(destLat) to Math.toDegrees(destLng))
    }
    // Garantiza cierre exacto del polígono GeoJSON (primer vértice igual al último)
    if (ring.isNotEmpty()) {
        ring[ring.lastIndex] = ring.first()
    }
    return ring
}

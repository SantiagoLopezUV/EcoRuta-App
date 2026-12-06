package com.ecoruta.app.core.common.utils

// Pruebas unitarias de la generación geodésica del anillo circular para el radar de proximidad

import com.ecoruta.app.features.routes.presentation.radar.ProximityAlertsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteMapGeometryTest {

    @Test
    fun buildGeodesicCircleRing_producesClosedRingAtRequestedRadius() {
        val centerLat = 4.0847
        val centerLng = -76.1953
        val radiusMeters = 500

        val ring = buildGeodesicCircleRing(
            centerLat = centerLat,
            centerLng = centerLng,
            radiusMeters = radiusMeters,
            segments = 32,
        )

        assertEquals(33, ring.size)
        assertEquals(ring.first(), ring.last())

        // Cada vértice debe quedar a ~500 m del centro geográfico
        ring.forEach { (lat, lng) ->
            val distance = ProximityAlertsViewModel.calculateDistanceMeters(
                lat1 = centerLat,
                lon1 = centerLng,
                lat2 = lat,
                lon2 = lng,
            )
            assertEquals(radiusMeters.toDouble(), distance, 5.0)
        }
    }

    @Test
    fun buildGeodesicCircleRing_nonPositiveRadius_returnsEmpty() {
        assertTrue(buildGeodesicCircleRing(4.0847, -76.1953, radiusMeters = 0).isEmpty())
        assertTrue(buildGeodesicCircleRing(4.0847, -76.1953, radiusMeters = -100).isEmpty())
    }
}

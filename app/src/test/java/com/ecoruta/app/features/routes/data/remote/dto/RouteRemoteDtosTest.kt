package com.ecoruta.app.features.routes.data.remote.dto

// Pruebas unitarias de los DTOs y mappers del módulo de rutas por barrio, seguimiento en vivo y radar

import com.ecoruta.app.features.routes.domain.model.RouteTrackingStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteRemoteDtosTest {

    @Test
    fun neighborhoodRouteRpcDto_sortsStopsAndMapsLiveTruckLocation() {
        val dto = NeighborhoodRouteRpcDto(
            routeId = "route-1",
            routeName = "Ruta Ordinaria Centro",
            status = "en_curso",
            localAreaId = "area-centro",
            neighborhoodName = " El Centro ",
            serviceDays = listOf(1, 3, 5),
            startMinute = 360,
            endMinute = 600,
            currentLat = 4.0847,
            currentLng = -76.1953,
            lastLocationAt = "2026-12-05T10:15:00Z",
            points = listOf(
                RoutePointRpcDto("p2", 2, "Galería", 4.0869, -76.1967, visited = false),
                RoutePointRpcDto("p1", 1, "Parque Boyacá", 4.0847, -76.1953, visited = true),
            ),
        )

        val domain = dto.toDomain()

        assertEquals("route-1", domain.routeId)
        assertEquals("Ruta Ordinaria Centro", domain.routeName)
        assertEquals("El Centro", domain.neighborhoodName)
        assertEquals(RouteTrackingStatus.EN_CURSO, domain.status)
        assertEquals(4.0847 to -76.1953, domain.currentTruckLocation)
        assertEquals(listOf(1, 2), domain.stops.map { it.sequenceOrder })
        assertTrue(domain.stops.first().visited)
        assertFalse(domain.stops.last().visited)
        assertEquals(listOf(4.0847 to -76.1953, 4.0869 to -76.1967), domain.routeCoordinates)
    }

    @Test
    fun routeLivePositionDto_mapsFinishedStatusWithoutCoordinates() {
        val dto = RouteLivePositionDto(
            routeId = "route-1",
            status = "finalizada",
            currentLat = null,
            currentLng = null,
        )

        val update = dto.toDomain()

        assertEquals(RouteTrackingStatus.FINALIZADA, update.status)
        assertNull(update.currentTruckLocation)
    }

    @Test
    fun radarSubscriptionRpcDto_mapsCoordinatesAndRadius() {
        val dto = RadarSubscriptionRpcDto(
            localAreaId = "area-esperanza",
            neighborhoodName = "La Esperanza",
            radiusMeters = 700,
            isActive = true,
            lat = 4.0792,
            lng = -76.2018,
        )

        val config = dto.toDomain()

        assertEquals("area-esperanza", config.neighborhoodId)
        assertEquals("La Esperanza", config.neighborhoodName)
        assertEquals(700, config.radiusMeters)
        assertTrue(config.notificationsEnabled)
        assertEquals(4.0792, config.referenceLatitude!!, 0.0001)
        assertEquals(-76.2018, config.referenceLongitude!!, 0.0001)
    }

    @Test
    fun neighborhoodRouteRpcDto_ordinaryVeoliaMacroRoute_mapsCodeCoverageAndOvernightScheduleWithoutStops() {
        val dto = NeighborhoodRouteRpcDto(
            routeId = "macro-4",
            routeCode = "MAC4-ALVERNIA",
            routeName = "MAC4 Alvernia",
            coverageDescription = "Alvernia, Céspedes, Villanueva, Entre Ríos y La Rivera.",
            routeType = "ordinaria",
            status = "publicada",
            localAreaId = "area-alvernia",
            neighborhoodName = "Alvernia",
            serviceDays = listOf(2, 4, 6),
            startMinute = 960,
            endMinute = 120,
            points = emptyList(),
        )

        val domain = dto.toDomain()

        assertEquals("MAC4-ALVERNIA", domain.routeCode)
        assertEquals("MAC4 Alvernia", domain.routeName)
        assertEquals("Alvernia, Céspedes, Villanueva, Entre Ríos y La Rivera.", domain.coverageDescription)
        assertEquals(960, domain.startMinute)
        assertEquals(120, domain.endMinute)
        assertTrue(domain.stops.isEmpty())
    }
}

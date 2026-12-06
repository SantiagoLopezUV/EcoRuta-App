package com.ecoruta.app.features.notifications.data.remote.dto

// Pruebas unitarias para el mapeo de tipos, metadatos JSONB y fechas ISO-8601 de NotificationDto

import com.ecoruta.app.features.routes.presentation.map.NotificationKind
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDtoTest {

    @Test
    fun toDomain_mapsRadarAlertaWithLocalAreaReference() {
        val dto = NotificationDto(
            id = "not-1",
            profileId = "user-1",
            title = "  El camión recolector está cerca  ",
            body = "El camión se encuentra a 240 m de tu punto en Progresar.",
            type = "radar_alerta",
            data = buildJsonObject {
                put("route_id", "route-mac2")
                put("local_area_id", "area-progresar")
                put("distance_meters", 240)
            },
            isRead = false,
            createdAt = "2026-12-05T20:15:30.123456+00:00",
        )

        val domain = dto.toDomain(fallbackNowMillis = 0L)

        assertEquals("not-1", domain.id)
        assertEquals(NotificationKind.PROXIMITY, domain.kind)
        assertEquals("Radar de proximidad", domain.label)
        assertEquals("El camión recolector está cerca", domain.title)
        assertEquals("area-progresar", domain.referenceId)
        assertFalse(domain.read)
        assertTrue(domain.createdAtMillis > 0L)
    }

    @Test
    fun toDomain_mapsAllDatabaseNotificationTypes() {
        assertEquals(NotificationKind.PROXIMITY, mapNotificationKind("radar_alerta"))
        assertEquals(NotificationKind.REPORT, mapNotificationKind("reporte_actualizado"))
        assertEquals(NotificationKind.COUPON, mapNotificationKind("cupon_canjeado"))
        assertEquals(NotificationKind.RECYCLING, mapNotificationKind("recoleccion_reservada"))
        assertEquals(NotificationKind.RECYCLING, mapNotificationKind("recoleccion_cancelada"))
        assertEquals(NotificationKind.SYSTEM, mapNotificationKind("sistema"))
        assertEquals(NotificationKind.SYSTEM, mapNotificationKind("otro_tipo"))
    }

    @Test
    fun parseIsoTimestampMillis_handlesUtcAndOffsetFormats() {
        val utc = parseIsoTimestampMillis("2026-12-05T20:00:00Z")
        val withMicrosAndOffset = parseIsoTimestampMillis("2026-12-05T15:00:00.000000-05:00")

        assertNotNull(utc)
        assertEquals(utc, withMicrosAndOffset)
        assertNull(parseIsoTimestampMillis("fecha-invalida"))
        assertNull(parseIsoTimestampMillis(null))
    }
}

package com.ecoruta.app.features.notifications.data.remote.dto

// DTO remoto para filas de public.notifications y su mapeo al modelo de bandeja ciudadana

import com.ecoruta.app.features.routes.presentation.map.AppNotification
import com.ecoruta.app.features.routes.presentation.map.NotificationKind
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@Serializable
data class NotificationDto(
    val id: String,
    @SerialName("profile_id")
    val profileId: String? = null,
    val title: String,
    val body: String,
    val type: String = "sistema",
    val data: JsonObject? = null,
    @SerialName("is_read")
    val isRead: Boolean = false,
    @SerialName("created_at")
    val createdAt: String? = null,
)

fun NotificationDto.toDomain(fallbackNowMillis: Long = System.currentTimeMillis()): AppNotification {
    val kind = mapNotificationKind(type)
    return AppNotification(
        id = id,
        kind = kind,
        label = mapNotificationLabel(type),
        title = title.trim(),
        body = body.trim(),
        createdAtMillis = parseIsoTimestampMillis(createdAt) ?: fallbackNowMillis,
        read = isRead,
        referenceId = extractReferenceId(kind, data),
    )
}

internal fun mapNotificationKind(rawType: String): NotificationKind = when (rawType.trim().lowercase(Locale.ROOT)) {
    "radar_alerta", "proximidad" -> NotificationKind.PROXIMITY
    "reporte_actualizado" -> NotificationKind.REPORT
    "cupon_canjeado" -> NotificationKind.COUPON
    "recoleccion_reservada", "recoleccion_cancelada" -> NotificationKind.RECYCLING
    "escombros", "retiro_escombros" -> NotificationKind.DEBRIS_REQUEST
    else -> NotificationKind.SYSTEM
}

internal fun mapNotificationLabel(rawType: String): String = when (rawType.trim().lowercase(Locale.ROOT)) {
    "radar_alerta", "proximidad" -> "Radar de proximidad"
    "reporte_actualizado" -> "Reporte ciudadano"
    "cupon_canjeado" -> "Cupón y EcoPuntos"
    "recoleccion_reservada" -> "Recolección reservada"
    "recoleccion_cancelada" -> "Recolección cancelada"
    "escombros", "retiro_escombros" -> "Retiro de escombros"
    else -> "Aviso EcoRuta"
}

private fun extractReferenceId(kind: NotificationKind, data: JsonObject?): String? {
    if (data == null) return null
    val candidateKeys = when (kind) {
        NotificationKind.PROXIMITY -> listOf("local_area_id", "neighborhood_id", "route_id")
        NotificationKind.REPORT -> listOf("report_id", "reference_id")
        NotificationKind.COUPON -> listOf("coupon_id", "redemption_id", "reference_id")
        NotificationKind.RECYCLING -> listOf("collection_id", "request_id", "reference_id")
        NotificationKind.DEBRIS_REQUEST -> listOf("request_id", "bulky_request_id", "reference_id")
        NotificationKind.SYSTEM -> listOf("reference_id", "local_area_id")
    }
    return candidateKeys.firstNotNullOfOrNull { key ->
        (data[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    }
}

private val ISO_TIMESTAMP_REGEX =
    Regex("""^(\d{4}-\d{2}-\d{2})[T ](\d{2}:\d{2}:\d{2})(?:\.(\d+))?(Z|[+-]\d{2}:?\d{2})?$""")

// Parsea marcas ISO-8601 de PostgreSQL (timestamptz) de forma segura en Android API 24+ y JVM
internal fun parseIsoTimestampMillis(raw: String?): Long? {
    val value = raw?.trim().orEmpty()
    if (value.isEmpty()) return null

    val match = ISO_TIMESTAMP_REGEX.matchEntire(value) ?: return null
    val datePart = match.groupValues[1]
    val timePart = match.groupValues[2]
    val fractionalPart = match.groupValues[3]
    val zonePart = match.groupValues[4]

    val baseFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
        isLenient = false
    }

    val baseMillis = runCatching { baseFormat.parse("${datePart}T$timePart")?.time }.getOrNull()
        ?: return null
    val extraMillis = if (fractionalPart.isNotEmpty()) {
        fractionalPart.padEnd(3, '0').take(3).toLongOrNull() ?: 0L
    } else {
        0L
    }

    val offsetMillis = when {
        zonePart.isEmpty() || zonePart == "Z" -> 0L
        else -> {
            val cleanZone = zonePart.replace(":", "")
            val sign = if (cleanZone.startsWith("-")) -1L else 1L
            val hours = cleanZone.substring(1, 3).toLongOrNull() ?: 0L
            val minutes = cleanZone.substring(3, 5).toLongOrNull() ?: 0L
            sign * ((hours * 60L) + minutes) * 60_000L
        }
    }

    return baseMillis + extraMillis - offsetMillis
}

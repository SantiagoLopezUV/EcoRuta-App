package com.ecoruta.app.features.circular_economy.data.remote.dto

// DTOs para confirmación presencial de entregas de reciclaje mediante RPC
// Transportan QR escaneado, coordenadas GPS del reciclador, volumen confirmado y resultado

import com.ecoruta.app.features.circular_economy.domain.model.DeliveryConfirmation
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class PickupValidationRequestDto(
    @SerialName("p_pickup_id") val pickupId: String,
    @SerialName("p_scanned_qr") val scannedQr: String,
    @SerialName("p_recycler_lat") val recyclerLat: Double,
    @SerialName("p_recycler_lng") val recyclerLng: Double,
    @SerialName("p_confirmed_volume_category") val confirmedVolumeCategory: String,
)

// Construye el payload JSON con las claves exactas del RPC validate_and_credit_pickup
fun PickupValidationRequestDto.toJsonObject(): JsonObject = buildJsonObject {
    put("p_pickup_id", pickupId)
    put("p_scanned_qr", scannedQr)
    put("p_recycler_lat", recyclerLat)
    put("p_recycler_lng", recyclerLng)
    put("p_confirmed_volume_category", confirmedVolumeCategory)
}

@Serializable
data class PickupConfirmationDto(
    @SerialName("success") val success: Boolean = false,
    @SerialName("points_awarded") val pointsAwarded: Int = 0,
    @SerialName("message") val message: String = "",
)

// Convierte la respuesta JSON del RPC al modelo de dominio de confirmación
fun PickupConfirmationDto.toDomain(): DeliveryConfirmation = DeliveryConfirmation(
    success = success,
    pointsAwarded = pointsAwarded,
    message = message,
)

// Normaliza la categoría de volumen al formato esperado por el RPC ('bajo', 'medio', 'alto')
internal fun normalizeVolumeCategory(raw: String): String =
    when (raw.trim().lowercase().replace(' ', '_')) {
        "alto", "sack", "voluminoso", "bulky" -> "alto"
        "medio", "large_bag", "bolsa_grande" -> "medio"
        else -> "bajo"
    }

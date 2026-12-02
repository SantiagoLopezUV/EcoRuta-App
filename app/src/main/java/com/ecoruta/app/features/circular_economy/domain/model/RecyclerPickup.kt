package com.ecoruta.app.features.circular_economy.domain.model

// Modelo de dominio puro para una recogida reservada por el reciclador
// Une la recogida con la entrega del ciudadano, su volumen, ubicación y estado actual

data class RecyclerPickup(
    val id: String,
    val listingId: String,
    val materialType: String,
    val quantityCategory: String,
    val confirmedVolumeCategory: String? = null,
    val status: PickupStatus,
    val listingStatus: ListingStatus,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val cancelledAtMillis: Long? = null,
    val address: String = "",
    val neighborhood: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
) {
    // Solo una recogida pendiente se puede cancelar
    val canCancel: Boolean
        get() = status == PickupStatus.PENDIENTE
}

// Convierte el estado textual de Supabase al enum de recogida
fun pickupStatusFrom(raw: String?): PickupStatus = when (raw?.trim()?.lowercase()) {
    "completado" -> PickupStatus.COMPLETADO
    "cancelado" -> PickupStatus.CANCELADO
    else -> PickupStatus.PENDIENTE
}

// Convierte el estado textual de Supabase al enum de publicación
fun listingStatusFrom(raw: String?): ListingStatus = when (raw?.trim()?.lowercase()) {
    "reservado" -> ListingStatus.RESERVADO
    "completado" -> ListingStatus.COMPLETADO
    "cancelado" -> ListingStatus.CANCELADO
    else -> ListingStatus.DISPONIBLE
}

package com.ecoruta.app.features.circular_economy.data.remote.dto

// DTOs de recogidas del reciclador y del resultado de reservar una publicación
// Mapean public.recycler_pickups con su publicación embebida y la respuesta de reserve_material_listing

import com.ecoruta.app.features.circular_economy.domain.model.RecyclerPickup
import com.ecoruta.app.features.circular_economy.domain.model.listingStatusFrom
import com.ecoruta.app.features.circular_economy.domain.model.pickupStatusFrom
import com.ecoruta.app.features.reports.data.remote.dto.parsePostgisPoint
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RecyclerPickupDto(
    @SerialName("id") val id: String,
    @SerialName("listing_id") val listingId: String,
    @SerialName("recycler_id") val recyclerId: String? = null,
    @SerialName("qr_code") val qrCode: String? = null,
    @SerialName("confirmed_volume_category") val confirmedVolumeCategory: String? = null,
    @SerialName("status") val status: String = "pendiente",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("cancelled_at") val cancelledAt: String? = null,
    @SerialName("listing") val listing: ListingDto? = null,
)

@Serializable
data class ReserveListingResultDto(
    @SerialName("success") val success: Boolean = false,
    @SerialName("pickup_id") val pickupId: String? = null,
    @SerialName("listing_id") val listingId: String? = null,
    @SerialName("qr_code") val qrCode: String? = null,
    @SerialName("message") val message: String? = null,
)

@Serializable
internal data class PickupPointsDto(
    @SerialName("pickup_id") val pickupId: String? = null,
    @SerialName("points") val points: Int = 0,
)

@Serializable
internal data class CitizenBalanceSummaryDto(
    @SerialName("ecopoints_balance") val ecopointsBalance: Int = 0,
)

@Serializable
internal data class AssignedRecyclerSummaryDto(
    @SerialName("profile_id") val profileId: String,
    @SerialName("phone") val phone: String? = null,
    @SerialName("association_name") val associationName: String? = null,
)

// Convierte la recogida con su publicación embebida al modelo de dominio
fun RecyclerPickupDto.toDomain(): RecyclerPickup {
    val createdMillis = parseDateToMillis(createdAt) ?: System.currentTimeMillis()
    val coordinates = listing?.location?.let { parsePostgisPoint(it) }
    return RecyclerPickup(
        id = id,
        listingId = listingId,
        materialType = listing?.materialType.orEmpty(),
        quantityCategory = listing?.quantityCategory.orEmpty(),
        confirmedVolumeCategory = confirmedVolumeCategory,
        status = pickupStatusFrom(status),
        listingStatus = listingStatusFrom(listing?.status),
        createdAtMillis = createdMillis,
        updatedAtMillis = parseDateToMillis(updatedAt) ?: createdMillis,
        cancelledAtMillis = parseDateToMillis(cancelledAt),
        address = listing?.address.orEmpty(),
        neighborhood = listing?.neighborhood,
        latitude = coordinates?.first?.takeIf { it != 0.0 },
        longitude = coordinates?.second?.takeIf { it != 0.0 },
    )
}

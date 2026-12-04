package com.ecoruta.app.features.circular_economy.data.repository

// Implementación concreta del repositorio de economía circular
// Gestiona la creación de publicaciones de reciclaje, consulta de entregas y emisión de códigos QR

import com.ecoruta.app.features.circular_economy.data.remote.dto.AssignedRecyclerSummaryDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.CitizenBalanceSummaryDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.ListingCreateDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.ListingDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.PickupConfirmationDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.PickupPointsDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.PickupQrDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.PickupValidationRequestDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.RecyclerPickupDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.ReserveListingResultDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.normalizeVolumeCategory
import com.ecoruta.app.features.circular_economy.data.remote.dto.parseDateToMillis
import com.ecoruta.app.features.circular_economy.data.remote.dto.toDomain
import com.ecoruta.app.features.circular_economy.data.remote.dto.toJsonObject
import com.ecoruta.app.features.circular_economy.domain.model.DeliveryConfirmation
import com.ecoruta.app.features.circular_economy.domain.model.DeliveryToken
import com.ecoruta.app.features.circular_economy.domain.model.RecyclableListing
import com.ecoruta.app.features.circular_economy.domain.model.RecyclerPickup
import com.ecoruta.app.features.circular_economy.domain.repository.CircularEconomyRepository
import com.ecoruta.app.features.reports.data.remote.dto.formatPostgisPoint
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import javax.inject.Inject

class CircularEconomyRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
) : CircularEconomyRepository {

    // Registra una nueva publicación de material reciclable con coordenadas PostGIS
    override suspend fun createListing(
        materialType: String,
        quantityCategory: String,
        latitude: Double,
        longitude: Double,
        address: String,
        neighborhood: String,
        photoUrl: String?,
        otherMaterial: String?,
    ): Result<RecyclableListing> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para publicar material reciclable")

        val createDto = ListingCreateDto(
            ownerId = userId,
            materialType = materialType.trim(),
            quantityCategory = quantityCategory.trim(),
            location = formatPostgisPoint(latitude, longitude),
            status = "disponible",
            address = address.trim().ifEmpty { null },
            neighborhood = neighborhood.trim().ifEmpty { null },
            photoUrl = photoUrl?.trim()?.ifEmpty { null },
        )

        val created = postgrest.from("recyclable_material_listings")
            .insert(createDto) {
                select()
            }
            .decodeSingle<ListingDto>()

        created.toDomain().copy(
            address = address,
            otherMaterial = otherMaterial,
        )
    }

    // Consulta las publicaciones de reciclaje del usuario autenticado enriquecidas con EcoPuntos y reciclador
    override suspend fun getMyListings(): Result<List<RecyclableListing>> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para consultar publicaciones")

        val listings = postgrest.from("recyclable_material_listings")
            .select {
                filter {
                    eq("owner_id", userId)
                }
                order("created_at", Order.DESCENDING)
            }
            .decodeList<ListingDto>()
            .map { it.toDomain() }

        enrichCitizenListings(userId, listings)
    }

    // Retorna una publicación individual por su identificador único con datos de entrega y puntos
    override suspend fun getListing(id: String): Result<RecyclableListing> = runCatching {
        val listing = postgrest.from("recyclable_material_listings")
            .select {
                filter {
                    eq("id", id)
                }
            }
            .decodeSingle<ListingDto>()
            .toDomain()

        val userId = auth.currentUserOrNull()?.id
        if (userId != null && listing.ownerId == userId) {
            enrichCitizenListings(userId, listOf(listing)).first()
        } else {
            listing
        }
    }

    // Cancela una publicación propia de material reciclable en Supabase
    override suspend fun cancelListing(id: String): Result<Unit> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para cancelar la publicación")

        postgrest.from("recyclable_material_listings")
            .update(mapOf("status" to "cancelado")) {
                filter {
                    eq("id", id)
                    eq("owner_id", userId)
                }
            }
        Unit
    }

    // Obtiene o regenera el token QR dinámico de 5 min asignado a la recolección de la publicación
    override suspend fun requestDeliveryCode(
        listingId: String,
        forceRenew: Boolean,
    ): Result<DeliveryToken> = runCatching {
        auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para solicitar el código QR")

        postgrest.rpc(
            function = "get_or_renew_delivery_qr",
            parameters = buildJsonObject {
                put("p_listing_id", listingId.trim())
                put("p_force_renew", forceRenew)
            },
        ).decodeAs<PickupQrDto>().toDomain()
    }

    // Ejecuta el RPC atómico para validar QR, geocerca <100mt y acreditar EcoPuntos
    override suspend fun validatePickup(
        pickupId: String,
        scannedQr: String,
        latitude: Double,
        longitude: Double,
        confirmedVolumeCategory: String,
    ): Result<DeliveryConfirmation> = runCatching {
        auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para validar la entrega")

        val cleanQr = scannedQr.trim()
        require(cleanQr.isNotEmpty()) { "El código QR escaneado es obligatorio" }

        val resolvedPickupId = resolvePickupUuid(pickupId.trim(), cleanQr)

        val request = PickupValidationRequestDto(
            pickupId = resolvedPickupId,
            scannedQr = cleanQr,
            recyclerLat = latitude,
            recyclerLng = longitude,
            confirmedVolumeCategory = normalizeVolumeCategory(confirmedVolumeCategory),
        )

        postgrest.rpc(
            function = "validate_and_credit_pickup",
            parameters = request.toJsonObject(),
        ).decodeAs<PickupConfirmationDto>().toDomain()
    }

    // Prioriza la orden del reciclador asociada al QR escaneado y usa el UUID recibido como respaldo
    private suspend fun resolvePickupUuid(pickupId: String, qrCode: String): String {
        val pickupByQr = postgrest.from("recycler_pickups")
            .select {
                filter { eq("qr_code", qrCode) }
                limit(1)
            }
            .decodeList<PickupQrDto>()
            .firstOrNull()
            ?.id

        if (pickupByQr != null) return pickupByQr
        if (runCatching { UUID.fromString(pickupId) }.isSuccess) return pickupId
        error("El código QR escaneado es inválido.")
    }

    // Consulta las publicaciones disponibles cercanas mediante RPC PostGIS (verifica aprobación y clave)
    override suspend fun getAvailableListings(
        latitude: Double?,
        longitude: Double?,
        radiusMeters: Double,
    ): Result<List<RecyclableListing>> = runCatching {
        auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para consultar entregas disponibles")

        val params = buildJsonObject {
            if (latitude != null && longitude != null) {
                put("p_recycler_lat", latitude)
                put("p_recycler_lng", longitude)
            }
            if (radiusMeters > 0.0) {
                put("p_radius_meters", radiusMeters)
            }
        }

        postgrest.rpc(
            function = "get_nearby_available_listings",
            parameters = params,
        ).decodeList<ListingDto>()
            .map { it.toDomain() }
    }

    // Reserva la publicación con el RPC transaccional y retorna la recogida pendiente creada
    override suspend fun takeDelivery(listingId: String): Result<RecyclerPickup> = runCatching {
        auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para tomar la entrega")
        require(listingId.isNotBlank()) { "La publicación es obligatoria" }

        val result = postgrest.rpc(
            function = "reserve_material_listing",
            parameters = buildJsonObject { put("p_listing_id", listingId.trim()) },
        ).decodeAs<ReserveListingResultDto>()

        val pickupId = result.pickupId ?: error(result.message ?: "No se pudo reservar la entrega")
        fetchPickup(pickupId)
    }

    // Consulta las recogidas del reciclador con su publicación embebida
    override suspend fun getMyPickups(): Result<List<RecyclerPickup>> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para consultar las recogidas")

        postgrest.from("recycler_pickups")
            .select(Columns.raw(PICKUP_WITH_LISTING)) {
                filter { eq("recycler_id", userId) }
                order("created_at", Order.DESCENDING)
            }
            .decodeList<RecyclerPickupDto>()
            .map { it.toDomain() }
    }

    // Cancela la recogida pendiente con el RPC que también libera la publicación
    override suspend fun cancelPickup(pickupId: String): Result<Unit> = runCatching {
        auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para cancelar la recogida")

        postgrest.rpc(
            function = "cancel_recycler_pickup",
            parameters = buildJsonObject { put("p_pickup_id", pickupId.trim()) },
        )
        Unit
    }

    // Recupera una recogida puntual con su publicación embebida
    private suspend fun fetchPickup(pickupId: String): RecyclerPickup =
        postgrest.from("recycler_pickups")
            .select(Columns.raw(PICKUP_WITH_LISTING)) {
                filter { eq("id", pickupId) }
            }
            .decodeSingle<RecyclerPickupDto>()
            .toDomain()

    // Enriquecimiento seguro con puntos acreditados, saldo y reciclador asignado sin romper el listado base
    private suspend fun enrichCitizenListings(
        userId: String,
        listings: List<RecyclableListing>,
    ): List<RecyclableListing> {
        val relevantIds = listings
            .filter { it.status == "reservado" || it.status == "completado" }
            .map { it.id }
        if (relevantIds.isEmpty()) return listings

        val pickups = runCatching {
            postgrest.from("recycler_pickups")
                .select {
                    filter {
                        isIn("listing_id", relevantIds)
                        isIn("status", listOf("pendiente", "completado"))
                    }
                    order("created_at", Order.DESCENDING)
                }
                .decodeList<RecyclerPickupDto>()
        }.getOrDefault(emptyList())

        val pickupByListing = pickups
            .groupBy { it.listingId }
            .mapValues { (_, items) ->
                items.firstOrNull { it.status == "completado" } ?: items.first()
            }

        val completedPickupIds = pickupByListing.values
            .filter { it.status == "completado" }
            .map { it.id }

        val pointsByPickup = if (completedPickupIds.isNotEmpty()) {
            runCatching {
                postgrest.from("ecopoints_transactions")
                    .select(Columns.list("pickup_id", "points")) {
                        filter {
                            eq("citizen_id", userId)
                            isIn("pickup_id", completedPickupIds)
                        }
                    }
                    .decodeList<PickupPointsDto>()
                    .mapNotNull { tx -> tx.pickupId?.let { it to tx.points } }
                    .toMap()
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        val citizenBalance = if (completedPickupIds.isNotEmpty()) {
            runCatching {
                postgrest.from("citizens")
                    .select(Columns.list("ecopoints_balance")) {
                        filter { eq("profile_id", userId) }
                    }
                    .decodeSingleOrNull<CitizenBalanceSummaryDto>()
                    ?.ecopointsBalance
            }.getOrNull()
        } else {
            null
        }

        val recyclerIds = pickupByListing.values.mapNotNull { it.recyclerId }.distinct()
        val recyclersById = if (recyclerIds.isNotEmpty()) {
            runCatching {
                postgrest.from("recyclers")
                    .select(Columns.list("profile_id", "phone", "association_name")) {
                        filter { isIn("profile_id", recyclerIds) }
                    }
                    .decodeList<AssignedRecyclerSummaryDto>()
                    .associateBy { it.profileId }
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        return listings.map { listing ->
            val pickup = pickupByListing[listing.id] ?: return@map listing
            val recycler = pickup.recyclerId?.let { recyclersById[it] }
            val isCompleted = listing.status == "completado"
            listing.copy(
                recyclerName = recycler?.associationName?.takeIf { it.isNotBlank() } ?: "Reciclador verificado",
                recyclerAffiliation = recycler?.associationName,
                recyclerPhone = recycler?.phone,
                deliveredAtMillis = if (isCompleted) parseDateToMillis(pickup.updatedAt) else null,
                pointsEarned = if (isCompleted) pointsByPickup[pickup.id] else null,
                balanceAfter = if (isCompleted) citizenBalance else null,
            )
        }
    }

    private companion object {
        const val PICKUP_WITH_LISTING = "*, listing:recyclable_material_listings(*)"
    }
}

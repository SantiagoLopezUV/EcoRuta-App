package com.ecoruta.app.core.testing

// Repositorio de economía circular en memoria para pruebas unitarias sin red ni base de datos
// Permite simular publicaciones de reciclaje, consulta individual y emisión de tokens QR

import com.ecoruta.app.features.circular_economy.domain.model.DeliveryConfirmation
import com.ecoruta.app.features.circular_economy.domain.model.DeliveryToken
import com.ecoruta.app.features.circular_economy.domain.model.ListingStatus
import com.ecoruta.app.features.circular_economy.domain.model.PickupStatus
import com.ecoruta.app.features.circular_economy.domain.model.RecyclableListing
import com.ecoruta.app.features.circular_economy.domain.model.RecyclerPickup
import com.ecoruta.app.features.circular_economy.domain.repository.CircularEconomyRepository
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class FakeCircularEconomyRepository : CircularEconomyRepository {

    var error: Throwable? = null
    var deliveryError: Throwable? = null
    var validationError: Throwable? = null
    var availableListingsError: Throwable? = null
    var takeDeliveryError: Throwable? = null
    var pickupsError: Throwable? = null
    var cancelPickupError: Throwable? = null
    var expectedQrCode: String? = null
    var qrExpired: Boolean = false
    var pickupLocation: Pair<Double, Double>? = null
    val completedPickupIds = mutableSetOf<String>()
    val pickups = mutableListOf<RecyclerPickup>()

    var nextToken = DeliveryToken(
        token = "ECO-TEST-0001",
        expiresAtMillis = System.currentTimeMillis() + 300_000L,
    )
    var renewedToken: DeliveryToken? = null
    var lastForceRenew: Boolean? = null

    val listings = mutableListOf(
        RecyclableListing(
            id = "LST-01",
            code = "ECO-REC-3041",
            material = "PET",
            volume = "BOLSA_GRANDE",
            address = "Cra. 22E #6-40",
            status = "reservado",
            createdAtMillis = 1_760_100_000_000L,
            recyclerName = "Carlos Gómez",
            recyclerAffiliation = "Asorecicladores del Oriente",
            recyclerPhone = "3112345678",
        ),
        RecyclableListing(
            id = "LST-02",
            code = "ECO-REC-2980",
            material = "CARTON",
            volume = "BOLSA_PEQUEÑA",
            address = "Calle 14 #8-20",
            status = "completado",
            createdAtMillis = 1_759_900_000_000L,
            deliveredAtMillis = 1_759_950_000_000L,
            pointsEarned = 80,
            balanceAfter = 1_330,
        ),
        RecyclableListing(
            id = "LST-03",
            code = "ECO-BIZ-0012",
            material = "VIDRIO",
            volume = "VOLUMINOSO",
            address = "Carrera 15 #25-10",
            status = "disponible",
            createdAtMillis = 1_760_050_000_000L,
            isBusinessListing = true,
            businessId = "biz-001",
        ),
    )

    // Simula la creación en memoria de una nueva publicación de reciclaje
    override suspend fun createListing(
        materialType: String,
        quantityCategory: String,
        latitude: Double,
        longitude: Double,
        address: String,
        neighborhood: String,
        photoUrl: String?,
        otherMaterial: String?,
    ): Result<RecyclableListing> {
        error?.let { return Result.failure(it) }
        val newListing = RecyclableListing(
            id = "LST-${listings.size + 1}",
            code = "ECO-REC-${1000 + listings.size + 1}",
            material = materialType,
            otherMaterial = otherMaterial,
            volume = quantityCategory,
            address = address,
            status = "disponible",
            createdAtMillis = System.currentTimeMillis(),
            latitude = latitude,
            longitude = longitude,
            neighborhood = neighborhood,
            photoUrl = photoUrl,
        )
        listings.add(0, newListing)
        return Result.success(newListing)
    }

    // Consulta el listado en memoria de publicaciones
    override suspend fun getMyListings(): Result<List<RecyclableListing>> =
        error?.let { Result.failure(it) } ?: Result.success(listings.toList())

    // Retorna una publicación individual en memoria por su identificador
    override suspend fun getListing(id: String): Result<RecyclableListing> {
        error?.let { return Result.failure(it) }
        val found = listings.firstOrNull { it.id == id }
            ?: return Result.failure(NoSuchElementException("Listing no encontrado: $id"))
        return Result.success(found)
    }

    // Simula la cancelación de una publicación en memoria actualizando el estado a cancelado
    override suspend fun cancelListing(id: String): Result<Unit> {
        error?.let { return Result.failure(it) }
        val index = listings.indexOfFirst { it.id == id }
        if (index == -1) return Result.failure(NoSuchElementException("Listing no encontrado: $id"))
        listings[index] = listings[index].copy(status = "cancelado")
        return Result.success(Unit)
    }

    // Retorna o renueva el token de entrega simulado para la publicación
    override suspend fun requestDeliveryCode(
        listingId: String,
        forceRenew: Boolean,
    ): Result<DeliveryToken> {
        lastForceRenew = forceRenew
        deliveryError?.let { return Result.failure(it) }
        val token = if (forceRenew) renewedToken ?: nextToken else nextToken
        return Result.success(token)
    }

    // Simula la validación presencial con QR, geocerca (< 100 m) y multiplicador de volumen
    override suspend fun validatePickup(
        pickupId: String,
        scannedQr: String,
        latitude: Double,
        longitude: Double,
        confirmedVolumeCategory: String,
    ): Result<DeliveryConfirmation> {
        validationError?.let { return Result.failure(it) }
        if (pickupId.isBlank() || scannedQr.isBlank()) {
            return Result.failure(IllegalArgumentException("Datos de validación incompletos."))
        }
        if (pickupId in completedPickupIds) {
            return Result.failure(IllegalStateException("Esta entrega ya fue procesada o cancelada."))
        }
        if (expectedQrCode != null && scannedQr != expectedQrCode) {
            return Result.failure(IllegalArgumentException("El código QR escaneado es inválido."))
        }
        if (qrExpired) {
            return Result.failure(IllegalStateException("El código QR ha expirado."))
        }
        pickupLocation?.let { (targetLat, targetLng) ->
            if (haversineMeters(targetLat, targetLng, latitude, longitude) > 100.0) {
                return Result.failure(
                    IllegalStateException("Ubicación no verificada: Debe estar a menos de 100m de la entrega.")
                )
            }
        }

        val multiplier = when (confirmedVolumeCategory.trim().lowercase().replace(' ', '_')) {
            "alto", "sack", "voluminoso", "bulky" -> 3
            "medio", "large_bag", "bolsa_grande" -> 2
            else -> 1
        }
        completedPickupIds.add(pickupId)

        return Result.success(
            DeliveryConfirmation(
                success = true,
                pointsAwarded = 10 * multiplier,
                message = "Entrega validada y EcoPuntos acreditados exitosamente.",
            )
        )
    }

    // Calcula la distancia en metros entre dos coordenadas geográficas
    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadiusMeters = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * earthRadiusMeters * atan2(sqrt(a), sqrt(1 - a))
    }

    // Retorna las publicaciones disponibles cercanas aplicando radio y orden por distancia cuando hay GPS
    override suspend fun getAvailableListings(
        latitude: Double?,
        longitude: Double?,
        radiusMeters: Double,
    ): Result<List<RecyclableListing>> {
        (availableListingsError ?: error)?.let { return Result.failure(it) }
        val available = listings.filter { it.status == "disponible" }
        if (latitude == null || longitude == null) return Result.success(available)

        val withDistances = available.mapNotNull { listing ->
            val lat = listing.latitude
            val lng = listing.longitude
            if (lat == null || lng == null) {
                listing
            } else {
                val dist = haversineMeters(latitude, longitude, lat, lng)
                if (radiusMeters > 0.0 && dist > radiusMeters) null else listing.copy(distanceMeters = dist)
            }
        }.sortedBy { it.distanceMeters ?: Double.MAX_VALUE }

        return Result.success(withDistances)
    }

    // Simula la reserva 1:1 de una publicación disponible; rechaza si ya fue reservada
    override suspend fun takeDelivery(listingId: String): Result<RecyclerPickup> {
        (takeDeliveryError ?: error)?.let { return Result.failure(it) }
        val index = listings.indexOfFirst { it.id == listingId }
        if (index == -1) return Result.failure(NoSuchElementException("La publicación de material no existe."))
        val listing = listings[index]
        if (listing.status != "disponible") {
            return Result.failure(
                IllegalStateException("Esta publicación ya no se encuentra disponible (estado actual: ${listing.status}).")
            )
        }
        listings[index] = listing.copy(status = "reservado")
        val now = System.currentTimeMillis()
        val pickup = RecyclerPickup(
            id = "PKP-${pickups.size + 1}",
            listingId = listing.id,
            materialType = listing.material,
            quantityCategory = listing.volume,
            status = PickupStatus.PENDIENTE,
            listingStatus = ListingStatus.RESERVADO,
            createdAtMillis = now,
            updatedAtMillis = now,
            address = listing.address,
            neighborhood = listing.neighborhood,
            latitude = listing.latitude,
            longitude = listing.longitude,
        )
        pickups.add(0, pickup)
        return Result.success(pickup)
    }

    // Retorna las recogidas del reciclador en memoria
    override suspend fun getMyPickups(): Result<List<RecyclerPickup>> {
        (pickupsError ?: error)?.let { return Result.failure(it) }
        return Result.success(pickups.toList())
    }

    // Cancela una recogida pendiente y devuelve la publicación asociada a disponible
    override suspend fun cancelPickup(pickupId: String): Result<Unit> {
        (cancelPickupError ?: error)?.let { return Result.failure(it) }
        val index = pickups.indexOfFirst { it.id == pickupId }
        if (index == -1) return Result.failure(NoSuchElementException("La orden de recolección no existe."))
        val pickup = pickups[index]
        if (pickup.status != PickupStatus.PENDIENTE) {
            return Result.failure(IllegalStateException("Solo se pueden cancelar recolecciones en estado pendiente."))
        }
        val now = System.currentTimeMillis()
        pickups[index] = pickup.copy(
            status = PickupStatus.CANCELADO,
            listingStatus = ListingStatus.DISPONIBLE,
            updatedAtMillis = now,
            cancelledAtMillis = now,
        )
        val listingIndex = listings.indexOfFirst { it.id == pickup.listingId }
        if (listingIndex != -1) {
            listings[listingIndex] = listings[listingIndex].copy(status = "disponible")
        }
        return Result.success(Unit)
    }
}

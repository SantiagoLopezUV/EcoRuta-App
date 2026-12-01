package com.ecoruta.app.core.testing

// Repositorio de economía circular en memoria para pruebas unitarias sin red ni base de datos
// Permite simular publicaciones de reciclaje, consulta individual y emisión de tokens QR

import com.ecoruta.app.features.circular_economy.domain.model.DeliveryConfirmation
import com.ecoruta.app.features.circular_economy.domain.model.DeliveryToken
import com.ecoruta.app.features.circular_economy.domain.model.RecyclableListing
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
    var expectedQrCode: String? = null
    var qrExpired: Boolean = false
    var pickupLocation: Pair<Double, Double>? = null
    val completedPickupIds = mutableSetOf<String>()

    var nextToken = DeliveryToken(
        token = "ECO-TEST-0001",
        expiresAtMillis = System.currentTimeMillis() + 300_000L,
    )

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

    // Retorna el token de entrega simulado para la publicación
    override suspend fun requestDeliveryCode(listingId: String): Result<DeliveryToken> =
        deliveryError?.let { Result.failure(it) } ?: Result.success(nextToken)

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
}

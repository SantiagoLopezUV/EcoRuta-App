package com.ecoruta.app.features.circular_economy.domain.repository

// Contrato de dominio para operaciones de reciclaje y bolsa comunitaria
// Declaración abstracta para publicar, reclamar 1:1 y validar entrega presencial

import com.ecoruta.app.features.circular_economy.domain.model.DeliveryConfirmation
import com.ecoruta.app.features.circular_economy.domain.model.DeliveryToken
import com.ecoruta.app.features.circular_economy.domain.model.RecyclableListing
import com.ecoruta.app.features.circular_economy.domain.model.RecyclerPickup

interface CircularEconomyRepository {
    
    // Registra una nueva publicación de material reciclable
    suspend fun createListing(
        materialType: String,
        quantityCategory: String,
        latitude: Double,
        longitude: Double,
        address: String = "",
        neighborhood: String = "",
        photoUrl: String? = null,
        otherMaterial: String? = null,
    ): Result<RecyclableListing>

    // Consulta las publicaciones de reciclaje del ciudadano o comercio autenticado
    suspend fun getMyListings(): Result<List<RecyclableListing>>

    // Retorna una publicación individual por su identificador
    suspend fun getListing(id: String): Result<RecyclableListing>

    // Cancela una publicación propia de material reciclable actualizando su estado a cancelado
    suspend fun cancelListing(id: String): Result<Unit>
    
    // Obtiene o regenera un token de entrega de un solo uso válido por 5 minutos para la publicación indicada
    suspend fun requestDeliveryCode(
        listingId: String,
        forceRenew: Boolean = false,
    ): Result<DeliveryToken>

    // Valida la entrega presencial mediante QR escaneado, posición GPS < 100mt y volumen confirmado
    suspend fun validatePickup(
        pickupId: String,
        scannedQr: String,
        latitude: Double,
        longitude: Double,
        confirmedVolumeCategory: String,
    ): Result<DeliveryConfirmation>

    // Consulta las publicaciones disponibles cercanas mediante RPC PostGIS para recicladores aprobados
    suspend fun getAvailableListings(
        latitude: Double? = null,
        longitude: Double? = null,
        radiusMeters: Double = 10_000.0,
    ): Result<List<RecyclableListing>>

    // Reserva 1:1 una publicación disponible; el primer reciclador que la toma gana
    suspend fun takeDelivery(listingId: String): Result<RecyclerPickup>

    // Consulta las recogidas del reciclador autenticado con su publicación asociada
    suspend fun getMyPickups(): Result<List<RecyclerPickup>>

    // Cancela una recogida pendiente y devuelve la publicación a disponible
    suspend fun cancelPickup(pickupId: String): Result<Unit>
}

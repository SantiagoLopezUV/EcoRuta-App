package com.ecoruta.app.features.circular_economy

// Pruebas unitarias para las operaciones del repositorio de economía circular y mapeo DTO
// Valida inserción de ofertas, consulta de listados, código QR dinámico y conversión PostGIS

import com.ecoruta.app.core.testing.FakeCircularEconomyRepository
import com.ecoruta.app.features.circular_economy.data.remote.dto.ListingDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.PickupConfirmationDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.PickupQrDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.PickupValidationRequestDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.RecyclerPickupDto
import com.ecoruta.app.features.circular_economy.data.remote.dto.normalizeVolumeCategory
import com.ecoruta.app.features.circular_economy.data.remote.dto.toDomain
import com.ecoruta.app.features.circular_economy.data.remote.dto.toJsonObject
import com.ecoruta.app.features.circular_economy.domain.model.DeliveryToken
import com.ecoruta.app.features.circular_economy.domain.model.ListingStatus
import com.ecoruta.app.features.circular_economy.domain.model.PickupStatus
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CircularEconomyRepositoryTest {

    private lateinit var repository: FakeCircularEconomyRepository

    @Before
    fun setUp() {
        repository = FakeCircularEconomyRepository()
    }

    @Test
    fun createListing_success_addsToListAndReturnsListing() = runTest {
        val initialCount = repository.listings.size
        val result = repository.createListing(
            materialType = "PET",
            quantityCategory = "LARGE_BAG",
            latitude = 4.0847,
            longitude = -76.1953,
            address = "Calle 25 #12-30",
            neighborhood = "Centro",
            photoUrl = "https://storage.supabase.co/listings/test.jpg",
        )

        assertTrue("La inserción debe completarse exitosamente", result.isSuccess)
        val listing = result.getOrNull()
        assertNotNull(listing)
        assertEquals("PET", listing?.material)
        assertEquals("LARGE_BAG", listing?.volume)
        assertEquals("Calle 25 #12-30", listing?.address)
        assertEquals(4.0847, listing?.latitude ?: 0.0, 0.0001)
        assertEquals(-76.1953, listing?.longitude ?: 0.0, 0.0001)
        assertEquals(initialCount + 1, repository.listings.size)
    }

    @Test
    fun createListing_withError_returnsFailure() = runTest {
        repository.error = RuntimeException("Error simulado de red o base de datos")

        val result = repository.createListing(
            materialType = "CARDBOARD",
            quantityCategory = "SMALL_BAG",
            latitude = 4.08,
            longitude = -76.19,
        )

        assertTrue("Debe retornar fallo cuando ocurre un error en el repositorio", result.isFailure)
        assertEquals("Error simulado de red o base de datos", result.exceptionOrNull()?.message)
    }

    @Test
    fun getMyListings_success_returnsAllUserListings() = runTest {
        val result = repository.getMyListings()

        assertTrue("La consulta debe ser exitosa", result.isSuccess)
        val list = result.getOrNull()
        assertNotNull(list)
        assertEquals(3, list?.size)
    }

    @Test
    fun getMyListings_withError_returnsFailure() = runTest {
        repository.error = RuntimeException("No se pudieron cargar las publicaciones")

        val result = repository.getMyListings()

        assertTrue("Debe retornar fallo al ocurrir un error", result.isFailure)
        assertEquals("No se pudieron cargar las publicaciones", result.exceptionOrNull()?.message)
    }

    @Test
    fun getListing_success_returnsMatchingListing() = runTest {
        val result = repository.getListing("LST-01")

        assertTrue("Debe retornar exitosamente el listing solicitado", result.isSuccess)
        val listing = result.getOrNull()
        assertNotNull(listing)
        assertEquals("LST-01", listing?.id)
        assertEquals("PET", listing?.material)
    }

    @Test
    fun getListing_notFound_returnsFailure() = runTest {
        val result = repository.getListing("NON-EXISTENT")

        assertTrue("Debe retornar fallo cuando no se encuentra el listing", result.isFailure)
    }

    @Test
    fun requestDeliveryCode_success_returnsDeliveryToken() = runTest {
        repository.nextToken = DeliveryToken(token = "ECO-QR-9999", expiresAtMillis = 1_800_000_000_000L)

        val result = repository.requestDeliveryCode("LST-01")

        assertTrue("Debe obtener exitosamente el token de entrega", result.isSuccess)
        val token = result.getOrNull()
        assertNotNull(token)
        assertEquals("ECO-QR-9999", token?.token)
        assertEquals(1_800_000_000_000L, token?.expiresAtMillis)
    }

    @Test
    fun requestDeliveryCode_withError_returnsFailure() = runTest {
        repository.deliveryError = RuntimeException("Servicio de tokens no disponible")

        val result = repository.requestDeliveryCode("LST-01")

        assertTrue("Debe retornar fallo cuando ocurre un error al solicitar el token", result.isFailure)
        assertEquals("Servicio de tokens no disponible", result.exceptionOrNull()?.message)
    }

    @Test
    fun listingDto_toDomain_mapsFieldsCorrectly() {
        val dto = ListingDto(
            id = "test-uuid-1234",
            ownerId = "owner-uuid-5678",
            materialType = "GLASS",
            quantityCategory = "BULKY",
            location = "SRID=4326;POINT(-76.1953 4.0847)",
            status = "disponible",
            address = "Carrera 40 #10-15",
            neighborhood = "Victoria",
            photoUrl = "https://example.com/glass.jpg",
            createdAt = "2026-11-20T10:30:00Z",
        )

        val domain = dto.toDomain()

        assertEquals("test-uuid-1234", domain.id)
        assertEquals("ECO-REC-1234", domain.code)
        assertEquals("GLASS", domain.material)
        assertEquals("BULKY", domain.volume)
        assertEquals("Carrera 40 #10-15", domain.address)
        assertEquals("disponible", domain.status)
        assertEquals(4.0847, domain.latitude ?: 0.0, 0.0001)
        assertEquals(-76.1953, domain.longitude ?: 0.0, 0.0001)
        assertEquals("Victoria", domain.neighborhood)
        assertEquals("https://example.com/glass.jpg", domain.photoUrl)
        assertEquals("owner-uuid-5678", domain.ownerId)
    }

    @Test
    fun pickupQrDto_toDomain_mapsTokenAndExpiryCorrectly() {
        val dto = PickupQrDto(
            id = "pickup-uuid-001",
            listingId = "listing-uuid-002",
            recyclerId = "recycler-uuid-003",
            qrCode = "ECO-PKP-ABCD1234",
            qrExpiresAt = "2026-11-20T12:00:00Z",
            status = "pendiente",
        )

        val domain = dto.toDomain()

        assertEquals("ECO-PKP-ABCD1234", domain.token)
        assertTrue("La marca de tiempo debe ser mayor a cero", domain.expiresAtMillis > 0)
    }

    @Test
    fun validatePickup_successWithinGeofence_returnsPointsByVolume() = runTest {
        repository.expectedQrCode = "ECO-QR-1234"
        repository.pickupLocation = 4.0847 to -76.1953

        val lowResult = repository.validatePickup(
            pickupId = "PKP-01",
            scannedQr = "ECO-QR-1234",
            latitude = 4.0848,
            longitude = -76.1953,
            confirmedVolumeCategory = "bajo",
        )
        val midResult = repository.validatePickup(
            pickupId = "PKP-02",
            scannedQr = "ECO-QR-1234",
            latitude = 4.0847,
            longitude = -76.1953,
            confirmedVolumeCategory = "medio",
        )
        val highResult = repository.validatePickup(
            pickupId = "PKP-03",
            scannedQr = "ECO-QR-1234",
            latitude = 4.0847,
            longitude = -76.1953,
            confirmedVolumeCategory = "alto",
        )

        assertTrue(lowResult.isSuccess)
        assertEquals(10, lowResult.getOrNull()?.pointsAwarded)
        assertTrue(midResult.isSuccess)
        assertEquals(20, midResult.getOrNull()?.pointsAwarded)
        assertTrue(highResult.isSuccess)
        assertEquals(30, highResult.getOrNull()?.pointsAwarded)
    }

    @Test
    fun validatePickup_invalidQr_returnsFailure() = runTest {
        repository.expectedQrCode = "ECO-QR-VALID"

        val result = repository.validatePickup(
            pickupId = "PKP-01",
            scannedQr = "ECO-QR-WRONG",
            latitude = 4.0847,
            longitude = -76.1953,
            confirmedVolumeCategory = "medio",
        )

        assertTrue(result.isFailure)
        assertEquals("El código QR escaneado es inválido.", result.exceptionOrNull()?.message)
    }

    @Test
    fun validatePickup_expiredQr_returnsFailure() = runTest {
        repository.qrExpired = true

        val result = repository.validatePickup(
            pickupId = "PKP-01",
            scannedQr = "ECO-QR-1234",
            latitude = 4.0847,
            longitude = -76.1953,
            confirmedVolumeCategory = "bajo",
        )

        assertTrue(result.isFailure)
        assertEquals("El código QR ha expirado.", result.exceptionOrNull()?.message)
    }

    @Test
    fun validatePickup_reusedPickup_returnsFailure() = runTest {
        val first = repository.validatePickup(
            pickupId = "PKP-01",
            scannedQr = "ECO-QR-1234",
            latitude = 4.0847,
            longitude = -76.1953,
            confirmedVolumeCategory = "bajo",
        )
        val second = repository.validatePickup(
            pickupId = "PKP-01",
            scannedQr = "ECO-QR-1234",
            latitude = 4.0847,
            longitude = -76.1953,
            confirmedVolumeCategory = "bajo",
        )

        assertTrue(first.isSuccess)
        assertTrue(second.isFailure)
        assertEquals("Esta entrega ya fue procesada o cancelada.", second.exceptionOrNull()?.message)
    }

    @Test
    fun validatePickup_outsideGeofence_returnsFailure() = runTest {
        repository.pickupLocation = 4.0847 to -76.1953

        val result = repository.validatePickup(
            pickupId = "PKP-01",
            scannedQr = "ECO-QR-1234",
            latitude = 4.0900,
            longitude = -76.2000,
            confirmedVolumeCategory = "alto",
        )

        assertTrue(result.isFailure)
        assertEquals(
            "Ubicación no verificada: Debe estar a menos de 100m de la entrega.",
            result.exceptionOrNull()?.message,
        )
    }

    @Test
    fun validatePickup_networkError_returnsFailure() = runTest {
        repository.validationError = RuntimeException("Error de conexión con Supabase")

        val result = repository.validatePickup(
            pickupId = "PKP-01",
            scannedQr = "ECO-QR-1234",
            latitude = 4.0847,
            longitude = -76.1953,
            confirmedVolumeCategory = "medio",
        )

        assertTrue(result.isFailure)
        assertEquals("Error de conexión con Supabase", result.exceptionOrNull()?.message)
    }

    @Test
    fun pickupConfirmationDto_toDomain_mapsFieldsCorrectly() {
        val dto = PickupConfirmationDto(
            success = true,
            pointsAwarded = 30,
            message = "Entrega validada y EcoPuntos acreditados exitosamente.",
        )

        val domain = dto.toDomain()

        assertTrue(domain.success)
        assertEquals(30, domain.pointsAwarded)
        assertEquals("Entrega validada y EcoPuntos acreditados exitosamente.", domain.message)
    }

    @Test
    fun normalizeVolumeCategory_mapsAppAndDbValuesCorrectly() {
        assertEquals("bajo", normalizeVolumeCategory("SMALL_BAG"))
        assertEquals("bajo", normalizeVolumeCategory("bajo"))
        assertEquals("medio", normalizeVolumeCategory("LARGE_BAG"))
        assertEquals("medio", normalizeVolumeCategory("BOLSA_GRANDE"))
        assertEquals("alto", normalizeVolumeCategory("SACK"))
        assertEquals("alto", normalizeVolumeCategory("VOLUMINOSO"))
    }

    @Test
    fun pickupValidationRequestDto_toJsonObject_mapsRpcParameters() {
        val request = PickupValidationRequestDto(
            pickupId = "pickup-uuid-123",
            scannedQr = "ECO-QR-5678",
            recyclerLat = 4.0847,
            recyclerLng = -76.1953,
            confirmedVolumeCategory = "alto",
        )

        val json = request.toJsonObject()

        assertEquals("pickup-uuid-123", json["p_pickup_id"]?.jsonPrimitive?.content)
        assertEquals("ECO-QR-5678", json["p_scanned_qr"]?.jsonPrimitive?.content)
        assertEquals(4.0847, json["p_recycler_lat"]?.jsonPrimitive?.double ?: 0.0, 0.0001)
        assertEquals(-76.1953, json["p_recycler_lng"]?.jsonPrimitive?.double ?: 0.0, 0.0001)
        assertEquals("alto", json["p_confirmed_volume_category"]?.jsonPrimitive?.content)
    }

    @Test
    fun getAvailableListings_returnsOnlyDisponibleListings() = runTest {
        val result = repository.getAvailableListings()

        assertTrue(result.isSuccess)
        val available = result.getOrNull().orEmpty()
        assertEquals(1, available.size)
        assertEquals("LST-03", available.first().id)
    }

    @Test
    fun takeDelivery_firstRecyclerWins_secondAttemptFails() = runTest {
        val first = repository.takeDelivery("LST-03")
        val second = repository.takeDelivery("LST-03")

        assertTrue(first.isSuccess)
        assertEquals(PickupStatus.PENDIENTE, first.getOrNull()?.status)
        assertEquals(ListingStatus.RESERVADO, first.getOrNull()?.listingStatus)
        assertTrue(second.isFailure)
    }

    @Test
    fun cancelPickup_restoresListingToDisponible() = runTest {
        val pickup = repository.takeDelivery("LST-03").getOrThrow()

        val cancelResult = repository.cancelPickup(pickup.id)
        val availableAfter = repository.getAvailableListings().getOrThrow()

        assertTrue(cancelResult.isSuccess)
        assertTrue(availableAfter.any { it.id == "LST-03" })
    }

    @Test
    fun recyclerPickupDto_toDomain_mapsEmbeddedListingFields() {
        val dto = RecyclerPickupDto(
            id = "pkp-uuid-1",
            listingId = "lst-uuid-1",
            status = "pendiente",
            createdAt = "2026-11-30T10:00:00Z",
            listing = ListingDto(
                id = "lst-uuid-1",
                ownerId = "owner-1",
                materialType = "PET",
                quantityCategory = "BOLSA_GRANDE",
                location = "SRID=4326;POINT(-76.1953 4.0847)",
                status = "reservado",
                address = "Calle 25 #10-20",
                neighborhood = "Centro",
            ),
        )

        val domain = dto.toDomain()

        assertEquals("pkp-uuid-1", domain.id)
        assertEquals("lst-uuid-1", domain.listingId)
        assertEquals("PET", domain.materialType)
        assertEquals("BOLSA_GRANDE", domain.quantityCategory)
        assertEquals(PickupStatus.PENDIENTE, domain.status)
        assertEquals(ListingStatus.RESERVADO, domain.listingStatus)
        assertEquals("Calle 25 #10-20", domain.address)
        assertEquals("Centro", domain.neighborhood)
        assertEquals(4.0847, domain.latitude ?: 0.0, 0.0001)
        assertEquals(-76.1953, domain.longitude ?: 0.0, 0.0001)
    }

    @Test
    fun getAvailableListings_withGps_filtersByRadiusAndOrdersByDistance() = runTest {
        repository.listings.clear()
        repository.createListing("PET", "BOLSA_GRANDE", latitude = 4.2500, longitude = -76.3500)
        repository.createListing("CARTON", "BOLSA_PEQUEÑA", latitude = 4.0860, longitude = -76.1960)
        repository.createListing("VIDRIO", "VOLUMINOSO", latitude = 4.0848, longitude = -76.1954)

        val result = repository.getAvailableListings(
            latitude = 4.0847,
            longitude = -76.1953,
            radiusMeters = 5_000.0,
        )

        assertTrue(result.isSuccess)
        val nearby = result.getOrNull().orEmpty()
        assertEquals(2, nearby.size)
        assertEquals("VIDRIO", nearby[0].material)
        assertEquals("CARTON", nearby[1].material)
        assertTrue((nearby[0].distanceMeters ?: Double.MAX_VALUE) < (nearby[1].distanceMeters ?: 0.0))
    }

    @Test
    fun listingDto_toDomain_preservesServerDistanceMeters() {
        val dto = ListingDto(
            id = "nearby-uuid-1",
            ownerId = "owner-1",
            materialType = "PET",
            quantityCategory = "BOLSA_GRANDE",
            location = "SRID=4326;POINT(-76.1953 4.0847)",
            status = "disponible",
            distanceMeters = 342.5,
        )

        val domain = dto.toDomain()

        assertEquals(342.5, domain.distanceMeters ?: 0.0, 0.01)
    }
}

package com.ecoruta.app.features.circular_economy.presentation.deliveries_map

// ViewModel para el mapa de entregas de reciclaje
// Consulta ofertas disponibles y recogidas reservadas, ordena por cercanía y gestiona la reserva 1:1

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.features.circular_economy.domain.model.PickupStatus
import com.ecoruta.app.features.circular_economy.domain.model.RecyclableListing
import com.ecoruta.app.features.circular_economy.domain.model.RecyclerPickup
import com.ecoruta.app.features.circular_economy.domain.repository.CircularEconomyRepository
import com.ecoruta.app.features.circular_economy.presentation.publish.MaterialType
import com.ecoruta.app.features.circular_economy.presentation.publish.PublicationStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// Alias compatible con la nomenclatura de ECO-1036
typealias RecyclerRouteViewModel = RecyclerDeliveriesViewModel

@HiltViewModel
class RecyclerDeliveriesViewModel @Inject constructor(
    private val repository: CircularEconomyRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(RecyclerDeliveriesUiState(isLoading = true))
    val state: StateFlow<RecyclerDeliveriesUiState> = _state.asStateFlow()

    private var recyclerLatitude: Double? = null
    private var recyclerLongitude: Double? = null

    init {
        loadDeliveries()
    }

    // Carga en paralelo las ofertas disponibles y las recogidas pendientes del reciclador
    fun loadDeliveries(clearError: Boolean = true) {
        viewModelScope.launch {
            _state.update {
                it.copy(
                    isLoading = true,
                    errorMessage = if (clearError) null else it.errorMessage,
                )
            }

            val availableDeferred = async {
                repository.getAvailableListings(
                    latitude = recyclerLatitude,
                    longitude = recyclerLongitude,
                )
            }
            val pickupsDeferred = async { repository.getMyPickups() }
            val availableResult = availableDeferred.await()
            val pickupsResult = pickupsDeferred.await()

            if (availableResult.isFailure && pickupsResult.isFailure) {
                val message = availableResult.exceptionOrNull()?.message
                    ?: "No se pudieron cargar las entregas disponibles."
                _state.update { it.copy(isLoading = false, errorMessage = message) }
                return@launch
            }

            val available = availableResult.getOrDefault(emptyList())
            val pendingPickups = pickupsResult.getOrDefault(emptyList())
                .filter { it.status == PickupStatus.PENDIENTE }

            val mapped = buildDeliveryList(available, pendingPickups)
            _state.update { current ->
                current.copy(
                    deliveries = mapped,
                    isLoading = false,
                    errorMessage = if (clearError) {
                        availableResult.exceptionOrNull()?.message?.takeIf { available.isEmpty() && pendingPickups.isEmpty() }
                    } else {
                        current.errorMessage
                    },
                )
            }
        }
    }

    // Actualiza la ubicación del reciclador y recalcula distancias y orden de paradas
    fun onLocationUpdated(latitude: Double, longitude: Double) {
        recyclerLatitude = latitude
        recyclerLongitude = longitude
        loadDeliveries()
    }

    fun onMaterialFilterChange(material: MaterialType?) {
        _state.update { it.copy(materialFilter = material, selectedId = null) }
    }

    fun onStatusFilterChange(status: PublicationStatus) {
        _state.update { it.copy(statusFilter = status, selectedId = null) }
    }

    fun onDeliverySelected(id: String) {
        _state.update { it.copy(selectedId = id) }
    }

    fun onExpandList() {
        _state.update { it.copy(isListExpanded = true) }
    }

    fun onCollapseList() {
        _state.update { it.copy(isListExpanded = false) }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    // Reserva una entrega disponible o abre directamente el escáner si ya está reservada por este reciclador
    fun takeDelivery(delivery: RecyclerDelivery) {
        val current = _state.value
        if (current.isTaking) return

        if (delivery.status == PublicationStatus.RESERVADO && !delivery.pickupId.isNullOrBlank()) {
            _state.update {
                it.copy(
                    takenDelivery = delivery,
                    takenPickup = RecyclerPickup(
                        id = delivery.pickupId,
                        listingId = delivery.id,
                        materialType = delivery.material.name,
                        quantityCategory = delivery.volume,
                        status = PickupStatus.PENDIENTE,
                        listingStatus = com.ecoruta.app.features.circular_economy.domain.model.ListingStatus.RESERVADO,
                        createdAtMillis = System.currentTimeMillis(),
                        updatedAtMillis = System.currentTimeMillis(),
                        address = delivery.area,
                        latitude = delivery.latitude,
                        longitude = delivery.longitude,
                    ),
                )
            }
            return
        }

        viewModelScope.launch {
            _state.update { it.copy(isTaking = true, errorMessage = null) }
            repository.takeDelivery(delivery.id).fold(
                onSuccess = { pickup ->
                    val reservedDelivery = delivery.copy(
                        status = PublicationStatus.RESERVADO,
                        pickupId = pickup.id,
                    )
                    _state.update { state ->
                        val updatedList = state.deliveries.map { item ->
                            if (item.id == delivery.id) reservedDelivery else item
                        }
                        state.copy(
                            deliveries = updatedList,
                            isTaking = false,
                            isListExpanded = false,
                            takenPickup = pickup,
                            takenDelivery = reservedDelivery,
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            isTaking = false,
                            errorMessage = error.message ?: "No se pudo reservar la entrega.",
                        )
                    }
                    loadDeliveries(clearError = false)
                },
            )
        }
    }

    // Limpia el evento de navegación una vez consumido por RecyclerNavGraph
    fun onTakenPickupConsumed() {
        _state.update { it.copy(takenPickup = null, takenDelivery = null) }
    }

    // Construye y ordena las entregas por cercanía al reciclador si hay coordenadas GPS
    private fun buildDeliveryList(
        available: List<RecyclableListing>,
        pendingPickups: List<RecyclerPickup>,
    ): List<RecyclerDelivery> {
        val reservedListingIds = pendingPickups.map { it.listingId }.toSet()

        val availableItems = available
            .filter { it.id !in reservedListingIds }
            .mapIndexed { index, listing ->
                val distanceMeters = listing.distanceMeters ?: computeDistanceMeters(listing.latitude, listing.longitude)
                distanceMeters to listing.toRecyclerDelivery(index, distanceMeters)
            }

        val reservedItems = pendingPickups.mapIndexed { index, pickup ->
            val distanceMeters = computeDistanceMeters(pickup.latitude, pickup.longitude)
            distanceMeters to pickup.toRecyclerDelivery(availableItems.size + index, distanceMeters)
        }

        return (availableItems + reservedItems)
            .sortedBy { it.first ?: Double.MAX_VALUE }
            .map { it.second }
    }

    private fun RecyclableListing.toRecyclerDelivery(index: Int, distanceMeters: Double?): RecyclerDelivery {
        val materialType = parseMaterialType(material)
        val place = buildPlaceLabel(address, neighborhood)
        val (mx, my) = projectToIllustrativeMap(latitude, longitude, index)
        return RecyclerDelivery(
            id = id,
            title = formatMaterialTitle(materialType, otherMaterial),
            area = place,
            zone = neighborhood?.takeIf { it.isNotBlank() } ?: place,
            volume = formatVolumeLabel(volume),
            distance = formatDistance(distanceMeters),
            material = materialType,
            status = PublicationStatus.DISPONIBLE,
            mapX = mx,
            mapY = my,
            latitude = latitude,
            longitude = longitude,
        )
    }

    private fun RecyclerPickup.toRecyclerDelivery(index: Int, distanceMeters: Double?): RecyclerDelivery {
        val materialType = parseMaterialType(materialType)
        val place = buildPlaceLabel(address, neighborhood)
        val (mx, my) = projectToIllustrativeMap(latitude, longitude, index)
        return RecyclerDelivery(
            id = listingId,
            title = formatMaterialTitle(materialType, null),
            area = place,
            zone = neighborhood?.takeIf { it.isNotBlank() } ?: place,
            volume = formatVolumeLabel(confirmedVolumeCategory ?: quantityCategory),
            distance = formatDistance(distanceMeters),
            material = materialType,
            status = PublicationStatus.RESERVADO,
            mapX = mx,
            mapY = my,
            pickupId = id,
            latitude = latitude,
            longitude = longitude,
        )
    }

    private fun computeDistanceMeters(targetLat: Double?, targetLng: Double?): Double? {
        val rLat = recyclerLatitude ?: return null
        val rLng = recyclerLongitude ?: return null
        if (targetLat == null || targetLng == null || (targetLat == 0.0 && targetLng == 0.0)) return null
        return haversineMeters(rLat, rLng, targetLat, targetLng)
    }
}

// Convierte el tipo de material almacenado en Supabase al enum de presentación
internal fun parseMaterialType(raw: String): MaterialType = when (raw.trim().uppercase()) {
    "PET", "PLASTICO", "PLÁSTICO" -> MaterialType.PET
    "CARTON", "CARTÓN", "CARDBOARD" -> MaterialType.CARTON
    "VIDRIO", "GLASS" -> MaterialType.VIDRIO
    else -> MaterialType.OTRO
}

// Etiqueta legible del material para tarjetas de entrega y recogidas
internal fun formatMaterialTitle(material: MaterialType, otherMaterial: String?): String = when (material) {
    MaterialType.PET -> "Plástico PET"
    MaterialType.CARTON -> "Cartón y papel"
    MaterialType.VIDRIO -> "Envases de vidrio"
    MaterialType.OTRO -> otherMaterial?.takeIf { it.isNotBlank() } ?: "Material reciclable"
}

// Etiqueta legible de la categoría de volumen
internal fun formatVolumeLabel(raw: String): String = when (raw.trim().lowercase().replace(' ', '_')) {
    "bajo", "small_bag", "bolsa_pequena", "bolsa_pequeña" -> "Bolsa pequeña (< 2 kg)"
    "medio", "large_bag", "bolsa_grande" -> "Bolsa grande (2–10 kg)"
    "alto", "sack", "voluminoso", "bulky" -> "Costal / voluminoso (> 10 kg)"
    else -> raw.ifBlank { "Por confirmar" }
}

// Construye una ubicación corta combinando dirección y barrio en Tuluá
internal fun buildPlaceLabel(address: String?, neighborhood: String?): String {
    val cleanAddress = address?.trim().orEmpty()
    val cleanNeighborhood = neighborhood?.trim().orEmpty()
    return when {
        cleanAddress.isNotEmpty() && cleanNeighborhood.isNotEmpty() -> "$cleanAddress · $cleanNeighborhood"
        cleanAddress.isNotEmpty() -> cleanAddress
        cleanNeighborhood.isNotEmpty() -> "$cleanNeighborhood, Tuluá"
        else -> "Tuluá, Valle del Cauca"
    }
}

// Formatea la distancia en metros o kilómetros con coma decimal en español
internal fun formatDistance(distanceMeters: Double?): String {
    if (distanceMeters == null) return "Cerca de ti"
    return if (distanceMeters < 1000.0) {
        "${distanceMeters.toInt().coerceAtLeast(1)} m"
    } else {
        String.format(Locale.forLanguageTag("es-CO"), "%.1f km", distanceMeters / 1000.0)
    }
}

// Proyecta coordenadas reales de Tuluá sobre el lienzo ilustrativo evitando superposición exacta
private fun projectToIllustrativeMap(lat: Double?, lng: Double?, index: Int): Pair<Float, Float> {
    val jitterX = ((index % 4) - 1.5f) * 0.08f
    val jitterY = (((index / 4) % 3) - 1f) * 0.08f
    if (lat == null || lng == null || (lat == 0.0 && lng == 0.0)) {
        val x = (0.28f + (index % 3) * 0.22f).coerceIn(0.15f, 0.85f)
        val y = (0.30f + ((index / 3) % 3) * 0.20f).coerceIn(0.18f, 0.80f)
        return x to y
    }
    // Referencia geográfica aproximada del casco urbano de Tuluá (4.06..4.11, -76.22..-76.17)
    val normX = ((lng - (-76.22)) / 0.05).toFloat()
    val normY = (1.0 - (lat - 4.06) / 0.05).toFloat()
    val x = (normX.coerceIn(0.18f, 0.82f) + jitterX).coerceIn(0.14f, 0.86f)
    val y = (normY.coerceIn(0.20f, 0.78f) + jitterY).coerceIn(0.16f, 0.82f)
    return x to y
}

// Distancia geográfica en metros mediante fórmula de Haversine
internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val earthRadiusMeters = 6_371_000.0
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val a = sin(dLat / 2).pow(2) +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
    return 2 * earthRadiusMeters * atan2(sqrt(a), sqrt(1 - a))
}

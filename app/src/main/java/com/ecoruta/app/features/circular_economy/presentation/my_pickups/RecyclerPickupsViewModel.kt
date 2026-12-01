package com.ecoruta.app.features.circular_economy.presentation.my_pickups

// ViewModel de Mis recogidas del reciclador
// Carga las órdenes reservadas desde Supabase, filtra por estado y gestiona la cancelación

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.features.circular_economy.domain.model.PickupStatus
import com.ecoruta.app.features.circular_economy.domain.model.RecyclerPickup
import com.ecoruta.app.features.circular_economy.domain.repository.CircularEconomyRepository
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.buildPlaceLabel
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.formatDistance
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.formatMaterialTitle
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.formatVolumeLabel
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.haversineMeters
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.parseMaterialType
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class RecyclerPickupsViewModel @Inject constructor(
    private val repository: CircularEconomyRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(RecyclerPickupsUiState(isLoading = true))
    val state: StateFlow<RecyclerPickupsUiState> = _state.asStateFlow()

    private var recyclerLatitude: Double? = null
    private var recyclerLongitude: Double? = null

    init {
        loadPickups()
    }

    // Consulta todas las recogidas del reciclador autenticado
    fun loadPickups() {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, errorMessage = null) }
            repository.getMyPickups().fold(
                onSuccess = { pickups ->
                    _state.update {
                        it.copy(
                            pickups = pickups.map { pickup -> pickup.toPresentation() },
                            isLoading = false,
                        )
                    }
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = error.message ?: "No se pudieron cargar tus recogidas.",
                        )
                    }
                },
            )
        }
    }

    fun onLocationUpdated(latitude: Double, longitude: Double) {
        recyclerLatitude = latitude
        recyclerLongitude = longitude
        loadPickups()
    }

    fun onTabSelected(status: PickupStatus) {
        _state.update { it.copy(selectedTab = status) }
    }

    fun onCancelClick(pickupId: String) {
        _state.update { it.copy(pickupToCancelId = pickupId, errorMessage = null) }
    }

    fun onDismissCancel() {
        _state.update { it.copy(pickupToCancelId = null, isCancelling = false) }
    }

    // Ejecuta la cancelación en Supabase y recarga la lista para reflejar el nuevo estado
    fun onConfirmCancel() {
        val pickupId = _state.value.pickupToCancelId ?: return
        if (_state.value.isCancelling) return

        viewModelScope.launch {
            _state.update { it.copy(isCancelling = true, errorMessage = null) }
            repository.cancelPickup(pickupId).fold(
                onSuccess = {
                    _state.update { it.copy(pickupToCancelId = null, isCancelling = false) }
                    loadPickups()
                },
                onFailure = { error ->
                    _state.update {
                        it.copy(
                            pickupToCancelId = null,
                            isCancelling = false,
                            errorMessage = error.message ?: "No se pudo cancelar la recogida.",
                        )
                    }
                },
            )
        }
    }

    private fun RecyclerPickup.toPresentation(): RecyclerPickupItem {
        val material = parseMaterialType(materialType)
        val distanceMeters = if (recyclerLatitude != null && recyclerLongitude != null && latitude != null && longitude != null) {
            haversineMeters(recyclerLatitude!!, recyclerLongitude!!, latitude, longitude)
        } else {
            null
        }
        val dateMillis = when (status) {
            PickupStatus.COMPLETADO -> updatedAtMillis
            PickupStatus.CANCELADO -> cancelledAtMillis ?: updatedAtMillis
            PickupStatus.PENDIENTE -> null
        }
        return RecyclerPickupItem(
            id = id,
            title = formatMaterialTitle(material, null),
            location = buildPlaceLabel(address, neighborhood),
            volume = formatVolumeLabel(confirmedVolumeCategory ?: quantityCategory),
            distance = formatDistance(distanceMeters),
            status = status,
            dateLabel = dateMillis?.let(::formatShortDate),
        )
    }

    private fun formatShortDate(epochMillis: Long): String =
        SimpleDateFormat("d MMM", Locale.forLanguageTag("es-CO")).format(Date(epochMillis))
}

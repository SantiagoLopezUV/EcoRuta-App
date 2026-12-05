package com.ecoruta.app.features.routes.presentation.map

// ViewModel para el mapa de rutas de recolección
// Administra selección de barrio, carga de puntos geográficos y estado de ruta

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.features.routes.domain.model.NeighborhoodRoute
import com.ecoruta.app.features.routes.domain.repository.NeighborhoodRouteRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@HiltViewModel
class NeighborhoodRoutesViewModel @Inject constructor(
    private val repository: NeighborhoodRouteRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow<RouteUiState>(RouteUiState.Loading)
    val uiState: StateFlow<RouteUiState> = _uiState.asStateFlow()

    private var neighborhoodId: String? = null
    private var loadJob: Job? = null

    // Carga la ruta del barrio recibido y no repite la consulta si el barrio no cambió
    fun setNeighborhood(id: String) {
        val normalizedId = id.trim()
        if (normalizedId == neighborhoodId && _uiState.value !is RouteUiState.Error) return
        neighborhoodId = normalizedId
        load()
    }

    // Vuelve a consultar la ruta del barrio actual después de un error
    fun onRetry() {
        if (neighborhoodId != null) load()
    }

    // Cancela la consulta anterior para que un barrio viejo no pise el estado del nuevo
    private fun load() {
        val id = neighborhoodId.orEmpty()
        loadJob?.cancel()
        if (id.isBlank()) {
            _uiState.update { RouteUiState.NotFound }
            return
        }
        _uiState.update { RouteUiState.Loading }
        loadJob = viewModelScope.launch {
            repository.getRouteForNeighborhood(id)
                .onSuccess { route ->
                    if (!isActive || neighborhoodId != id) return@launch
                    _uiState.update {
                        if (route == null) RouteUiState.NotFound
                        else RouteUiState.Loaded(route = route.toCollectionRoute(), isSample = false)
                    }
                }
                .onFailure { error ->
                    // runCatching en el repositorio captura CancellationException; se relanza para no mostrar error falso
                    if (error is CancellationException) throw error
                    if (!isActive || neighborhoodId != id) return@launch
                    _uiState.update { RouteUiState.Error }
                }
        }
    }
}

// Convierte la ruta del dominio al modelo que pinta la pantalla
private fun NeighborhoodRoute.toCollectionRoute() = CollectionRoute(
    neighborhood = Neighborhood(id = neighborhoodId, name = neighborhoodName),
    days = serviceDays.filter { it in 1..7 }.distinct().map(::isoDayToCalendarDay),
    startMinute = startMinute,
    endMinute = endMinute,
)

// El dominio numera los días de lunes 1 a domingo 7 y la pantalla usa la numeración de Calendar
// donde domingo es 1 y lunes es 2
internal fun isoDayToCalendarDay(isoDay: Int): Int = isoDay % 7 + 1

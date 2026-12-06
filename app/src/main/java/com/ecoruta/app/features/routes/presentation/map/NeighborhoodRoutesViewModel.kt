package com.ecoruta.app.features.routes.presentation.map

// ViewModel para el mapa de rutas de recolección por barrio
// Carga paradas reales desde Supabase, escucha la posición en vivo del camión vía Realtime
// y superpone el radio de radar configurado por el ciudadano

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.features.routes.domain.model.NeighborhoodRoute
import com.ecoruta.app.features.routes.domain.model.ProximityRadarConfig
import com.ecoruta.app.features.routes.domain.model.RouteTrackingStatus
import com.ecoruta.app.features.routes.domain.repository.NeighborhoodRouteRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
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
    private var liveTrackingJob: Job? = null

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

    // Refresca la configuración del radar del ciudadano al volver desde la pantalla de configuración
    fun refreshRadar() {
        val id = neighborhoodId?.takeIf { it.isNotBlank() } ?: return
        if (_uiState.value !is RouteUiState.Loaded) return
        viewModelScope.launch {
            val radar = runCatching { repository.getRadarConfig(id).getOrNull() }
                .getOrNull()
                ?.takeIf { it.notificationsEnabled }
            if (!isActive || neighborhoodId != id) return@launch
            _uiState.update { current ->
                val loaded = current as? RouteUiState.Loaded ?: return@update current
                val radarCenter = if (radar != null) {
                    if (radar.referenceLatitude != null && radar.referenceLongitude != null) {
                        radar.referenceLatitude to radar.referenceLongitude
                    } else {
                        loaded.route.stops.firstOrNull()?.let { it.latitude to it.longitude }
                    }
                } else {
                    null
                }
                loaded.copy(
                    route = loaded.route.copy(
                        radarCenter = radarCenter,
                        radarRadiusMeters = radar?.radiusMeters,
                    ),
                )
            }
        }
    }

    // Cancela la consulta y la suscripción Realtime anteriores para que un barrio viejo no pise al nuevo
    private fun load() {
        val id = neighborhoodId.orEmpty()
        loadJob?.cancel()
        liveTrackingJob?.cancel()
        if (id.isBlank()) {
            _uiState.update { RouteUiState.NotFound }
            return
        }
        _uiState.update { RouteUiState.Loading }
        loadJob = viewModelScope.launch {
            repository.getRouteForNeighborhood(id)
                .onSuccess { route ->
                    if (!isActive || neighborhoodId != id) return@launch
                    if (route == null) {
                        _uiState.update { RouteUiState.NotFound }
                        return@launch
                    }

                    // Consulta opcional del radar ciudadano (no bloquea ni falla en modo visitante)
                    val radarConfig = runCatching { repository.getRadarConfig(id).getOrNull() }
                        .getOrNull()
                        ?.takeIf { it.notificationsEnabled }

                    _uiState.update {
                        RouteUiState.Loaded(
                            route = route.toCollectionRoute(radarConfig),
                            isSample = false,
                        )
                    }

                    route.routeId?.let { activeRouteId ->
                        startLiveTracking(expectedNeighborhoodId = id, routeId = activeRouteId)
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

    // Escucha en vivo los cambios de estado y coordenadas GPS del camión para la ruta cargada
    private fun startLiveTracking(expectedNeighborhoodId: String, routeId: String) {
        liveTrackingJob?.cancel()
        liveTrackingJob = viewModelScope.launch {
            repository.observeRouteUpdates(routeId)
                .catch { error ->
                    if (error is CancellationException) throw error
                }
                .collect { liveUpdate ->
                    if (!isActive || neighborhoodId != expectedNeighborhoodId) return@collect
                    _uiState.update { current ->
                        val loaded = current as? RouteUiState.Loaded ?: return@update current
                        if (loaded.route.routeId != liveUpdate.routeId) return@update current
                        loaded.copy(
                            route = loaded.route.copy(
                                liveStatus = liveUpdate.status.toUiStatus(),
                                truckLocation = liveUpdate.currentTruckLocation,
                            ),
                        )
                    }
                }
        }
    }
}

// Convierte la ruta del dominio y el radar opcional al modelo que pinta la pantalla
private fun NeighborhoodRoute.toCollectionRoute(radar: ProximityRadarConfig?): CollectionRoute {
    val mappedStops = stops
        .sortedBy { it.sequenceOrder }
        .map { stop ->
            RouteStopUi(
                id = stop.id,
                sequenceOrder = stop.sequenceOrder,
                label = stop.label,
                latitude = stop.latitude,
                longitude = stop.longitude,
                visited = stop.visited,
            )
        }

    val radarCenter = if (radar != null) {
        if (radar.referenceLatitude != null && radar.referenceLongitude != null) {
            radar.referenceLatitude to radar.referenceLongitude
        } else {
            mappedStops.firstOrNull()?.let { it.latitude to it.longitude }
        }
    } else {
        null
    }

    return CollectionRoute(
        neighborhood = Neighborhood(id = neighborhoodId, name = neighborhoodName),
        days = serviceDays.filter { it in 1..7 }.distinct().map(::isoDayToCalendarDay),
        startMinute = startMinute,
        endMinute = endMinute,
        liveStatus = status.toUiStatus(),
        routeId = routeId,
        routeCode = routeCode,
        routeName = routeName,
        coverageDescription = coverageDescription,
        stops = mappedStops,
        truckLocation = currentTruckLocation,
        radarCenter = radarCenter,
        radarRadiusMeters = radar?.radiusMeters,
    )
}

private fun RouteTrackingStatus.toUiStatus(): RouteLiveStatus = when (this) {
    RouteTrackingStatus.NO_INICIADA -> RouteLiveStatus.NO_INICIADA
    RouteTrackingStatus.EN_CURSO -> RouteLiveStatus.EN_CURSO
    RouteTrackingStatus.FINALIZADA -> RouteLiveStatus.FINALIZADA
}

// El dominio numera los días de lunes 1 a domingo 7 y la pantalla usa la numeración de Calendar
// donde domingo es 1 y lunes es 2
internal fun isoDayToCalendarDay(isoDay: Int): Int = isoDay % 7 + 1

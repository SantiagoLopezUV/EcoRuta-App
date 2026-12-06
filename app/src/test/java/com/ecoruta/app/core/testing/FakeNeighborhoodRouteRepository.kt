package com.ecoruta.app.core.testing

// Repositorio de barrios, rutas en vivo y radar de proximidad en memoria para pruebas unitarias sin red
// Permite simular catálogo local_areas, horarios, paradas GPS, eventos Realtime y tokens FCM

import com.ecoruta.app.features.routes.domain.model.NeighborhoodArea
import com.ecoruta.app.features.routes.domain.model.NeighborhoodRoute
import com.ecoruta.app.features.routes.domain.model.ProximityRadarConfig
import com.ecoruta.app.features.routes.domain.model.RouteLiveUpdate
import com.ecoruta.app.features.routes.domain.model.RouteStopPoint
import com.ecoruta.app.features.routes.domain.repository.NeighborhoodRouteRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter

class FakeNeighborhoodRouteRepository : NeighborhoodRouteRepository {

    var error: Throwable? = null
    var neighborhoodsError: Throwable? = null
    var tokenRegistrationError: Throwable? = null

    val neighborhoods = mutableListOf(
        NeighborhoodArea("area-centro", "El Centro"),
        NeighborhoodArea("area-esperanza", "La Esperanza"),
        NeighborhoodArea("area-principe", "El Principe"),
    )

    val customRoutes = mutableMapOf<String, NeighborhoodRoute?>()
    val radarConfigs = mutableMapOf<String, ProximityRadarConfig>()
    val registeredTokens = mutableListOf<String>()
    val liveUpdatesFlow = MutableSharedFlow<RouteLiveUpdate>(extraBufferCapacity = 16)
    var preferredNeighborhood: NeighborhoodArea? = null
    val savedPreferredIds = mutableListOf<String>()

    override suspend fun getNeighborhoods(): Result<List<NeighborhoodArea>> {
        (neighborhoodsError ?: error)?.let { return Result.failure(it) }
        return Result.success(neighborhoods.toList())
    }

    override suspend fun getPreferredNeighborhood(): Result<NeighborhoodArea?> =
        result { preferredNeighborhood }

    override suspend fun savePreferredNeighborhood(neighborhoodId: String): Result<Unit> =
        result {
            savedPreferredIds.add(neighborhoodId)
            val area = neighborhoods.firstOrNull { it.id == neighborhoodId }
                ?: NeighborhoodArea(neighborhoodId, neighborhoodId)
            preferredNeighborhood = area
        }

    override suspend fun getRouteForNeighborhood(neighborhoodId: String): Result<NeighborhoodRoute?> =
        result {
            if (neighborhoodId in customRoutes) {
                customRoutes[neighborhoodId]
            } else {
                NeighborhoodRoute(
                    neighborhoodId = neighborhoodId,
                    neighborhoodName = "La Esperanza",
                    serviceDays = listOf(1, 3, 5),
                    startMinute = 360,
                    endMinute = 720,
                    routeId = "route-$neighborhoodId",
                    routeName = "Ruta Ordinaria La Esperanza",
                    stops = listOf(
                        RouteStopPoint("pt-1", 1, "Entrada La Esperanza", 4.0792, -76.2018),
                        RouteStopPoint("pt-2", 2, "Parque Principal", 4.0781, -76.2031),
                    ),
                    routeCoordinates = listOf(4.0792 to -76.2018, 4.0781 to -76.2031),
                )
            }
        }

    override fun observeRouteUpdates(routeId: String): Flow<RouteLiveUpdate> =
        liveUpdatesFlow.filter { it.routeId == routeId }

    override suspend fun saveRadarConfig(config: ProximityRadarConfig): Result<Unit> =
        result {
            radarConfigs[config.neighborhoodId] = config
        }

    override suspend fun getRadarConfig(neighborhoodId: String): Result<ProximityRadarConfig?> =
        result {
            radarConfigs[neighborhoodId]
        }

    override suspend fun registerDeviceToken(token: String): Result<Unit> {
        tokenRegistrationError?.let { return Result.failure(it) }
        return result {
            require(token.isNotBlank()) { "Token no puede estar vacío" }
            registeredTokens.add(token)
        }
    }

    private inline fun <T> result(block: () -> T): Result<T> =
        error?.let { Result.failure(it) } ?: runCatching { block() }
}

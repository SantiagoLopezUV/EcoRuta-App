package com.ecoruta.app.features.routes.data.remote.dto

// DTOs de serialización para catálogo de barrios (local_areas), RPC de rutas activas,
// seguimiento en vivo del camión y suscripciones de radar de proximidad en Supabase

import com.ecoruta.app.features.routes.domain.model.NeighborhoodArea
import com.ecoruta.app.features.routes.domain.model.NeighborhoodRoute
import com.ecoruta.app.features.routes.domain.model.ProximityRadarConfig
import com.ecoruta.app.features.routes.domain.model.RouteLiveUpdate
import com.ecoruta.app.features.routes.domain.model.RouteStopPoint
import com.ecoruta.app.features.routes.domain.model.RouteTrackingStatus
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LocalAreaDto(
    @SerialName("id") val id: String,
    @SerialName("name") val name: String,
    @SerialName("area_type") val areaType: String = "neighborhood",
    @SerialName("is_active") val isActive: Boolean = true,
)

@Serializable
data class RoutePointRpcDto(
    @SerialName("point_id") val pointId: String,
    @SerialName("sequence_order") val sequenceOrder: Int,
    @SerialName("label") val label: String,
    @SerialName("lat") val lat: Double,
    @SerialName("lng") val lng: Double,
    @SerialName("visited") val visited: Boolean = false,
    @SerialName("visited_at") val visitedAt: String? = null,
)

@Serializable
data class NeighborhoodRouteRpcDto(
    @SerialName("route_id") val routeId: String,
    @SerialName("route_code") val routeCode: String? = null,
    @SerialName("route_name") val routeName: String? = null,
    @SerialName("coverage_description") val coverageDescription: String? = null,
    @SerialName("route_type") val routeType: String = "ordinaria",
    @SerialName("status") val status: String = "publicada",
    @SerialName("route_date") val routeDate: String? = null,
    @SerialName("local_area_id") val localAreaId: String,
    @SerialName("neighborhood_name") val neighborhoodName: String = "",
    @SerialName("service_days") val serviceDays: List<Int> = emptyList(),
    @SerialName("start_minute") val startMinute: Int = 360,
    @SerialName("end_minute") val endMinute: Int = 720,
    @SerialName("current_lat") val currentLat: Double? = null,
    @SerialName("current_lng") val currentLng: Double? = null,
    @SerialName("last_location_at") val lastLocationAt: String? = null,
    @SerialName("points") val points: List<RoutePointRpcDto> = emptyList(),
)

@Serializable
data class PreferredNeighborhoodDto(
    @SerialName("local_area_id") val localAreaId: String,
    @SerialName("neighborhood_name") val neighborhoodName: String = "",
)

@Serializable
data class RouteLivePositionDto(
    @SerialName("route_id") val routeId: String,
    @SerialName("status") val status: String = "publicada",
    @SerialName("current_lat") val currentLat: Double? = null,
    @SerialName("current_lng") val currentLng: Double? = null,
    @SerialName("last_location_at") val lastLocationAt: String? = null,
)

@Serializable
data class RadarSubscriptionRpcDto(
    @SerialName("local_area_id") val localAreaId: String,
    @SerialName("neighborhood_name") val neighborhoodName: String = "",
    @SerialName("radius_meters") val radiusMeters: Int = 500,
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("lat") val lat: Double? = null,
    @SerialName("lng") val lng: Double? = null,
)

fun LocalAreaDto.toDomain(): NeighborhoodArea = NeighborhoodArea(
    id = id,
    name = name.trim(),
)

fun String.toRouteTrackingStatus(): RouteTrackingStatus = when (trim().lowercase()) {
    "en_curso" -> RouteTrackingStatus.EN_CURSO
    "finalizada" -> RouteTrackingStatus.FINALIZADA
    else -> RouteTrackingStatus.NO_INICIADA
}

fun RoutePointRpcDto.toDomain(): RouteStopPoint = RouteStopPoint(
    id = pointId,
    sequenceOrder = sequenceOrder,
    label = label.trim(),
    latitude = lat,
    longitude = lng,
    visited = visited,
)

fun NeighborhoodRouteRpcDto.toDomain(): NeighborhoodRoute {
    val domainStops = points
        .sortedBy { it.sequenceOrder }
        .map { it.toDomain() }

    val truckLocation = if (currentLat != null && currentLng != null) {
        currentLat to currentLng
    } else {
        null
    }

    return NeighborhoodRoute(
        neighborhoodId = localAreaId,
        neighborhoodName = neighborhoodName.trim(),
        serviceDays = serviceDays,
        startMinute = startMinute,
        endMinute = endMinute,
        routeCoordinates = domainStops.map { it.latitude to it.longitude },
        routeId = routeId,
        routeCode = routeCode?.trim()?.takeIf { it.isNotEmpty() },
        routeName = routeName?.trim()?.takeIf { it.isNotEmpty() },
        coverageDescription = coverageDescription?.trim()?.takeIf { it.isNotEmpty() },
        status = status.toRouteTrackingStatus(),
        stops = domainStops,
        currentTruckLocation = truckLocation,
        lastLocationAt = lastLocationAt,
    )
}

fun PreferredNeighborhoodDto.toDomain(): NeighborhoodArea = NeighborhoodArea(
    id = localAreaId,
    name = neighborhoodName.trim(),
)

fun RouteLivePositionDto.toDomain(): RouteLiveUpdate = RouteLiveUpdate(
    routeId = routeId,
    status = status.toRouteTrackingStatus(),
    currentTruckLocation = if (currentLat != null && currentLng != null) currentLat to currentLng else null,
    lastLocationAt = lastLocationAt,
)

fun RadarSubscriptionRpcDto.toDomain(): ProximityRadarConfig = ProximityRadarConfig(
    neighborhoodId = localAreaId,
    neighborhoodName = neighborhoodName.trim(),
    radiusMeters = radiusMeters,
    notificationsEnabled = isActive,
    referenceLatitude = lat,
    referenceLongitude = lng,
)

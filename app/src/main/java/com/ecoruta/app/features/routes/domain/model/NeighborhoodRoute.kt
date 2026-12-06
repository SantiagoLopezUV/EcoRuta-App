package com.ecoruta.app.features.routes.domain.model

// Modelos de dominio puros para barrios, rutas de aseo ordinario y seguimiento en vivo del camión

// Barrio o área local activa del catálogo territorial (public.local_areas)
data class NeighborhoodArea(
    val id: String,
    val name: String,
)

// Parada geográfica ordenada de una ruta de recolección
data class RouteStopPoint(
    val id: String,
    val sequenceOrder: Int,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val visited: Boolean = false,
)

// Estado en vivo de la ejecución de una ruta por parte del chofer
enum class RouteTrackingStatus {
    NO_INICIADA,
    EN_CURSO,
    FINALIZADA,
}

// Actualización recibida por Supabase Realtime cuando el chofer inicia, mueve o finaliza el camión
data class RouteLiveUpdate(
    val routeId: String,
    val status: RouteTrackingStatus,
    val currentTruckLocation: Pair<Double, Double>? = null,
    val lastLocationAt: String? = null,
)

data class NeighborhoodRoute(
    val neighborhoodId: String,
    val neighborhoodName: String,
    val serviceDays: List<Int>,
    val startMinute: Int,
    val endMinute: Int,
    val routeCoordinates: List<Pair<Double, Double>> = emptyList(),
    val routeId: String? = null,
    val routeCode: String? = null,
    val routeName: String? = null,
    val coverageDescription: String? = null,
    val status: RouteTrackingStatus = RouteTrackingStatus.NO_INICIADA,
    val stops: List<RouteStopPoint> = emptyList(),
    val currentTruckLocation: Pair<Double, Double>? = null,
    val lastLocationAt: String? = null,
)

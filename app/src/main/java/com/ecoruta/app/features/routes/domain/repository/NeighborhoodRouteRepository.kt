package com.ecoruta.app.features.routes.domain.repository

// Contrato de dominio para consulta de barrios, rutas de recolección en vivo y radar de proximidad
// Declaración abstracta de operaciones de trazados, horarios, Realtime y notificaciones FCM

import com.ecoruta.app.features.routes.domain.model.NeighborhoodArea
import com.ecoruta.app.features.routes.domain.model.NeighborhoodRoute
import com.ecoruta.app.features.routes.domain.model.ProximityRadarConfig
import com.ecoruta.app.features.routes.domain.model.RouteLiveUpdate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

interface NeighborhoodRouteRepository {
    // Obtiene el catálogo activo de barrios disponibles (public.local_areas)
    suspend fun getNeighborhoods(): Result<List<NeighborhoodArea>> = Result.success(emptyList())

    // Consulta el barrio preferido guardado en el perfil del ciudadano autenticado
    suspend fun getPreferredNeighborhood(): Result<NeighborhoodArea?> = Result.success(null)

    // Persiste el barrio preferido en el perfil del ciudadano autenticado
    suspend fun savePreferredNeighborhood(neighborhoodId: String): Result<Unit> = Result.success(Unit)

    // Consulta la información de ruta, paradas GPS, estado en vivo y horario para un barrio específico
    suspend fun getRouteForNeighborhood(neighborhoodId: String): Result<NeighborhoodRoute?>

    // Escucha en tiempo real cambios de estado y ubicación GPS del camión para una ruta activa
    fun observeRouteUpdates(routeId: String): Flow<RouteLiveUpdate> = emptyFlow()

    // Guarda los parámetros de configuración del radar de proximidad en Supabase
    suspend fun saveRadarConfig(config: ProximityRadarConfig): Result<Unit>

    // Obtiene la configuración guardada del radar para un barrio
    suspend fun getRadarConfig(neighborhoodId: String): Result<ProximityRadarConfig?>

    // Registra el token del dispositivo (FCM) para recibir alertas push de proximidad
    suspend fun registerDeviceToken(token: String): Result<Unit>
}

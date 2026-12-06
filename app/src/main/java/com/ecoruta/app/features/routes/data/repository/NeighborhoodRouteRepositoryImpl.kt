package com.ecoruta.app.features.routes.data.repository

// Implementación concreta del repositorio de barrios, rutas de recolección en vivo y radar
// Consulta local_areas y RPCs PostGIS en Supabase, escucha Realtime en routes y delega tokens FCM

import android.os.Build
import android.util.Log
import com.ecoruta.app.features.notifications.domain.repository.FcmTokenRepository
import com.ecoruta.app.features.routes.data.remote.dto.LocalAreaDto
import com.ecoruta.app.features.routes.data.remote.dto.NeighborhoodRouteRpcDto
import com.ecoruta.app.features.routes.data.remote.dto.PreferredNeighborhoodDto
import com.ecoruta.app.features.routes.data.remote.dto.RadarSubscriptionRpcDto
import com.ecoruta.app.features.routes.data.remote.dto.RouteLivePositionDto
import com.ecoruta.app.features.routes.data.remote.dto.toDomain
import com.ecoruta.app.features.routes.domain.model.NeighborhoodArea
import com.ecoruta.app.features.routes.domain.model.NeighborhoodRoute
import com.ecoruta.app.features.routes.domain.model.ProximityRadarConfig
import com.ecoruta.app.features.routes.domain.model.RouteLiveUpdate
import com.ecoruta.app.features.routes.domain.repository.NeighborhoodRouteRepository
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperation
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.postgresChangeFlow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Singleton
class NeighborhoodRouteRepositoryImpl @Inject constructor(
    private val postgrest: Postgrest,
    private val auth: Auth,
    private val realtime: Realtime,
    private val fcmTokenRepository: FcmTokenRepository,
) : NeighborhoodRouteRepository {

    companion object {
        private const val TAG = "NeighborhoodRoutesRepo"
    }

    // Consulta el catálogo real de barrios activos de Tuluá en public.local_areas
    override suspend fun getNeighborhoods(): Result<List<NeighborhoodArea>> = runCatching {
        postgrest.from("local_areas")
            .select {
                filter {
                    eq("area_type", "neighborhood")
                    eq("is_active", true)
                }
                order(column = "name", order = Order.ASCENDING)
            }
            .decodeList<LocalAreaDto>()
            .map { it.toDomain() }
    }

    // Consulta el barrio preferido del ciudadano autenticado desde su perfil o suscripción de radar
    override suspend fun getPreferredNeighborhood(): Result<NeighborhoodArea?> = runCatching {
        if (auth.currentUserOrNull() == null) return@runCatching null
        postgrest.rpc(function = "get_my_preferred_neighborhood")
            .decodeList<PreferredNeighborhoodDto>()
            .firstOrNull()
            ?.toDomain()
    }

    // Guarda el barrio preferido en el perfil del ciudadano autenticado
    override suspend fun savePreferredNeighborhood(neighborhoodId: String): Result<Unit> = runCatching {
        if (auth.currentUserOrNull() == null) return@runCatching Unit
        val resolvedUuid = resolveLocalAreaUuid(neighborhoodId.trim()) ?: return@runCatching Unit
        postgrest.rpc(
            function = "set_my_preferred_neighborhood",
            parameters = buildJsonObject {
                put("p_local_area_id", resolvedUuid)
            },
        )
        Unit
    }

    // llama el RPC get_active_routes_by_neighborhood y mapea paradas reales y ubicación en vivo
    override suspend fun getRouteForNeighborhood(neighborhoodId: String): Result<NeighborhoodRoute?> = runCatching {
        val cleanId = neighborhoodId.trim()
        if (cleanId.isBlank()) return@runCatching null

        val resolvedUuid = resolveLocalAreaUuid(cleanId) ?: return@runCatching null

        val routes = postgrest.rpc(
            function = "get_active_routes_by_neighborhood",
            parameters = buildJsonObject {
                put("p_local_area_id", resolvedUuid)
            },
        ).decodeList<NeighborhoodRouteRpcDto>()

        routes.firstOrNull()?.toDomain()
    }

    // Escucha cambios en vivo sobre public.routes vía Supabase Realtime y refresca coordenadas decodificadas
    override fun observeRouteUpdates(routeId: String): Flow<RouteLiveUpdate> = channelFlow {
        val cleanRouteId = routeId.trim()
        if (!isValidUuid(cleanRouteId)) return@channelFlow

        val channel = realtime.channel("route-live-$cleanRouteId")
        try {
            val changeFlow = channel.postgresChangeFlow<PostgresAction.Update>(schema = "public") {
                table = "routes"
                filter(FilterOperation("id", FilterOperator.EQ, cleanRouteId))
            }

            channel.subscribe()

            changeFlow.collectLatest {
                val live = runCatching {
                    postgrest.rpc(
                        function = "get_route_live_position",
                        parameters = buildJsonObject {
                            put("p_route_id", cleanRouteId)
                        },
                    ).decodeList<RouteLivePositionDto>().firstOrNull()?.toDomain()
                }.getOrNull()

                if (live != null) {
                    send(live)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            Log.w(TAG, "Canal Realtime de ruta $cleanRouteId interrumpido: ${error.message}")
        } finally {
            withContext(NonCancellable) {
                runCatching { channel.unsubscribe() }
                runCatching { realtime.removeChannel(channel) }
            }
        }
    }

    // Persiste la suscripción del radar de proximidad en public.radar_subscriptions vía RPC
    override suspend fun saveRadarConfig(config: ProximityRadarConfig): Result<Unit> = runCatching {
        auth.currentUserOrNull()?.id
            ?: error("Debe iniciar sesión para guardar el radar de proximidad.")

        val resolvedUuid = resolveLocalAreaUuid(config.neighborhoodId.trim())
            ?: error("El barrio seleccionado no es válido.")

        postgrest.rpc(
            function = "upsert_radar_subscription",
            parameters = buildJsonObject {
                put("p_local_area_id", resolvedUuid)
                put("p_radius_meters", config.radiusMeters)
                put("p_is_active", config.notificationsEnabled)
                config.referenceLatitude?.let { put("p_lat", it) }
                config.referenceLongitude?.let { put("p_lng", it) }
            },
        )
        Unit
    }

    // Consulta la configuración guardada del radar para el barrio o el radio por defecto del perfil
    override suspend fun getRadarConfig(neighborhoodId: String): Result<ProximityRadarConfig?> = runCatching {
        if (auth.currentUserOrNull() == null) return@runCatching null
        val resolvedUuid = resolveLocalAreaUuid(neighborhoodId.trim()) ?: return@runCatching null

        postgrest.rpc(
            function = "get_my_radar_subscription",
            parameters = buildJsonObject {
                put("p_local_area_id", resolvedUuid)
            },
        ).decodeList<RadarSubscriptionRpcDto>()
            .firstOrNull()
            ?.toDomain()
    }

    // Persiste el token FCM del dispositivo en public.user_fcm_tokens
    override suspend fun registerDeviceToken(token: String): Result<Unit> {
        val deviceModel = runCatching { "${Build.MANUFACTURER} ${Build.MODEL}".trim() }
            .getOrDefault("Android")
            .ifBlank { "Android" }
        return fcmTokenRepository.registerToken(token = token.trim(), deviceModel = deviceModel)
    }

    // Si llega un UUID válido lo retorna directo
    // si llega un nombre, intenta resolverlo contra local_areas
    private suspend fun resolveLocalAreaUuid(idOrName: String): String? {
        if (isValidUuid(idOrName)) return idOrName
        val match = postgrest.from("local_areas")
            .select {
                filter {
                    eq("area_type", "neighborhood")
                    eq("is_active", true)
                    ilike("name", idOrName)
                }
                limit(1)
            }
            .decodeList<LocalAreaDto>()
            .firstOrNull()
        return match?.id
    }

    private fun isValidUuid(value: String): Boolean =
        runCatching { UUID.fromString(value) }.isSuccess
}

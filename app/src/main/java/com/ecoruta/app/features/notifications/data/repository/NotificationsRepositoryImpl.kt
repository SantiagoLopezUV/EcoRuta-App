package com.ecoruta.app.features.notifications.data.repository

// Repositorio Supabase para consultar, marcar leídas y escuchar en vivo las notificaciones del ciudadano

import android.util.Log
import com.ecoruta.app.features.notifications.data.remote.dto.NotificationDto
import com.ecoruta.app.features.notifications.data.remote.dto.toDomain
import com.ecoruta.app.features.notifications.domain.repository.NotificationsRepository
import com.ecoruta.app.features.routes.presentation.map.AppNotification
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.postgrest.query.filter.FilterOperation
import io.github.jan.supabase.postgrest.query.filter.FilterOperator
import io.github.jan.supabase.realtime.PostgresAction
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.decodeRecord
import io.github.jan.supabase.realtime.postgresChangeFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import javax.inject.Inject

class NotificationsRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
    private val realtime: Realtime,
) : NotificationsRepository {

    companion object {
        private const val TAG = "NotificationsRepo"
        private const val TABLE_NOTIFICATIONS = "notifications"
        private const val PAGE_LIMIT = 50L
    }

    override suspend fun getMyNotifications(): Result<List<AppNotification>> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("Debe iniciar sesión para consultar sus notificaciones.")

        postgrest.from(TABLE_NOTIFICATIONS)
            .select {
                filter {
                    eq("profile_id", userId)
                }
                order("created_at", Order.DESCENDING)
                limit(PAGE_LIMIT)
            }
            .decodeList<NotificationDto>()
            .map { it.toDomain() }
    }

    override suspend fun markAsRead(notificationId: String): Result<Unit> = runCatching {
        val cleanId = notificationId.trim()
        require(cleanId.isNotEmpty()) { "El identificador de la notificación es obligatorio." }

        val userId = auth.currentUserOrNull()?.id
            ?: error("Debe iniciar sesión para actualizar sus notificaciones.")

        postgrest.from(TABLE_NOTIFICATIONS).update(
            buildJsonObject {
                put("is_read", true)
            },
        ) {
            filter {
                eq("id", cleanId)
                eq("profile_id", userId)
            }
        }
        Unit
    }

    override fun observeNewNotifications(): Flow<AppNotification> = channelFlow {
        val userId = auth.currentUserOrNull()?.id ?: return@channelFlow
        val channelName = "notifications-$userId-${UUID.randomUUID().toString().take(8)}"
        val channel = realtime.channel(channelName)

        try {
            val insertFlow = channel.postgresChangeFlow<PostgresAction.Insert>(schema = "public") {
                table = TABLE_NOTIFICATIONS
                filter(FilterOperation("profile_id", FilterOperator.EQ, userId))
            }

            channel.subscribe()

            insertFlow.collect { action ->
                val notification = runCatching {
                    action.decodeRecord<NotificationDto>().toDomain()
                }.getOrNull()
                if (notification != null) {
                    send(notification)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            Log.w(TAG, "Canal Realtime de notificaciones interrumpido: ${error.message}")
        } finally {
            withContext(NonCancellable) {
                runCatching { channel.unsubscribe() }
                runCatching { realtime.removeChannel(channel) }
            }
        }
    }
}

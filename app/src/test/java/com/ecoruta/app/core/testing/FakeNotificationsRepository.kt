package com.ecoruta.app.core.testing

// Repositorio falso en memoria para pruebas unitarias de notificaciones y alertas Realtime

import com.ecoruta.app.features.notifications.domain.repository.NotificationsRepository
import com.ecoruta.app.features.routes.presentation.map.AppNotification
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

class FakeNotificationsRepository : NotificationsRepository {

    var notificationsResult: Result<List<AppNotification>> = Result.success(emptyList())
    var markAsReadResult: Result<Unit> = Result.success(Unit)
    val markedAsReadIds = mutableListOf<String>()

    private val realtimeFlow = MutableSharedFlow<AppNotification>(extraBufferCapacity = 8)

    override suspend fun getMyNotifications(): Result<List<AppNotification>> = notificationsResult

    override suspend fun markAsRead(notificationId: String): Result<Unit> {
        markedAsReadIds.add(notificationId)
        return markAsReadResult
    }

    override fun observeNewNotifications(): Flow<AppNotification> = realtimeFlow

    fun emitRealtimeNotification(notification: AppNotification) {
        realtimeFlow.tryEmit(notification)
    }
}

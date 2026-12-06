package com.ecoruta.app.features.notifications.domain.repository

// Contrato de dominio para consultar, actualizar y escuchar notificaciones reales del usuario

import com.ecoruta.app.features.routes.presentation.map.AppNotification
import kotlinx.coroutines.flow.Flow

interface NotificationsRepository {
    suspend fun getMyNotifications(): Result<List<AppNotification>>
    suspend fun markAsRead(notificationId: String): Result<Unit>
    fun observeNewNotifications(): Flow<AppNotification>
}

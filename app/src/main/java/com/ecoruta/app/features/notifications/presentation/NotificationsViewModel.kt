package com.ecoruta.app.features.notifications.presentation

// ViewModel de la bandeja de notificaciones y alertas en tiempo real del ciudadano

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.features.notifications.domain.repository.NotificationsRepository
import com.ecoruta.app.features.routes.presentation.map.AppNotification
import com.ecoruta.app.features.routes.presentation.map.NotificationsUiState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NotificationsViewModel @Inject constructor(
    private val repository: NotificationsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow<NotificationsUiState>(NotificationsUiState.Loading)
    val uiState: StateFlow<NotificationsUiState> = _uiState.asStateFlow()

    private val _incomingAlert = MutableSharedFlow<AppNotification>(extraBufferCapacity = 4)
    val incomingAlert: SharedFlow<AppNotification> = _incomingAlert.asSharedFlow()

    private var realtimeJob: Job? = null

    init {
        loadNotifications()
        startRealtimeSubscription()
    }

    fun loadNotifications() {
        _uiState.value = NotificationsUiState.Loading
        viewModelScope.launch {
            repository.getMyNotifications()
                .onSuccess { list ->
                    _uiState.value = NotificationsUiState.Loaded(
                        notifications = list,
                        isSample = false,
                    )
                }
                .onFailure {
                    _uiState.value = NotificationsUiState.Error
                }
        }
    }

    fun onRetry() {
        loadNotifications()
        if (realtimeJob == null || realtimeJob?.isActive == false) {
            startRealtimeSubscription()
        }
    }

    fun markAsRead(notificationId: String) {
        // Actualiza el estado visual de inmediato y sincroniza en segundo plano con Supabase
        _uiState.update { current ->
            if (current is NotificationsUiState.Loaded) {
                current.copy(
                    notifications = current.notifications.map { item ->
                        if (item.id == notificationId) item.copy(read = true) else item
                    },
                )
            } else {
                current
            }
        }

        viewModelScope.launch {
            repository.markAsRead(notificationId)
        }
    }

    private fun startRealtimeSubscription() {
        realtimeJob?.cancel()
        realtimeJob = viewModelScope.launch {
            repository.observeNewNotifications().collect { incoming ->
                _uiState.update { current ->
                    when (current) {
                        is NotificationsUiState.Loaded -> {
                            val deduplicated = current.notifications.filterNot { it.id == incoming.id }
                            current.copy(
                                notifications = listOf(incoming) + deduplicated,
                                isSample = false,
                            )
                        }
                        else -> NotificationsUiState.Loaded(
                            notifications = listOf(incoming),
                            isSample = false,
                        )
                    }
                }
                _incomingAlert.tryEmit(incoming)
            }
        }
    }
}

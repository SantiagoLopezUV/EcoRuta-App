package com.ecoruta.app.features.notifications.presentation

// Pruebas unitarias de NotificationsViewModel: carga real, error/reintento, marcar leída y Realtime

import com.ecoruta.app.core.testing.FakeNotificationsRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import com.ecoruta.app.features.routes.presentation.map.AppNotification
import com.ecoruta.app.features.routes.presentation.map.NotificationKind
import com.ecoruta.app.features.routes.presentation.map.NotificationsUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeRepository: FakeNotificationsRepository

    private val sampleNotification = AppNotification(
        id = "not-1",
        kind = NotificationKind.PROXIMITY,
        label = "Radar de proximidad",
        title = "El camión recolector está cerca",
        body = "Está a 320 m de tu punto en Progresar.",
        createdAtMillis = 1_760_100_000_000L,
        read = false,
        referenceId = "area-progresar",
    )

    @Before
    fun setUp() {
        fakeRepository = FakeNotificationsRepository()
    }

    @Test
    fun init_loadsRealNotificationsWithoutSampleBanner() = runTest {
        fakeRepository.notificationsResult = Result.success(listOf(sampleNotification))

        val viewModel = NotificationsViewModel(fakeRepository)
        advanceUntilIdle()

        val state = viewModel.uiState.value as NotificationsUiState.Loaded
        assertFalse(state.isSample)
        assertEquals(1, state.notifications.size)
        assertEquals("not-1", state.notifications.first().id)
    }

    @Test
    fun init_setsErrorStateAndRetryRecovers() = runTest {
        fakeRepository.notificationsResult = Result.failure(IllegalStateException("Sin red"))

        val viewModel = NotificationsViewModel(fakeRepository)
        advanceUntilIdle()

        assertEquals(NotificationsUiState.Error, viewModel.uiState.value)

        fakeRepository.notificationsResult = Result.success(listOf(sampleNotification))
        viewModel.onRetry()
        advanceUntilIdle()

        val state = viewModel.uiState.value as NotificationsUiState.Loaded
        assertEquals(1, state.notifications.size)
    }

    @Test
    fun markAsRead_updatesUiOptimisticallyAndCallsRepository() = runTest {
        fakeRepository.notificationsResult = Result.success(listOf(sampleNotification))

        val viewModel = NotificationsViewModel(fakeRepository)
        advanceUntilIdle()

        viewModel.markAsRead("not-1")
        advanceUntilIdle()

        val state = viewModel.uiState.value as NotificationsUiState.Loaded
        assertTrue(state.notifications.first().read)
        assertEquals(listOf("not-1"), fakeRepository.markedAsReadIds)
    }

    @Test
    fun realtimeInsert_prependsNotificationAndEmitsIncomingAlert() = runTest {
        fakeRepository.notificationsResult = Result.success(listOf(sampleNotification))

        val viewModel = NotificationsViewModel(fakeRepository)
        advanceUntilIdle()

        var receivedAlert: AppNotification? = null
        val collector = launch {
            receivedAlert = viewModel.incomingAlert.first()
        }
        advanceUntilIdle()

        val incoming = sampleNotification.copy(
            id = "not-2",
            title = "El camión está a 150 m",
        )
        fakeRepository.emitRealtimeNotification(incoming)
        advanceUntilIdle()
        collector.join()

        val state = viewModel.uiState.value as NotificationsUiState.Loaded
        assertEquals(listOf("not-2", "not-1"), state.notifications.map { it.id })
        assertEquals("not-2", receivedAlert?.id)
    }
}

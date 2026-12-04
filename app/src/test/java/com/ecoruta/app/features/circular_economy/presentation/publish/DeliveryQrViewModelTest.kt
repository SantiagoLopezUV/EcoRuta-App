package com.ecoruta.app.features.circular_economy.presentation.publish

// Pruebas unitarias de DeliveryQrViewModel: carga de token QR, renovación automática y errores

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.core.navigation.NavigationDestination
import com.ecoruta.app.core.testing.FakeCircularEconomyRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import com.ecoruta.app.features.circular_economy.domain.model.DeliveryToken
import com.ecoruta.app.features.circular_economy.presentation.scanner.RecyclerScannerViewModel
import com.ecoruta.app.features.circular_economy.presentation.scanner.ScanResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeliveryQrViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeRepository: FakeCircularEconomyRepository
    private lateinit var savedState: SavedStateHandle

    @Before
    fun setUp() {
        fakeRepository = FakeCircularEconomyRepository()
        savedState = SavedStateHandle(mapOf(NavigationDestination.ARG_ID to "LST-01"))
    }

    // Crea el ViewModel y cancela viewModelScope al salir para no dejar temporizadores activos en runTest
    private inline fun withViewModel(block: (DeliveryQrViewModel) -> Unit) {
        val viewModel = DeliveryQrViewModel(savedState, fakeRepository)
        try {
            block(viewModel)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun initialLoad_exposesTokenFromRepository() = runTest {
        withViewModel { viewModel ->
            runCurrent()

            val state = viewModel.state.value
            assertNotNull(state.code)
            assertEquals("ECO-TEST-0001", state.code?.token)
        }
    }

    @Test
    fun initialLoad_exposesPublicationInfo() = runTest {
        withViewModel { viewModel ->
            runCurrent()

            val state = viewModel.state.value
            assertNotNull(state.publication)
            assertEquals("LST-01", state.publication?.id)
        }
    }

    @Test
    fun initialLoad_recyclerNameExposedInPublication() = runTest {
        withViewModel { viewModel ->
            runCurrent()

            val state = viewModel.state.value
            assertEquals("Carlos Gómez", state.publication?.recycler?.name)
        }
    }

    @Test
    fun initialLoad_onDeliveryCodeFailure_setsError() = runTest {
        fakeRepository.deliveryError = RuntimeException("Token service unavailable")

        withViewModel { viewModel ->
            runCurrent()

            val state = viewModel.state.value
            assertNull(state.code)
            assertNotNull(state.error)
        }
    }

    @Test
    fun initialLoad_onListingFailure_stillLoadsToken() = runTest {
        fakeRepository.error = RuntimeException("Listing not found")

        withViewModel { viewModel ->
            runCurrent()

            val state = viewModel.state.value
            assertNotNull(state.code)
            assertNull(state.publication)
        }
    }

    @Test
    fun reload_afterError_clearsErrorAndLoadsToken() = runTest {
        fakeRepository.deliveryError = RuntimeException("Temporary error")
        withViewModel { viewModel ->
            runCurrent()
            assertNotNull(viewModel.state.value.error)

            fakeRepository.deliveryError = null
            viewModel.loadQrCode()
            runCurrent()

            val state = viewModel.state.value
            assertNull(state.error)
            assertNotNull(state.code)
        }
    }

    @Test
    fun expiredToken_doesNotAutoRefresh_untilManualRenewIsTriggered() = runTest {
        fakeRepository.nextToken = DeliveryToken(
            token = "ECO-FIRST",
            expiresAtMillis = System.currentTimeMillis() + 5_000L,
        )
        fakeRepository.renewedToken = DeliveryToken(
            token = "ECO-RENEWED",
            expiresAtMillis = System.currentTimeMillis() + 300_000L,
        )
        withViewModel { viewModel ->
            runCurrent()
            assertEquals("ECO-FIRST", viewModel.state.value.code?.token)

            // Al expirar el contador no se regenera automáticamente
            advanceTimeBy(10_000L)
            runCurrent()
            assertEquals("ECO-FIRST", viewModel.state.value.code?.token)
            assertEquals(false, fakeRepository.lastForceRenew)

            // Solo al pulsar "Generar nuevo código" solicita un token fresco
            viewModel.renewQrCode()
            runCurrent()
            assertEquals("ECO-RENEWED", viewModel.state.value.code?.token)
            assertEquals(true, fakeRepository.lastForceRenew)
        }
    }

    @Test
    fun renewQrCode_passesForceRenewTrue_andUpdatesToken() = runTest {
        fakeRepository.nextToken = DeliveryToken(
            token = "ECO-EXPIRED",
            expiresAtMillis = 1L,
        )
        fakeRepository.renewedToken = DeliveryToken(
            token = "ECO-FRESH-5M",
            expiresAtMillis = System.currentTimeMillis() + 300_000L,
        )

        withViewModel { viewModel ->
            runCurrent()
            viewModel.renewQrCode()
            runCurrent()

            assertEquals(true, fakeRepository.lastForceRenew)
            assertEquals("ECO-FRESH-5M", viewModel.state.value.code?.token)
        }
    }

    @Test
    fun state_isNotLoading_afterSuccessfulLoad() = runTest {
        withViewModel { viewModel ->
            runCurrent()

            assertTrue(!viewModel.state.value.isLoading)
        }
    }

    @Test
    fun initialLoad_beforeResponse_showsLoadingWithoutCode() = runTest {
        withViewModel { viewModel ->
            val state = viewModel.state.value
            assertTrue(state.isLoading)
            assertNull(state.code)
            assertNull(state.error)
        }
    }

    @Test
    fun initialLoad_exposesExpiryForCountdown() = runTest {
        val expiresAt = System.currentTimeMillis() + 300_000L
        fakeRepository.nextToken = DeliveryToken(token = "ECO-COUNTDOWN", expiresAtMillis = expiresAt)

        withViewModel { viewModel ->
            runCurrent()

            assertEquals(expiresAt, viewModel.state.value.code?.expiresAtMillis)
        }
    }

    @Test
    fun renewQrCode_whileRequesting_showsLoading() = runTest {
        withViewModel { viewModel ->
            runCurrent()

            viewModel.renewQrCode()

            assertTrue(viewModel.state.value.isLoading)
            runCurrent()
            assertFalse(viewModel.state.value.isLoading)
        }
    }

    @Test
    fun renewQrCode_onFailure_setsErrorWithoutCode() = runTest {
        withViewModel { viewModel ->
            runCurrent()
            assertNotNull(viewModel.state.value.code)

            fakeRepository.deliveryError = RuntimeException("Token service unavailable")
            viewModel.renewQrCode()
            runCurrent()

            val state = viewModel.state.value
            assertNull(state.code)
            assertNotNull(state.error)
            assertFalse(state.isLoading)
        }
    }

    @Test
    fun renewQrCode_newCodeInvalidatesPrevious_oldCodeRejectedWhenScanned() = runTest {
        fakeRepository.nextToken = DeliveryToken(
            token = "ECO-OLD",
            expiresAtMillis = System.currentTimeMillis() + 300_000L,
        )
        fakeRepository.renewedToken = DeliveryToken(
            token = "ECO-NEW",
            expiresAtMillis = System.currentTimeMillis() + 300_000L,
        )
        withViewModel { viewModel ->
            runCurrent()
            viewModel.renewQrCode()
            runCurrent()
            // El backend solo acepta el último código emitido para la publicación
            fakeRepository.expectedQrCode = viewModel.state.value.code?.token

            val scanner = RecyclerScannerViewModel(fakeRepository)
            try {
                scanner.onDeliverySelected(delivery = null, pickupId = "PKP-RENEW")
                scanner.onQrScanned("ECO-OLD")
                scanner.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
                runCurrent()

                assertTrue(scanner.state.value.result is ScanResult.Failed)
                assertNull(scanner.state.value.pointsAwarded)
                assertFalse("PKP-RENEW" in fakeRepository.completedPickupIds)

                scanner.onQrScanned("ECO-NEW")
                scanner.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
                runCurrent()

                assertEquals(ScanResult.Completed, scanner.state.value.result)
            } finally {
                scanner.viewModelScope.cancel()
            }
        }
    }
}

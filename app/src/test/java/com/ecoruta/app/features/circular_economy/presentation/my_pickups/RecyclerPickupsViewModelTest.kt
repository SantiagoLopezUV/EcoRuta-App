package com.ecoruta.app.features.circular_economy.presentation.my_pickups

// Pruebas unitarias de RecyclerPickupsViewModel
// Valida carga de recogidas por estado, cancelación y manejo de errores

import com.ecoruta.app.core.testing.FakeCircularEconomyRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import com.ecoruta.app.features.circular_economy.domain.model.PickupStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecyclerPickupsViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeRepository: FakeCircularEconomyRepository

    @Before
    fun setUp() {
        fakeRepository = FakeCircularEconomyRepository()
    }

    @Test
    fun initialLoad_showsPendingPickups() = runTest {
        fakeRepository.takeDelivery("LST-03")

        val viewModel = RecyclerPickupsViewModel(fakeRepository)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.isLoading)
        assertEquals(1, state.visiblePickups.size)
        assertEquals(PickupStatus.PENDIENTE, state.visiblePickups.first().status)
    }

    @Test
    fun confirmCancel_movesPickupToCancelledTabAndRestoresListing() = runTest {
        val pickup = fakeRepository.takeDelivery("LST-03").getOrThrow()
        val viewModel = RecyclerPickupsViewModel(fakeRepository)
        advanceUntilIdle()

        viewModel.onCancelClick(pickup.id)
        assertTrue(viewModel.state.value.showCancelDialog)

        viewModel.onConfirmCancel()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.showCancelDialog)
        assertTrue(viewModel.state.value.visiblePickups.isEmpty())

        viewModel.onTabSelected(PickupStatus.CANCELADO)
        assertEquals(1, viewModel.state.value.visiblePickups.size)
        assertTrue(fakeRepository.getAvailableListings().getOrThrow().any { it.id == "LST-03" })
    }

    @Test
    fun confirmCancel_onError_exposesErrorMessage() = runTest {
        val pickup = fakeRepository.takeDelivery("LST-03").getOrThrow()
        fakeRepository.cancelPickupError = RuntimeException("Error al cancelar")

        val viewModel = RecyclerPickupsViewModel(fakeRepository)
        advanceUntilIdle()

        viewModel.onCancelClick(pickup.id)
        viewModel.onConfirmCancel()
        advanceUntilIdle()

        assertEquals("Error al cancelar", viewModel.state.value.errorMessage)
        assertNotNull(viewModel.state.value.errorMessage)
    }
}

package com.ecoruta.app.features.routes.presentation.map

// Pruebas unitarias de NeighborhoodSelectionViewModel: carga de barrios desde local_areas,
// búsqueda ignorando tildes, manejo de errores con reintento y validación de selección

import com.ecoruta.app.R
import com.ecoruta.app.core.testing.FakeNeighborhoodRouteRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NeighborhoodSelectionViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeRepository: FakeNeighborhoodRouteRepository

    @Before
    fun setUp() {
        fakeRepository = FakeNeighborhoodRouteRepository()
    }

    @Test
    fun init_loadsRealNeighborhoodsWithoutSampleFlag() = runTest {
        val viewModel = NeighborhoodSelectionViewModel(fakeRepository)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.isSample)
        assertNull(state.loadError)
        assertEquals(3, state.neighborhoods.size)
        assertEquals("El Centro", state.neighborhoods.first().name)
    }

    @Test
    fun onQueryChange_filtersIgnoringAccentsAndCase() = runTest {
        val viewModel = NeighborhoodSelectionViewModel(fakeRepository)
        advanceUntilIdle()

        viewModel.onQueryChange("príncipe")

        val visible = viewModel.uiState.value.visibleNeighborhoods
        assertEquals(1, visible.size)
        assertEquals("area-principe", visible.first().id)
    }

    @Test
    fun validateAndGetSelectedId_withoutSelection_setsSelectionError() = runTest {
        val viewModel = NeighborhoodSelectionViewModel(fakeRepository)
        advanceUntilIdle()

        val selected = viewModel.validateAndGetSelectedId()

        assertNull(selected)
        assertEquals(R.string.neighborhood_required, viewModel.uiState.value.selectionError)
    }

    @Test
    fun onNeighborhoodSelected_clearsErrorAndAllowsContinue() = runTest {
        val viewModel = NeighborhoodSelectionViewModel(fakeRepository)
        advanceUntilIdle()

        viewModel.validateAndGetSelectedId()
        viewModel.onNeighborhoodSelected("area-esperanza")

        assertNull(viewModel.uiState.value.selectionError)
        assertEquals("area-esperanza", viewModel.validateAndGetSelectedId())
    }

    @Test
    fun loadFailure_setsLoadError_andRetryRecovers() = runTest {
        fakeRepository.neighborhoodsError = RuntimeException("Sin red")
        val viewModel = NeighborhoodSelectionViewModel(fakeRepository)
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isLoading)
        assertEquals(R.string.neighborhood_load_error, viewModel.uiState.value.loadError)
        assertTrue(viewModel.uiState.value.neighborhoods.isEmpty())

        fakeRepository.neighborhoodsError = null
        viewModel.onRetry()
        advanceUntilIdle()

        assertNull(viewModel.uiState.value.loadError)
        assertEquals(3, viewModel.uiState.value.neighborhoods.size)
    }
}

package com.ecoruta.app.features.routes.presentation.map

// Pruebas unitarias de NeighborhoodSelectionViewModel: carga desde local_areas, búsqueda sin tildes,
// ingreso directo cuando el usuario ya tiene barrio guardado, cambio manual y reintento ante error

import com.ecoruta.app.R
import com.ecoruta.app.core.testing.FakeNeighborhoodRouteRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import com.ecoruta.app.features.routes.data.local.PreferredNeighborhoodPreferences
import com.ecoruta.app.features.routes.domain.model.NeighborhoodArea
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
    private lateinit var fakePreferences: InMemoryNeighborhoodPreferences

    @Before
    fun setUp() {
        fakeRepository = FakeNeighborhoodRouteRepository()
        fakePreferences = InMemoryNeighborhoodPreferences()
    }

    private fun createViewModel() = NeighborhoodSelectionViewModel(fakeRepository, fakePreferences)

    @Test
    fun init_loadsRealNeighborhoodsWithoutSampleFlag() = runTest {
        val viewModel = createViewModel()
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
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.onQueryChange("príncipe")

        val visible = viewModel.uiState.value.visibleNeighborhoods
        assertEquals(1, visible.size)
        assertEquals("area-principe", visible.first().id)
    }

    @Test
    fun validateAndGetSelectedId_withoutSelection_setsSelectionError() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        val selected = viewModel.validateAndGetSelectedId()

        assertNull(selected)
        assertEquals(R.string.neighborhood_required, viewModel.uiState.value.selectionError)
    }

    @Test
    fun onNeighborhoodSelected_clearsErrorAndPersistsPreference() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.validateAndGetSelectedId()
        viewModel.onNeighborhoodSelected("area-esperanza")

        assertNull(viewModel.uiState.value.selectionError)
        assertEquals("area-esperanza", viewModel.validateAndGetSelectedId())
        advanceUntilIdle()

        assertEquals("area-esperanza", fakePreferences.getSavedNeighborhoodId())
        assertEquals(listOf("area-esperanza"), fakeRepository.savedPreferredIds)
    }

    @Test
    fun resolveInitialSelection_withSavedLocalNeighborhood_autoOpensDirectly() = runTest {
        fakePreferences.saveNeighborhoodId("area-centro")
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.resolveInitialSelection(allowChangeSelection = false)

        assertEquals("area-centro", viewModel.autoOpenNeighborhoodId.value)
    }

    @Test
    fun resolveInitialSelection_whenAllowChangeRequested_doesNotAutoOpenAndPreselectsSaved() = runTest {
        fakePreferences.saveNeighborhoodId("area-centro")
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.resolveInitialSelection(allowChangeSelection = true)

        assertNull(viewModel.autoOpenNeighborhoodId.value)
        assertEquals("area-centro", viewModel.uiState.value.selectedId)
    }

    @Test
    fun resolveInitialSelection_withoutLocalPref_fallsBackToRemoteProfileNeighborhood() = runTest {
        fakeRepository.preferredNeighborhood = NeighborhoodArea("area-principe", "El Principe")
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.resolveInitialSelection(allowChangeSelection = false)
        advanceUntilIdle()

        assertEquals("area-principe", viewModel.autoOpenNeighborhoodId.value)
        assertEquals("area-principe", fakePreferences.getSavedNeighborhoodId())
    }

    @Test
    fun loadFailure_setsLoadError_andRetryRecovers() = runTest {
        fakeRepository.neighborhoodsError = RuntimeException("Sin red")
        val viewModel = createViewModel()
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

    private class InMemoryNeighborhoodPreferences : PreferredNeighborhoodPreferences {
        private var savedId: String? = null
        override fun getSavedNeighborhoodId(): String? = savedId
        override fun saveNeighborhoodId(id: String) {
            savedId = id
        }
        override fun clear() {
            savedId = null
        }
    }
}

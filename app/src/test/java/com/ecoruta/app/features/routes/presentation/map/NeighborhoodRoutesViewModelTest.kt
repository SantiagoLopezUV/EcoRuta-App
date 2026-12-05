package com.ecoruta.app.features.routes.presentation.map

import com.ecoruta.app.core.testing.FakeNeighborhoodRouteRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import com.ecoruta.app.features.routes.domain.model.NeighborhoodRoute
import com.ecoruta.app.features.routes.domain.model.ProximityRadarConfig
import com.ecoruta.app.features.routes.domain.model.RouteLiveUpdate
import com.ecoruta.app.features.routes.domain.model.RouteTrackingStatus
import com.ecoruta.app.features.routes.domain.repository.NeighborhoodRouteRepository
import java.util.Calendar
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

// Pruebas unitarias de NeighborhoodRoutesViewModel: ruta cargada, barrio sin ruta,
// error del repositorio, reintento y cambio de barrio
@OptIn(ExperimentalCoroutinesApi::class)
class NeighborhoodRoutesViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeRepository: FakeNeighborhoodRouteRepository
    private lateinit var repository: RoutesByNeighborhoodRepository
    private lateinit var viewModel: NeighborhoodRoutesViewModel

    @Before
    fun setUp() {
        fakeRepository = FakeNeighborhoodRouteRepository()
        repository = RoutesByNeighborhoodRepository(fakeRepository)
        viewModel = NeighborhoodRoutesViewModel(repository)
    }

    @Test
    fun initialState_isLoading() {
        assertEquals(RouteUiState.Loading, viewModel.uiState.value)
    }

    @Test
    fun setNeighborhood_withRoute_showsLoadingThenLoadedRoute() = runTest {
        viewModel.setNeighborhood("la-esperanza")
        assertEquals(RouteUiState.Loading, viewModel.uiState.value)

        advanceUntilIdle()

        val state = viewModel.uiState.value as RouteUiState.Loaded
        assertFalse(state.isSample)
        assertEquals("la-esperanza", state.route.neighborhood.id)
        assertEquals("La Esperanza", state.route.neighborhood.name)
        assertEquals(360, state.route.startMinute)
        assertEquals(720, state.route.endMinute)
    }

    @Test
    fun setNeighborhood_withRoute_convertsServiceDaysToCalendarDays() = runTest {
        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        val state = viewModel.uiState.value as RouteUiState.Loaded
        assertEquals(listOf(Calendar.MONDAY, Calendar.WEDNESDAY, Calendar.FRIDAY), state.route.days)
    }

    @Test
    fun setNeighborhood_withoutRoute_showsNotFound() = runTest {
        repository.neighborhoodsWithoutRoute += "el-principe"

        viewModel.setNeighborhood("el-principe")
        advanceUntilIdle()

        assertEquals(RouteUiState.NotFound, viewModel.uiState.value)
    }

    @Test
    fun setNeighborhood_withBlankId_showsNotFoundWithoutQuerying() = runTest {
        viewModel.setNeighborhood("")
        advanceUntilIdle()

        assertEquals(RouteUiState.NotFound, viewModel.uiState.value)
        assertTrue(repository.requestedIds.isEmpty())
    }

    @Test
    fun setNeighborhood_onRepositoryFailure_showsError() = runTest {
        fakeRepository.error = RuntimeException("Sin conexión")

        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        assertEquals(RouteUiState.Error, viewModel.uiState.value)
    }

    @Test
    fun onRetry_afterFailure_loadsRoute() = runTest {
        fakeRepository.error = RuntimeException("Sin conexión")
        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        fakeRepository.error = null
        viewModel.onRetry()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value is RouteUiState.Loaded)
    }

    @Test
    fun setNeighborhood_sameNeighborhoodTwice_queriesOnlyOnce() = runTest {
        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()
        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        assertEquals(listOf("la-esperanza"), repository.requestedIds)
    }

    @Test
    fun setNeighborhood_changingNeighborhood_loadsNewRoute() = runTest {
        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        viewModel.setNeighborhood("san-nicolas")
        advanceUntilIdle()

        val state = viewModel.uiState.value as RouteUiState.Loaded
        assertEquals("san-nicolas", state.route.neighborhood.id)
        assertEquals(listOf("la-esperanza", "san-nicolas"), repository.requestedIds)
    }

    @Test
    fun setNeighborhood_changingBeforePreviousLoadEnds_keepsOnlyNewNeighborhood() = runTest {
        val firstLoadGate = CompletableDeferred<Unit>()
        repository.pendingGates["la-esperanza"] = firstLoadGate
        repository.neighborhoodsWithoutRoute += "el-principe"

        viewModel.setNeighborhood("la-esperanza")
        // Deja arrancar la primera consulta suspendida antes de cambiar de barrio y cancelarla
        runCurrent()
        viewModel.setNeighborhood("el-principe")
        advanceUntilIdle()

        assertEquals(RouteUiState.NotFound, viewModel.uiState.value)
    }

    @Test
    fun setNeighborhood_trimsWhitespaceAndDeduplicates() = runTest {
        viewModel.setNeighborhood("  la-esperanza  ")
        advanceUntilIdle()
        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        assertEquals(listOf("la-esperanza"), repository.requestedIds)
        val state = viewModel.uiState.value as RouteUiState.Loaded
        assertEquals("la-esperanza", state.route.neighborhood.id)
    }

    @Test
    fun isoDayToCalendarDay_mapsFullWeekIncludingSaturdayAndSunday() {
        assertEquals(Calendar.MONDAY, isoDayToCalendarDay(1))
        assertEquals(Calendar.TUESDAY, isoDayToCalendarDay(2))
        assertEquals(Calendar.WEDNESDAY, isoDayToCalendarDay(3))
        assertEquals(Calendar.THURSDAY, isoDayToCalendarDay(4))
        assertEquals(Calendar.FRIDAY, isoDayToCalendarDay(5))
        assertEquals(Calendar.SATURDAY, isoDayToCalendarDay(6))
        assertEquals(Calendar.SUNDAY, isoDayToCalendarDay(7))
    }

    @Test
    fun setNeighborhood_filtersInvalidAndDuplicateServiceDays() = runTest {
        repository.customServiceDays["la-esperanza"] = listOf(0, 6, 7, 7, 8)

        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        val state = viewModel.uiState.value as RouteUiState.Loaded
        assertEquals(listOf(Calendar.SATURDAY, Calendar.SUNDAY), state.route.days)
    }

    @Test
    fun setNeighborhood_mapsOrderedStopsAndActiveRadarOverlay() = runTest {
        fakeRepository.radarConfigs["la-esperanza"] = ProximityRadarConfig(
            neighborhoodId = "la-esperanza",
            neighborhoodName = "La Esperanza",
            radiusMeters = 700,
            notificationsEnabled = true,
            referenceLatitude = 4.0790,
            referenceLongitude = -76.2020,
        )

        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        val state = viewModel.uiState.value as RouteUiState.Loaded
        assertEquals(2, state.route.stops.size)
        assertEquals(1, state.route.stops.first().sequenceOrder)
        assertEquals(700, state.route.radarRadiusMeters)
        assertEquals(4.0790 to -76.2020, state.route.radarCenter)
    }

    @Test
    fun liveUpdate_updatesTruckLocationAndStatusInRealTime() = runTest {
        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        fakeRepository.liveUpdatesFlow.emit(
            RouteLiveUpdate(
                routeId = "route-la-esperanza",
                status = RouteTrackingStatus.EN_CURSO,
                currentTruckLocation = 4.0785 to -76.2025,
            ),
        )
        advanceUntilIdle()

        val state = viewModel.uiState.value as RouteUiState.Loaded
        assertEquals(RouteLiveStatus.EN_CURSO, state.route.liveStatus)
        assertEquals(4.0785 to -76.2025, state.route.truckLocation)
    }

    @Test
    fun refreshRadar_updatesGeofenceRadiusAfterReturningFromRadarScreen() = runTest {
        viewModel.setNeighborhood("la-esperanza")
        advanceUntilIdle()

        fakeRepository.radarConfigs["la-esperanza"] = ProximityRadarConfig(
            neighborhoodId = "la-esperanza",
            neighborhoodName = "La Esperanza",
            radiusMeters = 900,
            notificationsEnabled = true,
            referenceLatitude = 4.0780,
            referenceLongitude = -76.2030,
        )
        viewModel.refreshRadar()
        advanceUntilIdle()

        val state = viewModel.uiState.value as RouteUiState.Loaded
        assertEquals(900, state.route.radarRadiusMeters)
        assertEquals(4.0780 to -76.2030, state.route.radarCenter)
    }

    // Envuelve el fake compartido para simular barrios sin ruta, suspensiones y días personalizados
    private class RoutesByNeighborhoodRepository(
        private val fake: FakeNeighborhoodRouteRepository,
    ) : NeighborhoodRouteRepository by fake {

        val neighborhoodsWithoutRoute = mutableSetOf<String>()
        val requestedIds = mutableListOf<String>()
        val pendingGates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val customServiceDays = mutableMapOf<String, List<Int>>()

        override suspend fun getRouteForNeighborhood(neighborhoodId: String): Result<NeighborhoodRoute?> {
            requestedIds += neighborhoodId
            // Simula runCatching real que captura CancellationException cuando la corrutina en curso se cancela
            return runCatching {
                pendingGates[neighborhoodId]?.await()
                val route = fake.getRouteForNeighborhood(neighborhoodId).getOrThrow()
                when {
                    neighborhoodId in neighborhoodsWithoutRoute -> null
                    route == null -> null
                    neighborhoodId in customServiceDays -> route.copy(serviceDays = customServiceDays.getValue(neighborhoodId))
                    else -> route
                }
            }
        }
    }
}

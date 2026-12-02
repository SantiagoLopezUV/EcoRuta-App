package com.ecoruta.app.features.circular_economy.presentation.deliveries_map

// Pruebas unitarias de RecyclerDeliveriesViewModel (RecyclerRouteViewModel)
// Verifica carga de entregas disponibles, orden por cercanía, filtros, reserva 1:1 y errores

import com.ecoruta.app.core.testing.FakeCircularEconomyRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import com.ecoruta.app.features.circular_economy.domain.model.RecyclableListing
import com.ecoruta.app.features.circular_economy.presentation.publish.MaterialType
import com.ecoruta.app.features.circular_economy.presentation.publish.PublicationStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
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
class RecyclerDeliveriesViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeRepository: FakeCircularEconomyRepository

    @Before
    fun setUp() {
        fakeRepository = FakeCircularEconomyRepository()
    }

    @Test
    fun initialLoad_populatesAvailableDeliveriesAndStopsLoading() = runTest {
        val viewModel = RecyclerRouteViewModel(fakeRepository)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.isLoading)
        assertEquals(1, state.visibleDeliveries.size)
        assertEquals("LST-03", state.visibleDeliveries.first().id)
    }

    @Test
    fun emptyArea_exposesEmptyVisibleDeliveries() = runTest {
        fakeRepository.listings.clear()

        val viewModel = RecyclerRouteViewModel(fakeRepository)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.visibleDeliveries.isEmpty())
        assertNull(viewModel.state.value.selectedDelivery)
    }

    @Test
    fun onLocationUpdated_ordersDeliveriesByClosestDistance() = runTest {
        fakeRepository.listings.clear()
        fakeRepository.listings.addAll(
            listOf(
                RecyclableListing(
                    id = "FAR",
                    material = "PET",
                    volume = "BOLSA_GRANDE",
                    address = "Zona Norte",
                    status = "disponible",
                    latitude = 4.1100,
                    longitude = -76.2100,
                ),
                RecyclableListing(
                    id = "NEAR",
                    material = "CARTON",
                    volume = "BOLSA_PEQUEÑA",
                    address = "Centro",
                    status = "disponible",
                    latitude = 4.0848,
                    longitude = -76.1954,
                ),
            )
        )

        val viewModel = RecyclerRouteViewModel(fakeRepository)
        advanceUntilIdle()
        viewModel.onLocationUpdated(4.0847, -76.1953)
        advanceUntilIdle()

        val ids = viewModel.state.value.visibleDeliveries.map { it.id }
        assertEquals(listOf("NEAR", "FAR"), ids)
    }

    @Test
    fun takeDelivery_success_marksReservedAndEmitsTakenPickup() = runTest {
        val viewModel = RecyclerRouteViewModel(fakeRepository)
        advanceUntilIdle()
        val delivery = viewModel.state.value.visibleDeliveries.first()

        viewModel.takeDelivery(delivery)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertNotNull(state.takenPickup)
        assertEquals("LST-03", state.takenPickup?.listingId)
        assertFalse(state.isTaking)

        viewModel.onTakenPickupConsumed()
        assertNull(viewModel.state.value.takenPickup)
    }

    @Test
    fun takeDelivery_whenAlreadyTaken_setsErrorAndRefreshes() = runTest {
        val viewModel = RecyclerRouteViewModel(fakeRepository)
        advanceUntilIdle()
        val delivery = viewModel.state.value.visibleDeliveries.first()

        // Otro reciclador toma primero la publicación
        fakeRepository.takeDelivery(delivery.id)

        viewModel.takeDelivery(delivery)
        advanceUntilIdle()

        assertNotNull(viewModel.state.value.errorMessage)
        assertNull(viewModel.state.value.takenPickup)
    }

    @Test
    fun filters_byMaterialAndStatus_narrowVisibleDeliveries() = runTest {
        val viewModel = RecyclerRouteViewModel(fakeRepository)
        advanceUntilIdle()

        viewModel.onMaterialFilterChange(MaterialType.PET)
        assertTrue(viewModel.state.value.visibleDeliveries.isEmpty())

        viewModel.onMaterialFilterChange(MaterialType.VIDRIO)
        assertEquals(1, viewModel.state.value.visibleDeliveries.size)

        viewModel.onStatusFilterChange(PublicationStatus.RESERVADO)
        assertTrue(viewModel.state.value.visibleDeliveries.isEmpty())
    }
}

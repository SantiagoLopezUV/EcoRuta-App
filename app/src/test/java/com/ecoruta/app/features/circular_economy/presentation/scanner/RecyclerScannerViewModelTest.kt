package com.ecoruta.app.features.circular_economy.presentation.scanner

// Pruebas unitarias de RecyclerScannerViewModel (ScanPickupViewModel)
// Valida escaneo QR, captura GPS, cálculo de EcoPuntos por volumen y manejo de errores

import com.ecoruta.app.core.testing.FakeCircularEconomyRepository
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
class RecyclerScannerViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeRepository: FakeCircularEconomyRepository
    private lateinit var viewModel: ScanPickupViewModel

    @Before
    fun setUp() {
        fakeRepository = FakeCircularEconomyRepository()
        viewModel = ScanPickupViewModel(fakeRepository)
    }

    @Test
    fun confirmDelivery_success_awardsPointsByVolumeMultiplier() = runTest {
        fakeRepository.expectedQrCode = "ECO-PKP-1001"
        fakeRepository.pickupLocation = 4.0847 to -76.1953

        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-LOW")
        viewModel.onQrScanned("ECO-PKP-1001")
        viewModel.onVolumeSelected(DeliveredVolume.SMALL_BAG)
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        assertEquals(ScanResult.Completed, viewModel.state.value.result)
        assertEquals(10, viewModel.state.value.pointsAwarded)
        assertTrue(viewModel.state.value.validationCompleted)

        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-MID")
        viewModel.onQrScanned("ECO-PKP-1001")
        viewModel.onVolumeSelected(DeliveredVolume.LARGE_BAG)
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        assertEquals(ScanResult.Completed, viewModel.state.value.result)
        assertEquals(20, viewModel.state.value.pointsAwarded)

        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-HIGH")
        viewModel.onQrScanned("ECO-PKP-1001")
        viewModel.onVolumeSelected(DeliveredVolume.SACK)
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        assertEquals(ScanResult.Completed, viewModel.state.value.result)
        assertEquals(30, viewModel.state.value.pointsAwarded)
    }

    @Test
    fun confirmDelivery_expiredQr_failsWithExpiredReasonAndNoPoints() = runTest {
        fakeRepository.qrExpired = true
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-EXP")
        viewModel.onQrScanned("ECO-PKP-EXPIRED")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        val result = viewModel.state.value.result
        assertTrue(result is ScanResult.Failed)
        assertEquals(listOf(ScanFailureReason.EXPIRED_CODE), (result as ScanResult.Failed).reasons)
        assertNull(viewModel.state.value.pointsAwarded)
        assertTrue(viewModel.state.value.validationCompleted)
    }

    @Test
    fun confirmDelivery_reusedPickup_failsWithUsedReasonAndNoPoints() = runTest {
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-DUP")
        viewModel.onQrScanned("ECO-PKP-DUP")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()
        assertEquals(ScanResult.Completed, viewModel.state.value.result)

        viewModel.onQrScanned("ECO-PKP-DUP")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        val result = viewModel.state.value.result
        assertTrue(result is ScanResult.Failed)
        assertEquals(listOf(ScanFailureReason.USED_CODE), (result as ScanResult.Failed).reasons)
        assertNull(viewModel.state.value.pointsAwarded)
    }

    @Test
    fun confirmDelivery_outsideGeofence_failsWithInvalidLocationAndNoPoints() = runTest {
        fakeRepository.pickupLocation = 4.0847 to -76.1953
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-FAR")
        viewModel.onQrScanned("ECO-PKP-FAR")
        viewModel.confirmDelivery(latitude = 4.0950, longitude = -76.2100)
        advanceUntilIdle()

        val result = viewModel.state.value.result
        assertTrue(result is ScanResult.Failed)
        assertEquals(listOf(ScanFailureReason.INVALID_LOCATION), (result as ScanResult.Failed).reasons)
        assertNull(viewModel.state.value.pointsAwarded)
    }

    @Test
    fun confirmDelivery_withoutGpsCoordinates_failsWithInvalidLocation() = runTest {
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-NOGPS")
        viewModel.onQrScanned("ECO-PKP-NOGPS")
        viewModel.confirmDelivery()
        advanceUntilIdle()

        val result = viewModel.state.value.result
        assertTrue(result is ScanResult.Failed)
        assertEquals(listOf(ScanFailureReason.INVALID_LOCATION), (result as ScanResult.Failed).reasons)
        assertNull(viewModel.state.value.pointsAwarded)
        assertTrue(viewModel.state.value.validationCompleted)
    }

    @Test
    fun confirmDelivery_invalidQr_failsWithMessageAndNoPoints() = runTest {
        fakeRepository.expectedQrCode = "ECO-PKP-VALID"
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-BADQR")
        viewModel.onQrScanned("ECO-PKP-WRONG")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        val result = viewModel.state.value.result
        assertTrue(result is ScanResult.Failed)
        assertEquals("El código QR escaneado es inválido.", (result as ScanResult.Failed).errorMessage)
        assertNull(viewModel.state.value.pointsAwarded)
    }

    @Test
    fun onResultNavigated_andResetScan_clearTransientFlags() = runTest {
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-RESET")
        viewModel.onQrScanned("ECO-PKP-RESET")
        viewModel.onLocationCaptured(4.0847, -76.1953)
        viewModel.confirmDelivery()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.validationCompleted)

        viewModel.onResultNavigated()
        assertFalse(viewModel.state.value.validationCompleted)

        viewModel.resetScan()
        assertNull(viewModel.state.value.scannedCode)
        assertNull(viewModel.state.value.pointsAwarded)
        assertFalse(viewModel.state.value.isSubmitting)
    }
}

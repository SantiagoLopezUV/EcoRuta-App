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

    @Test
    fun confirmDelivery_whileValidating_showsSubmitting() = runTest {
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-LOAD")
        viewModel.onQrScanned("ECO-PKP-LOAD")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)

        assertTrue(viewModel.state.value.isSubmitting)
        assertFalse(viewModel.state.value.validationCompleted)

        advanceUntilIdle()
        assertFalse(viewModel.state.value.isSubmitting)
        assertTrue(viewModel.state.value.validationCompleted)
    }

    @Test
    fun confirmDelivery_doubleTap_validatesOnlyOnce() = runTest {
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-TWICE")
        viewModel.onQrScanned("ECO-PKP-TWICE")
        viewModel.onVolumeSelected(DeliveredVolume.LARGE_BAG)
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        assertEquals(ScanResult.Completed, viewModel.state.value.result)
        assertEquals(20, viewModel.state.value.pointsAwarded)
    }

    @Test
    fun confirmDelivery_withoutScannedCode_failsWithoutCrediting() = runTest {
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-NOQR")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        val result = viewModel.state.value.result
        assertTrue(result is ScanResult.Failed)
        assertEquals("El código QR escaneado es inválido.", (result as ScanResult.Failed).errorMessage)
        assertNull(viewModel.state.value.pointsAwarded)
        assertFalse("PKP-NOQR" in fakeRepository.completedPickupIds)
    }

    @Test
    fun onQrScanned_blankCode_isIgnored() = runTest {
        viewModel.onQrScanned("ECO-PKP-FIRST")
        viewModel.onQrScanned("   ")

        assertEquals("ECO-PKP-FIRST", viewModel.state.value.scannedCode)
    }

    @Test
    fun confirmDelivery_usesLastCapturedLocation() = runTest {
        fakeRepository.pickupLocation = 4.0847 to -76.1953
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-GPS")
        viewModel.onQrScanned("ECO-PKP-GPS")
        viewModel.onLocationCaptured(4.0848, -76.1954)
        viewModel.confirmDelivery()
        advanceUntilIdle()

        assertEquals(ScanResult.Completed, viewModel.state.value.result)
        assertEquals(4.0848, viewModel.state.value.latitude!!, 0.0)
    }

    @Test
    fun confirmDelivery_networkError_failsWithoutReasonsAndNoPoints() = runTest {
        fakeRepository.validationError = RuntimeException("Unable to resolve host")
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-NET")
        viewModel.onQrScanned("ECO-PKP-NET")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()

        val result = viewModel.state.value.result
        assertTrue(result is ScanResult.Failed)
        assertTrue((result as ScanResult.Failed).reasons.isEmpty())
        assertNull(viewModel.state.value.pointsAwarded)
        assertFalse(viewModel.state.value.isSubmitting)
    }

    @Test
    fun confirmDelivery_rejectedScenarios_doNotCreditPickup() = runTest {
        fakeRepository.qrExpired = true
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-EXPIRED")
        viewModel.onQrScanned("ECO-PKP-EXPIRED")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()
        assertFalse("PKP-EXPIRED" in fakeRepository.completedPickupIds)

        fakeRepository.qrExpired = false
        fakeRepository.pickupLocation = 4.0847 to -76.1953
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-TOOFAR")
        viewModel.onQrScanned("ECO-PKP-TOOFAR")
        viewModel.confirmDelivery(latitude = 4.0950, longitude = -76.2100)
        advanceUntilIdle()
        assertFalse("PKP-TOOFAR" in fakeRepository.completedPickupIds)
        assertNull(viewModel.state.value.pointsAwarded)
    }

    @Test
    fun onDeliverySelected_clearsPreviousScanResult() = runTest {
        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-OLD")
        viewModel.onQrScanned("ECO-PKP-OLD")
        viewModel.confirmDelivery(latitude = 4.0847, longitude = -76.1953)
        advanceUntilIdle()
        assertEquals(10 * 2, viewModel.state.value.pointsAwarded)

        viewModel.onDeliverySelected(delivery = null, pickupId = "PKP-NEXT")

        val state = viewModel.state.value
        assertEquals("PKP-NEXT", state.pickupId)
        assertNull(state.scannedCode)
        assertNull(state.pointsAwarded)
        assertNull(state.resultMessage)
        assertFalse(state.validationCompleted)
    }
}

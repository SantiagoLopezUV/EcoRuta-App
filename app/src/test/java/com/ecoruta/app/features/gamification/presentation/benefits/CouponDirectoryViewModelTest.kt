package com.ecoruta.app.features.gamification.presentation.benefits

// Pruebas unitarias de CouponDirectoryViewModel: catálogo, filtros y flujo de redención

import androidx.lifecycle.SavedStateHandle
import com.ecoruta.app.core.testing.FakeGamificationRepository
import com.ecoruta.app.core.testing.FakeProfileRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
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
class CouponDirectoryViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeGamificationRepository: FakeGamificationRepository
    private lateinit var fakeProfileRepository: FakeProfileRepository

    @Before
    fun setUp() {
        fakeGamificationRepository = FakeGamificationRepository()
        fakeProfileRepository = FakeProfileRepository()
    }

    private fun createViewModel(couponId: String? = null): CouponDirectoryViewModel {
        val handle = if (couponId != null) SavedStateHandle(mapOf("id" to couponId)) else SavedStateHandle()
        return CouponDirectoryViewModel(handle, fakeGamificationRepository, fakeProfileRepository)
    }

    // --- Catálogo ---

    @Test
    fun loadCatalog_exposesCouponsFromRepository() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.catalogState.value
        assertFalse(state.isLoading)
        assertEquals(fakeGamificationRepository.catalogCoupons.size, state.coupons.size)
    }

    @Test
    fun loadCatalog_exposesBalanceFromProfile() = runTest {
        fakeProfileRepository.currentProfile = fakeProfileRepository.currentProfile.copy(ecoPoints = 1_250)
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertEquals(1_250, viewModel.catalogState.value.balance)
    }

    @Test
    fun loadCatalog_onFailure_setsError() = runTest {
        fakeGamificationRepository.error = RuntimeException("Network error")
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertNotNull(viewModel.catalogState.value.error)
    }

    @Test
    fun onCategorySelected_filtersCoupons() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.onCategorySelected(CouponCategory.GROCERIES)

        val visible = viewModel.catalogState.value.visibleCoupons
        assertTrue(visible.all { it.category == CouponCategory.GROCERIES })
    }

    @Test
    fun onCategorySelected_null_showsAllCoupons() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.onCategorySelected(CouponCategory.FOOD)
        viewModel.onCategorySelected(null)

        val state = viewModel.catalogState.value
        assertEquals(state.coupons.size, state.visibleCoupons.size)
    }

    // --- Redención ---

    @Test
    fun redemptionMode_loadsSelectedCoupon() = runTest {
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        val state = viewModel.redemptionState.value
        assertFalse(state.isLoading)
        assertNotNull(state.coupon)
        assertEquals("CUP-01", state.coupon?.id)
    }

    @Test
    fun redemptionMode_onCouponNotFound_setsError() = runTest {
        fakeGamificationRepository.error = RuntimeException("Not found")
        val viewModel = createViewModel(couponId = "CUP-MISSING")
        advanceUntilIdle()

        assertNotNull(viewModel.redemptionState.value.error)
    }

    @Test
    fun onConfirmRedemption_advancesToConfirmStep() = runTest {
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        viewModel.onConfirmRedemption()

        assertEquals(RedemptionStep.CONFIRM, viewModel.redemptionState.value.step)
    }

    @Test
    fun onCancelRedemption_returnsToDetailStep() = runTest {
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()
        viewModel.onConfirmRedemption()

        viewModel.onCancelRedemption()

        assertEquals(RedemptionStep.DETAIL, viewModel.redemptionState.value.step)
    }

    @Test
    fun onRedeemConfirmed_setsRedeemedStep() = runTest {
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        viewModel.onConfirmRedemption()
        viewModel.onRedeemConfirmed()
        advanceUntilIdle()

        assertEquals(RedemptionStep.REDEEMED, viewModel.redemptionState.value.step)
        assertNotNull(viewModel.redemptionState.value.receipt)
    }

    @Test
    fun onRedeemConfirmed_onFailure_setsError() = runTest {
        fakeGamificationRepository.redeemError = RuntimeException("Redeem failed")
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        viewModel.onConfirmRedemption()
        viewModel.onRedeemConfirmed()
        advanceUntilIdle()

        assertNotNull(viewModel.redemptionState.value.error)
        assertNull(viewModel.redemptionState.value.receipt)
    }

    @Test
    fun redemptionMode_insufficientBalance_setsInsufficientStep() = runTest {
        fakeProfileRepository.currentProfile = fakeProfileRepository.currentProfile.copy(ecoPoints = 10)
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        assertEquals(RedemptionStep.INSUFFICIENT, viewModel.redemptionState.value.step)
    }

    @Test
    fun loadCatalog_whileLoading_showsLoading() = runTest {
        val viewModel = createViewModel()

        assertTrue(viewModel.catalogState.value.isLoading)
        advanceUntilIdle()
        assertFalse(viewModel.catalogState.value.isLoading)
        assertNull(viewModel.catalogState.value.error)
    }

    @Test
    fun loadCatalog_hidesCouponsWithoutStock() = runTest {
        fakeGamificationRepository.catalogCoupons[1] =
            fakeGamificationRepository.catalogCoupons[1].copy(availableQuantity = 0)

        val viewModel = createViewModel()
        advanceUntilIdle()

        val ids = viewModel.catalogState.value.coupons.map { it.id }
        assertEquals(listOf("CUP-01"), ids)
    }

    @Test
    fun loadCatalog_retryAfterFailure_clearsError() = runTest {
        fakeGamificationRepository.error = RuntimeException("Network error")
        val viewModel = createViewModel()
        advanceUntilIdle()
        assertNotNull(viewModel.catalogState.value.error)

        fakeGamificationRepository.error = null
        viewModel.loadCatalog()
        advanceUntilIdle()

        assertNull(viewModel.catalogState.value.error)
        assertEquals(fakeGamificationRepository.catalogCoupons.size, viewModel.catalogState.value.coupons.size)
    }

    @Test
    fun redemptionMode_whileLoading_showsLoading() = runTest {
        val viewModel = createViewModel(couponId = "CUP-01")

        assertTrue(viewModel.redemptionState.value.isLoading)
        advanceUntilIdle()
        assertFalse(viewModel.redemptionState.value.isLoading)
    }

    @Test
    fun onRedeemConfirmed_success_exposesReceiptAndDiscountsBalance() = runTest {
        fakeProfileRepository.currentProfile = fakeProfileRepository.currentProfile.copy(ecoPoints = 1_250)
        fakeGamificationRepository.balance = 1_250
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        viewModel.onConfirmRedemption()
        viewModel.onRedeemConfirmed()
        advanceUntilIdle()

        val receipt = viewModel.redemptionState.value.receipt
        assertNotNull(receipt)
        assertEquals(800, receipt?.balanceAfter)
        assertEquals(450, receipt?.redeemedCoupon?.pointsSpent)
        assertEquals(800, fakeGamificationRepository.balance)
        assertFalse(viewModel.redemptionState.value.isRedeeming)
    }

    @Test
    fun onRedeemConfirmed_whileRedeeming_showsRedeeming() = runTest {
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        viewModel.onConfirmRedemption()
        viewModel.onRedeemConfirmed()

        assertTrue(viewModel.redemptionState.value.isRedeeming)
        advanceUntilIdle()
        assertFalse(viewModel.redemptionState.value.isRedeeming)
    }

    @Test
    fun onRedeemConfirmed_insufficientBalance_isRejectedWithoutChangingBalance() = runTest {
        fakeProfileRepository.currentProfile = fakeProfileRepository.currentProfile.copy(ecoPoints = 1_250)
        fakeGamificationRepository.balance = 100
        val redeemedBefore = fakeGamificationRepository.redeemedCoupons.size
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        viewModel.onConfirmRedemption()
        viewModel.onRedeemConfirmed()
        advanceUntilIdle()

        val state = viewModel.redemptionState.value
        assertNotNull(state.error)
        assertNull(state.receipt)
        assertFalse(state.isRedeeming)
        assertEquals(100, fakeGamificationRepository.balance)
        assertEquals(redeemedBefore, fakeGamificationRepository.redeemedCoupons.size)
    }

    @Test
    fun onRedeemConfirmed_onFailure_keepsBalanceUnchanged() = runTest {
        fakeGamificationRepository.redeemError = RuntimeException("Redeem failed")
        val balanceBefore = fakeGamificationRepository.balance
        val viewModel = createViewModel(couponId = "CUP-01")
        advanceUntilIdle()

        viewModel.onConfirmRedemption()
        viewModel.onRedeemConfirmed()
        advanceUntilIdle()

        assertEquals(balanceBefore, fakeGamificationRepository.balance)
        assertFalse(viewModel.redemptionState.value.isRedeeming)
    }

    @Test
    fun onRedeemConfirmed_inCatalogMode_doesNotRedeem() = runTest {
        val redeemedBefore = fakeGamificationRepository.redeemedCoupons.size
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.onRedeemConfirmed()
        advanceUntilIdle()

        assertEquals(redeemedBefore, fakeGamificationRepository.redeemedCoupons.size)
        assertFalse(viewModel.redemptionState.value.isRedeeming)
    }
}

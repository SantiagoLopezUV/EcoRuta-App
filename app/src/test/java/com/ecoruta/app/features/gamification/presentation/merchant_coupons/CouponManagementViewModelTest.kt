package com.ecoruta.app.features.gamification.presentation.merchant_coupons

// Pruebas unitarias de CouponManagementViewModel: lista, formulario, validación y desactivación

import androidx.lifecycle.SavedStateHandle
import com.ecoruta.app.core.testing.FakeGamificationRepository
import com.ecoruta.app.core.testing.FakeProfileRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import com.ecoruta.app.features.gamification.domain.model.BenefitCoupon
import com.ecoruta.app.features.gamification.domain.repository.GamificationRepository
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
class CouponManagementViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var fakeGamificationRepository: FakeGamificationRepository
    private lateinit var fakeProfileRepository: FakeProfileRepository

    @Before
    fun setUp() {
        fakeGamificationRepository = FakeGamificationRepository()
        fakeProfileRepository = FakeProfileRepository()
    }

    // Simula el rechazo del backend al crear cupones, por ejemplo cuando el comercio no está aprobado
    private class RejectingCreateRepository(
        private val delegate: FakeGamificationRepository,
        private val failure: Throwable,
    ) : GamificationRepository by delegate {
        override suspend fun createCoupon(
            title: String,
            pointsCost: Int,
            quantityAvailable: Int,
            validUntilMillis: Long?,
            category: String,
            description: String,
        ): Result<BenefitCoupon> = Result.failure(failure)
    }

    // Llena el formulario con datos válidos para crear un cupón
    private fun fillValidForm(viewModel: CouponManagementViewModel) {
        viewModel.onTitleChange("Descuento 15%")
        viewModel.onDescriptionChange("Solo en frutas y verduras")
        viewModel.onPointsChange("400")
        viewModel.onQuantityChange("10")
        viewModel.onDateChange(System.currentTimeMillis() + 86_400_000L)
    }

    private fun createViewModel(couponId: String? = null): CouponManagementViewModel {
        val handle = if (couponId != null) SavedStateHandle(mapOf("id" to couponId)) else SavedStateHandle()
        return CouponManagementViewModel(handle, fakeGamificationRepository, fakeProfileRepository)
    }

    // --- Lista de cupones ---

    @Test
    fun loadCoupons_exposesCouponsFromRepository() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        val state = viewModel.couponsState.value
        assertFalse(state.isLoading)
        assertEquals(fakeGamificationRepository.coupons.size, state.coupons.size)
        assertEquals("CPN-01", state.coupons.first().id)
    }

    @Test
    fun loadCoupons_onFailure_setsError() = runTest {
        fakeGamificationRepository.error = RuntimeException("Network error")
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertTrue(viewModel.couponsState.value.hasError)
    }

    @Test
    fun deactivateCoupon_callsRepositoryAndRefreshes() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        val coupon = viewModel.couponsState.value.coupons.first()

        viewModel.onDeactivateCoupon(coupon)
        viewModel.onConfirmDeactivate()
        advanceUntilIdle()

        assertTrue(fakeGamificationRepository.deactivatedIds.contains(coupon.id))
    }

    @Test
    fun dismissDeactivate_clearsPendingCoupon() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        val coupon = viewModel.couponsState.value.coupons.first()
        viewModel.onDeactivateCoupon(coupon)
        assertNotNull(viewModel.couponsState.value.couponToDeactivate)

        viewModel.onDismissDeactivate()
        assertNull(viewModel.couponsState.value.couponToDeactivate)
    }

    // --- Formulario de creación ---

    @Test
    fun submit_withValidForm_callsCreate() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.onTitleChange("Descuento 15%")
        viewModel.onDescriptionChange("Solo en frutas y verduras")
        viewModel.onPointsChange("400")
        viewModel.onQuantityChange("10")
        viewModel.onDateChange(System.currentTimeMillis() + 86_400_000L)

        viewModel.onSubmit()
        advanceUntilIdle()

        assertEquals(1, fakeGamificationRepository.createCalls.size)
        assertFalse(viewModel.formState.value.hasError)
        assertNotNull(viewModel.publishedState.value.coupon)
        assertEquals("Descuento 15%", viewModel.publishedState.value.coupon?.title)
    }

    @Test
    fun submit_withBlankTitle_setsInvalidField() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.onDescriptionChange("Descripción válida")
        viewModel.onPointsChange("200")
        viewModel.onQuantityChange("5")
        viewModel.onDateChange(System.currentTimeMillis() + 86_400_000L)

        viewModel.onSubmit()

        assertTrue(MerchantCouponField.TITLE in viewModel.formState.value.invalidFields)
        assertEquals(0, fakeGamificationRepository.createCalls.size)
    }

    @Test
    fun submit_withNegativePoints_setsInvalidField() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.onTitleChange("Título")
        viewModel.onDescriptionChange("Descripción")
        viewModel.onPointsChange("-100")
        viewModel.onQuantityChange("5")
        viewModel.onDateChange(System.currentTimeMillis() + 86_400_000L)

        viewModel.onSubmit()

        assertTrue(MerchantCouponField.POINTS in viewModel.formState.value.invalidFields)
    }

    @Test
    fun submit_withPastDate_setsInvalidField() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.onTitleChange("Título")
        viewModel.onDescriptionChange("Descripción")
        viewModel.onPointsChange("300")
        viewModel.onQuantityChange("10")
        viewModel.onDateChange(System.currentTimeMillis() - 1_000L)

        viewModel.onSubmit()

        assertTrue(MerchantCouponField.VALID_UNTIL in viewModel.formState.value.invalidFields)
    }

    // --- Formulario de edición ---

    @Test
    fun editMode_prePopulatesFormWithCouponData() = runTest {
        val viewModel = createViewModel(couponId = "CPN-01")
        advanceUntilIdle()

        val form = viewModel.formState.value
        assertEquals("10% en toda la tienda", form.title)
        assertEquals("500", form.pointsCost)
    }

    @Test
    fun editMode_onSubmit_callsUpdate() = runTest {
        val viewModel = createViewModel(couponId = "CPN-01")
        advanceUntilIdle()
        viewModel.onTitleChange("15% en toda la tienda")
        viewModel.onDescriptionChange(viewModel.formState.value.description)
        viewModel.onPointsChange("600")
        viewModel.onQuantityChange("20")
        viewModel.onDateChange(System.currentTimeMillis() + 86_400_000L)

        viewModel.onSubmit()
        advanceUntilIdle()

        assertEquals(1, fakeGamificationRepository.updateCalls.size)
        assertEquals("CPN-01", fakeGamificationRepository.updateCalls.first()["id"])
    }

    @Test
    fun editMode_withMissingCoupon_setsMissingFlag() = runTest {
        fakeGamificationRepository.error = RuntimeException("Not found")
        val viewModel = createViewModel(couponId = "CPN-MISSING")
        advanceUntilIdle()

        assertTrue(viewModel.formState.value.isCouponMissing)
    }

    @Test
    fun loadCoupons_whileLoading_showsLoading() = runTest {
        val viewModel = createViewModel()

        assertTrue(viewModel.couponsState.value.isLoading)
        advanceUntilIdle()
        assertFalse(viewModel.couponsState.value.isLoading)
    }

    @Test
    fun submit_withEmptyForm_marksEveryRequiredField() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        viewModel.onSubmit()

        assertEquals(MerchantCouponField.entries.toSet(), viewModel.formState.value.invalidFields)
        assertFalse(viewModel.formState.value.isSaving)
        assertEquals(0, fakeGamificationRepository.createCalls.size)
    }

    @Test
    fun submit_withBlankDescription_setsInvalidField() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        fillValidForm(viewModel)
        viewModel.onDescriptionChange("   ")

        viewModel.onSubmit()

        assertEquals(setOf(MerchantCouponField.DESCRIPTION), viewModel.formState.value.invalidFields)
        assertEquals(0, fakeGamificationRepository.createCalls.size)
    }

    @Test
    fun submit_withZeroQuantity_setsInvalidField() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        fillValidForm(viewModel)
        viewModel.onQuantityChange("0")

        viewModel.onSubmit()

        assertEquals(setOf(MerchantCouponField.QUANTITY), viewModel.formState.value.invalidFields)
    }

    @Test
    fun submit_withNonNumericPoints_setsInvalidField() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        fillValidForm(viewModel)
        viewModel.onPointsChange("cien")

        viewModel.onSubmit()

        assertEquals(setOf(MerchantCouponField.POINTS), viewModel.formState.value.invalidFields)
    }

    @Test
    fun submit_withoutDate_setsInvalidField() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        fillValidForm(viewModel)
        viewModel.onDateChange(null)

        viewModel.onSubmit()

        assertEquals(setOf(MerchantCouponField.VALID_UNTIL), viewModel.formState.value.invalidFields)
    }

    @Test
    fun onFieldChange_clearsOnlyThatFieldError() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        viewModel.onSubmit()

        viewModel.onTitleChange("Nuevo título")

        val invalid = viewModel.formState.value.invalidFields
        assertFalse(MerchantCouponField.TITLE in invalid)
        assertTrue(MerchantCouponField.DESCRIPTION in invalid)
    }

    @Test
    fun submit_whileSaving_showsSavingFlag() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        fillValidForm(viewModel)

        viewModel.onSubmit()

        assertTrue(viewModel.formState.value.isSaving)
        advanceUntilIdle()
        assertFalse(viewModel.formState.value.isSaving)
    }

    @Test
    fun submit_onSaveFailure_setsErrorWithoutPublishing() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()
        fillValidForm(viewModel)
        fakeGamificationRepository.error = RuntimeException("Network error")

        var successCalled = false
        viewModel.onSubmit(onSuccess = { successCalled = true })
        advanceUntilIdle()

        val form = viewModel.formState.value
        assertTrue(form.hasError)
        assertFalse(form.isSaving)
        assertFalse(successCalled)
        assertNull(viewModel.publishedState.value.coupon)
        assertEquals("Descuento 15%", form.title)
    }

    @Test
    fun submit_unapprovedBusiness_isRejectedWithoutPublishing() = runTest {
        val rejecting = RejectingCreateRepository(
            fakeGamificationRepository,
            IllegalStateException("El comercio no está aprobado para publicar cupones"),
        )
        val viewModel = CouponManagementViewModel(SavedStateHandle(), rejecting, fakeProfileRepository)
        advanceUntilIdle()
        val couponsBefore = fakeGamificationRepository.coupons.size
        fillValidForm(viewModel)

        var successCalled = false
        viewModel.onSubmit(onSuccess = { successCalled = true })
        advanceUntilIdle()

        assertTrue(viewModel.formState.value.hasError)
        assertFalse(successCalled)
        assertNull(viewModel.publishedState.value.coupon)
        assertEquals(couponsBefore, fakeGamificationRepository.coupons.size)
    }

    @Test
    fun editMode_onSaveFailure_setsError() = runTest {
        val viewModel = createViewModel(couponId = "CPN-01")
        advanceUntilIdle()
        viewModel.onDateChange(System.currentTimeMillis() + 86_400_000L)
        fakeGamificationRepository.error = RuntimeException("Network error")

        viewModel.onSubmit()
        advanceUntilIdle()

        assertTrue(viewModel.formState.value.hasError)
        assertFalse(viewModel.formState.value.isSaving)
        assertEquals(0, fakeGamificationRepository.updateCalls.size)
    }
}

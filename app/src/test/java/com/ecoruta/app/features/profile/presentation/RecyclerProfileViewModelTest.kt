package com.ecoruta.app.features.profile.presentation

import com.ecoruta.app.R
import com.ecoruta.app.core.testing.FakeAuthRepository
import com.ecoruta.app.core.testing.FakeProfileRepository
import com.ecoruta.app.core.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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

// Pruebas del perfil real, edición, avatar, cambio de rol y cierre de sesión del reciclador
@OptIn(ExperimentalCoroutinesApi::class)
class RecyclerProfileViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var profileRepository: FakeProfileRepository
    private lateinit var authRepository: FakeAuthRepository

    @Before
    fun setUp() {
        profileRepository = FakeProfileRepository()
        authRepository = FakeAuthRepository()
        profileRepository.currentProfile = profileRepository.currentProfile.copy(
            fullName = "Alejo Reciclador",
            email = "alejo@ecoruta.co",
            activeRole = UserRole.RECICLADOR,
            approvedRoles = setOf(UserRole.CIUDADANO, UserRole.RECICLADOR),
            phone = "3106405924",
            recyclerAssociation = "Asorecicladores Tuluá",
            recyclerCompanyId = null,
            recyclerCompanyName = null,
            recyclerStatus = "aprobado",
            recyclerIdDocumentUrl = "https://supabase.co/storage/v1/object/public/institutional-docs/u1/1700000000000_cedula.pdf",
        )
    }

    @Test
    fun loadProfile_independentRecycler_populatesDetailsAndEditForm() = runTest {
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.hasError)
        assertFalse(state.isCompanyLinked)
        assertEquals("Alejo Reciclador", state.profile.fullName)
        assertEquals("310 640 5924", state.details.maskedPhone)
        assertEquals(RecyclerModality.INDEPENDENT, state.details.modality)
        assertEquals("Asorecicladores Tuluá", state.details.associationName)
        assertTrue(state.details.isApproved)

        val edit = viewModel.editState.value
        assertEquals("Alejo Reciclador", edit.fullName)
        assertEquals("310 640 5924", edit.phone)
        assertEquals("Asorecicladores Tuluá", edit.association)
        assertNull(edit.linkedCompany)
        assertEquals("cedula.pdf", edit.existingDocumentName)
    }

    @Test
    fun loadProfile_companyLinkedRecycler_setsCompanyLinkedTrueAndCompanyName() = runTest {
        profileRepository.currentProfile = profileRepository.currentProfile.copy(
            recyclerCompanyId = "11111111-1111-1111-1111-111111111111",
            recyclerCompanyName = "Cooperativa EcoVida Tuluá",
        )

        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.isCompanyLinked)
        assertEquals(RecyclerModality.COMPANY_LINKED, state.details.modality)
        assertEquals("Cooperativa EcoVida Tuluá", state.details.companyName)
        assertEquals("Cooperativa EcoVida Tuluá", viewModel.editState.value.linkedCompany)
    }

    @Test
    fun loadProfileError_setsHasErrorAndRetryRecovers() = runTest {
        profileRepository.error = IOException("Sin conexión")
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.hasError)
        assertFalse(viewModel.uiState.value.isLoading)

        profileRepository.error = null
        viewModel.refresh()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.hasError)
        assertEquals("Alejo Reciclador", viewModel.uiState.value.profile.fullName)
    }

    @Test
    fun saveProfile_validChanges_persistsInRepositoryAndUpdatesUiState() = runTest {
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        viewModel.onFullNameChange("Alejandro López")
        viewModel.onPhoneChange("315 987 6543")
        viewModel.onAssociationChange("Red Verde Tuluá")
        viewModel.saveProfile()
        advanceUntilIdle()

        assertEquals(1, profileRepository.recyclerProfileUpdates.size)
        val record = profileRepository.recyclerProfileUpdates.single()
        assertEquals("Alejandro López", record.fullName)
        assertEquals("3159876543", record.phone)
        assertEquals("Red Verde Tuluá", record.associationName)

        assertTrue(viewModel.editState.value.isSaved)
        assertNull(viewModel.editState.value.saveErrorRes)
        assertEquals("Alejandro López", viewModel.uiState.value.profile.fullName)
        assertEquals("315 987 6543", viewModel.uiState.value.details.maskedPhone)
        assertEquals("Red Verde Tuluá", viewModel.uiState.value.details.associationName)
    }

    @Test
    fun saveProfile_withPdfBytes_uploadsDocumentAndUpdatesDocumentName() = runTest {
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        viewModel.saveProfile(documentBytes = byteArrayOf(4, 5, 6), documentFileName = "nueva_cedula.pdf")
        advanceUntilIdle()

        val record = profileRepository.recyclerProfileUpdates.single()
        assertEquals("nueva_cedula.pdf", record.idDocumentFileName)
        assertEquals(3, record.idDocumentBytesSize)
        assertEquals("nueva_cedula.pdf", viewModel.editState.value.existingDocumentName)
        assertTrue(viewModel.editState.value.isSaved)
    }

    @Test
    fun saveProfile_invalidInputs_showsValidationErrorsWithoutCallingRepository() = runTest {
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        viewModel.onFullNameChange("   ")
        viewModel.onPhoneChange("6021234567")
        viewModel.saveProfile()
        advanceUntilIdle()

        assertEquals(R.string.registration_error_name_required, viewModel.editState.value.fullNameErrorRes)
        assertEquals(R.string.registration_error_phone_invalid, viewModel.editState.value.phoneErrorRes)
        assertTrue(profileRepository.recyclerProfileUpdates.isEmpty())
    }

    @Test
    fun saveProfile_repositoryError_setsSaveErrorRes() = runTest {
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        profileRepository.error = IOException("Error de red")
        viewModel.onFullNameChange("Nuevo Nombre")
        viewModel.saveProfile()
        advanceUntilIdle()

        assertFalse(viewModel.editState.value.isSaving)
        assertFalse(viewModel.editState.value.isSaved)
        assertEquals(R.string.merchant_edit_error, viewModel.editState.value.saveErrorRes)
    }

    @Test
    fun uploadAvatarAndRemoveAvatar_updatesPhotoUrlInState() = runTest {
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        viewModel.uploadAvatar(byteArrayOf(1, 2, 3), extension = "jpg")
        advanceUntilIdle()

        assertEquals(1, profileRepository.uploadedAvatars.size)
        assertNotNull(viewModel.uiState.value.profile.photoUrl)
        assertNull(viewModel.uiState.value.photoErrorRes)

        viewModel.removeAvatar()
        advanceUntilIdle()

        assertEquals(1, profileRepository.avatarRemovalCount)
        assertNull(viewModel.uiState.value.profile.photoUrl)
    }

    @Test
    fun switchRole_toApprovedRole_callsRepositoryAndEmitsEvent() = runTest {
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        val events = mutableListOf<RecyclerProfileEvent>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.toList(events) }

        viewModel.onSwitchRole(UserRole.CIUDADANO)
        advanceUntilIdle()

        assertEquals(listOf(UserRole.CIUDADANO), profileRepository.switchedRoles)
        assertEquals(listOf<RecyclerProfileEvent>(RecyclerProfileEvent.RoleSwitched(UserRole.CIUDADANO)), events)
        collector.cancel()
    }

    @Test
    fun signOut_callsAuthRepositoryAndEmitsSignedOut() = runTest {
        val viewModel = RecyclerProfileViewModel(profileRepository, authRepository)
        advanceUntilIdle()

        val events = mutableListOf<RecyclerProfileEvent>()
        val collector = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.toList(events) }

        viewModel.signOut()
        advanceUntilIdle()

        assertEquals(1, authRepository.signOutCount)
        assertEquals(listOf<RecyclerProfileEvent>(RecyclerProfileEvent.SignedOut), events)
        collector.cancel()
    }
}

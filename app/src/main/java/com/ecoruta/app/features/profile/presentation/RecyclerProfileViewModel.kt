package com.ecoruta.app.features.profile.presentation

// ViewModel compartido para el perfil, edición de datos, cambio de rol y cierre de sesión del reciclador

import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.R
import com.ecoruta.app.core.ui.components.PickedDocument
import com.ecoruta.app.features.auth.domain.repository.AuthRepository
import com.ecoruta.app.features.profile.domain.model.Profile
import com.ecoruta.app.features.profile.domain.repository.ProfileRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Estado visual del perfil del reciclador y operaciones de cuenta
data class RecyclerProfileUiState(
    val isLoading: Boolean = true,
    val hasError: Boolean = false,
    val profile: UserProfile = SampleRecyclerProfile,
    val details: RecyclerProfileDetails = RecyclerProfileDetails(
        maskedPhone = "—",
        modality = RecyclerModality.INDEPENDENT,
        isApproved = false,
    ),
    val isCompanyLinked: Boolean = false,
    val localPhoto: Uri? = null,
    val isUpdatingPhoto: Boolean = false,
    @StringRes val photoErrorRes: Int? = null,
    val isSwitchingRole: Boolean = false,
    @StringRes val switchErrorRes: Int? = null,
    val isSigningOut: Boolean = false,
)

// Eventos de navegación de una sola vez del módulo de perfil reciclador
sealed interface RecyclerProfileEvent {
    data class RoleSwitched(val role: UserRole) : RecyclerProfileEvent
    data object SignedOut : RecyclerProfileEvent
}

@HiltViewModel
class RecyclerProfileViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RecyclerProfileUiState())
    val uiState: StateFlow<RecyclerProfileUiState> = _uiState.asStateFlow()

    private val _editState = MutableStateFlow(RecyclerEditProfileUiState())
    val editState: StateFlow<RecyclerEditProfileUiState> = _editState.asStateFlow()

    private val _events = Channel<RecyclerProfileEvent>(Channel.BUFFERED)
    val events: Flow<RecyclerProfileEvent> = _events.receiveAsFlow()

    private var lastLoadedProfile: Profile? = null

    init {
        loadProfile()
    }

    // Recarga los datos reales del reciclador desde Supabase
    fun refresh() {
        loadProfile()
    }

    // Consulta el perfil en Supabase y actualiza tanto la vista principal como los datos base de edición
    fun loadProfile() {
        if (_uiState.value.isSwitchingRole || _uiState.value.isSigningOut) return
        _uiState.update { it.copy(isLoading = lastLoadedProfile == null, hasError = false) }
        viewModelScope.launch {
            profileRepository.getProfile()
                .onSuccess { profile -> applyLoadedProfile(profile) }
                .onFailure {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            hasError = lastLoadedProfile == null,
                        )
                    }
                }
        }
    }

    // Prepara el formulario de edición con los últimos datos persistidos del reciclador
    fun prepareEditForm() {
        val profile = lastLoadedProfile
        if (profile == null) {
            loadProfile()
            return
        }
        _editState.value = profile.toEditProfileUiState()
    }

    fun onFullNameChange(value: String) {
        _editState.update {
            it.copy(fullName = value, fullNameErrorRes = null, saveErrorRes = null, isSaved = false)
        }
    }

    fun onPhoneChange(value: String) {
        _editState.update {
            it.copy(phone = value, phoneErrorRes = null, saveErrorRes = null, isSaved = false)
        }
    }

    fun onAssociationChange(value: String) {
        _editState.update {
            it.copy(association = value, saveErrorRes = null, isSaved = false)
        }
    }

    fun onDocumentPicked(document: PickedDocument) {
        val sizeBytes = document.sizeBytes
        if (sizeBytes != null && sizeBytes > MAX_PDF_SIZE_BYTES) {
            _editState.update {
                it.copy(documentErrorRes = R.string.role_request_error_pdf_size, saveErrorRes = null)
            }
            return
        }
        _editState.update {
            it.copy(
                idDocument = document,
                documentErrorRes = null,
                saveErrorRes = null,
                isSaved = false,
            )
        }
    }

    fun onDocumentRemoved() {
        _editState.update {
            it.copy(
                idDocument = null,
                existingDocumentName = null,
                documentErrorRes = null,
                saveErrorRes = null,
                isSaved = false,
            )
        }
    }

    // Valida los campos editables y persiste los cambios en Supabase
    fun saveProfile(documentBytes: ByteArray? = null, documentFileName: String? = null) {
        val current = _editState.value
        if (current.isSaving) return

        val fullNameError = validateRecyclerEditFullName(current.fullName)
        val phoneError = validateRecyclerEditPhone(current.phone)
        val hasNewDocument = current.idDocument != null || documentBytes != null
        val documentError = if (hasNewDocument && documentBytes == null) {
            R.string.recycler_application_error_document
        } else {
            null
        }

        _editState.update {
            it.copy(
                fullNameErrorRes = fullNameError,
                phoneErrorRes = phoneError,
                documentErrorRes = documentError,
                saveErrorRes = null,
                isSaved = false,
            )
        }

        if (fullNameError != null || phoneError != null || documentError != null) return

        _editState.update { it.copy(isSaving = true) }
        val resolvedFileName = documentFileName ?: current.idDocument?.name
        viewModelScope.launch {
            profileRepository.updateRecyclerProfile(
                fullName = current.fullName.trim(),
                phone = current.phone.replace(" ", "").trim(),
                associationName = current.association.trim().takeIf { it.isNotBlank() },
                idDocumentBytes = documentBytes,
                idDocumentFileName = resolvedFileName,
            ).onSuccess { updated ->
                applyLoadedProfile(updated)
                _editState.value = updated.toEditProfileUiState().copy(isSaved = true)
            }.onFailure {
                _editState.update {
                    it.copy(
                        isSaving = false,
                        isSaved = false,
                        saveErrorRes = R.string.merchant_edit_error,
                    )
                }
            }
        }
    }

    // Sube la nueva fotografía al bucket avatars y actualiza el perfil en Supabase
    fun uploadAvatar(imageBytes: ByteArray, localUri: Uri? = null, extension: String = "jpg") {
        if (_uiState.value.isUpdatingPhoto) return
        _uiState.update {
            it.copy(
                localPhoto = localUri ?: it.localPhoto,
                isUpdatingPhoto = true,
                photoErrorRes = null,
            )
        }
        viewModelScope.launch {
            profileRepository.updateAvatar(imageBytes, extension)
                .onSuccess { publicUrl ->
                    lastLoadedProfile = lastLoadedProfile?.copy(photoUrl = publicUrl)
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile.copy(photoUrl = publicUrl),
                            isUpdatingPhoto = false,
                            photoErrorRes = null,
                        )
                    }
                }
                .onFailure {
                    _uiState.update { state ->
                        state.copy(
                            localPhoto = null,
                            isUpdatingPhoto = false,
                            photoErrorRes = R.string.profile_photo_error,
                        )
                    }
                }
        }
    }

    // Elimina la fotografía actual en Supabase y limpia la vista previa local
    fun removeAvatar() {
        if (_uiState.value.isUpdatingPhoto) return
        _uiState.update { it.copy(isUpdatingPhoto = true, photoErrorRes = null) }
        viewModelScope.launch {
            profileRepository.removeAvatar()
                .onSuccess {
                    lastLoadedProfile = lastLoadedProfile?.copy(photoUrl = null)
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile.copy(photoUrl = null),
                            localPhoto = null,
                            isUpdatingPhoto = false,
                            photoErrorRes = null,
                        )
                    }
                }
                .onFailure {
                    _uiState.update { state ->
                        state.copy(
                            isUpdatingPhoto = false,
                            photoErrorRes = R.string.profile_photo_error,
                        )
                    }
                }
        }
    }

    // Conmuta el rol activo contra Supabase cuando el rol destino está aprobado
    fun onSwitchRole(role: UserRole) {
        val current = _uiState.value
        if (current.isSwitchingRole || current.isLoading || current.hasError) return
        if (role == current.profile.role || role !in current.profile.approvedRoles) return

        _uiState.update { it.copy(isSwitchingRole = true, switchErrorRes = null) }
        viewModelScope.launch {
            profileRepository.switchActiveRole(role)
                .onSuccess {
                    lastLoadedProfile = lastLoadedProfile?.copy(activeRole = role)
                    _uiState.update {
                        it.copy(
                            profile = it.profile.copy(role = role),
                            isSwitchingRole = false,
                            switchErrorRes = null,
                        )
                    }
                    _events.send(RecyclerProfileEvent.RoleSwitched(role))
                }
                .onFailure {
                    _uiState.update {
                        it.copy(
                            isSwitchingRole = false,
                            switchErrorRes = R.string.recovery_error_request_failed,
                        )
                    }
                }
        }
    }

    // Cierra la sesión real en Supabase Auth y avisa a la navegación para regresar al inicio público
    fun signOut() {
        if (_uiState.value.isSigningOut) return
        _uiState.update { it.copy(isSigningOut = true) }
        viewModelScope.launch {
            authRepository.signOut()
            _uiState.update { it.copy(isSigningOut = false) }
            _events.send(RecyclerProfileEvent.SignedOut)
        }
    }

    private fun applyLoadedProfile(profile: Profile) {
        val isFirstLoad = lastLoadedProfile == null
        lastLoadedProfile = profile
        val isLinked = !profile.recyclerCompanyId.isNullOrBlank()
        val isApproved = profile.recyclerStatus.equals("aprobado", ignoreCase = true) ||
            (profile.recyclerStatus == null && UserRole.RECICLADOR in profile.approvedRoles)
        _uiState.update { current ->
            current.copy(
                isLoading = false,
                hasError = false,
                profile = profile.toUserProfile(),
                details = RecyclerProfileDetails(
                    maskedPhone = formatRecyclerPhone(profile.phone),
                    modality = if (isLinked) RecyclerModality.COMPANY_LINKED else RecyclerModality.INDEPENDENT,
                    isApproved = isApproved,
                    associationName = profile.recyclerAssociation,
                    companyName = profile.recyclerCompanyName,
                ),
                isCompanyLinked = isLinked,
            )
        }
        if (isFirstLoad) {
            _editState.value = profile.toEditProfileUiState()
        }
    }

    private fun Profile.toEditProfileUiState(): RecyclerEditProfileUiState = RecyclerEditProfileUiState(
        fullName = fullName,
        phone = formatRecyclerPhoneInput(phone),
        association = recyclerAssociation.orEmpty(),
        linkedCompany = recyclerCompanyName,
        idDocument = null,
        existingDocumentName = extractDocumentFileName(recyclerIdDocumentUrl),
    )

    private companion object {
        const val MAX_PDF_SIZE_BYTES = 5L * 1024L * 1024L
    }
}

// Valida que el nombre del reciclador no esté vacío
internal fun validateRecyclerEditFullName(fullName: String): Int? =
    if (fullName.isBlank()) R.string.registration_error_name_required else null

// Valida un celular colombiano de 10 dígitos que inicia por 3
internal fun validateRecyclerEditPhone(phone: String): Int? {
    val digits = phone.replace(" ", "").trim()
    if (digits.isEmpty()) return R.string.registration_error_field_required
    return if (RECYCLER_MOBILE_REGEX.matches(digits)) null else R.string.registration_error_phone_invalid
}

// Da formato legible al celular para mostrar en el perfil
internal fun formatRecyclerPhone(phone: String?): String {
    val digits = phone.orEmpty().replace(" ", "").trim()
    if (digits.isEmpty()) return "—"
    return if (digits.length == 10) {
        "${digits.substring(0, 3)} ${digits.substring(3, 6)} ${digits.substring(6)}"
    } else {
        digits
    }
}

// Formatea el teléfono para inicializar el campo editable sin reemplazar por guión cuando está vacío
private fun formatRecyclerPhoneInput(phone: String?): String {
    val digits = phone.orEmpty().replace(" ", "").trim()
    return if (digits.length == 10) {
        "${digits.substring(0, 3)} ${digits.substring(3, 6)} ${digits.substring(6)}"
    } else {
        digits
    }
}

// Extrae el nombre del archivo PDF desde la URL pública de Supabase Storage
internal fun extractDocumentFileName(url: String?): String? {
    if (url.isNullOrBlank()) return null
    val rawSegment = url.substringBefore('?').substringAfterLast('/').trim()
    if (rawSegment.isEmpty()) return null
    return rawSegment.replace(TIMESTAMP_PREFIX_REGEX, "")
}

private val RECYCLER_MOBILE_REGEX = Regex("^3\\d{9}$")
private val TIMESTAMP_PREFIX_REGEX = Regex("^\\d{10,}_")

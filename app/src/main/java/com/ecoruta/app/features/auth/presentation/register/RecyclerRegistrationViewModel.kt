package com.ecoruta.app.features.auth.presentation.register

// ViewModel para el registro real de recicladores independientes y vinculados a una empresa
// Valida campos, consulta empresas aprobadas en Supabase y crea la cuenta en Auth + recyclers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.R
import com.ecoruta.app.core.ui.components.PickedDocument
import com.ecoruta.app.features.auth.domain.model.RecyclerRegistration
import com.ecoruta.app.features.auth.domain.repository.AuthRepository
import com.ecoruta.app.features.profile.domain.repository.ProfileRepository
import com.ecoruta.app.features.profile.presentation.Company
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

// Avisos de una sola vez que consume el grafo de navegación
sealed interface RecyclerRegistrationEvent {
    data object FormValid : RecyclerRegistrationEvent
    data class AccountCreated(val email: String) : RecyclerRegistrationEvent
    data object CompanyRegistrationCompleted : RecyclerRegistrationEvent

    // La cédula está adjunta y el registro con Google puede seguir
    data object GoogleSignUpAllowed : RecyclerRegistrationEvent
}

@HiltViewModel
class RecyclerRegistrationViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val profileRepository: ProfileRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RecyclerRegistrationUiState())
    val uiState: StateFlow<RecyclerRegistrationUiState> = _uiState.asStateFlow()

    private val _events = Channel<RecyclerRegistrationEvent>(Channel.BUFFERED)
    val events: Flow<RecyclerRegistrationEvent> = _events.receiveAsFlow()

    private var cachedCompanies: List<Company> = emptyList()
    private var companiesLoaded = false

    // Guarda el nombre escrito y borra su error anterior
    fun onFullNameChange(fullName: String) {
        _uiState.update { it.copy(fullName = fullName, fullNameErrorRes = null, submitErrorRes = null) }
    }

    // Guarda el correo escrito y borra su error anterior
    fun onEmailChange(email: String) {
        _uiState.update { it.copy(email = email, emailErrorRes = null, submitErrorRes = null) }
    }

    // Cambia el tipo de documento y borra el error porque el formato esperado cambia
    fun onDocumentTypeChange(documentType: DocumentType) {
        _uiState.update { it.copy(documentType = documentType, documentErrorRes = null, submitErrorRes = null) }
    }

    // Guarda el número de documento escrito y borra su error anterior
    fun onDocumentNumberChange(documentNumber: String) {
        _uiState.update { it.copy(documentNumber = documentNumber, documentErrorRes = null, submitErrorRes = null) }
    }

    // Guarda el celular escrito y borra su error anterior
    fun onPhoneChange(phone: String) {
        _uiState.update { it.copy(phone = phone, phoneErrorRes = null, submitErrorRes = null) }
    }

    // Guarda la cédula en PDF validando que no supere el límite de 5 MB
    fun onIdDocumentPicked(document: PickedDocument) {
        val sizeBytes = document.sizeBytes
        if (sizeBytes != null && sizeBytes > MAX_PDF_SIZE_BYTES) {
            _uiState.update { it.copy(idDocumentErrorRes = R.string.role_request_error_pdf_size, submitErrorRes = null) }
            return
        }
        _uiState.update { it.copy(idDocument = document, idDocumentErrorRes = null, submitErrorRes = null) }
    }

    // Quita la cédula adjunta para que el usuario pueda elegir otra
    fun onIdDocumentRemoved() {
        _uiState.update { it.copy(idDocument = null, submitErrorRes = null) }
    }

    // Valida todos los campos del formulario antes de continuar a la selección de empresa
    fun onSubmit() {
        val current = _uiState.value
        if (current.isCreatingAccount) return

        val errors = validateAndApplyErrors(current, hasPdfOverride = false)
        if (errors.isValid) {
            viewModelScope.launch { _events.send(RecyclerRegistrationEvent.FormValid) }
        }
    }

    // Valida el formulario y registra al reciclador independiente directamente en Supabase
    fun onSubmitIndependent(pdfBytes: ByteArray? = null, pdfFileName: String? = null) {
        val current = _uiState.value
        if (current.isCreatingAccount) return

        val errors = validateAndApplyErrors(current, hasPdfOverride = pdfBytes != null)
        if (!errors.isValid) return

        submitRecyclerAccount(
            current = current,
            companyId = null,
            pdfBytes = pdfBytes,
            pdfFileName = pdfFileName ?: current.idDocument?.name,
            onCompleted = { email -> RecyclerRegistrationEvent.AccountCreated(email) },
        )
    }

    // Consulta en Supabase las empresas gestoras aprobadas y activas para la búsqueda
    fun loadCompanies(query: String = _uiState.value.companyQuery) {
        _uiState.update {
            it.copy(
                companyQuery = query,
                isSearchingCompanies = true,
                companySearchErrorRes = null,
            )
        }
        viewModelScope.launch {
            profileRepository.getApprovedCompanies()
                .onSuccess { approved ->
                    cachedCompanies = approved.map { Company(id = it.id, name = it.name, type = it.type) }
                    companiesLoaded = true
                    _uiState.update { state ->
                        state.copy(
                            companyResults = filterCompanies(cachedCompanies, state.companyQuery),
                            isSearchingCompanies = false,
                            companySearchErrorRes = null,
                        )
                    }
                }
                .onFailure {
                    _uiState.update { state ->
                        state.copy(
                            companyResults = emptyList(),
                            isSearchingCompanies = false,
                            companySearchErrorRes = R.string.recycler_company_search_error,
                        )
                    }
                }
        }
    }

    // Filtra al instante el catálogo cargado o recarga desde Supabase si aún no se consultó
    fun onCompanyQueryChange(query: String) {
        if (!companiesLoaded) {
            loadCompanies(query)
            return
        }
        _uiState.update {
            it.copy(
                companyQuery = query,
                companyResults = filterCompanies(cachedCompanies, query),
                companySearchErrorRes = null,
            )
        }
    }

    // Guarda la empresa elegida para confirmar la vinculación en el paso final
    fun onCompanySelected(company: Company) {
        _uiState.update { it.copy(selectedCompany = company, submitErrorRes = null) }
    }

    // Completa el registro real del reciclador vinculado a la empresa seleccionada
    fun onCompleteCompanyRegistration(pdfBytes: ByteArray? = null, pdfFileName: String? = null) {
        val current = _uiState.value
        val company = current.selectedCompany ?: return
        if (current.isCreatingAccount) return

        val errors = validateAndApplyErrors(current, hasPdfOverride = pdfBytes != null)
        if (!errors.isValid) return

        submitRecyclerAccount(
            current = current,
            companyId = company.id,
            pdfBytes = pdfBytes,
            pdfFileName = pdfFileName ?: current.idDocument?.name,
            onCompleted = { RecyclerRegistrationEvent.CompanyRegistrationCompleted },
        )
    }

    // Solicita el reenvío real del correo de confirmación en Supabase Auth
    fun onResendConfirmationEmail() {
        val current = _uiState.value
        val email = current.email.trim()
        if (current.resendStatus == ResendLinkStatus.SENDING || email.isBlank()) return

        _uiState.update { it.copy(resendStatus = ResendLinkStatus.SENDING) }
        viewModelScope.launch {
            authRepository.resendSignUpConfirmationEmail(email)
                .onSuccess {
                    _uiState.update { it.copy(resendStatus = ResendLinkStatus.SENT) }
                }
                .onFailure {
                    _uiState.update { it.copy(resendStatus = ResendLinkStatus.IDLE) }
                }
        }
    }

    // Antes de registrarse con Google solo exige la cédula, porque Google aporta el nombre y el correo
    fun onGoogleClick() {
        val current = _uiState.value
        if (current.isCreatingAccount) return

        val idDocumentError = validateIdDocument(current.idDocument != null)
        _uiState.update { it.copy(idDocumentErrorRes = idDocumentError) }

        if (idDocumentError == null) {
            viewModelScope.launch { _events.send(RecyclerRegistrationEvent.GoogleSignUpAllowed) }
        }
    }

    private fun validateAndApplyErrors(
        current: RecyclerRegistrationUiState,
        hasPdfOverride: Boolean,
    ): RecyclerFormErrors {
        val errors = validateRecyclerForm(
            fullName = current.fullName,
            email = current.email,
            documentType = current.documentType,
            documentNumber = current.documentNumber,
            hasIdDocument = current.idDocument != null || hasPdfOverride,
            phone = current.phone,
        )
        _uiState.update {
            it.copy(
                fullNameErrorRes = errors.fullNameErrorRes,
                emailErrorRes = errors.emailErrorRes,
                documentErrorRes = errors.documentErrorRes,
                idDocumentErrorRes = errors.idDocumentErrorRes,
                phoneErrorRes = errors.phoneErrorRes,
                submitErrorRes = null,
            )
        }
        return errors
    }

    private fun submitRecyclerAccount(
        current: RecyclerRegistrationUiState,
        companyId: String?,
        pdfBytes: ByteArray?,
        pdfFileName: String?,
        onCompleted: (email: String) -> RecyclerRegistrationEvent,
    ) {
        _uiState.update { it.copy(isCreatingAccount = true, submitErrorRes = null) }

        val cleanEmail = current.email.trim()
        val cleanDocument = current.documentNumber.trim()
        val cleanPhone = current.phone.replace(" ", "").trim()
        val cleanFullName = current.fullName.trim()

        val registration = RecyclerRegistration(
            email = cleanEmail,
            password = "EcoRuta_$cleanDocument",
            fullName = cleanFullName,
            documentNumber = cleanDocument,
            phone = cleanPhone,
            companyId = companyId,
        )

        viewModelScope.launch {
            val result = authRepository.signUpRecycler(registration)
            result.fold(
                onSuccess = {
                    // Si existe sesión activa inmediata, adjunta el PDF al bucket institucional sin bloquear el registro
                    if (pdfBytes != null && !pdfFileName.isNullOrBlank()) {
                        runCatching {
                            val pdfUrl = authRepository.uploadRegistrationDocument(pdfFileName, pdfBytes).getOrNull()
                            if (pdfUrl != null) {
                                authRepository.completeRecyclerRegistration(
                                    phone = cleanPhone,
                                    companyId = companyId,
                                    idDocumentPdfUrl = pdfUrl,
                                )
                            }
                        }
                    }
                    _uiState.update { it.copy(isCreatingAccount = false, resendStatus = ResendLinkStatus.IDLE) }
                    _events.send(onCompleted(cleanEmail))
                },
                onFailure = { error ->
                    val messageRes = registrationErrorMessage(error)
                    _uiState.update { it.copy(isCreatingAccount = false, submitErrorRes = messageRes) }
                },
            )
        }
    }

    private fun filterCompanies(companies: List<Company>, query: String): List<Company> {
        val clean = query.trim()
        if (clean.isEmpty()) return companies
        return companies.filter {
            it.name.contains(clean, ignoreCase = true) || it.type.contains(clean, ignoreCase = true)
        }
    }

    private companion object {
        const val MAX_PDF_SIZE_BYTES = 5L * 1024L * 1024L
    }
}

// Errores de cada campo del formulario de reciclador, vacíos cuando el campo es válido
internal data class RecyclerFormErrors(
    val fullNameErrorRes: Int?,
    val emailErrorRes: Int?,
    val documentErrorRes: Int?,
    val idDocumentErrorRes: Int?,
    val phoneErrorRes: Int?,
) {
    val isValid: Boolean
        get() = listOf(fullNameErrorRes, emailErrorRes, documentErrorRes, idDocumentErrorRes, phoneErrorRes)
            .all { it == null }
}

// Regla de validación del formulario sin tipos de Android para poder probarla en la JVM
// Recibe solo si hay cédula adjunta porque el archivo elegido depende de Android
internal fun validateRecyclerForm(
    fullName: String,
    email: String,
    documentType: DocumentType,
    documentNumber: String,
    hasIdDocument: Boolean,
    phone: String,
): RecyclerFormErrors = RecyclerFormErrors(
    fullNameErrorRes = validateFullName(fullName),
    emailErrorRes = validateEmail(email),
    documentErrorRes = validateDocument(documentType, documentNumber),
    idDocumentErrorRes = validateIdDocument(hasIdDocument),
    phoneErrorRes = validatePhone(phone),
)

private fun validateFullName(fullName: String): Int? =
    if (fullName.isBlank()) R.string.registration_error_name_required else null

private fun validateEmail(email: String): Int? =
    if (EMAIL_REGEX.matches(email.trim())) null else R.string.login_error_email_invalid

// El pasaporte admite letras y números, los demás documentos solo números
private fun validateDocument(documentType: DocumentType, documentNumber: String): Int? {
    val number = documentNumber.trim()
    if (number.isEmpty()) return R.string.registration_error_field_required
    val regex = if (documentType == DocumentType.PASAPORTE) PASSPORT_REGEX else NUMERIC_DOCUMENT_REGEX
    return if (regex.matches(number)) null else R.string.registration_error_document_invalid
}

// La cédula en PDF es obligatoria en los dos registros de reciclador
internal fun validateIdDocument(hasIdDocument: Boolean): Int? =
    if (hasIdDocument) null else R.string.recycler_registration_error_pdf

// Se ignoran los espacios para aceptar el celular escrito como 300 123 4567
private fun validatePhone(phone: String): Int? {
    val digits = phone.replace(" ", "")
    if (digits.isEmpty()) return R.string.registration_error_field_required
    return if (MOBILE_REGEX.matches(digits)) null else R.string.registration_error_phone_invalid
}

// Exige texto antes y después de la arroba y un dominio con punto, sin espacios
private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

// Documentos numéricos entre 5 y 15 dígitos
private val NUMERIC_DOCUMENT_REGEX = Regex("^\\d{5,15}$")

// Pasaporte con letras o números entre 5 y 15 caracteres
private val PASSPORT_REGEX = Regex("^[A-Za-z0-9]{5,15}$")

// Celular colombiano de 10 dígitos que empieza por 3
private val MOBILE_REGEX = Regex("^3\\d{9}$")

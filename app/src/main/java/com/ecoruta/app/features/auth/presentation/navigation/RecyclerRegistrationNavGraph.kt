package com.ecoruta.app.features.auth.presentation.navigation

// Subgrafo de navegación para el registro real del reciclador independiente y vinculado a una empresa
// Conecta el formulario, la confirmación por correo, la búsqueda de empresas aprobadas y los estados finales

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.ecoruta.app.core.navigation.EcoRutaDestination
import com.ecoruta.app.core.navigation.goToPublicHomeAfterSignOut
import com.ecoruta.app.core.ui.components.rememberPdfPicker
import com.ecoruta.app.features.auth.presentation.register.RecyclerEmailConfirmationScreen
import com.ecoruta.app.features.auth.presentation.register.RecyclerEmailConfirmedScreen
import com.ecoruta.app.features.auth.presentation.register.RecyclerPendingActivationScreen
import com.ecoruta.app.features.auth.presentation.register.RecyclerRegistrationActions
import com.ecoruta.app.features.auth.presentation.register.RecyclerRegistrationEvent
import com.ecoruta.app.features.auth.presentation.register.RecyclerRegistrationFormScreen
import com.ecoruta.app.features.auth.presentation.register.RecyclerRegistrationViewModel
import com.ecoruta.app.features.auth.presentation.register.RegistrationType
import com.ecoruta.app.features.profile.presentation.RecyclerApplicationUiState
import com.ecoruta.app.features.profile.presentation.RecyclerModality
import com.ecoruta.app.features.profile.presentation.components.CompanySearchScreen
import com.ecoruta.app.features.profile.presentation.components.SelectedCompanyScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Registra las rutas del registro de reciclador en ambas modalidades
fun NavGraphBuilder.recyclerRegistrationGraph(navController: NavHostController) {
    composable(EcoRutaDestination.INDEPENDENT_RECYCLER_REGISTRATION) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        val goToConfirmation = {
            navController.navigate(EcoRutaDestination.INDEPENDENT_RECYCLER_CONFIRMATION) {
                popUpTo(EcoRutaDestination.RECORD_TYPE_SELECTION)
                launchSingleTop = true
            }
        }
        RecyclerRegistrationForm(
            viewModel = viewModel,
            type = RegistrationType.INDEPENDENT_RECYCLER,
            onContinue = goToConfirmation,
            onGoogleClick = goToConfirmation,
            onBack = { navController.popBackStack() },
        )
    }

    composable(EcoRutaDestination.INDEPENDENT_RECYCLER_CONFIRMATION) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        RecyclerEmailConfirmationScreen(
            type = RegistrationType.INDEPENDENT_RECYCLER,
            email = state.email.trim(),
            resendStatus = state.resendStatus,
            onResendClick = viewModel::onResendConfirmationEmail,
            onExit = { navController.popBackStack(EcoRutaDestination.RECORD, inclusive = true) },
        )
    }

    composable(EcoRutaDestination.INDEPENDENT_RECYCLER_CONFIRMED) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        RecyclerEmailConfirmedScreen(
            type = RegistrationType.INDEPENDENT_RECYCLER,
            email = state.email.trim(),
            onContinue = {
                navController.navigate(EcoRutaDestination.DELIVERY_MAP) {
                    popUpTo(EcoRutaDestination.GUEST_USER) { inclusive = true }
                }
            },
        )
    }

    composable(EcoRutaDestination.COMPANY_RECYCLER_REGISTRATION) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        RecyclerRegistrationForm(
            viewModel = viewModel,
            type = RegistrationType.COMPANY_RECYCLER,
            onContinue = {
                navController.navigate(EcoRutaDestination.COMPANY_RECYCLER_COMPANY_SEARCH) {
                    launchSingleTop = true
                }
            },
            onGoogleClick = {},
            onBack = { navController.popBackStack() },
        )
    }

    composable(EcoRutaDestination.COMPANY_RECYCLER_CONFIRMATION) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        RecyclerEmailConfirmationScreen(
            type = RegistrationType.COMPANY_RECYCLER,
            email = state.email.trim(),
            resendStatus = state.resendStatus,
            onResendClick = viewModel::onResendConfirmationEmail,
            onExit = { navController.popBackStack(EcoRutaDestination.RECORD, inclusive = true) },
        )
    }

    composable(EcoRutaDestination.COMPANY_RECYCLER_EMAIL_VALIDATED) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        RecyclerEmailConfirmedScreen(
            type = RegistrationType.COMPANY_RECYCLER,
            email = state.email.trim(),
            onContinue = {
                navController.navigate(EcoRutaDestination.COMPANY_RECYCLER_COMPANY_SEARCH) {
                    popUpTo(EcoRutaDestination.COMPANY_RECYCLER_EMAIL_VALIDATED)
                    launchSingleTop = true
                }
            },
        )
    }

    composable(EcoRutaDestination.COMPANY_RECYCLER_COMPANY_SEARCH) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        val state by viewModel.uiState.collectAsStateWithLifecycle()

        LaunchedEffect(Unit) {
            viewModel.loadCompanies()
        }

        CompanySearchScreen(
            state = RecyclerApplicationUiState(
                modality = RecyclerModality.COMPANY_LINKED,
                query = state.companyQuery,
                results = state.companyResults,
                isSearching = state.isSearchingCompanies,
                searchError = state.companySearchErrorRes,
            ),
            onQueryChange = viewModel::onCompanyQueryChange,
            onCompanySelected = { company ->
                viewModel.onCompanySelected(company)
                navController.navigate(EcoRutaDestination.COMPANY_RECYCLER_SELECTED_COMPANY) { launchSingleTop = true }
            },
            onBack = { navController.popBackStack() },
        )
    }

    composable(EcoRutaDestination.COMPANY_RECYCLER_SELECTED_COMPANY) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        LaunchedEffect(viewModel) {
            viewModel.events.collect { event ->
                if (event is RecyclerRegistrationEvent.CompanyRegistrationCompleted) {
                    navController.navigate(EcoRutaDestination.COMPANY_RECYCLER_PENDING_ACTIVATION) {
                        popUpTo(EcoRutaDestination.RECORD_TYPE_SELECTION)
                        launchSingleTop = true
                    }
                }
            }
        }

        SelectedCompanyScreen(
            state = RecyclerApplicationUiState(
                modality = RecyclerModality.COMPANY_LINKED,
                company = state.selectedCompany,
                isSubmitting = state.isCreatingAccount,
            ),
            submitErrorRes = state.submitErrorRes,
            onChangeCompany = { navController.popBackStack() },
            onComplete = {
                val doc = state.idDocument
                scope.launch {
                    val bytes = doc?.let { withContext(Dispatchers.IO) { readDocumentBytes(context, it.uri) } }
                    viewModel.onCompleteCompanyRegistration(pdfBytes = bytes, pdfFileName = doc?.name)
                }
            },
            onBack = { navController.popBackStack() },
        )
    }

    composable(EcoRutaDestination.COMPANY_RECYCLER_PENDING_ACTIVATION) { entry ->
        val viewModel = sharedRecyclerRegistrationViewModel(navController, entry)
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        RecyclerPendingActivationScreen(
            company = state.selectedCompany,
            onGoHome = { navController.goToPublicHomeAfterSignOut() },
        )
    }
}

// Comparte el ViewModel del registro entre el formulario, la selección de empresa y las confirmaciones
@Composable
private fun sharedRecyclerRegistrationViewModel(
    navController: NavHostController,
    entry: NavBackStackEntry,
): RecyclerRegistrationViewModel {
    val parentEntry = remember(entry) {
        runCatching { navController.getBackStackEntry(EcoRutaDestination.RECORD) }.getOrNull()
    }
    return if (parentEntry != null) hiltViewModel(parentEntry) else hiltViewModel()
}

// Conecta el formulario de reciclador con su ViewModel para ambas modalidades
@Composable
private fun RecyclerRegistrationForm(
    viewModel: RecyclerRegistrationViewModel,
    type: RegistrationType,
    onContinue: () -> Unit,
    onGoogleClick: () -> Unit,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pickIdDocument = rememberPdfPicker(viewModel::onIdDocumentPicked)

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                RecyclerRegistrationEvent.FormValid -> if (type == RegistrationType.COMPANY_RECYCLER) onContinue()
                is RecyclerRegistrationEvent.AccountCreated -> if (type == RegistrationType.INDEPENDENT_RECYCLER) onContinue()
                RecyclerRegistrationEvent.GoogleSignUpAllowed -> onGoogleClick()
                RecyclerRegistrationEvent.CompanyRegistrationCompleted -> Unit
            }
        }
    }

    RecyclerRegistrationFormScreen(
        type = type,
        state = state,
        actions = RecyclerRegistrationActions(
            onFullNameChange = viewModel::onFullNameChange,
            onEmailChange = viewModel::onEmailChange,
            onDocumentTypeChange = viewModel::onDocumentTypeChange,
            onDocumentNumberChange = viewModel::onDocumentNumberChange,
            onPickIdDocument = pickIdDocument,
            onIdDocumentRemoved = viewModel::onIdDocumentRemoved,
            onPhoneChange = viewModel::onPhoneChange,
            onGoogleClick = viewModel::onGoogleClick,
            onSubmit = {
                if (type == RegistrationType.INDEPENDENT_RECYCLER) {
                    val doc = state.idDocument
                    if (doc != null) {
                        scope.launch {
                            val bytes = withContext(Dispatchers.IO) { readDocumentBytes(context, doc.uri) }
                            viewModel.onSubmitIndependent(pdfBytes = bytes, pdfFileName = doc.name)
                        }
                    } else {
                        viewModel.onSubmitIndependent()
                    }
                } else {
                    viewModel.onSubmit()
                }
            },
            onBack = onBack,
        ),
    )
}

// Lee el PDF adjunto en memoria para subirlo cuando existe sesión inmediata
private fun readDocumentBytes(context: Context, uri: Uri): ByteArray? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
}.getOrNull()

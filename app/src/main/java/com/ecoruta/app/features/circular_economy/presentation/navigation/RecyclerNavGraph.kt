package com.ecoruta.app.features.circular_economy.presentation.navigation

// Subgrafo de navegación del módulo reciclador
// Conecta el mapa de entregas con las pestañas de rutas, escáner y perfil del reciclador

import android.content.Context
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.ecoruta.app.R
import com.ecoruta.app.core.common.utils.getCurrentCoordinates
import com.ecoruta.app.core.common.utils.hasLocationPermission
import com.ecoruta.app.core.common.utils.isLocationEnabled
import com.ecoruta.app.core.navigation.EcoRutaDestination
import com.ecoruta.app.core.navigation.goToPublicHomeAfterSignOut
import com.ecoruta.app.core.navigation.rememberCameraPermissionGate
import com.ecoruta.app.core.navigation.rememberRouteLocationGate
import com.ecoruta.app.core.navigation.components.RecyclerTab
import com.ecoruta.app.core.navigation.components.recyclerTabs
import com.ecoruta.app.core.ui.components.EcoSystemStateScreen
import com.ecoruta.app.core.ui.components.RouteLocationStatus
import com.ecoruta.app.core.ui.components.rememberPdfPicker
import com.ecoruta.app.features.circular_economy.presentation.assigned_route.AssignedRouteActions
import com.ecoruta.app.features.circular_economy.presentation.assigned_route.RecyclerAssignedRouteScreen
import com.ecoruta.app.features.circular_economy.presentation.assigned_route.SampleAssignedRoute
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.RecyclerDeliveriesActions
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.RecyclerDeliveriesMapScreen
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.RecyclerDeliveriesViewModel
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.RecyclerDelivery
import com.ecoruta.app.features.circular_economy.presentation.my_pickups.RecyclerPickupsActions
import com.ecoruta.app.features.circular_economy.presentation.my_pickups.RecyclerPickupsScreen
import com.ecoruta.app.features.circular_economy.presentation.my_pickups.RecyclerPickupsViewModel
import com.ecoruta.app.features.circular_economy.presentation.scanner.ConfirmVolumeScreen
import com.ecoruta.app.features.circular_economy.presentation.scanner.RecyclerScanResultScreen
import com.ecoruta.app.features.circular_economy.presentation.scanner.RecyclerScannerScreen
import com.ecoruta.app.features.circular_economy.presentation.scanner.RecyclerScannerViewModel
import com.ecoruta.app.features.profile.presentation.RecyclerChangeProfileScreen
import com.ecoruta.app.features.profile.presentation.RecyclerEditProfileActions
import com.ecoruta.app.features.profile.presentation.RecyclerEditProfileScreen
import com.ecoruta.app.features.profile.presentation.RecyclerProfileActions
import com.ecoruta.app.features.profile.presentation.RecyclerProfileEvent
import com.ecoruta.app.features.profile.presentation.RecyclerProfileScreen
import com.ecoruta.app.features.profile.presentation.RecyclerProfileViewModel
import com.ecoruta.app.features.profile.presentation.UserRole
import com.ecoruta.app.features.profile.presentation.components.ChangeProfileActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Registra las pantallas del reciclador con sesión iniciada
fun NavGraphBuilder.recyclerGraph(navController: NavHostController) {
    // Modalidad real del reciclador sincronizada desde Supabase para mostrar u ocultar la pestaña de rutas
    var isCompanyLinked by mutableStateOf(false)
    val tabClick: (RecyclerTab) -> Unit = { tab -> navController.navigateToRecyclerTab(tab, isCompanyLinked) }
    // Entrega tomada en el mapa o recogida seleccionada para el flujo de escaneo
    var activeDelivery by mutableStateOf<RecyclerDelivery?>(null)
    var activePickupId by mutableStateOf<String?>(null)

    composable(EcoRutaDestination.DELIVERY_MAP) { entry ->
        val viewModel: RecyclerDeliveriesViewModel = hiltViewModel()
        val profileViewModel: RecyclerProfileViewModel = hiltViewModel(entry)
        val state by viewModel.state.collectAsStateWithLifecycle()
        val profileState by profileViewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        LaunchedEffect(profileState.isCompanyLinked) {
            isCompanyLinked = profileState.isCompanyLinked
        }

        LaunchedEffect(Unit) {
            val coordinates = context.getCurrentCoordinates()
            if (coordinates != null) {
                viewModel.onLocationUpdated(coordinates.first, coordinates.second)
            } else {
                viewModel.loadDeliveries()
            }
        }

        LaunchedEffect(state.takenPickup) {
            val pickup = state.takenPickup ?: return@LaunchedEffect
            activeDelivery = state.takenDelivery
            activePickupId = pickup.id
            viewModel.onTakenPickupConsumed()
            tabClick(RecyclerTab.SCANNER)
        }

        RecyclerDeliveriesMapScreen(
            state = state,
            tabs = recyclerTabs(isCompanyLinked),
            actions = RecyclerDeliveriesActions(
                onMaterialFilterChange = viewModel::onMaterialFilterChange,
                onStatusFilterChange = viewModel::onStatusFilterChange,
                onDeliverySelected = viewModel::onDeliverySelected,
                onExpandList = viewModel::onExpandList,
                onCollapseList = viewModel::onCollapseList,
                onMyLocationClick = {
                    scope.launch {
                        val coordinates = context.getCurrentCoordinates()
                        if (coordinates != null) {
                            viewModel.onLocationUpdated(coordinates.first, coordinates.second)
                        } else {
                            viewModel.loadDeliveries()
                        }
                    }
                },
                onMyPickupsClick = { navController.navigate(EcoRutaDestination.RECYCLER_PICKUPS) { launchSingleTop = true } },
                onTakeDelivery = viewModel::takeDelivery,
                onTabClick = tabClick,
            ),
        )
    }

    composable(EcoRutaDestination.RECYCLER_SCANNER) { entry ->
        val scannerViewModel: RecyclerScannerViewModel = hiltViewModel(entry)
        val scannerState by scannerViewModel.state.collectAsStateWithLifecycle()

        LaunchedEffect(activeDelivery, activePickupId) {
            scannerViewModel.onDeliverySelected(activeDelivery, activePickupId)
        }

        // Sin permiso de cámara se explica su uso antes de pedirlo y al volver atrás queda el aviso en el visor
        val cameraGate = rememberCameraPermissionGate(entry.lifecycle)
        if (cameraGate.showRationale) {
            EcoSystemStateScreen(
                title = stringResource(R.string.permission_camera_title),
                subtitle = stringResource(R.string.recycler_scanner_camera_subtitle),
                illustrationRes = R.drawable.ill_state_camera,
                heading = stringResource(R.string.recycler_scanner_camera_heading),
                body = stringResource(R.string.recycler_scanner_camera_body),
                actionText = stringResource(R.string.permission_camera_action),
                onAction = cameraGate.onAllow,
                onBack = cameraGate.onDismissRationale,
            )
            return@composable
        }
        RecyclerScannerScreen(
            state = scannerState.copy(
                hasCameraPermission = cameraGate.hasPermission,
                isCameraPermanentlyDenied = cameraGate.isPermanentlyDenied,
            ),
            // Al leer un código QR con la cámara se continúa con la confirmación del volumen
            onQrDetected = { code ->
                scannerViewModel.onQrScanned(code)
                navController.navigate(EcoRutaDestination.RECYCLER_CONFIRM_VOLUME) { launchSingleTop = true }
            },
            onRequestCamera = cameraGate.onRequest,
            onBack = { navController.popBackStack() },
            onTabClick = tabClick,
            tabs = recyclerTabs(isCompanyLinked),
        )
    }

    composable(EcoRutaDestination.RECYCLER_CONFIRM_VOLUME) { entry ->
        val scannerEntry = remember(entry) {
            runCatching { navController.getBackStackEntry(EcoRutaDestination.RECYCLER_SCANNER) }.getOrNull()
        }
        val scannerViewModel: RecyclerScannerViewModel =
            if (scannerEntry != null) hiltViewModel(scannerEntry) else hiltViewModel()
        val scannerState by scannerViewModel.state.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        // Captura el GPS real y ejecuta la validación en el repositorio al tener permiso y GPS activos
        val locationGate = rememberRouteLocationGate(entry.lifecycle) {
            scope.launch {
                val coordinates = context.getCurrentCoordinates()
                if (coordinates != null) {
                    scannerViewModel.confirmDelivery(coordinates.first, coordinates.second)
                } else {
                    scannerViewModel.onLocationUnavailable()
                }
            }
        }

        LaunchedEffect(locationGate.status) {
            when (locationGate.status) {
                RouteLocationStatus.GPS_DISABLED -> locationGate.onEnableLocation()
                RouteLocationStatus.PERMISSION_DENIED -> scannerViewModel.onLocationUnavailable()
                RouteLocationStatus.OK -> Unit
            }
        }

        LaunchedEffect(scannerState.validationCompleted) {
            if (scannerState.validationCompleted) {
                scannerViewModel.onResultNavigated()
                navController.navigate(EcoRutaDestination.RECYCLER_SCAN_RESULT) {
                    popUpTo(EcoRutaDestination.RECYCLER_SCANNER)
                    launchSingleTop = true
                }
            }
        }

        ConfirmVolumeScreen(
            state = scannerState,
            onVolumeSelected = scannerViewModel::onVolumeSelected,
            onConfirm = {
                if (context.hasLocationPermission() && !context.isLocationEnabled()) {
                    locationGate.onEnableLocation()
                } else {
                    locationGate.onStart()
                }
            },
            onBack = { navController.popBackStack() },
            onTabClick = tabClick,
            tabs = recyclerTabs(isCompanyLinked),
        )
    }

    composable(EcoRutaDestination.RECYCLER_SCAN_RESULT) { entry ->
        val scannerEntry = remember(entry) {
            runCatching { navController.getBackStackEntry(EcoRutaDestination.RECYCLER_SCANNER) }.getOrNull()
        }
        val scannerViewModel: RecyclerScannerViewModel =
            if (scannerEntry != null) hiltViewModel(scannerEntry) else hiltViewModel()
        val scannerState by scannerViewModel.state.collectAsStateWithLifecycle()

        RecyclerScanResultScreen(
            state = scannerState,
            onBackToMap = {
                scannerViewModel.resetScan()
                tabClick(RecyclerTab.MAP)
            },
            onBack = { navController.popBackStack() },
            onTabClick = tabClick,
            tabs = recyclerTabs(isCompanyLinked),
        )
    }

    composable(EcoRutaDestination.RECYCLER_PICKUPS) {
        val viewModel: RecyclerPickupsViewModel = hiltViewModel()
        val state by viewModel.state.collectAsStateWithLifecycle()
        val context = LocalContext.current

        LaunchedEffect(Unit) {
            val coordinates = context.getCurrentCoordinates()
            if (coordinates != null) {
                viewModel.onLocationUpdated(coordinates.first, coordinates.second)
            } else {
                viewModel.loadPickups()
            }
        }

        RecyclerPickupsScreen(
            state = state,
            tabs = recyclerTabs(isCompanyLinked),
            actions = RecyclerPickupsActions(
                onTabSelected = viewModel::onTabSelected,
                onCancelClick = viewModel::onCancelClick,
                onConfirmCancel = viewModel::onConfirmCancel,
                onDismissCancel = viewModel::onDismissCancel,
                onScanQrClick = { pickupId ->
                    activePickupId = pickupId
                    tabClick(RecyclerTab.SCANNER)
                },
                onBack = { tabClick(RecyclerTab.MAP) },
                onTabClick = tabClick,
            ),
        )
    }

    composable(EcoRutaDestination.RECYCLER_ASSIGNED_ROUTE) { entry ->
        // El independiente no tiene rutas, si llega por navegación directa vuelve al mapa de entregas
        if (!isCompanyLinked) {
            LaunchedEffect(Unit) {
                navController.navigate(EcoRutaDestination.DELIVERY_MAP) {
                    popUpTo(EcoRutaDestination.RECYCLER_ASSIGNED_ROUTE) { inclusive = true }
                    launchSingleTop = true
                }
            }
            return@composable
        }
        // Los puntos en el mapa solo se abren con permiso de ubicación precisa y el GPS encendido
        val locationGate = rememberRouteLocationGate(entry.lifecycle) { tabClick(RecyclerTab.MAP) }
        RecyclerAssignedRouteScreen(
            route = SampleAssignedRoute,
            locationStatus = locationGate.status,
            tabs = recyclerTabs(isCompanyLinked),
            actions = AssignedRouteActions(
                onBack = { navController.popBackStack() },
                onViewOnMap = locationGate.onStart,
                onOpenSettings = locationGate.onOpenSettings,
                onEnableLocation = locationGate.onEnableLocation,
                onTabClick = tabClick,
            ),
        )
    }

    composable(EcoRutaDestination.RECYCLER_PROFILE) { entry ->
        val profileViewModel = sharedRecyclerProfileViewModel(navController, entry)
        val profileState by profileViewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
            profileViewModel.refresh()
        }

        LaunchedEffect(profileState.isCompanyLinked) {
            isCompanyLinked = profileState.isCompanyLinked
        }

        LaunchedEffect(profileViewModel) {
            profileViewModel.events.collect { event ->
                if (event is RecyclerProfileEvent.SignedOut) {
                    navController.goToPublicHomeAfterSignOut()
                }
            }
        }

        RecyclerProfileScreen(
            profile = profileState.profile,
            details = profileState.details,
            tabs = recyclerTabs(isCompanyLinked),
            localPhoto = profileState.localPhoto,
            isSigningOut = profileState.isSigningOut,
            isUpdatingPhoto = profileState.isUpdatingPhoto,
            isLoading = profileState.isLoading,
            hasError = profileState.hasError,
            photoErrorRes = profileState.photoErrorRes,
            actions = RecyclerProfileActions(
                onBack = { navController.popBackStack() },
                onPhotoSelected = { uri ->
                    scope.launch {
                        val bytes = withContext(Dispatchers.IO) { readUriBytes(context, uri) }
                        if (bytes != null) {
                            profileViewModel.uploadAvatar(
                                imageBytes = bytes,
                                localUri = uri,
                                extension = resolveImageExtension(context, uri),
                            )
                        }
                    }
                },
                onRemovePhoto = profileViewModel::removeAvatar,
                onChangeProfile = { navController.navigate(EcoRutaDestination.RECYCLER_CHANGE_PROFILE) { launchSingleTop = true } },
                onEditProfile = {
                    profileViewModel.prepareEditForm()
                    navController.navigate(EcoRutaDestination.RECYCLER_EDIT_PROFILE) { launchSingleTop = true }
                },
                onSignOut = profileViewModel::signOut,
                onRetry = profileViewModel::refresh,
                onTabClick = tabClick,
            ),
        )
    }

    composable(EcoRutaDestination.RECYCLER_EDIT_PROFILE) { entry ->
        val profileViewModel = sharedRecyclerProfileViewModel(navController, entry)
        val editState by profileViewModel.editState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val pickDocument = rememberPdfPicker(profileViewModel::onDocumentPicked)

        LaunchedEffect(Unit) {
            profileViewModel.prepareEditForm()
        }

        RecyclerEditProfileScreen(
            state = editState,
            actions = RecyclerEditProfileActions(
                onFullNameChange = profileViewModel::onFullNameChange,
                onPhoneChange = profileViewModel::onPhoneChange,
                onAssociationChange = profileViewModel::onAssociationChange,
                onPickDocument = pickDocument,
                onDocumentRemoved = profileViewModel::onDocumentRemoved,
                onSave = {
                    val picked = editState.idDocument
                    if (picked != null) {
                        scope.launch {
                            val bytes = withContext(Dispatchers.IO) { readUriBytes(context, picked.uri) }
                            profileViewModel.saveProfile(
                                documentBytes = bytes,
                                documentFileName = picked.name,
                            )
                        }
                    } else {
                        profileViewModel.saveProfile()
                    }
                },
                onCancel = { navController.popBackStack() },
                onBack = { navController.popBackStack() },
            ),
        )
    }

    composable(EcoRutaDestination.RECYCLER_CHANGE_PROFILE) { entry ->
        val profileViewModel = sharedRecyclerProfileViewModel(navController, entry)
        val profileState by profileViewModel.uiState.collectAsStateWithLifecycle()

        LaunchedEffect(Unit) {
            profileViewModel.refresh()
        }

        LaunchedEffect(profileViewModel) {
            profileViewModel.events.collect { event ->
                if (event is RecyclerProfileEvent.RoleSwitched) {
                    navController.navigate(EcoRutaDestination.homeForRole(event.role)) {
                        popUpTo(navController.graph.id) { inclusive = true }
                        launchSingleTop = true
                    }
                }
            }
        }

        RecyclerChangeProfileScreen(
            profile = profileState.profile,
            isSwitching = profileState.isSwitchingRole,
            switchErrorRes = profileState.switchErrorRes,
            isLoading = profileState.isLoading,
            hasError = profileState.hasError,
            actions = ChangeProfileActions(
                onBack = { navController.popBackStack() },
                onSwitchRole = profileViewModel::onSwitchRole,
                onRequestRole = { role ->
                    val route = if (role == UserRole.COMERCIO) EcoRutaDestination.STORE_REQUEST else EcoRutaDestination.RECYCLER_APPLICATION
                    navController.navigate(route) { launchSingleTop = true }
                },
                onRetry = profileViewModel::refresh,
            ),
            onTabClick = tabClick,
            tabs = recyclerTabs(isCompanyLinked),
        )
    }
}

// Comparte el ViewModel del perfil reciclador con el mapa base para sincronizar pestañas y edición
@Composable
private fun sharedRecyclerProfileViewModel(
    navController: NavHostController,
    entry: NavBackStackEntry,
): RecyclerProfileViewModel {
    val rootEntry = remember(entry) {
        runCatching { navController.getBackStackEntry(EcoRutaDestination.DELIVERY_MAP) }.getOrNull()
    }
    return if (rootEntry != null) hiltViewModel(rootEntry) else hiltViewModel(entry)
}

// Lee los bytes de un archivo seleccionado por el usuario mediante ContentResolver
private fun readUriBytes(context: Context, uri: Uri): ByteArray? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
}.getOrNull()

// Obtiene una extensión de imagen segura a partir del MIME del proveedor
private fun resolveImageExtension(context: Context, uri: Uri): String {
    val mimeType = context.contentResolver.getType(uri)
    val extension = mimeType?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
    return extension?.lowercase()?.takeIf { it.isNotBlank() } ?: "jpg"
}

// Navega entre las pestañas del reciclador conservando el mapa de entregas como base de la pila
// La pestaña de rutas se ignora si el reciclador no está vinculado a una empresa
fun NavHostController.navigateToRecyclerTab(tab: RecyclerTab, isCompanyLinked: Boolean) {
    if (tab == RecyclerTab.ROUTES && !isCompanyLinked) return
    if (tab == RecyclerTab.MAP) {
        popBackStack(EcoRutaDestination.DELIVERY_MAP, inclusive = false)
        return
    }
    val route = when (tab) {
        RecyclerTab.MAP -> EcoRutaDestination.DELIVERY_MAP
        RecyclerTab.ROUTES -> EcoRutaDestination.RECYCLER_ASSIGNED_ROUTE
        RecyclerTab.SCANNER -> EcoRutaDestination.RECYCLER_SCANNER
        RecyclerTab.PROFILE -> EcoRutaDestination.RECYCLER_PROFILE
    }
    navigate(route) {
        popUpTo(EcoRutaDestination.DELIVERY_MAP)
        launchSingleTop = true
    }
}

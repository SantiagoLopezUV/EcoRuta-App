package com.ecoruta.app.features.circular_economy.presentation.navigation

// Subgrafo de navegación del módulo reciclador
// Conecta el mapa de entregas con las pestañas de rutas, escáner y perfil del reciclador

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
import kotlinx.coroutines.launch
import com.ecoruta.app.features.profile.presentation.RecyclerChangeProfileScreen
import com.ecoruta.app.features.profile.presentation.RecyclerEditProfileActions
import com.ecoruta.app.features.profile.presentation.RecyclerEditProfileScreen
import com.ecoruta.app.features.profile.presentation.RecyclerEditProfileUiState
import com.ecoruta.app.features.profile.presentation.RecyclerProfileActions
import com.ecoruta.app.features.profile.presentation.RecyclerModality
import com.ecoruta.app.features.profile.presentation.RecyclerProfileScreen
import com.ecoruta.app.features.profile.presentation.SampleRecyclerDetails
import com.ecoruta.app.features.profile.presentation.SampleRecyclerProfile
import com.ecoruta.app.features.profile.presentation.UserRole
import com.ecoruta.app.features.profile.presentation.components.ChangeProfileActions
import android.net.Uri

// Registra las pantallas del reciclador con sesión iniciada
fun NavGraphBuilder.recyclerGraph(navController: NavHostController) {
    // El dato de ejemplo decide si el reciclador está vinculado a una empresa mientras no exista el ViewModel
    val isCompanyLinked = SampleRecyclerDetails.modality == RecyclerModality.COMPANY_LINKED
    val tabs = recyclerTabs(isCompanyLinked)
    val tabClick: (RecyclerTab) -> Unit = { tab -> navController.navigateToRecyclerTab(tab, isCompanyLinked) }
    // Entrega tomada en el mapa o recogida seleccionada para el flujo de escaneo
    var activeDelivery by mutableStateOf<RecyclerDelivery?>(null)
    var activePickupId by mutableStateOf<String?>(null)

    composable(EcoRutaDestination.DELIVERY_MAP) {
        val viewModel: RecyclerDeliveriesViewModel = hiltViewModel()
        val state by viewModel.state.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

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
            tabs = tabs,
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
            tabs = tabs,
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
            tabs = tabs,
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
            tabs = tabs,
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
            tabs = tabs,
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
            tabs = tabs,
            actions = AssignedRouteActions(
                onBack = { navController.popBackStack() },
                onViewOnMap = locationGate.onStart,
                onOpenSettings = locationGate.onOpenSettings,
                onEnableLocation = locationGate.onEnableLocation,
                onTabClick = tabClick,
            ),
        )
    }

    composable(EcoRutaDestination.RECYCLER_PROFILE) {
        var localPhoto by remember { mutableStateOf<Uri?>(null) }
        RecyclerProfileScreen(
            profile = SampleRecyclerProfile,
            details = SampleRecyclerDetails,
            tabs = tabs,
            localPhoto = localPhoto,
            actions = RecyclerProfileActions(
                onBack = { navController.popBackStack() },
                onPhotoSelected = { localPhoto = it },
                onRemovePhoto = { localPhoto = null },
                onChangeProfile = { navController.navigate(EcoRutaDestination.RECYCLER_CHANGE_PROFILE) { launchSingleTop = true } },
                onEditProfile = { navController.navigate(EcoRutaDestination.RECYCLER_EDIT_PROFILE) { launchSingleTop = true } },
                onSignOut = { navController.goToPublicHomeAfterSignOut() },
                onTabClick = tabClick,
            ),
        )
    }

    composable(EcoRutaDestination.RECYCLER_EDIT_PROFILE) {
        // Arranca con el nombre del perfil ilustrativo y guardar no hace nada hasta que exista el ViewModel
        var state by remember { mutableStateOf(RecyclerEditProfileUiState(fullName = SampleRecyclerProfile.fullName)) }
        val pickDocument = rememberPdfPicker { document -> state = state.copy(idDocument = document, documentErrorRes = null) }
        RecyclerEditProfileScreen(
            state = state,
            actions = RecyclerEditProfileActions(
                onFullNameChange = { state = state.copy(fullName = it, fullNameErrorRes = null) },
                onPhoneChange = { state = state.copy(phone = it, phoneErrorRes = null) },
                onAssociationChange = { state = state.copy(association = it) },
                onPickDocument = pickDocument,
                onDocumentRemoved = { state = state.copy(idDocument = null) },
                onCancel = { navController.popBackStack() },
                onBack = { navController.popBackStack() },
            ),
        )
    }

    composable(EcoRutaDestination.RECYCLER_CHANGE_PROFILE) {
        RecyclerChangeProfileScreen(
            profile = SampleRecyclerProfile,
            actions = ChangeProfileActions(
                onBack = { navController.popBackStack() },
                onSwitchRole = { role ->
                    navController.navigate(EcoRutaDestination.homeForRole(role)) {
                        popUpTo(navController.graph.id) { inclusive = true }
                        launchSingleTop = true
                    }
                },
                onRequestRole = { role ->
                    val route = if (role == UserRole.COMERCIO) EcoRutaDestination.STORE_REQUEST else EcoRutaDestination.RECYCLER_APPLICATION
                    navController.navigate(route) { launchSingleTop = true }
                },
            ),
            onTabClick = tabClick,
            tabs = tabs,
        )
    }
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

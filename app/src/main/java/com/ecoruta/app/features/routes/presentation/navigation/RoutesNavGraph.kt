package com.ecoruta.app.features.routes.presentation.navigation

// Subgrafo de navegación para inicio ciudadano, selección real de barrios, rutas en mapa real,
// radar de proximidad persistente y notificaciones

import androidx.compose.animation.EnterTransition
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.ecoruta.app.R
import com.ecoruta.app.core.navigation.EcoRutaDestination
import com.ecoruta.app.core.navigation.components.CitizenTab
import com.ecoruta.app.core.navigation.goToPublicHomeAfterSignOut
import com.ecoruta.app.core.navigation.navigateToCitizenTab
import com.ecoruta.app.core.navigation.navigateToPublicTab
import com.ecoruta.app.core.navigation.rememberCitizenLocationController
import com.ecoruta.app.features.profile.presentation.ProfileUiState
import com.ecoruta.app.features.profile.presentation.ProfileViewModel
import com.ecoruta.app.features.routes.presentation.map.AppNotification
import com.ecoruta.app.features.routes.presentation.map.GuestNotificationsScreen
import com.ecoruta.app.features.routes.presentation.map.HomeActions
import com.ecoruta.app.features.routes.presentation.map.HomeScreen
import com.ecoruta.app.features.routes.presentation.map.NeighborhoodRoutesViewModel
import com.ecoruta.app.features.routes.presentation.map.NeighborhoodSelectionActions
import com.ecoruta.app.features.routes.presentation.map.NeighborhoodSelectionScreen
import com.ecoruta.app.features.routes.presentation.map.NeighborhoodSelectionViewModel
import com.ecoruta.app.features.routes.presentation.map.NotificationKind
import com.ecoruta.app.features.routes.presentation.map.NotificationsActions
import com.ecoruta.app.features.routes.presentation.map.NotificationsScreen
import com.ecoruta.app.features.routes.presentation.map.NotificationsUiState
import com.ecoruta.app.features.routes.presentation.map.PublicService
import com.ecoruta.app.features.routes.presentation.map.RouteActions
import com.ecoruta.app.features.routes.presentation.map.RouteScreen
import com.ecoruta.app.features.routes.presentation.radar.ProximityAlertEvent
import com.ecoruta.app.features.routes.presentation.radar.ProximityAlertScreen
import com.ecoruta.app.features.routes.presentation.radar.ProximityAlertsViewModel
import com.ecoruta.app.features.routes.presentation.radar.RadarActions
import com.ecoruta.app.features.routes.presentation.radar.RadarScreen
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await


/*Prueba*/
import com.ecoruta.app.core.network.supabase.supabase
import io.github.jan.supabase.functions.functions
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put


private val SampleNotifications = listOf(
    AppNotification(
        id = "NOT-01",
        kind = NotificationKind.PROXIMITY,
        label = "Alerta de proximidad",
        title = "El camión recolector se acerca a tu barrio",
        body = "Prepara tus residuos ordinarios para la recolección.",
        createdAtMillis = 1_760_100_000_000L,
        read = false,
        referenceId = null,
    ),
)

// Registra las rutas de inicio público, inicio ciudadano, rutas por barrio, radar y notificaciones
fun NavGraphBuilder.routesGraph(
    navController: NavHostController,
    showNotice: (String) -> Unit,
    publicHomeEnterTransition: EnterTransition,
) {
    fun open(route: String) = navController.navigate(route) { launchSingleTop = true }

    composable(
        route = EcoRutaDestination.GUEST_USER,
        enterTransition = { publicHomeEnterTransition },
    ) {
        val helpPendingMessage = stringResource(R.string.notice_help_pending)
        HomeScreen(
            actions = HomeActions(
                onHelpClick = { showNotice(helpPendingMessage) },
                onNotificationsClick = { open(EcoRutaDestination.GUEST_NOTIFICATIONS) },
                onLoginClick = { open(EcoRutaDestination.LOGIN) },
                onServiceClick = { service ->
                    open(
                        when (service) {
                            PublicService.SPECIAL_WASTE -> EcoRutaDestination.GUEST_SPECIAL_WASTE
                            PublicService.GARBAGE -> EcoRutaDestination.GUEST_NEIGHBORHOOD_SELECTION
                            PublicService.RECYCLING -> EcoRutaDestination.GUEST_RECYCLING
                            PublicService.REPORTS -> EcoRutaDestination.GUEST_REPORTS
                        },
                    )
                },
                onTabClick = { tab -> navController.navigateToPublicTab(tab) },
            ),
        )
    }

    composable(EcoRutaDestination.CITIZEN_HOME) {
        val profileViewModel: ProfileViewModel = hiltViewModel()

        // Prueba Notificaciones Push

        val scope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
            profileViewModel.refresh()
        }
        val profileState by profileViewModel.uiState.collectAsStateWithLifecycle()
        val userName = (profileState as? ProfileUiState.Loaded)?.profile?.fullName
        HomeScreen(
            isSignedIn = true,
            userName = userName,
            actions = HomeActions(
                onNotificationsClick = {
                    scope.launch {
                        try {
                            val response = supabase.functions.invoke(
                                function = "send-push-notification",
                                body = buildJsonObject {
                                    put("title", "Prueba EcoRuta")
                                    put(
                                        "body",
                                        "¡Las notificaciones push están funcionando!"
                                    )
                                }
                            )
                            check(response.status.value in 200..299) {
                                "La función respondió con estado ${response.status.value}"
                            }
                        } catch (e: Exception) {
                            showNotice(
                                "Error al enviar la notificación: ${e.message}"
                            )
                        }
                    }
                },
// finaliza prueba
                    // open(EcoRutaDestination.NOTIFICATIONS) },
                onLogoutClick = { navController.goToPublicHomeAfterSignOut() },
                onServiceClick = { service ->
                    open(
                        when (service) {
                            PublicService.SPECIAL_WASTE -> EcoRutaDestination.REQUEST_DEBRIS_PICKUP
                            PublicService.GARBAGE -> EcoRutaDestination.NEIGHBORHOOD_SELECTION
                            PublicService.RECYCLING -> EcoRutaDestination.RECYCLING
                            PublicService.REPORTS -> EcoRutaDestination.NEW_REPORT
                        },
                    )
                },
                onTabClick = { tab -> navController.navigateToCitizenTab(tab) },
            ),
        )
    }

    neighborhoodDestinations(navController = navController, showNotice = showNotice)
    notificationsDestinations(navController = navController)
}

private fun NavGraphBuilder.neighborhoodDestinations(
    navController: NavHostController,
    showNotice: (String) -> Unit,
) {
    val idArgument = listOf(navArgument(EcoRutaDestination.ARG_ID) { type = NavType.StringType })
    // Permite abrir explícitamente el selector cuando el usuario toca "Cambiar barrio"
    var allowChangeNeighborhood = false

    fun tabClick(signedIn: Boolean): (CitizenTab) -> Unit = { tab ->
        if (signedIn) navController.navigateToCitizenTab(tab) else navController.navigateToPublicTab(tab)
    }

    listOf(true, false).forEach { signedIn ->
        val selectionRoute = if (signedIn) EcoRutaDestination.NEIGHBORHOOD_SELECTION else EcoRutaDestination.GUEST_NEIGHBORHOOD_SELECTION

        composable(selectionRoute) {
            val viewModel: NeighborhoodSelectionViewModel = hiltViewModel()
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val autoOpenId by viewModel.autoOpenNeighborhoodId.collectAsStateWithLifecycle()
            val isCheckingSaved by viewModel.isCheckingSavedNeighborhood.collectAsStateWithLifecycle()

            LaunchedEffect(Unit) {
                val forceChange = allowChangeNeighborhood
                allowChangeNeighborhood = false
                viewModel.resolveInitialSelection(allowChangeSelection = forceChange)
            }

            // Si ya existe un barrio guardado y no pidió cambiarlo, entra directo al mapa de su macro-ruta
            LaunchedEffect(autoOpenId) {
                val targetId = autoOpenId ?: return@LaunchedEffect
                viewModel.consumeAutoOpen()
                val destination = if (signedIn) {
                    EcoRutaDestination.neighborhoodRoutes(targetId)
                } else {
                    EcoRutaDestination.guestNeighborhoodRoutes(targetId)
                }
                navController.navigate(destination) {
                    popUpTo(selectionRoute) { inclusive = true }
                    launchSingleTop = true
                }
            }

            NeighborhoodSelectionScreen(
                state = if (isCheckingSaved || autoOpenId != null) state.copy(isLoading = true) else state,
                actions = NeighborhoodSelectionActions(
                    onBack = { navController.popBackStack() },
                    onQueryChange = viewModel::onQueryChange,
                    onNeighborhoodSelected = viewModel::onNeighborhoodSelected,
                    onContinue = {
                        val selectedId = viewModel.validateAndGetSelectedId() ?: return@NeighborhoodSelectionActions
                        navController.navigate(
                            if (signedIn) EcoRutaDestination.neighborhoodRoutes(selectedId)
                            else EcoRutaDestination.guestNeighborhoodRoutes(selectedId),
                        ) {
                            popUpTo(selectionRoute) { inclusive = true }
                            launchSingleTop = true
                        }
                    },
                    onRetry = viewModel::onRetry,
                    onTabClick = tabClick(signedIn),
                ),
            )
        }

        composable(
            route = if (signedIn) EcoRutaDestination.NEIGHBORHOOD_ROUTES else EcoRutaDestination.GUEST_NEIGHBORHOOD_ROUTES,
            arguments = idArgument,
        ) { entry ->
            val id = entry.arguments?.getString(EcoRutaDestination.ARG_ID).orEmpty()
            val viewModel: NeighborhoodRoutesViewModel = hiltViewModel()
            val state by viewModel.uiState.collectAsStateWithLifecycle()

            // Pide al ViewModel la ruta real y suscripción Realtime del barrio seleccionado
            LaunchedEffect(id) {
                viewModel.setNeighborhood(id)
            }
            // Refresca el radio del radar al regresar desde RadarScreen sin recargar la ruta completa
            LaunchedEffect(Unit) {
                viewModel.refreshRadar()
            }

            RouteScreen(
                state = state,
                isSignedIn = signedIn,
                actions = RouteActions(
                    onBack = { navController.popBackStack() },
                    onChangeNeighborhood = {
                        allowChangeNeighborhood = true
                        navController.navigate(selectionRoute) { launchSingleTop = true }
                    },
                    onPrimaryAction = {
                        navController.navigate(if (signedIn) EcoRutaDestination.radar(id) else EcoRutaDestination.LOGIN) {
                            launchSingleTop = true
                        }
                    },
                    onRetry = viewModel::onRetry,
                    onTabClick = tabClick(signedIn),
                ),
            )
        }
    }

    composable(EcoRutaDestination.RADAR, arguments = idArgument) { entry ->
        val id = entry.arguments?.getString(EcoRutaDestination.ARG_ID).orEmpty()
        val viewModel: ProximityAlertsViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()
        val context = LocalContext.current
        val scope = rememberCoroutineScope()

        LaunchedEffect(id) {
            viewModel.setNeighborhood(id, "")
        }

        // Solicita ubicación GPS opcional para centrar la geocerca del radar en la posición real del ciudadano
        rememberCitizenLocationController(
            autoRequestOnFirstOpen = true,
            onCoordinatesCaptured = viewModel::setCitizenLocation,
        )

        LaunchedEffect(viewModel) {
            viewModel.events.collect { event ->
                when (event) {
                    is ProximityAlertEvent.Saved -> {
                        navController.navigate(
                            EcoRutaDestination.proximityAlert(id, event.radiusMeters, event.notificationsEnabled),
                        ) { launchSingleTop = true }
                    }
                    is ProximityAlertEvent.ShowNotice -> {
                        showNotice(context.getString(event.messageRes))
                    }
                    else -> Unit
                }
            }
        }

        RadarScreen(
            state = state.toRadarUiState(),
            actions = RadarActions(
                onBack = { navController.popBackStack() },
                onChangeNeighborhood = {
                    allowChangeNeighborhood = true
                    if (!navController.popBackStack(EcoRutaDestination.NEIGHBORHOOD_SELECTION, inclusive = false)) {
                        navController.navigate(EcoRutaDestination.NEIGHBORHOOD_SELECTION) { launchSingleTop = true }
                    }
                },
                onRadiusChange = viewModel::onRadiusChange,
                onNotificationsChange = viewModel::onNotificationsChange,
                onSave = {
                    viewModel.onSave()
                    // Sincroniza el token FCM actual en segundo plano cuando las alertas quedan activas
                    if (state.notificationsEnabled) {
                        scope.launch {
                            runCatching { FirebaseMessaging.getInstance().token.await() }
                                .getOrNull()
                                ?.takeIf { it.isNotBlank() }
                                ?.let { viewModel.registerPushToken(it) }
                        }
                    }
                },
                onNotificationsDenied = { showNotice(context.getString(R.string.radar_notifications_denied)) },
                onTabClick = { tab -> navController.navigateToCitizenTab(tab) },
            ),
        )
    }

    composable(
        route = EcoRutaDestination.PROXIMITY_ALERT,
        arguments = listOf(
            navArgument(EcoRutaDestination.ARG_ID) { type = NavType.StringType },
            navArgument(EcoRutaDestination.ARG_RADIUS) { type = NavType.IntType },
            navArgument(EcoRutaDestination.ARG_NOTIFICATIONS_ENABLED) { type = NavType.BoolType },
        ),
    ) { entry ->
        val id = entry.arguments?.getString(EcoRutaDestination.ARG_ID).orEmpty()
        val radius = entry.arguments?.getInt(EcoRutaDestination.ARG_RADIUS) ?: 500
        val enabled = entry.arguments?.getBoolean(EcoRutaDestination.ARG_NOTIFICATIONS_ENABLED) ?: true
        val viewModel: ProximityAlertsViewModel = hiltViewModel()
        val state by viewModel.uiState.collectAsStateWithLifecycle()

        LaunchedEffect(id) {
            viewModel.setNeighborhood(id, "")
        }

        ProximityAlertScreen(
            neighborhoodName = state.neighborhoodName,
            radiusMeters = radius,
            notificationsEnabled = enabled,
            onViewRoute = {
                if (!navController.popBackStack(EcoRutaDestination.NEIGHBORHOOD_ROUTES, inclusive = false)) {
                    navController.navigate(EcoRutaDestination.neighborhoodRoutes(id)) { launchSingleTop = true }
                }
            },
            onBack = { navController.popBackStack() },
            onTabClick = { tab -> navController.navigateToCitizenTab(tab) },
        )
    }
}

private fun NavGraphBuilder.notificationsDestinations(navController: NavHostController) {
    composable(EcoRutaDestination.NOTIFICATIONS) {
        NotificationsScreen(
            state = NotificationsUiState.Loaded(notifications = SampleNotifications, isSample = true),
            actions = NotificationsActions(
                onBack = { navController.popBackStack() },
                onNotificationClick = { notification ->
                    val route = when (notification.kind) {
                        NotificationKind.PROXIMITY ->
                            notification.referenceId?.let { EcoRutaDestination.neighborhoodRoutes(it) } ?: EcoRutaDestination.NEIGHBORHOOD_SELECTION
                        NotificationKind.DEBRIS_REQUEST -> EcoRutaDestination.MY_DEBRIS_REQUESTS
                        NotificationKind.REPORT -> EcoRutaDestination.MY_REPORTS
                    }
                    navController.navigate(route) { launchSingleTop = true }
                },
                onGoHome = { navController.navigateToCitizenTab(CitizenTab.HOME) },
                onRetry = {},
                onTabClick = { tab -> navController.navigateToCitizenTab(tab) },
            ),
        )
    }

    composable(EcoRutaDestination.GUEST_NOTIFICATIONS) {
        GuestNotificationsScreen(
            onBack = { navController.popBackStack() },
            onLogin = { navController.navigate(EcoRutaDestination.LOGIN) { launchSingleTop = true } },
            onTabClick = { tab -> navController.navigateToPublicTab(tab) },
        )
    }
}

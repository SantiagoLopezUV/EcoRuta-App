package com.ecoruta.app.core.navigation

// Controlador reusable de permiso de ubicación GPS para pantallas ciudadanas (mapa de rutas y radar)
// Solicita el permiso de forma amigable sin bloquear la pantalla si se rechaza y captura coordenadas reales

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ecoruta.app.core.common.utils.getCurrentCoordinates
import com.ecoruta.app.core.common.utils.hasLocationPermission
import com.ecoruta.app.core.common.utils.isLocationEnabled
import kotlinx.coroutines.launch

data class CitizenLocationState(
    val hasPermission: Boolean = false,
    val isGpsEnabled: Boolean = false,
    val coordinates: Pair<Double, Double>? = null,
    val isFetching: Boolean = false,
)

class CitizenLocationController(
    val state: CitizenLocationState,
    val requestLocation: () -> Unit,
    val refreshLocation: () -> Unit,
    val openAppSettings: () -> Unit,
)

@Composable
fun rememberCitizenLocationController(
    autoRequestOnFirstOpen: Boolean = false,
    onCoordinatesCaptured: (Double, Double) -> Unit = { _, _ -> },
): CitizenLocationController {
    val inPreview = LocalInspectionMode.current
    if (inPreview) {
        return remember {
            CitizenLocationController(
                state = CitizenLocationState(),
                requestLocation = {},
                refreshLocation = {},
                openAppSettings = {},
            )
        }
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val currentOnCoordinatesCaptured by rememberUpdatedState(onCoordinatesCaptured)

    var hasRequestedOnce by rememberSaveable { mutableStateOf(false) }
    var state by remember {
        mutableStateOf(
            CitizenLocationState(
                hasPermission = context.hasLocationPermission(),
                isGpsEnabled = context.isLocationEnabled(),
            ),
        )
    }

    fun fetchCoordinates() {
        val granted = context.hasLocationPermission()
        val gpsEnabled = context.isLocationEnabled()
        state = state.copy(hasPermission = granted, isGpsEnabled = gpsEnabled)
        if (!granted || !gpsEnabled) return

        scope.launch {
            state = state.copy(isFetching = true)
            val coords = runCatching { context.getCurrentCoordinates() }.getOrNull()
            state = state.copy(
                coordinates = coords ?: state.coordinates,
                isFetching = false,
            )
            coords?.let { (lat, lng) -> currentOnCoordinatesCaptured(lat, lng) }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        fetchCoordinates()
    }

    fun launchPermissionOrRefresh() {
        if (context.hasLocationPermission()) {
            fetchCoordinates()
        } else {
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    // Al abrir por primera vez obtiene coordenadas si ya hay permiso o solicita acceso opcional
    LaunchedEffect(autoRequestOnFirstOpen) {
        if (context.hasLocationPermission()) {
            fetchCoordinates()
        } else if (autoRequestOnFirstOpen && !hasRequestedOnce) {
            hasRequestedOnce = true
            permissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ),
            )
        }
    }

    // Al volver desde ajustes del sistema re-evalúa el permiso y refresca la ubicación
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                fetchCoordinates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    return CitizenLocationController(
        state = state,
        requestLocation = ::launchPermissionOrRefresh,
        refreshLocation = ::fetchCoordinates,
        openAppSettings = {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null),
                ),
            )
        },
    )
}

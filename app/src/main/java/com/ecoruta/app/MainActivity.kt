package com.ecoruta.app

// Actividad principal y punto de entrada de la interfaz gráfica
// Inicializa la pantalla de arranque, el tema visual y el grafo de navegación

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.ecoruta.app.core.navigation.EcoRutaNavHost
import com.ecoruta.app.core.network.supabase.supabase
import com.ecoruta.app.core.ui.theme.EcoRutaTheme
import dagger.hilt.android.AndroidEntryPoint
import io.github.jan.supabase.auth.handleDeeplinks

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ecoruta.app.features.notifications.data.sync.FcmTokenSyncManager
import com.google.firebase.messaging.RemoteMessage
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionSource
import io.github.jan.supabase.auth.status.SessionStatus
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var fcmTokenSyncManager: FcmTokenSyncManager

    private var restoredSessionSyncDone = false

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        supabase.handleDeeplinks(intent)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                supabase.auth.sessionStatus.collect { status ->
                    Log.d("EcoRutaFCM", "Estado de sesión recibido: ${status::class.simpleName}")

                    if (status is SessionStatus.Authenticated) {
                        Log.d("EcoRutaFCM", "Sesión autenticada. Origen: ${status.source}")

                        if (
                            status.source == SessionSource.Storage &&
                            !restoredSessionSyncDone
                        ) {
                            restoredSessionSyncDone = true

                            Log.d("EcoRutaFCM", "Iniciando sincronización FCM...")
                            fcmTokenSyncManager.syncTokenSafely()
                            Log.d("EcoRutaFCM", "Finalizó syncTokenSafely()")
                        }
                    }
                    if (
                        status is SessionStatus.Authenticated &&
                        status.source == SessionSource.Storage &&
                        !restoredSessionSyncDone
                    ) {
                        restoredSessionSyncDone = true

                        fcmTokenSyncManager.syncTokenSafely()
                    }
                }
            }
        }

        setContent {
            EcoRutaTheme {
                NotificationPermissionEffect()
                EcoRutaNavHost()
            }
        }
    }
// para que el SDK de supabase intercepte el token o codigo PKCE que viene en la URL
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        supabase.handleDeeplinks(intent)
    }
}

@Composable
fun NotificationPermissionEffect() {
    val context = LocalContext.current

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            Log.d("EcoRutaFCM", "Permiso de notificaciones concedido")
        } else {
            Log.d("EcoRutaFCM", "Permiso de notificaciones denegado")
        }
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {

            val permission = Manifest.permission.POST_NOTIFICATIONS

            val isGranted = ContextCompat.checkSelfPermission(
                context,
                permission
            ) == PackageManager.PERMISSION_GRANTED

            if (!isGranted) {
                permissionLauncher.launch(permission)
            }
        }
    }
}
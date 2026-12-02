
package com.ecoruta.app.features.notifications.data.remote.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ecoruta.app.R
import com.ecoruta.app.features.notifications.domain.repository.FcmTokenRepository
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class EcoRutaFirebaseMessagingService : FirebaseMessagingService() {

    @Inject
    lateinit var fcmTokenRepository: FcmTokenRepository

    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO
    )

    companion object {
        private const val TAG = "EcoRutaFCM"
        private const val CHANNEL_ID = "ecoruta_notifications"
        private const val CHANNEL_NAME = "Notificaciones EcoRuta"
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onNewToken(token: String) {
        super.onNewToken(token)

        val deviceModel =
            "${Build.MANUFACTURER} ${Build.MODEL}"

        serviceScope.launch {
            fcmTokenRepository.registerToken(token, deviceModel)
                .onFailure { error ->
                    Log.w(
                        TAG,
                        "No se pudo registrar el token FCM: ${error.message}"
                    )
                }
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)

        // Primero intentamos obtener los datos de notification.
        val title = message.notification?.title
            ?: message.data["title"]
            ?: "EcoRuta"

        val body = message.notification?.body
            ?: message.data["body"]
            ?: "Tienes una nueva notificación."

        Log.d(TAG, "Notificación recibida")

        showNotification(title, body)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Avisos y novedades del servicio EcoRuta"
            }

            val notificationManager =
                getSystemService(NotificationManager::class.java)

            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun showNotification(title: String, body: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()

        try {
            NotificationManagerCompat.from(this).notify(
                System.currentTimeMillis().toInt(),
                notification
            )
        } catch (error: SecurityException) {
            Log.w(TAG, "No hay permiso para mostrar notificaciones")
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}

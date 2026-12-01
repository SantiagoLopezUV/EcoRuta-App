package com.ecoruta.app.features.notifications.data.sync

import android.os.Build
import android.util.Log
import com.ecoruta.app.features.notifications.domain.repository.FcmTokenRepository
import com.google.firebase.messaging.FirebaseMessaging
import jakarta.inject.Inject
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.cancellation.CancellationException

class FcmTokenSyncManager @Inject constructor(
    private val fcmTokenRepository: FcmTokenRepository
) {

    suspend fun syncTokenSafely() {
        try {
            val token = FirebaseMessaging.getInstance().token.await()

            val deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}"

            fcmTokenRepository.registerToken(
                token = token,
                deviceModel = deviceModel
            ).onFailure { error ->
                Log.w(
                    TAG,
                    "No se pudo registrar el token FCM: ${error.message}"
                )
            }

        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w(
                TAG,
                "No se pudo obtener o sincronizar el token FCM: ${error.message}"
            )
        }
    }

    private companion object {
        const val TAG = "EcoRutaFCM"
    }
}
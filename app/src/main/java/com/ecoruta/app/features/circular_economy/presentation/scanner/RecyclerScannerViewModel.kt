package com.ecoruta.app.features.circular_economy.presentation.scanner

// ViewModel para el escaneo de QR y validación presencial de entregas
// Captura código QR, coordenadas GPS y volumen confirmado, y delega la acreditación al repositorio

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.features.circular_economy.domain.repository.CircularEconomyRepository
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.RecyclerDelivery
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// Alias compatible con la nomenclatura de la historia de usuario ECO-1060
typealias ScanPickupViewModel = RecyclerScannerViewModel

@HiltViewModel
class RecyclerScannerViewModel @Inject constructor(
    private val repository: CircularEconomyRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(RecyclerScannerUiState())
    val state: StateFlow<RecyclerScannerUiState> = _state.asStateFlow()

    // Selecciona la entrega activa y reinicia resultados de escaneos previos
    fun onDeliverySelected(delivery: RecyclerDelivery?, pickupId: String? = delivery?.id) {
        _state.update {
            it.copy(
                delivery = delivery,
                pickupId = pickupId,
                scannedCode = null,
                pointsAwarded = null,
                resultMessage = null,
                validationCompleted = false,
            )
        }
    }

    // Registra el código QR capturado por la cámara
    fun onQrScanned(code: String) {
        val cleanCode = code.trim()
        if (cleanCode.isEmpty()) return
        _state.update {
            it.copy(
                scannedCode = cleanCode,
                pointsAwarded = null,
                resultMessage = null,
                validationCompleted = false,
            )
        }
    }

    // Almacena la última ubicación GPS obtenida del reciclador
    fun onLocationCaptured(latitude: Double, longitude: Double) {
        _state.update { it.copy(latitude = latitude, longitude = longitude) }
    }

    // Registra el fallo de ubicación cuando no es posible leer el GPS del dispositivo
    fun onLocationUnavailable() {
        _state.update {
            it.copy(
                isSubmitting = false,
                pointsAwarded = null,
                resultMessage = "Ubicación no verificada: Activa el GPS cerca del punto de entrega.",
                result = ScanResult.Failed(
                    reasons = listOf(ScanFailureReason.INVALID_LOCATION),
                    errorMessage = "Ubicación no verificada: Activa el GPS cerca del punto de entrega.",
                ),
                validationCompleted = true,
            )
        }
    }

    // Actualiza la categoría de volumen físico seleccionada por el reciclador
    fun onVolumeSelected(volume: DeliveredVolume) {
        _state.update { it.copy(selectedVolume = volume) }
    }

    // Envía QR, GPS y volumen confirmado al repositorio para validar y acreditar EcoPuntos
    fun confirmDelivery(latitude: Double? = null, longitude: Double? = null) {
        val current = _state.value
        if (current.isSubmitting) return

        val scannedQr = current.scannedCode?.trim().orEmpty()
        if (scannedQr.isEmpty()) {
            _state.update {
                it.copy(
                    pointsAwarded = null,
                    resultMessage = "El código QR escaneado es inválido.",
                    result = ScanResult.Failed(
                        reasons = emptyList(),
                        errorMessage = "El código QR escaneado es inválido.",
                    ),
                    validationCompleted = true,
                )
            }
            return
        }

        val resolvedLat = latitude ?: current.latitude
        val resolvedLng = longitude ?: current.longitude
        if (resolvedLat == null || resolvedLng == null) {
            onLocationUnavailable()
            return
        }

        _state.update {
            it.copy(
                latitude = resolvedLat,
                longitude = resolvedLng,
                isSubmitting = true,
                pointsAwarded = null,
                resultMessage = null,
                validationCompleted = false,
            )
        }

        viewModelScope.launch {
            val result = repository.validatePickup(
                pickupId = current.pickupId.orEmpty(),
                scannedQr = scannedQr,
                latitude = resolvedLat,
                longitude = resolvedLng,
                confirmedVolumeCategory = current.selectedVolume.toRpcCategory(),
            )

            result.fold(
                onSuccess = { confirmation ->
                    if (confirmation.success) {
                        _state.update {
                            it.copy(
                                isSubmitting = false,
                                pointsAwarded = confirmation.pointsAwarded,
                                resultMessage = confirmation.message,
                                result = ScanResult.Completed,
                                validationCompleted = true,
                            )
                        }
                    } else {
                        val reasons = mapErrorToFailureReasons(confirmation.message)
                        _state.update {
                            it.copy(
                                isSubmitting = false,
                                pointsAwarded = null,
                                resultMessage = confirmation.message,
                                result = ScanResult.Failed(
                                    reasons = reasons,
                                    errorMessage = confirmation.message,
                                ),
                                validationCompleted = true,
                            )
                        }
                    }
                },
                onFailure = { error ->
                    val message = error.message.orEmpty()
                    val reasons = mapErrorToFailureReasons(message)
                    _state.update {
                        it.copy(
                            isSubmitting = false,
                            pointsAwarded = null,
                            resultMessage = message.ifBlank { null },
                            result = ScanResult.Failed(
                                reasons = reasons,
                                errorMessage = message.ifBlank { null },
                            ),
                            validationCompleted = true,
                        )
                    }
                },
            )
        }
    }

    // Marca la navegación al resultado como consumida para evitar disparos repetidos
    fun onResultNavigated() {
        _state.update { it.copy(validationCompleted = false) }
    }

    // Limpia el estado del escaneo al volver al mapa o iniciar una nueva validación
    fun resetScan() {
        _state.update {
            it.copy(
                scannedCode = null,
                isSubmitting = false,
                pointsAwarded = null,
                resultMessage = null,
                validationCompleted = false,
            )
        }
    }

    // Convierte el enum de volumen de UI a la categoría esperada por el RPC
    private fun DeliveredVolume.toRpcCategory(): String = when (this) {
        DeliveredVolume.SMALL_BAG -> "bajo"
        DeliveredVolume.LARGE_BAG -> "medio"
        DeliveredVolume.SACK -> "alto"
    }

    // Mapea el mensaje de error del servidor a los motivos tipificados de fallo en pantalla
    private fun mapErrorToFailureReasons(rawMessage: String): List<ScanFailureReason> {
        val normalized = rawMessage.lowercase()
        val reasons = mutableListOf<ScanFailureReason>()
        if ("expir" in normalized || "vencid" in normalized) {
            reasons.add(ScanFailureReason.EXPIRED_CODE)
        }
        if ("procesada" in normalized || "usado" in normalized || "cancelada" in normalized || "reus" in normalized || "already" in normalized) {
            reasons.add(ScanFailureReason.USED_CODE)
        }
        if ("ubicaci" in normalized || "100m" in normalized || "100 m" in normalized || "distancia" in normalized || "far" in normalized || "gps" in normalized || "geoloc" in normalized) {
            reasons.add(ScanFailureReason.INVALID_LOCATION)
        }
        return reasons
    }
}

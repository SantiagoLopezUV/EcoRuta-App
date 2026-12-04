package com.ecoruta.app.features.circular_economy.presentation.publish

// ViewModel para el código QR de entrega
// Solicita el token al backend y permite renovarlo manualmente al expirar

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.R
import com.ecoruta.app.core.navigation.NavigationDestination
import com.ecoruta.app.features.circular_economy.domain.model.DeliveryToken
import com.ecoruta.app.features.circular_economy.domain.model.RecyclableListing
import com.ecoruta.app.features.circular_economy.domain.repository.CircularEconomyRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DeliveryQrViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CircularEconomyRepository,
) : ViewModel() {

    private val listingId: String = checkNotNull(savedStateHandle[NavigationDestination.ARG_ID])

    private val _state = MutableStateFlow(DeliveryCodeUiState())
    val state: StateFlow<DeliveryCodeUiState> = _state.asStateFlow()

    init {
        loadQrCode()
    }

    // Carga la publicación y el token de entrega vigente en paralelo
    fun loadQrCode(forceRenew: Boolean = false) {
        _state.value = DeliveryCodeUiState(isLoading = true)
        viewModelScope.launch {
            val listingDeferred = async { repository.getListing(listingId) }
            val tokenDeferred = async { repository.requestDeliveryCode(listingId, forceRenew = forceRenew) }
            val listingResult = listingDeferred.await()
            val tokenResult = tokenDeferred.await()

            if (tokenResult.isFailure) {
                _state.value = DeliveryCodeUiState(
                    isLoading = false,
                    publication = listingResult.getOrNull()?.toPresentation(),
                    error = R.string.recycling_code_error,
                )
                return@launch
            }

            val token = tokenResult.getOrThrow()
            _state.value = DeliveryCodeUiState(
                isLoading = false,
                publication = listingResult.getOrNull()?.toPresentation(),
                code = token.toPresentation(),
            )
        }
    }

    // Emite un nuevo token QR de 5 minutos solo cuando el ciudadano presiona renovar
    fun renewQrCode() {
        loadQrCode(forceRenew = true)
    }

    private fun RecyclableListing.toPresentation(): RecyclingPublication = RecyclingPublication(
        id = id,
        code = code,
        material = when (material.uppercase().trim()) {
            "PET" -> MaterialType.PET
            "CARTON", "CARTÓN", "CARDBOARD" -> MaterialType.CARTON
            "VIDRIO", "GLASS" -> MaterialType.VIDRIO
            else -> MaterialType.OTRO
        },
        otherMaterial = otherMaterial,
        volume = when (volume.uppercase().trim().replace(' ', '_')) {
            "BOLSA_GRANDE", "LARGE_BAG" -> MaterialVolume.BOLSA_GRANDE
            "VOLUMINOSO", "BULKY" -> MaterialVolume.VOLUMINOSO
            else -> MaterialVolume.BOLSA_PEQUENA
        },
        address = address,
        status = when (status.uppercase().trim()) {
            "RESERVADO", "RESERVADA", "EN_CAMINO", "ON_THE_WAY" -> PublicationStatus.RESERVADO
            "COMPLETADO", "COMPLETADA", "ENTREGADA", "DELIVERED" -> PublicationStatus.COMPLETADO
            "CANCELADO", "CANCELADA", "CANCELLED" -> PublicationStatus.CANCELADO
            else -> PublicationStatus.DISPONIBLE
        },
        createdAtMillis = createdAtMillis,
        recycler = recyclerName?.let {
            AssignedRecycler(
                name = it,
                affiliation = recyclerAffiliation.orEmpty(),
                phone = recyclerPhone,
            )
        },
        deliveredAtMillis = deliveredAtMillis,
        pointsEarned = pointsEarned,
        balanceAfter = balanceAfter,
    )

    private fun DeliveryToken.toPresentation(): DeliveryCode =
        DeliveryCode(token = token, expiresAtMillis = expiresAtMillis)
}

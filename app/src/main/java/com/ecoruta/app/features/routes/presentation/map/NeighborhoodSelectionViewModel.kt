package com.ecoruta.app.features.routes.presentation.map

// ViewModel para la pantalla de selección de barrio conectada a public.local_areas en Supabase
// Recuerda el barrio configurado para abrir el mapa directo en ingresos posteriores y permite cambiarlo

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.R
import com.ecoruta.app.features.routes.data.local.PreferredNeighborhoodPreferences
import com.ecoruta.app.features.routes.domain.repository.NeighborhoodRouteRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class NeighborhoodSelectionViewModel @Inject constructor(
    private val repository: NeighborhoodRouteRepository,
    private val preferences: PreferredNeighborhoodPreferences,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NeighborhoodSelectionUiState(isLoading = true))
    val uiState: StateFlow<NeighborhoodSelectionUiState> = _uiState.asStateFlow()

    private val _autoOpenNeighborhoodId = MutableStateFlow<String?>(null)
    val autoOpenNeighborhoodId: StateFlow<String?> = _autoOpenNeighborhoodId.asStateFlow()

    private val _isCheckingSavedNeighborhood = MutableStateFlow(false)
    val isCheckingSavedNeighborhood: StateFlow<Boolean> = _isCheckingSavedNeighborhood.asStateFlow()

    private var loadJob: Job? = null
    private var resolveJob: Job? = null

    init {
        loadNeighborhoods()
    }

    // Si el usuario ya configuró su barrio antes y no pidió cambiarlo, redirige directo al mapa
    fun resolveInitialSelection(allowChangeSelection: Boolean) {
        val localSaved = preferences.getSavedNeighborhoodId()
        if (allowChangeSelection) {
            _autoOpenNeighborhoodId.value = null
            _isCheckingSavedNeighborhood.value = false
            if (localSaved != null) {
                _uiState.update { it.copy(selectedId = it.selectedId ?: localSaved) }
            }
            return
        }

        if (localSaved != null) {
            _autoOpenNeighborhoodId.value = localSaved
            _isCheckingSavedNeighborhood.value = false
            return
        }

        resolveJob?.cancel()
        _isCheckingSavedNeighborhood.value = true
        resolveJob = viewModelScope.launch {
            val remoteSaved = runCatching { repository.getPreferredNeighborhood().getOrNull() }
                .getOrNull()
            if (remoteSaved != null && remoteSaved.id.isNotBlank()) {
                preferences.saveNeighborhoodId(remoteSaved.id)
                _autoOpenNeighborhoodId.value = remoteSaved.id
            }
            _isCheckingSavedNeighborhood.value = false
        }
    }

    fun consumeAutoOpen() {
        _autoOpenNeighborhoodId.value = null
    }

    fun loadNeighborhoods() {
        loadJob?.cancel()
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        loadJob = viewModelScope.launch {
            repository.getNeighborhoods()
                .onSuccess { areas ->
                    val items = areas.map { Neighborhood(id = it.id, name = it.name) }
                    val localSaved = preferences.getSavedNeighborhoodId()
                    _uiState.update { current ->
                        val candidate = current.selectedId ?: localSaved
                        val preservedSelection = candidate?.takeIf { sel -> items.any { it.id == sel } }
                        current.copy(
                            isLoading = false,
                            neighborhoods = items,
                            isSample = false,
                            loadError = null,
                            selectedId = preservedSelection,
                        )
                    }
                }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            loadError = R.string.neighborhood_load_error,
                        )
                    }
                }
        }
    }

    fun onQueryChange(query: String) {
        _uiState.update { it.copy(query = query) }
    }

    fun onNeighborhoodSelected(id: String) {
        _uiState.update { it.copy(selectedId = id, selectionError = null) }
    }

    fun onRetry() {
        loadNeighborhoods()
    }

    // Valida la selección y guarda el barrio elegido localmente y en Supabase para futuros ingresos
    fun validateAndGetSelectedId(): String? {
        val selected = _uiState.value.selectedId
        if (selected.isNullOrBlank()) {
            _uiState.update { it.copy(selectionError = R.string.neighborhood_required) }
            return null
        }
        preferences.saveNeighborhoodId(selected)
        viewModelScope.launch {
            runCatching { repository.savePreferredNeighborhood(selected) }
        }
        return selected
    }
}

package com.ecoruta.app.features.routes.presentation.map

// ViewModel para la pantalla de selección de barrio conectada a public.local_areas en Supabase
// Carga el catálogo real de barrios de Tuluá, permite búsqueda sin tildes y valida la selección

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.R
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
) : ViewModel() {

    private val _uiState = MutableStateFlow(NeighborhoodSelectionUiState(isLoading = true))
    val uiState: StateFlow<NeighborhoodSelectionUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null

    init {
        loadNeighborhoods()
    }

    fun loadNeighborhoods() {
        loadJob?.cancel()
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        loadJob = viewModelScope.launch {
            repository.getNeighborhoods()
                .onSuccess { areas ->
                    val items = areas.map { Neighborhood(id = it.id, name = it.name) }
                    _uiState.update { current ->
                        val preservedSelection = current.selectedId?.takeIf { sel -> items.any { it.id == sel } }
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

    // Valida que exista un barrio elegido antes de navegar al mapa de rutas
    fun validateAndGetSelectedId(): String? {
        val selected = _uiState.value.selectedId
        if (selected.isNullOrBlank()) {
            _uiState.update { it.copy(selectionError = R.string.neighborhood_required) }
            return null
        }
        return selected
    }
}

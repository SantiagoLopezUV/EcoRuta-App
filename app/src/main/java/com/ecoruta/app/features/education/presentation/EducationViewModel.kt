package com.ecoruta.app.features.education.presentation

// ViewModel para el catálogo de educación ambiental
// Consulta el listado de lecciones y su estado de completitud por el ciudadano

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ecoruta.app.R
import com.ecoruta.app.features.education.domain.repository.EducationRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class EducationViewModel @Inject constructor(
    private val educationRepository: EducationRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(EducationUiState())
    val uiState: StateFlow<EducationUiState> = _uiState.asStateFlow()

    // Carga las lecciones activas con su estado de completitud
    // Solo muestra la carga cuando aún no hay temas, para no parpadear al volver de una lección
    fun loadLessons() {
        _uiState.update { it.copy(isLoading = it.topics.isEmpty(), error = null) }
        viewModelScope.launch {
            educationRepository.getLessons()
                .onSuccess { lessons ->
                    // Conserva los favoritos marcados en esta sesión porque todavía no se guardan en el servidor
                    val favoriteIds = _uiState.value.topics.filter { it.favorite }.map { it.id }.toSet()
                    _uiState.update { state ->
                        state.copy(
                            isLoading = false,
                            isSample = false,
                            topics = lessons.map { lesson ->
                                val topic = lesson.toUiTopic()
                                topic.copy(favorite = topic.id in favoriteIds)
                            },
                        )
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isLoading = false, error = R.string.education_load_error) }
                }
        }
    }

    // Guarda el texto de búsqueda; el filtrado lo hace el estado con visibleTopics
    fun onQueryChange(query: String) {
        _uiState.update { it.copy(query = query) }
    }

    // Marca o desmarca un tema como favorito solo en esta sesión
    fun onToggleFavorite(topicId: String) {
        _uiState.update { state ->
            state.copy(topics = state.topics.map { if (it.id == topicId) it.copy(favorite = !it.favorite) else it })
        }
    }
}

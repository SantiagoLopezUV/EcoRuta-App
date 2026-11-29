package com.ecoruta.app.features.education.presentation

// ViewModel para el detalle de la lección pedagógica
// Ejecuta la acreditación de EcoPuntos por lección única y navega a beneficios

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
class LessonDetailViewModel @Inject constructor(
    private val educationRepository: EducationRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SeparationGuideUiState())
    val uiState: StateFlow<SeparationGuideUiState> = _uiState.asStateFlow()

    // Identificador en la base de datos de la lección de separación de residuos
    private var lessonId: String? = null

    init {
        loadLesson()
    }

    // Busca la lección de separación en el catálogo para conocer su id, sus puntos y si ya se completó
    fun loadLesson() {
        viewModelScope.launch {
            educationRepository.getLessons()
                .onSuccess { lessons ->
                    val lesson = lessons.firstOrNull { it.toUiTopic().opensSeparationGuide }
                    if (lesson == null) {
                        _uiState.update { it.copy(error = R.string.education_load_error) }
                        return@onSuccess
                    }
                    lessonId = lesson.id
                    _uiState.update { it.copy(rewardPoints = lesson.pointsReward, completed = lesson.isCompleted) }
                }
                .onFailure {
                    _uiState.update { it.copy(error = R.string.education_load_error) }
                }
        }
    }

    // Registra la lección como completada y muestra los EcoPuntos ganados
    // El servidor devuelve 0 si la lección ya estaba completada, y en ese caso no se muestra recompensa
    fun onComplete() {
        val id = lessonId
        val current = _uiState.value
        if (id == null || current.completed || current.isCompleting) return

        _uiState.update { it.copy(isCompleting = true, error = null) }
        viewModelScope.launch {
            educationRepository.completeLesson(id)
                .onSuccess { reward ->
                    _uiState.update {
                        it.copy(
                            isCompleting = false,
                            completed = true,
                            reward = reward.takeIf { r -> r.pointsEarned > 0 },
                        )
                    }
                }
                .onFailure {
                    _uiState.update { it.copy(isCompleting = false, error = R.string.education_complete_error) }
                }
        }
    }

    // Marca o desmarca la lección como favorita solo en esta sesión
    fun onToggleFavorite() {
        _uiState.update { it.copy(favorite = !it.favorite) }
    }

    // Cierra el diálogo de recompensa
    fun onRewardDismissed() {
        _uiState.update { it.copy(reward = null) }
    }

    // Limpia el error después de mostrarlo en pantalla
    fun onErrorShown() {
        _uiState.update { it.copy(error = null) }
    }
}

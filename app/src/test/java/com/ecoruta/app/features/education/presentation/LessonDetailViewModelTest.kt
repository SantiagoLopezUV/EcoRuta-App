package com.ecoruta.app.features.education.presentation

// Pruebas unitarias para LessonDetailViewModel
// Valida la carga de la lección, el registro de completitud, la recompensa única y los errores

import com.ecoruta.app.R
import com.ecoruta.app.core.testing.FakeEducationRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LessonDetailViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var repository: FakeEducationRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        repository = FakeEducationRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // Valida que la guía tome los puntos de la lección de separación y empiece sin completar
    @Test
    fun testLoadLessonExposesRewardPoints() = testScope.runTest {
        val viewModel = LessonDetailViewModel(repository)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(20, state.rewardPoints)
        assertFalse(state.completed)
        assertNull(state.error)
    }

    // Valida que completar la lección la registre y muestre los EcoPuntos ganados
    @Test
    fun testCompleteLessonShowsReward() = testScope.runTest {
        val viewModel = LessonDetailViewModel(repository)
        advanceUntilIdle()

        viewModel.onComplete()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.completed)
        assertFalse(state.isCompleting)
        assertFalse(state.completedWithoutBackend)
        assertEquals(20, state.reward?.pointsEarned)
        assertEquals(listOf("EDU-01"), repository.completedLessons)
    }

    // Valida que una lección ya completada aparezca completada y no se pueda registrar otra vez
    @Test
    fun testAlreadyCompletedLessonCannotCompleteAgain() = testScope.runTest {
        repository.completedLessons += "EDU-01"
        val viewModel = LessonDetailViewModel(repository)
        advanceUntilIdle()

        viewModel.onComplete()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.completed)
        assertNull(state.reward)
        assertEquals(1, repository.completedLessons.size)
    }

    // Valida que completar la misma lección dos veces dé puntos una sola vez
    // Simula dos pantallas abiertas antes de completar: el servidor devuelve 0 la segunda vez
    @Test
    fun testCompletingSameLessonTwiceAwardsPointsOnce() = testScope.runTest {
        val first = LessonDetailViewModel(repository)
        val second = LessonDetailViewModel(repository)
        advanceUntilIdle()

        first.onComplete()
        advanceUntilIdle()
        second.onComplete()
        advanceUntilIdle()

        assertEquals(20, first.uiState.value.reward?.pointsEarned)
        assertTrue(second.uiState.value.completed)
        assertNull(second.uiState.value.reward)
        assertEquals(1, repository.completedLessons.size)
    }

    // Valida que un fallo al registrar muestre el error y deje la lección sin completar
    @Test
    fun testCompleteLessonErrorShowsMessage() = testScope.runTest {
        val viewModel = LessonDetailViewModel(repository)
        advanceUntilIdle()

        repository.error = IllegalStateException("Sin conexión")
        viewModel.onComplete()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.completed)
        assertFalse(state.isCompleting)
        assertNull(state.reward)
        assertEquals(R.string.education_complete_error, state.error)
    }

    // Valida que un fallo al cargar la lección muestre el error de carga
    @Test
    fun testLoadLessonErrorShowsMessage() = testScope.runTest {
        repository.error = IllegalStateException("Sin conexión")
        val viewModel = LessonDetailViewModel(repository)
        advanceUntilIdle()

        assertEquals(R.string.education_load_error, viewModel.uiState.value.error)
    }

    // Valida que cerrar el diálogo y limpiar el error dejen el estado limpio
    @Test
    fun testDismissRewardAndErrorClearState() = testScope.runTest {
        val viewModel = LessonDetailViewModel(repository)
        advanceUntilIdle()
        viewModel.onComplete()
        advanceUntilIdle()

        viewModel.onRewardDismissed()
        viewModel.onErrorShown()

        val state = viewModel.uiState.value
        assertNull(state.reward)
        assertNull(state.error)
        assertTrue(state.completed)
    }
}

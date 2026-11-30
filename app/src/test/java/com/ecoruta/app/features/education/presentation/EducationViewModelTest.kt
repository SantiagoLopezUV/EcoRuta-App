package com.ecoruta.app.features.education.presentation

// Pruebas unitarias para EducationViewModel
// Valida la carga del catálogo, la búsqueda, los favoritos y el manejo de errores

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
class EducationViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var repository: FakeEducationRepository
    private lateinit var viewModel: EducationViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        repository = FakeEducationRepository()
        viewModel = EducationViewModel(repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // Valida que el catálogo cargue las lecciones del repositorio y no quede en modo diseño
    @Test
    fun testLoadLessonsExposesTopics() = testScope.runTest {
        viewModel.loadLessons()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertFalse(state.isSample)
        assertNull(state.error)
        assertEquals(2, state.topics.size)
        assertEquals("EDU-01", state.topics.first().id)
        assertTrue(state.topics.first().opensSeparationGuide)
    }

    // Valida que una lección completada se muestre como completada en el catálogo
    @Test
    fun testCompletedLessonIsMarkedInCatalog() = testScope.runTest {
        repository.completedLessons += "EDU-02"

        viewModel.loadLessons()
        advanceUntilIdle()

        val topics = viewModel.uiState.value.topics
        assertFalse(topics.first { it.id == "EDU-01" }.completed)
        assertTrue(topics.first { it.id == "EDU-02" }.completed)
    }

    // Valida que un fallo del repositorio muestre el mensaje de error de carga
    @Test
    fun testLoadLessonsErrorShowsMessage() = testScope.runTest {
        repository.error = IllegalStateException("Sin conexión")

        viewModel.loadLessons()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse(state.isLoading)
        assertEquals(R.string.education_load_error, state.error)
        assertTrue(state.topics.isEmpty())
    }

    // Valida que reintentar después de un error cargue las lecciones
    @Test
    fun testRetryAfterErrorLoadsTopics() = testScope.runTest {
        repository.error = IllegalStateException("Sin conexión")
        viewModel.loadLessons()
        advanceUntilIdle()

        repository.error = null
        viewModel.loadLessons()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.error)
        assertEquals(2, state.topics.size)
    }

    // Valida que la búsqueda filtre los temas sin importar tildes ni mayúsculas
    @Test
    fun testQueryFiltersVisibleTopics() = testScope.runTest {
        viewModel.loadLessons()
        advanceUntilIdle()

        viewModel.onQueryChange("tulua")

        val visible = viewModel.uiState.value.visibleTopics
        assertEquals(1, visible.size)
        assertEquals("EDU-02", visible.first().id)
    }

    // Valida que marcar favorito cambie solo el tema tocado y se conserve al recargar
    @Test
    fun testToggleFavoriteKeepsAfterReload() = testScope.runTest {
        viewModel.loadLessons()
        advanceUntilIdle()

        viewModel.onToggleFavorite("EDU-02")
        viewModel.loadLessons()
        advanceUntilIdle()

        val topics = viewModel.uiState.value.topics
        assertTrue(topics.first { it.id == "EDU-02" }.favorite)
        assertFalse(topics.first { it.id == "EDU-01" }.favorite)
    }
}

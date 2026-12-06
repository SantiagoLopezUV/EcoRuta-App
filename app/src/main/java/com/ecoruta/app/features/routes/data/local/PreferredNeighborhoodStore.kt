package com.ecoruta.app.features.routes.data.local

// Almacenamiento local del último barrio configurado por el usuario para abrir el mapa directamente
// Evita pedir el barrio en cada ingreso y funciona tanto para ciudadanos autenticados como visitantes

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

interface PreferredNeighborhoodPreferences {
    fun getSavedNeighborhoodId(): String?
    fun saveNeighborhoodId(id: String)
    fun clear()
}

@Singleton
class PreferredNeighborhoodStore @Inject constructor(
    @ApplicationContext context: Context,
) : PreferredNeighborhoodPreferences {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun getSavedNeighborhoodId(): String? =
        prefs.getString(KEY_NEIGHBORHOOD_ID, null)?.trim()?.takeIf { it.isNotEmpty() }

    override fun saveNeighborhoodId(id: String) {
        val clean = id.trim()
        if (clean.isEmpty()) return
        prefs.edit().putString(KEY_NEIGHBORHOOD_ID, clean).apply()
    }

    override fun clear() {
        prefs.edit().remove(KEY_NEIGHBORHOOD_ID).apply()
    }

    private companion object {
        const val PREFS_NAME = "ecoruta_route_preferences"
        const val KEY_NEIGHBORHOOD_ID = "preferred_neighborhood_id"
    }
}

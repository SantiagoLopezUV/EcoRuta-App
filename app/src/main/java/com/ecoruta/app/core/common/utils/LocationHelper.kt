package com.ecoruta.app.core.common.utils

// Utilidades para obtención de coordenadas GPS y validación de proximidad presencial

import android.annotation.SuppressLint
import android.content.Context
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.tasks.await

// Obtiene la ubicación GPS actual del dispositivo o la última conocida si hay permiso y GPS activo
@SuppressLint("MissingPermission")
suspend fun Context.getCurrentCoordinates(): Pair<Double, Double>? {
    if (!hasLocationPermission() || !isLocationEnabled()) return null
    val client = LocationServices.getFusedLocationProviderClient(this)
    val tokenSource = CancellationTokenSource()
    val current = runCatching {
        client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, tokenSource.token).await()
    }.getOrNull()
    val location = current ?: runCatching { client.lastLocation.await() }.getOrNull()
    return location?.let { it.latitude to it.longitude }
}

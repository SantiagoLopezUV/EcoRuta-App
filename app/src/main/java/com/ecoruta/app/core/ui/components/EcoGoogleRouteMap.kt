package com.ecoruta.app.core.ui.components

// Componente reutilizable de Google Maps Compose para rutas reales, paradas numeradas,
// geocerca de radar ciudadano y ubicación en vivo del camión recolector en Tuluá
// Nota: se conserva listo para reactivarlo cuando exista cuenta de Facturación en Google Cloud;
// por ahora la app utiliza EcoMapLibreRouteMap (MapLibre Native + OpenFreeMap, gratuito y sin API key)

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ecoruta.app.BuildConfig
import com.ecoruta.app.R
import com.ecoruta.app.core.ui.theme.EcoAccent
import com.ecoruta.app.core.ui.theme.EcoFieldBackground
import com.ecoruta.app.core.ui.theme.EcoGreenSecondary
import com.ecoruta.app.core.ui.theme.EcoPrimary
import com.ecoruta.app.core.ui.theme.EcoSubtitle
import com.ecoruta.app.core.ui.theme.EcoTextStyles
import com.ecoruta.app.core.ui.theme.EcoTitle
import com.ecoruta.app.core.ui.theme.EcoWhite
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.Circle
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.MarkerState
import com.google.maps.android.compose.Polyline
import com.google.maps.android.compose.rememberCameraPositionState
import kotlinx.coroutines.launch

// Coordenadas por defecto del centro urbano de Tuluá (Parque Boyacá)
val TuluaCenterLatLng = LatLng(4.0847, -76.1953)

// Parada geográfica real de una ruta sobre el mapa
data class EcoMapStop(
    val id: String,
    val sequenceOrder: Int,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val visited: Boolean = false,
)

@Composable
fun EcoGoogleRouteMap(
    stops: List<EcoMapStop>,
    modifier: Modifier = Modifier,
    description: String = stringResource(R.string.route_map_real_description),
    mapHeight: Dp = 280.dp,
    truckLocation: Pair<Double, Double>? = null,
    radarCenter: Pair<Double, Double>? = null,
    radarRadiusMeters: Int? = null,
    showMyLocation: Boolean = false,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val inPreview = LocalInspectionMode.current

    // En vistas previas de Android Studio o sin MAPS_API_KEY muestra un respaldo seguro sin fallar
    if (inPreview || !BuildConfig.HAS_MAPS_API_KEY) {
        MissingMapsKeyFallback(
            modifier = modifier,
            mapHeight = mapHeight,
            description = description,
            stopsCount = stops.size,
            inPreview = inPreview,
            overlay = overlay,
        )
        return
    }

    val stopLatLngs = remember(stops) {
        stops.sortedBy { it.sequenceOrder }.map { LatLng(it.latitude, it.longitude) }
    }
    val truckLatLng = remember(truckLocation) {
        truckLocation?.let { (lat, lng) -> LatLng(lat, lng) }
    }
    val radarLatLng = remember(radarCenter) {
        radarCenter?.let { (lat, lng) -> LatLng(lat, lng) }
    }

    val initialTarget = remember(stopLatLngs, truckLatLng, radarLatLng) {
        truckLatLng ?: stopLatLngs.firstOrNull() ?: radarLatLng ?: TuluaCenterLatLng
    }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(initialTarget, 15f)
    }

    var isMapLoaded by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val allCameraPoints = remember(stopLatLngs, truckLatLng, radarLatLng) {
        buildList {
            addAll(stopLatLngs)
            truckLatLng?.let(::add)
            radarLatLng?.let(::add)
        }
    }

    suspend fun fitCameraToRoute() {
        when {
            allCameraPoints.size >= 2 -> {
                val bounds = LatLngBounds.Builder().apply {
                    allCameraPoints.forEach(::include)
                }.build()
                runCatching {
                    cameraPositionState.animate(CameraUpdateFactory.newLatLngBounds(bounds, 96))
                }.onFailure {
                    cameraPositionState.move(CameraUpdateFactory.newLatLngZoom(allCameraPoints.first(), 15f))
                }
            }
            allCameraPoints.size == 1 -> {
                runCatching {
                    cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(allCameraPoints.first(), 15.5f))
                }
            }
            else -> {
                runCatching {
                    cameraPositionState.animate(CameraUpdateFactory.newLatLngZoom(TuluaCenterLatLng, 14f))
                }
            }
        }
    }

    LaunchedEffect(isMapLoaded, allCameraPoints) {
        if (isMapLoaded) {
            fitCameraToRoute()
        }
    }

    val primaryArgb = EcoPrimary.toArgb()
    val visitedArgb = EcoGreenSecondary.toArgb()
    val accentArgb = EcoAccent.toArgb()
    val whiteArgb = EcoWhite.toArgb()

    val stopMarkerIcons = remember(isMapLoaded, stops, density.density) {
        if (!isMapLoaded) {
            emptyMap()
        } else {
            stops.associate { stop ->
                stop.id to createNumberedPinDescriptor(
                    number = stop.sequenceOrder,
                    backgroundArgb = if (stop.visited) visitedArgb else primaryArgb,
                    textArgb = whiteArgb,
                    borderArgb = whiteArgb,
                    density = density.density,
                )
            }
        }
    }

    val truckMarkerIcon = remember(isMapLoaded, density.density) {
        if (!isMapLoaded) null
        else createTruckPinDescriptor(
            backgroundArgb = accentArgb,
            borderArgb = primaryArgb,
            textArgb = primaryArgb,
            density = density.density,
        )
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(mapHeight)
            .clip(RoundedCornerShape(16.dp))
            .background(EcoFieldBackground)
            .semantics { contentDescription = description },
    ) {
        GoogleMap(
            modifier = Modifier.fillMaxSize(),
            cameraPositionState = cameraPositionState,
            properties = MapProperties(
                isMyLocationEnabled = showMyLocation,
            ),
            uiSettings = MapUiSettings(
                compassEnabled = true,
                zoomControlsEnabled = true,
                myLocationButtonEnabled = showMyLocation,
                mapToolbarEnabled = false,
            ),
            onMapLoaded = { isMapLoaded = true },
        ) {
            // Círculo de geocerca del radar de proximidad del ciudadano
            if (radarLatLng != null && radarRadiusMeters != null && radarRadiusMeters > 0) {
                Circle(
                    center = radarLatLng,
                    radius = radarRadiusMeters.toDouble(),
                    fillColor = EcoAccent.copy(alpha = 0.16f),
                    strokeColor = EcoPrimary,
                    strokeWidth = 3f,
                )
            }

            // Polilínea que conecta las paradas ordenadas del recorrido del barrio
            if (stopLatLngs.size >= 2) {
                Polyline(
                    points = stopLatLngs,
                    color = EcoPrimary,
                    width = 10f,
                )
            }

            // Marcadores numerados de cada parada de la ruta
            stops.sortedBy { it.sequenceOrder }.forEach { stop ->
                val stopPosition = LatLng(stop.latitude, stop.longitude)
                val markerState = remember(stop.id) { MarkerState(position = stopPosition) }
                LaunchedEffect(stopPosition) {
                    markerState.position = stopPosition
                }
                Marker(
                    state = markerState,
                    title = "${stop.sequenceOrder}. ${stop.label}",
                    snippet = if (stop.visited) {
                        stringResource(R.string.route_stop_visited_snippet)
                    } else {
                        stringResource(R.string.route_stop_pending_snippet)
                    },
                    icon = stopMarkerIcons[stop.id],
                )
            }

            // Marcador en vivo del camión recolector cuando la ruta está en curso
            if (truckLatLng != null) {
                val truckState = remember { MarkerState(position = truckLatLng) }
                LaunchedEffect(truckLatLng) {
                    truckState.position = truckLatLng
                }
                Marker(
                    state = truckState,
                    title = stringResource(R.string.route_truck_live_title),
                    snippet = stringResource(R.string.route_truck_live_snippet),
                    icon = truckMarkerIcon ?: BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE),
                    zIndex = 2f,
                )
            }
        }

        // Botón para re-centrar la cámara sobre toda la ruta y el camión
        if (isMapLoaded && allCameraPoints.isNotEmpty()) {
            val recenterLabel = stringResource(R.string.route_map_recenter)
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(EcoWhite.copy(alpha = 0.94f))
                    .clickable(role = Role.Button, onClickLabel = recenterLabel) {
                        scope.launch { fitCameraToRoute() }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_map_pin),
                    contentDescription = recenterLabel,
                    tint = EcoPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        overlay()
    }
}

@Composable
private fun MissingMapsKeyFallback(
    modifier: Modifier,
    mapHeight: Dp,
    description: String,
    stopsCount: Int,
    inPreview: Boolean,
    overlay: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(mapHeight)
            .clip(RoundedCornerShape(16.dp))
            .background(EcoFieldBackground)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_map_pin),
                contentDescription = null,
                tint = EcoPrimary,
                modifier = Modifier.size(28.dp),
            )
            Text(
                text = if (inPreview) {
                    stringResource(R.string.route_map_preview_placeholder, stopsCount)
                } else {
                    stringResource(R.string.route_map_missing_key_hint)
                },
                style = EcoTextStyles.Subtitle,
                color = EcoSubtitle,
                textAlign = TextAlign.Center,
            )
        }
        overlay()
    }
}

// Genera un marcador circular numerado para cada parada de la ruta
private fun createNumberedPinDescriptor(
    number: Int,
    backgroundArgb: Int,
    textArgb: Int,
    borderArgb: Int,
    density: Float,
): BitmapDescriptor {
    val sizePx = (32f * density).toInt().coerceAtLeast(48)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = sizePx / 2f
    val borderWidth = 2.5f * density

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = backgroundArgb
        style = Paint.Style.FILL
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = borderArgb
        style = Paint.Style.STROKE
        strokeWidth = borderWidth
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textArgb
        textSize = 13f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    canvas.drawCircle(center, center, center - borderWidth, fillPaint)
    canvas.drawCircle(center, center, center - borderWidth, strokePaint)
    val textY = center - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(number.toString(), center, textY, textPaint)

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

// Genera un marcador destacado para la posición en vivo del camión recolector
private fun createTruckPinDescriptor(
    backgroundArgb: Int,
    borderArgb: Int,
    textArgb: Int,
    density: Float,
): BitmapDescriptor {
    val sizePx = (38f * density).toInt().coerceAtLeast(56)
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val center = sizePx / 2f
    val borderWidth = 3f * density

    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = backgroundArgb
        style = Paint.Style.FILL
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = borderArgb
        style = Paint.Style.STROKE
        strokeWidth = borderWidth
    }
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textArgb
        textSize = 11f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    canvas.drawCircle(center, center, center - borderWidth, fillPaint)
    canvas.drawCircle(center, center, center - borderWidth, strokePaint)
    val textY = center - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText("CAM", center, textY, textPaint)

    return BitmapDescriptorFactory.fromBitmap(bitmap)
}

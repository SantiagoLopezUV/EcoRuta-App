package com.ecoruta.app.core.ui.components

// Mapa vectorial interactivo basado en MapLibre Native + OpenFreeMap Liberty
// Por ahora se utiliza esta herramienta gratuita en lugar de Google Maps Compose
// Renderiza calles reales de Tuluá, paradas numeradas, polilínea verde, geocerca de radar, punto GPS y camión en vivo

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.ecoruta.app.R
import com.ecoruta.app.core.common.utils.buildGeodesicCircleRing
import com.ecoruta.app.core.ui.theme.EcoAccent
import com.ecoruta.app.core.ui.theme.EcoFieldBackground
import com.ecoruta.app.core.ui.theme.EcoGreenSecondary
import com.ecoruta.app.core.ui.theme.EcoPrimary
import com.ecoruta.app.core.ui.theme.EcoSubtitle
import com.ecoruta.app.core.ui.theme.EcoTextStyles
import com.ecoruta.app.core.ui.theme.EcoTitle
import com.ecoruta.app.core.ui.theme.EcoWhite
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

private const val OPEN_FREE_MAP_LIBERTY_STYLE = "https://tiles.openfreemap.org/styles/liberty"
private val TuluaCenterMapLibre = LatLng(4.0847, -76.1953)

private const val SOURCE_RADAR = "ecoruta-radar-source"
private const val SOURCE_ROUTE_LINE = "ecoruta-route-line-source"
private const val SOURCE_STOPS = "ecoruta-stops-source"
private const val SOURCE_USER = "ecoruta-user-source"
private const val SOURCE_TRUCK = "ecoruta-truck-source"

private const val LAYER_RADAR_FILL = "ecoruta-radar-fill-layer"
private const val LAYER_RADAR_STROKE = "ecoruta-radar-stroke-layer"
private const val LAYER_ROUTE_LINE = "ecoruta-route-line-layer"
private const val LAYER_STOPS_SYMBOL = "ecoruta-stops-symbol-layer"
private const val LAYER_USER_HALO = "ecoruta-user-halo-layer"
private const val LAYER_USER_DOT = "ecoruta-user-dot-layer"
private const val LAYER_TRUCK_SYMBOL = "ecoruta-truck-symbol-layer"
private const val ICON_TRUCK = "ecoruta-truck-icon"

@SuppressLint("ClickableViewAccessibility")
@Composable
fun EcoMapLibreRouteMap(
    stops: List<EcoMapStop>,
    modifier: Modifier = Modifier,
    description: String = stringResource(R.string.route_map_real_description),
    mapHeight: Dp = 280.dp,
    truckLocation: Pair<Double, Double>? = null,
    radarCenter: Pair<Double, Double>? = null,
    radarRadiusMeters: Int? = null,
    userLocation: Pair<Double, Double>? = null,
    onMyLocationClick: (() -> Unit)? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val inPreview = LocalInspectionMode.current
    if (inPreview) {
        MapLibrePreviewPlaceholder(
            modifier = modifier,
            mapHeight = mapHeight,
            description = description,
            stopsCount = stops.size,
            overlay = overlay,
        )
        return
    }

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current.density

    val primaryArgb = EcoPrimary.toArgb()
    val visitedArgb = EcoGreenSecondary.toArgb()
    val accentArgb = EcoAccent.toArgb()
    val whiteArgb = EcoWhite.toArgb()

    // Inicializa MapLibre una sola vez antes de construir el MapView nativo
    val mapView = remember(context) {
        MapLibre.getInstance(context.applicationContext)
        MapView(context).apply {
            onCreate(null)
            // Evita que el contenedor con scroll vertical robe el gesto al arrastrar el mapa
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
    }

    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var loadedStyle by remember { mutableStateOf<Style?>(null) }
    var selectedStopLabel by remember { mutableStateOf<String?>(null) }

    val sortedStops = remember(stops) { stops.sortedBy { it.sequenceOrder } }

    val cameraPoints = remember(sortedStops, truckLocation, radarCenter, userLocation) {
        buildList {
            sortedStops.forEach { add(LatLng(it.latitude, it.longitude)) }
            truckLocation?.let { (lat, lng) -> add(LatLng(lat, lng)) }
            if (sortedStops.isEmpty()) {
                (userLocation ?: radarCenter)?.let { (lat, lng) -> add(LatLng(lat, lng)) }
            }
        }
    }

    fun fitCamera(map: MapLibreMap, animate: Boolean) {
        when {
            cameraPoints.size >= 2 -> {
                val bounds = LatLngBounds.Builder().apply {
                    cameraPoints.forEach(::include)
                }.build()
                val update = CameraUpdateFactory.newLatLngBounds(bounds, (48f * density).toInt())
                if (animate) map.animateCamera(update, 450) else map.moveCamera(update)
            }
            cameraPoints.size == 1 -> {
                val update = CameraUpdateFactory.newLatLngZoom(cameraPoints.first(), 15.5)
                if (animate) map.animateCamera(update, 450) else map.moveCamera(update)
            }
            else -> {
                val update = CameraUpdateFactory.newLatLngZoom(TuluaCenterMapLibre, 14.0)
                if (animate) map.animateCamera(update, 450) else map.moveCamera(update)
            }
        }
    }

    // Reenvía el ciclo de vida de Android al MapView nativo de MapLibre para evitar fugas de memoria
    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapView.onPause()
            mapView.onStop()
            mapView.onDestroy()
        }
    }

    // Carga el estilo gratuito OpenFreeMap Liberty y crea las fuentes y capas vectoriales base
    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            map.uiSettings.apply {
                isCompassEnabled = true
                isAttributionEnabled = false
                isLogoEnabled = false
                isRotateGesturesEnabled = true
                isZoomGesturesEnabled = true
                isScrollGesturesEnabled = true
            }
            map.cameraPosition = CameraPosition.Builder()
                .target(cameraPoints.firstOrNull() ?: TuluaCenterMapLibre)
                .zoom(15.0)
                .build()

            map.addOnMapClickListener { latLng ->
                val screenPoint = map.projection.toScreenLocation(latLng)
                val hitStops = map.queryRenderedFeatures(screenPoint, LAYER_STOPS_SYMBOL)
                val hitTruck = map.queryRenderedFeatures(screenPoint, LAYER_TRUCK_SYMBOL)
                selectedStopLabel = when {
                    hitTruck.isNotEmpty() -> context.getString(R.string.route_truck_live_title)
                    hitStops.isNotEmpty() -> hitStops.first().getStringProperty("label")
                    else -> null
                }
                hitStops.isNotEmpty() || hitTruck.isNotEmpty()
            }

            mapLibreMap = map
            map.setStyle(Style.Builder().fromUri(OPEN_FREE_MAP_LIBERTY_STYLE)) { style ->
                setupBaseLayers(
                    style = style,
                    primaryArgb = primaryArgb,
                    accentArgb = accentArgb,
                    whiteArgb = whiteArgb,
                    density = density,
                )
                loadedStyle = style
                fitCamera(map, animate = false)
            }
        }
    }

    // Actualiza dinámicamente las fuentes GeoJSON cada vez que cambian paradas, camión, radar o GPS
    LaunchedEffect(loadedStyle, sortedStops, truckLocation, radarCenter, radarRadiusMeters, userLocation) {
        val style = loadedStyle ?: return@LaunchedEffect
        updateGeoJsonLayers(
            style = style,
            stops = sortedStops,
            truckLocation = truckLocation,
            radarCenter = radarCenter,
            radarRadiusMeters = radarRadiusMeters,
            userLocation = userLocation,
            primaryArgb = primaryArgb,
            visitedArgb = visitedArgb,
            whiteArgb = whiteArgb,
            density = density,
        )
    }

    // Re-encuadra la cámara cuando cambian paradas, ubicación del camión, radar o GPS del usuario
    LaunchedEffect(loadedStyle, cameraPoints) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (loadedStyle != null && cameraPoints.isNotEmpty()) {
            fitCamera(map, animate = true)
        }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(mapHeight)
            .clip(RoundedCornerShape(16.dp))
            .background(EcoFieldBackground)
            .semantics { contentDescription = description },
    ) {
        AndroidView(
            factory = { mapView },
            modifier = Modifier.fillMaxSize(),
        )

        // Controles flotantes de re-centrado, ubicación del usuario y zoom
        Column(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MapControlCircleButton(
                contentDescription = stringResource(R.string.route_map_recenter),
                onClick = { mapLibreMap?.let { fitCamera(it, animate = true) } },
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_map_pin),
                    contentDescription = null,
                    tint = EcoPrimary,
                    modifier = Modifier.size(18.dp),
                )
            }
            if (onMyLocationClick != null) {
                MapControlCircleButton(
                    contentDescription = stringResource(R.string.route_map_my_location),
                    onClick = {
                        val currentUser = userLocation
                        val map = mapLibreMap
                        if (currentUser != null && map != null) {
                            map.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(
                                    LatLng(currentUser.first, currentUser.second),
                                    16.0,
                                ),
                                400,
                            )
                        } else {
                            onMyLocationClick()
                        }
                    },
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(if (userLocation != null) EcoPrimary else EcoSubtitle),
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 30.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MapControlCircleButton(
                contentDescription = stringResource(R.string.route_map_zoom_in),
                onClick = { mapLibreMap?.animateCamera(CameraUpdateFactory.zoomIn(), 250) },
            ) {
                Text("+", style = EcoTextStyles.ButtonText, color = EcoTitle)
            }
            MapControlCircleButton(
                contentDescription = stringResource(R.string.route_map_zoom_out),
                onClick = { mapLibreMap?.animateCamera(CameraUpdateFactory.zoomOut(), 250) },
            ) {
                Text("−", style = EcoTextStyles.ButtonText, color = EcoTitle)
            }
        }

        // Etiqueta interactiva al tocar una parada o el marcador del camión
        selectedStopLabel?.let { label ->
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 56.dp, vertical = 28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(EcoWhite.copy(alpha = 0.96f))
                    .clickable { selectedStopLabel = null }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = EcoTextStyles.FieldLabel,
                    color = EcoTitle,
                    textAlign = TextAlign.Center,
                )
            }
        }

        // Atribución requerida por OpenFreeMap / OpenStreetMap
        Text(
            text = stringResource(R.string.route_map_attribution),
            style = EcoTextStyles.NavigationLabel,
            color = EcoSubtitle,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(EcoWhite.copy(alpha = 0.86f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )

        overlay()
    }
}

@Composable
private fun MapControlCircleButton(
    contentDescription: String,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(EcoWhite.copy(alpha = 0.95f))
            .clickable(role = Role.Button, onClickLabel = contentDescription, onClick = onClick),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
private fun MapLibrePreviewPlaceholder(
    modifier: Modifier,
    mapHeight: Dp,
    description: String,
    stopsCount: Int,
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
                text = stringResource(R.string.route_map_preview_placeholder, stopsCount),
                style = EcoTextStyles.Subtitle,
                color = EcoSubtitle,
                textAlign = TextAlign.Center,
            )
        }
        overlay()
    }
}

private fun setupBaseLayers(
    style: Style,
    primaryArgb: Int,
    accentArgb: Int,
    whiteArgb: Int,
    density: Float,
) {
    if (style.getSource(SOURCE_RADAR) == null) {
        style.addSource(GeoJsonSource(SOURCE_RADAR))
    }
    if (style.getSource(SOURCE_ROUTE_LINE) == null) {
        style.addSource(GeoJsonSource(SOURCE_ROUTE_LINE))
    }
    if (style.getSource(SOURCE_STOPS) == null) {
        style.addSource(GeoJsonSource(SOURCE_STOPS))
    }
    if (style.getSource(SOURCE_USER) == null) {
        style.addSource(GeoJsonSource(SOURCE_USER))
    }
    if (style.getSource(SOURCE_TRUCK) == null) {
        style.addSource(GeoJsonSource(SOURCE_TRUCK))
    }

    style.addImage(
        ICON_TRUCK,
        createCircularBadgeBitmap(
            text = "CAM",
            backgroundArgb = accentArgb,
            borderArgb = primaryArgb,
            textArgb = primaryArgb,
            sizeDp = 38f,
            textSizeSp = 11f,
            density = density,
        ),
    )

    if (style.getLayer(LAYER_RADAR_FILL) == null) {
        style.addLayer(
            FillLayer(LAYER_RADAR_FILL, SOURCE_RADAR).withProperties(
                PropertyFactory.fillColor(accentArgb),
                PropertyFactory.fillOpacity(0.18f),
            ),
        )
    }
    if (style.getLayer(LAYER_RADAR_STROKE) == null) {
        style.addLayer(
            LineLayer(LAYER_RADAR_STROKE, SOURCE_RADAR).withProperties(
                PropertyFactory.lineColor(primaryArgb),
                PropertyFactory.lineWidth(2f),
                PropertyFactory.lineOpacity(0.85f),
            ),
        )
    }
    if (style.getLayer(LAYER_ROUTE_LINE) == null) {
        style.addLayer(
            LineLayer(LAYER_ROUTE_LINE, SOURCE_ROUTE_LINE).withProperties(
                PropertyFactory.lineColor(primaryArgb),
                PropertyFactory.lineWidth(4.5f),
                PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
                PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
            ),
        )
    }
    if (style.getLayer(LAYER_STOPS_SYMBOL) == null) {
        style.addLayer(
            SymbolLayer(LAYER_STOPS_SYMBOL, SOURCE_STOPS).withProperties(
                PropertyFactory.iconImage(Expression.get("icon_id")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
    }
    if (style.getLayer(LAYER_USER_HALO) == null) {
        style.addLayer(
            CircleLayer(LAYER_USER_HALO, SOURCE_USER).withProperties(
                PropertyFactory.circleColor(whiteArgb),
                PropertyFactory.circleRadius(9f),
                PropertyFactory.circleStrokeColor(0xFF1A73E8.toInt()),
                PropertyFactory.circleStrokeWidth(1.5f),
            ),
        )
    }
    if (style.getLayer(LAYER_USER_DOT) == null) {
        style.addLayer(
            CircleLayer(LAYER_USER_DOT, SOURCE_USER).withProperties(
                PropertyFactory.circleColor(0xFF1A73E8.toInt()),
                PropertyFactory.circleRadius(6f),
            ),
        )
    }
    if (style.getLayer(LAYER_TRUCK_SYMBOL) == null) {
        style.addLayer(
            SymbolLayer(LAYER_TRUCK_SYMBOL, SOURCE_TRUCK).withProperties(
                PropertyFactory.iconImage(ICON_TRUCK),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
            ),
        )
    }
}

private fun updateGeoJsonLayers(
    style: Style,
    stops: List<EcoMapStop>,
    truckLocation: Pair<Double, Double>?,
    radarCenter: Pair<Double, Double>?,
    radarRadiusMeters: Int?,
    userLocation: Pair<Double, Double>?,
    primaryArgb: Int,
    visitedArgb: Int,
    whiteArgb: Int,
    density: Float,
) {
    // Geocerca circular real en metros
    val radarFeatureCollection = if (radarCenter != null && radarRadiusMeters != null && radarRadiusMeters > 0) {
        val ring = buildGeodesicCircleRing(
            centerLat = radarCenter.first,
            centerLng = radarCenter.second,
            radiusMeters = radarRadiusMeters,
        ).map { (lat, lng) -> Point.fromLngLat(lng, lat) }
        if (ring.size >= 4) {
            FeatureCollection.fromFeature(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))))
        } else {
            FeatureCollection.fromFeatures(emptyArray())
        }
    } else {
        FeatureCollection.fromFeatures(emptyArray())
    }
    style.getSourceAs<GeoJsonSource>(SOURCE_RADAR)?.setGeoJson(radarFeatureCollection)

    // Polilínea que conecta las paradas ordenadas
    val lineFeatureCollection = if (stops.size >= 2) {
        val linePoints = stops.map { Point.fromLngLat(it.longitude, it.latitude) }
        FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(linePoints)))
    } else {
        FeatureCollection.fromFeatures(emptyArray())
    }
    style.getSourceAs<GeoJsonSource>(SOURCE_ROUTE_LINE)?.setGeoJson(lineFeatureCollection)

    // Paradas numeradas
    val stopFeatures = stops.map { stop ->
        val iconId = "stop-pin-${stop.sequenceOrder}-${if (stop.visited) "v" else "p"}"
        if (style.getImage(iconId) == null) {
            style.addImage(
                iconId,
                createCircularBadgeBitmap(
                    text = stop.sequenceOrder.toString(),
                    backgroundArgb = if (stop.visited) visitedArgb else primaryArgb,
                    borderArgb = whiteArgb,
                    textArgb = whiteArgb,
                    sizeDp = 30f,
                    textSizeSp = 12f,
                    density = density,
                ),
            )
        }
        Feature.fromGeometry(Point.fromLngLat(stop.longitude, stop.latitude)).apply {
            addStringProperty("icon_id", iconId)
            addStringProperty("label", "${stop.sequenceOrder}. ${stop.label}")
        }
    }
    style.getSourceAs<GeoJsonSource>(SOURCE_STOPS)?.setGeoJson(FeatureCollection.fromFeatures(stopFeatures))

    // Punto azul de ubicación actual del usuario
    val userCollection = if (userLocation != null) {
        FeatureCollection.fromFeature(
            Feature.fromGeometry(Point.fromLngLat(userLocation.second, userLocation.first)),
        )
    } else {
        FeatureCollection.fromFeatures(emptyArray())
    }
    style.getSourceAs<GeoJsonSource>(SOURCE_USER)?.setGeoJson(userCollection)

    // Marcador en vivo del camión recolector
    val truckCollection = if (truckLocation != null) {
        FeatureCollection.fromFeature(
            Feature.fromGeometry(Point.fromLngLat(truckLocation.second, truckLocation.first)),
        )
    } else {
        FeatureCollection.fromFeatures(emptyArray())
    }
    style.getSourceAs<GeoJsonSource>(SOURCE_TRUCK)?.setGeoJson(truckCollection)
}

private fun createCircularBadgeBitmap(
    text: String,
    backgroundArgb: Int,
    borderArgb: Int,
    textArgb: Int,
    sizeDp: Float,
    textSizeSp: Float,
    density: Float,
): Bitmap {
    val sizePx = (sizeDp * density).toInt().coerceAtLeast(44)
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
        textSize = textSizeSp * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }

    canvas.drawCircle(center, center, center - borderWidth, fillPaint)
    canvas.drawCircle(center, center, center - borderWidth, strokePaint)
    val textY = center - (textPaint.descent() + textPaint.ascent()) / 2f
    canvas.drawText(text, center, textY, textPaint)
    return bitmap
}

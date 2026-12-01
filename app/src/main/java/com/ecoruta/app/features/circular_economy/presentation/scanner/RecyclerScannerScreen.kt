package com.ecoruta.app.features.circular_economy.presentation.scanner

// Vista composable del escáner QR con CameraX y ML Kit Barcode Scanning
// Superpone visor de cámara con recuadro guía y botón para confirmación de entrega

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ecoruta.app.R
import com.ecoruta.app.core.navigation.components.RecyclerTab
import com.ecoruta.app.core.navigation.components.recyclerTabs
import com.ecoruta.app.core.ui.components.EcoPrimaryButton
import com.ecoruta.app.core.ui.components.EcoRoleTabScreenLayout
import com.ecoruta.app.core.ui.components.EcoSampleQrCode
import com.ecoruta.app.core.ui.theme.EcoAccent
import com.ecoruta.app.core.ui.theme.EcoBlack
import com.ecoruta.app.core.ui.theme.EcoFieldBackground
import com.ecoruta.app.core.ui.theme.EcoGreenSecondary
import com.ecoruta.app.core.ui.theme.EcoPrimary
import com.ecoruta.app.core.ui.theme.EcoRutaTheme
import com.ecoruta.app.core.ui.theme.EcoSubtitle
import com.ecoruta.app.core.ui.theme.EcoTextStyles
import com.ecoruta.app.core.ui.theme.EcoTitle
import com.ecoruta.app.core.ui.theme.EcoWhite
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.RecyclerDelivery
import com.ecoruta.app.features.circular_economy.presentation.deliveries_map.SampleRecyclerDeliveries

// Pantalla para leer el código QR que muestra el ciudadano al entregar el material
// El permiso de cámara lo resuelve la navegación, aquí solo se muestra el visor o el aviso para concederlo
@Composable
fun RecyclerScannerScreen(
    state: RecyclerScannerUiState,
    onQrDetected: (String) -> Unit,
    onRequestCamera: () -> Unit,
    onBack: () -> Unit,
    onTabClick: (RecyclerTab) -> Unit,
    tabs: List<RecyclerTab>,
    modifier: Modifier = Modifier,
) {
    EcoRoleTabScreenLayout(
        items = tabs,
        selectedTab = RecyclerTab.SCANNER,
        onTabClick = onTabClick,
        onBack = onBack,
        contentSpacing = 8.dp,
        modifier = modifier,
    ) {
        ScreenTitle(
            title = stringResource(R.string.recycler_scanner_title),
            description = stringResource(R.string.recycler_scanner_description),
        )
        CameraViewer(state = state, onQrDetected = onQrDetected, onRequestCamera = onRequestCamera)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(EcoFieldBackground)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(painterResource(R.drawable.ic_shield_check), contentDescription = null, tint = EcoGreenSecondary, modifier = Modifier.size(24.dp))
                Text(stringResource(R.string.recycler_scanner_location_title), style = EcoTextStyles.ButtonText, color = EcoPrimary)
            }
            Text(stringResource(R.string.recycler_scanner_location_body), style = EcoTextStyles.Subtitle, color = EcoSubtitle)
        }
        state.delivery?.let { delivery ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(delivery.title, style = EcoTextStyles.ButtonText, color = EcoTitle)
                Text(delivery.area, style = EcoTextStyles.Subtitle, color = EcoSubtitle)
            }
        }
    }
}

// Visor de la cámara con el marco de escaneo o el aviso para conceder el permiso si falta
@Composable
private fun CameraViewer(state: RecyclerScannerUiState, onQrDetected: (String) -> Unit, onRequestCamera: () -> Unit) {
    val inPreview = LocalInspectionMode.current
    val hasCameraPermission = state.hasCameraPermission
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(374.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(EcoBlack),
    ) {
        // En la vista previa no hay cámara, así que se dibuja un código de ejemplo dentro del marco
        when {
            hasCameraPermission && inPreview -> EcoSampleQrCode(seed = "ECO-REC-QR", color = EcoWhite, modifier = Modifier.align(Alignment.Center).size(104.dp))
            hasCameraPermission -> QrCameraPreview(onQrDetected = onQrDetected, modifier = Modifier.fillMaxSize())
            else -> Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Si el permiso quedó negado de forma permanente el botón lleva a los ajustes del teléfono
                Text(
                    stringResource(if (state.isCameraPermanentlyDenied) R.string.recycler_scanner_camera_denied else R.string.recycler_scanner_camera_needed),
                    style = EcoTextStyles.Subtitle,
                    color = EcoWhite,
                    textAlign = TextAlign.Center,
                )
                EcoPrimaryButton(
                    text = stringResource(if (state.isCameraPermanentlyDenied) R.string.route_location_open_settings else R.string.permission_camera_action),
                    onClick = onRequestCamera,
                    height = 48.dp,
                )
            }
        }
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(painterResource(R.drawable.ic_camera), contentDescription = null, tint = EcoWhite, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.recycler_scanner_camera), style = EcoTextStyles.FieldLabel, color = EcoWhite)
        }
        if (hasCameraPermission) {
            Canvas(Modifier.align(Alignment.Center).size(240.dp)) {
                val corner = 48.dp.toPx()
                val stroke = 4.dp.toPx()
                val w = size.width
                val h = size.height
                fun line(start: Offset, end: Offset) = drawLine(EcoAccent, start, end, strokeWidth = stroke, cap = StrokeCap.Square)
                line(Offset(0f, 0f), Offset(corner, 0f)); line(Offset(0f, 0f), Offset(0f, corner))
                line(Offset(w, 0f), Offset(w - corner, 0f)); line(Offset(w, 0f), Offset(w, corner))
                line(Offset(0f, h), Offset(corner, h)); line(Offset(0f, h), Offset(0f, h - corner))
                line(Offset(w, h), Offset(w - corner, h)); line(Offset(w, h), Offset(w, h - corner))
            }
            Text(
                stringResource(R.string.recycler_scanner_hint),
                style = EcoTextStyles.Subtitle,
                color = EcoWhite,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
            )
        }
    }
}

// Pantalla con el resultado de la verificación: entrega completada o motivos del error
@Composable
fun RecyclerScanResultScreen(
    state: RecyclerScannerUiState,
    onBackToMap: () -> Unit,
    onBack: () -> Unit,
    onTabClick: (RecyclerTab) -> Unit,
    tabs: List<RecyclerTab>,
    modifier: Modifier = Modifier,
) {
    EcoRoleTabScreenLayout(
        items = tabs,
        selectedTab = RecyclerTab.SCANNER,
        onTabClick = onTabClick,
        onBack = onBack,
        modifier = modifier,
    ) {
        ScreenTitle(
            title = stringResource(R.string.recycler_result_title),
            description = stringResource(R.string.recycler_result_description),
        )
        when (val result = state.result) {
            ScanResult.Completed -> CompletedCard(
                delivery = state.delivery,
                pointsAwarded = state.pointsAwarded,
            )
            is ScanResult.Failed -> FailedCard(
                reasons = result.reasons,
                errorMessage = result.errorMessage,
            )
        }
        EcoPrimaryButton(text = stringResource(R.string.recycler_result_back_to_map), onClick = onBackToMap, height = 56.dp)
    }
}

@Composable
private fun CompletedCard(
    delivery: RecyclerDelivery?,
    pointsAwarded: Int? = null,
) {
    ResultCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(EcoGreenSecondary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_check_large), contentDescription = null, tint = EcoWhite, modifier = Modifier.size(22.dp))
            }
            Text(stringResource(R.string.recycler_result_completed), style = EcoTextStyles.ButtonText, color = EcoPrimary)
        }
        Text(stringResource(R.string.recycler_result_completed_body), style = EcoTextStyles.Subtitle, color = EcoSubtitle)
        pointsAwarded?.let { points ->
            Text("+$points EcoPuntos acreditados", style = EcoTextStyles.ButtonText, color = EcoGreenSecondary)
        }
        delivery?.let {
            Text(it.title, style = EcoTextStyles.ButtonText, color = EcoTitle)
            Text(stringResource(R.string.recycler_result_volume, it.area, it.volume), style = EcoTextStyles.Subtitle, color = EcoSubtitle)
        }
    }
}

@Composable
private fun FailedCard(
    reasons: List<ScanFailureReason>,
    errorMessage: String? = null,
) {
    ResultCard(spacing = 10) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(painterResource(R.drawable.ic_alert_triangle), contentDescription = null, tint = EcoGreenSecondary, modifier = Modifier.size(24.dp))
            Text(stringResource(R.string.recycler_result_failed), style = EcoTextStyles.ButtonText, color = EcoTitle)
        }
        reasons.forEach { reason ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(reason.titleRes()), style = EcoTextStyles.FieldLabel, color = EcoTitle)
                Text(stringResource(reason.bodyRes()), style = EcoTextStyles.Subtitle, color = EcoSubtitle)
            }
        }
        if (reasons.isEmpty() && !errorMessage.isNullOrBlank()) {
            Text(errorMessage, style = EcoTextStyles.Subtitle, color = EcoSubtitle)
        }
        Text(stringResource(R.string.recycler_result_failed_note), style = EcoTextStyles.FieldLabel, color = EcoSubtitle)
    }
}

@Composable
private fun ResultCard(spacing: Int = 8, content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(EcoFieldBackground)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(spacing.dp),
    ) { content() }
}

// Título y descripción usados en las pantallas del escaneo
@Composable
internal fun ScreenTitle(title: String, description: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = EcoTextStyles.Title, color = EcoTitle)
        Text(description, style = EcoTextStyles.Subtitle, color = EcoSubtitle)
    }
}

private fun ScanFailureReason.titleRes(): Int = when (this) {
    ScanFailureReason.EXPIRED_CODE -> R.string.recycler_result_expired_title
    ScanFailureReason.USED_CODE -> R.string.recycler_result_used_title
    ScanFailureReason.INVALID_LOCATION -> R.string.recycler_result_location_title
}

private fun ScanFailureReason.bodyRes(): Int = when (this) {
    ScanFailureReason.EXPIRED_CODE -> R.string.recycler_result_expired_body
    ScanFailureReason.USED_CODE -> R.string.recycler_result_used_body
    ScanFailureReason.INVALID_LOCATION -> R.string.recycler_result_location_body
}

@Preview(name = "Escáner QR", widthDp = 393, heightDp = 852)
@Composable
private fun RecyclerScannerPreview() {
    EcoRutaTheme {
        RecyclerScannerScreen(
            state = RecyclerScannerUiState(delivery = SampleRecyclerDeliveries.first(), hasCameraPermission = true),
            onQrDetected = {},
            onRequestCamera = {},
            onBack = {},
            onTabClick = {},
            tabs = recyclerTabs(isCompanyLinked = false),
        )
    }
}

@Preview(name = "Escáner QR · Sin permiso de cámara", widthDp = 393, heightDp = 852)
@Composable
private fun RecyclerScannerNoPermissionPreview() {
    EcoRutaTheme {
        RecyclerScannerScreen(
            state = RecyclerScannerUiState(delivery = SampleRecyclerDeliveries.first()),
            onQrDetected = {},
            onRequestCamera = {},
            onBack = {},
            onTabClick = {},
            tabs = recyclerTabs(isCompanyLinked = false),
        )
    }
}

@Preview(name = "Escáner QR · Permiso negado", widthDp = 393, heightDp = 852)
@Composable
private fun RecyclerScannerDeniedPreview() {
    EcoRutaTheme {
        RecyclerScannerScreen(
            state = RecyclerScannerUiState(delivery = SampleRecyclerDeliveries.first(), isCameraPermanentlyDenied = true),
            onQrDetected = {},
            onRequestCamera = {},
            onBack = {},
            onTabClick = {},
            tabs = recyclerTabs(isCompanyLinked = false),
        )
    }
}

@Preview(name = "Resultado del escaneo · Entrega completada", widthDp = 393, heightDp = 852)
@Composable
private fun RecyclerScanCompletedPreview() {
    EcoRutaTheme {
        RecyclerScanResultScreen(
            state = RecyclerScannerUiState(delivery = SampleRecyclerDeliveries.first()),
            onBackToMap = {},
            onBack = {},
            onTabClick = {},
            tabs = recyclerTabs(isCompanyLinked = false),
        )
    }
}

@Preview(name = "Resultado del escaneo · No se pudo completar", widthDp = 393, heightDp = 852)
@Composable
private fun RecyclerScanFailedPreview() {
    EcoRutaTheme {
        RecyclerScanResultScreen(
            state = RecyclerScannerUiState(delivery = SampleRecyclerDeliveries.first(), result = ScanResult.Failed()),
            onBackToMap = {},
            onBack = {},
            onTabClick = {},
            tabs = recyclerTabs(isCompanyLinked = false),
        )
    }
}

package com.ecoruta.app.core.ui.components

// Generador y visor Compose de códigos QR reales estándar (ISO/IEC 18004) usando ZXing
// Dibuja la matriz QR directamente en Canvas para lectura nítida con ML Kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ecoruta.app.core.ui.theme.EcoRutaTheme
import com.ecoruta.app.core.ui.theme.EcoTitle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

// Renderiza un código QR escaneable a partir del texto recibido
@Composable
fun EcoQrCode(
    content: String,
    modifier: Modifier = Modifier,
    faded: Boolean = false,
    color: Color = EcoTitle,
) {
    val matrix = remember(content) { encodeQrMatrix(content) } ?: return
    val ink = if (faded) color.copy(alpha = 0.25f) else color

    Canvas(modifier.fillMaxSize()) {
        val side = minOf(size.width, size.height)
        val cell = side / matrix.width.coerceAtLeast(1)
        val offsetX = (size.width - side) / 2f
        val offsetY = (size.height - side) / 2f
        val moduleSize = Size(cell + 0.5f, cell + 0.5f)

        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) {
                    drawRect(
                        color = ink,
                        topLeft = Offset(offsetX + x * cell, offsetY + y * cell),
                        size = moduleSize,
                    )
                }
            }
        }
    }
}

// Codifica el contenido en la matriz mínima de módulos QR con corrección de errores nivel M
internal fun encodeQrMatrix(content: String): BitMatrix? {
    val clean = content.trim()
    if (clean.isEmpty()) return null
    val hints = mapOf(
        EncodeHintType.CHARACTER_SET to "UTF-8",
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
        EncodeHintType.MARGIN to 1,
    )
    return runCatching {
        QRCodeWriter().encode(clean, BarcodeFormat.QR_CODE, 0, 0, hints)
    }.getOrNull()
}

@Preview(showBackground = true)
@Composable
private fun EcoQrCodePreview() {
    EcoRutaTheme { EcoQrCode(content = "ECO-PKP-5FD4870D", modifier = Modifier.size(180.dp)) }
}

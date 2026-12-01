package com.ecoruta.app.core.ui.components

// Pruebas unitarias del generador de matrices QR reales con ZXing

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcoQrCodeTest {

    @Test
    fun encodeQrMatrix_validToken_decodesBackToOriginalString() {
        val token = "ECO-PKP-5FD4870D"
        val matrix = encodeQrMatrix(token)

        assertNotNull(matrix)
        val width = matrix!!.width
        val height = matrix.height
        assertTrue(width >= 21 && width == height)

        // Escala la matriz a píxeles blanco/negro y valida que un lector estándar la decodifique
        val scale = 8
        val imgW = width * scale
        val imgH = height * scale
        val pixels = IntArray(imgW * imgH) { idx ->
            val x = (idx % imgW) / scale
            val y = (idx / imgW) / scale
            if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(imgW, imgH, pixels)))
        val decoded = QRCodeReader().decode(bitmap).text

        assertEquals(token, decoded)
    }

    @Test
    fun encodeQrMatrix_blankInput_returnsNull() {
        assertNull(encodeQrMatrix(""))
        assertNull(encodeQrMatrix("   "))
    }
}

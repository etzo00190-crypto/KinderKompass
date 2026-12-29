package de.kinderkompass.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class PdfExtractionResult(
    val text: String,
    val totalPages: Int,
    val processedPages: Int
)

/**
 * Renders PDF pages to bitmaps and uses the existing on-device ML Kit OCR.
 * The PDF itself is not uploaded; only the recognized text is saved by the app.
 */
internal object PdfTextExtractor {
    private const val MAX_PAGES = 30
    private const val MAX_TEXT_LENGTH = 75_000
    private const val MAX_RENDER_DIMENSION = 2_200.0

    suspend fun extract(context: Context, uri: Uri): PdfExtractionResult = withContext(Dispatchers.IO) {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalArgumentException("Die PDF-Datei konnte nicht geöffnet werden.")

        try {
            val renderer = PdfRenderer(descriptor)
            try {
                if (renderer.pageCount <= 0) {
                    throw IllegalArgumentException("Das PDF enthält keine lesbaren Seiten.")
                }

                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    val totalPages = renderer.pageCount
                    val pagesToRead = minOf(totalPages, MAX_PAGES)
                    val output = StringBuilder()
                    var processedPages = 0

                    for (pageIndex in 0 until pagesToRead) {
                        if (output.length >= MAX_TEXT_LENGTH) break

                        val page = renderer.openPage(pageIndex)
                        var bitmap: Bitmap? = null
                        try {
                            val longestSide = maxOf(page.width, page.height).coerceAtLeast(1)
                            val scale = minOf(2.0, MAX_RENDER_DIMENSION / longestSide.toDouble())
                            val bitmapWidth = (page.width * scale).roundToInt().coerceAtLeast(1)
                            val bitmapHeight = (page.height * scale).roundToInt().coerceAtLeast(1)
                            bitmap = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
                            bitmap.eraseColor(AndroidColor.WHITE)
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)

                            val firstPass = Tasks.await(
                                recognizer.process(InputImage.fromBitmap(bitmap, 0))
                            ).text.trim()
                            // Bei schwachem Scan ein zweiter OCR-Versuch mit erhöhtem
                            // Schwarz-Weiß-Kontrast. Das Original bleibt unverändert.
                            val recognized = if (firstPass.length < 80) {
                                val enhanced = createHighContrastBitmap(bitmap)
                                try {
                                    val secondPass = Tasks.await(
                                        recognizer.process(InputImage.fromBitmap(enhanced, 0))
                                    ).text.trim()
                                    if (secondPass.length > firstPass.length) secondPass else firstPass
                                } finally {
                                    enhanced.recycle()
                                }
                            } else firstPass

                            processedPages++
                            if (recognized.isNotBlank()) {
                                if (output.isNotEmpty()) output.append("\n\n")
                                output.append("--- Seite ${pageIndex + 1} ---\n")
                                val remaining = MAX_TEXT_LENGTH - output.length
                                if (remaining > 0) output.append(recognized.take(remaining))
                            }
                        } finally {
                            bitmap?.recycle()
                            page.close()
                        }
                    }

                    val extractedText = output.toString().trim()
                    if (extractedText.isBlank()) {
                        throw IllegalArgumentException(
                            "In diesem PDF wurde kein lesbarer Text gefunden. Bei einem sehr unscharfen oder geschützten PDF kann das passieren."
                        )
                    }

                    PdfExtractionResult(extractedText, totalPages, processedPages)
                } finally {
                    recognizer.close()
                }
            } finally {
                renderer.close()
            }
        } finally {
            descriptor.close()
        }
    }

    private fun createHighContrastBitmap(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        for (index in pixels.indices) {
            val color = pixels[index]
            val luminance = (
                0.299 * AndroidColor.red(color) +
                0.587 * AndroidColor.green(color) +
                0.114 * AndroidColor.blue(color)
            ).toInt()
            val value = if (luminance >= 170) 255 else 0
            pixels[index] = AndroidColor.rgb(value, value, value)
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }
}

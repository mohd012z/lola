package com.lola.aigentic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit

/** Offline OCR of one PDF page; call on a worker thread. Page numbers start at 1. */
internal object OfflinePdfOcr {
    fun scan(context: Context, uri: Uri, pageNumber: Int): String {
        require(pageNumber > 0) { "Page must be 1 or greater" }
        val fd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Cannot open selected PDF")
        fd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                require(pageNumber <= renderer.pageCount) { "Page outside PDF range" }
                renderer.openPage(pageNumber - 1).use { page ->
                    val scale = minOf(2f, 2400f / maxOf(page.width, page.height))
                    val w = maxOf(1, (page.width * scale).toInt())
                    val h = maxOf(1, (page.height * scale).toInt())
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                        try {
                            return Tasks.await(
                                recognizer.process(InputImage.fromBitmap(bitmap, 0)),
                                90, TimeUnit.SECONDS
                            ).text
                        } finally {
                            recognizer.close()
                        }
                    } finally {
                        bitmap.recycle()
                    }
                }
            }
        }
    }
}

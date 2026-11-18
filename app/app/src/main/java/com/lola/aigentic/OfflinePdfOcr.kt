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
    /** Bounded, demand-driven OCR. Never runs when a folder is merely attached. */
    fun scanPages(context: Context, uri: Uri, maxPages: Int = 3): String {
        require(maxPages in 1..10) { "Page limit must be 1..10" }
        val descriptor = context.contentResolver.openFileDescriptor(uri, "r")
            ?: error("Cannot open selected PDF")
        val pageCount = descriptor.use { PdfRenderer(it).use { renderer -> renderer.pageCount } }
        val count = minOf(pageCount, maxPages)
        val result = StringBuilder()
        for (page in 1..count) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("OCR cancelled")
            val text = scan(context, uri, page).ifBlank { "(No Latin text detected)" }
            result.append("[Page ").append(page).append("]\n").append(text.take(4000)).append("\\n")
        }
        if (pageCount > count) result.append("[Remaining ").append(pageCount - count)
            .append(" pages not scanned; bounded on-demand preview]")
        return result.toString()
    }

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

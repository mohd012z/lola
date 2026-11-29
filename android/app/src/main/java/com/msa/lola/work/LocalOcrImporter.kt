package com.msa.lola.work

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** On-demand bundled Latin-script OCR. Call on Dispatchers.IO, never on the UI thread. */
internal object LocalOcrImporter {
    private val recognizing = AtomicBoolean(false)
    data class Result(val label: String, val body: String, val scannedPages: Int, val totalPages: Int)

    fun extract(context: Context, uri: Uri, name: String, kind: OcrImportPolicy.Kind, cancel: () -> Unit): Result {
        cancel()
        val temp = File.createTempFile("lola-ocr-", ".input", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        cancel()
                        val n = input.read(buffer)
                        if (n < 0) break
                        require(n > 0 && n <= OcrImportPolicy.MAX_INPUT_BYTES - total) { "OCR input exceeds 20 MiB or cannot be read" }
                        output.write(buffer, 0, n)
                        total += n
                    }
                    require(total > 0) { "Empty OCR input" }
                }
            } ?: error("Cannot open OCR input")
            cancel()
            val pages = mutableListOf<String>()
            val totalPages = if (kind == OcrImportPolicy.Kind.PDF) {
                val fd = ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY)
                // PdfRenderer owns its descriptor after successful construction.
                val renderer = try { PdfRenderer(fd) } catch (e: Throwable) { fd.close(); throw e }
                renderer.use { pdf ->
                    val count = pdf.pageCount
                    require(count > 0) { "Empty PDF" }
                    for (index in 0 until minOf(count, OcrImportPolicy.MAX_PAGES)) {
                        cancel()
                        val bitmap = pdf.openPage(index).use { page ->
                            val (w,h) = OcrImportPolicy.dimensions(page.width, page.height)
                            Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also { b ->
                                try {
                                    b.eraseColor(Color.WHITE)
                                    page.render(b,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                } catch (e: Throwable) { b.recycle(); throw e }
                            }
                        }
                        pages.add(recognize(bitmap, cancel))
                    }
                    count
                }
            } else {
                pages.add(recognize(decodeImage(temp), cancel))
                1
            }
            cancel()
            return Result(OcrImportPolicy.label(name), OcrImportPolicy.text(pages,totalPages), pages.size,totalPages)
        } finally { temp.delete() }
    }

    private fun decodeImage(file: File): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val (w,h) = OcrImportPolicy.dimensions(info.size.width, info.size.height)
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(w,h)
            }
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath,opts)
        require(opts.outWidth > 0 && opts.outHeight > 0) { "Unsupported image" }
        var sample = 1
        while ((maxOf(opts.outWidth,opts.outHeight).toLong() + sample - 1) / sample > OcrImportPolicy.MAX_SIDE) sample *= 2
        val bitmap = BitmapFactory.decodeFile(file.absolutePath,BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: error("Cannot decode image")
        if (maxOf(bitmap.width,bitmap.height) > OcrImportPolicy.MAX_SIDE) { bitmap.recycle(); error("Image exceeds decoded size limit") }
        return bitmap
    }

    /** Keep native bitmap alive until ML Kit finishes, even after wait timeout. */
    private fun recognize(bitmap: Bitmap, cancel: () -> Unit): String {
        try { cancel() } catch (e: Throwable) { bitmap.recycle(); throw e }
        if (!recognizing.compareAndSet(false,true)) { bitmap.recycle(); error("OCR already busy") }
        val client = try { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
            catch (e: Throwable) { bitmap.recycle(); recognizing.set(false); throw e }
        val task = try { client.process(InputImage.fromBitmap(bitmap,0)) }
            catch (e: Throwable) { try { client.close() } finally { bitmap.recycle(); recognizing.set(false) }; throw e }
        task.addOnCompleteListener(Executor { it.run() }) {
            try { client.close() } finally { bitmap.recycle(); recognizing.set(false) }
        }
        val text = Tasks.await(task,30,TimeUnit.SECONDS).text
        cancel()
        require(text.length <= OcrImportPolicy.MAX_TEXT_BYTES) { "OCR text exceeds limit" }
        return text
    }
}

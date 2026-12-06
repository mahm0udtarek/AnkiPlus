// SPDX-License-Identifier: GPL-3.0-or-later
// AnkiPlus is a modified fork of AnkiDroid, licensed under the GNU General Public License v3.0.
//
// Reads .pdf, .md and .txt files picked with the system file picker. All work runs on Dispatchers.IO.
// PDF text comes from PDFBox, page by page. Pages without text (scanned slides) can be rendered with the
// built in PdfRenderer and sent to the model as images. PDFBox is only loaded when a PDF is opened.
package com.ichi2.anki.aigen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.graphics.createBitmap
import com.ichi2.utils.openInputStreamSafe
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.coroutineContext

class DocException(
    message: String,
) : Exception(message)

/** [pages] is 1 for text files. */
data class DocInfo(
    val name: String,
    val isPdf: Boolean,
    val pages: Int,
)

class DocumentExtractor(
    context: Context,
) {
    private val app = context.applicationContext

    private fun displayName(uri: Uri): String {
        val found =
            try {
                app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (e: Exception) {
                null
            }
        return found ?: (uri.lastPathSegment ?: "document")
    }

    /** Copies the file into the cache so PDF readers can seek in it. The caller deletes it with [File.delete]. */
    private suspend fun copyToCache(
        uri: Uri,
        limit: Long,
    ): File =
        withContext(Dispatchers.IO) {
            val out = File.createTempFile("aigen", ".bin", app.cacheDir)
            try {
                val input = app.contentResolver.openInputStreamSafe(uri) ?: throw DocException("Could not open the file.")
                input.use { i ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = i.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > limit) throw DocException("This file is larger than ${limit / (1024 * 1024)} MB. Split it first.")
                            o.write(buf, 0, n)
                        }
                    }
                }
                out
            } catch (e: Exception) {
                out.delete()
                throw e
            }
        }

    /** Opens the file just far enough to learn its name, type and page count. */
    suspend fun inspect(uri: Uri): DocInfo =
        withContext(Dispatchers.IO) {
            val name = displayName(uri)
            val mime = app.contentResolver.getType(uri).orEmpty()
            val lower = name.lowercase()
            val pdf = mime == "application/pdf" || lower.endsWith(".pdf")
            val text = lower.endsWith(".md") || lower.endsWith(".txt") || lower.endsWith(".markdown") || mime.startsWith("text/")
            if (!pdf && !text) throw DocException("Pick a PDF, Markdown (.md) or text (.txt) file.")
            if (!pdf) return@withContext DocInfo(name, false, 1)
            val file = copyToCache(uri, MAX_PDF_BYTES)
            try {
                PDFBoxResourceLoader.init(app)
                val doc = openPdf(file)
                doc.use { DocInfo(name, true, it.numberOfPages) }
            } finally {
                file.delete()
            }
        }

    private fun openPdf(file: File): PDDocument =
        try {
            PDDocument.load(file)
        } catch (e: InvalidPasswordException) {
            throw DocException("This PDF is password protected. Remove the password and try again.")
        } catch (e: java.io.IOException) {
            throw DocException("Could not read this PDF. It may be damaged.")
        }

    /**
     * Extracts the text of pages [from]..[to] (1 based, inclusive), page by page, calling [onPage] after each page.
     * Returns the text pages and, for PDFs, JPEG renderings of the pages that had no text.
     */
    suspend fun extract(
        uri: Uri,
        info: DocInfo,
        from: Int,
        to: Int,
        renderScanned: Boolean,
        onPage: (page: Int) -> Unit,
    ): Pair<List<PageText>, Map<Int, ByteArray>> =
        withContext(Dispatchers.IO) {
            if (!info.isPdf) {
                val bytes = copyToCache(uri, MAX_TEXT_BYTES)
                try {
                    val text = bytes.readText(Charsets.UTF_8).removePrefix("\uFEFF")
                    if (text.isBlank()) throw DocException("The file is empty.")
                    onPage(1)
                    return@withContext Pair(listOf(PageText(1, text)), emptyMap<Int, ByteArray>())
                } finally {
                    bytes.delete()
                }
            }
            val file = copyToCache(uri, MAX_PDF_BYTES)
            try {
                PDFBoxResourceLoader.init(app)
                val pages = ArrayList<PageText>()
                openPdf(file).use { doc ->
                    val last = minOf(to, doc.numberOfPages)
                    for (p in maxOf(from, 1)..last) {
                        coroutineContext.ensureActive()
                        val stripper = PDFTextStripper()
                        stripper.startPage = p
                        stripper.endPage = p
                        pages.add(PageText(p, stripper.getText(doc)))
                        onPage(p)
                    }
                }
                val images = LinkedHashMap<Int, ByteArray>()
                if (renderScanned) {
                    val blank = pages.filter { it.text.trim().length < 25 }.map { it.page }
                    if (blank.isNotEmpty()) renderPages(file, blank, images)
                }
                Pair(pages.toList(), images.toMap())
            } finally {
                file.delete()
            }
        }

    private suspend fun renderPages(
        file: File,
        pages: List<Int>,
        into: MutableMap<Int, ByteArray>,
    ) {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd.use {
            val renderer = PdfRenderer(it)
            renderer.use { r ->
                for (p in pages.take(MAX_IMAGE_PAGES)) {
                    coroutineContext.ensureActive()
                    r.openPage(p - 1).use { page ->
                        val scale = IMAGE_WIDTH.toFloat() / page.width
                        val bmp = createBitmap(IMAGE_WIDTH, (page.height * scale).toInt().coerceAtLeast(1))
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val out = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
                        bmp.recycle()
                        into[p] = out.toByteArray()
                    }
                }
            }
        }
    }

    companion object {
        private const val MAX_PDF_BYTES = 80L * 1024 * 1024
        private const val MAX_TEXT_BYTES = 8L * 1024 * 1024
        private const val MAX_IMAGE_PAGES = 40
        private const val IMAGE_WIDTH = 1024
    }
}

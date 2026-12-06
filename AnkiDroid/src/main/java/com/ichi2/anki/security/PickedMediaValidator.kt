// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.security

import java.io.File
import java.io.IOException

/**
 * Checks media that arrived from another app (a share intent, a drag and drop, a paste) before
 * AnkiPlus copies it into its own storage.
 *
 * Two things matter here:
 *
 * * Where the bytes come from. A content URI may point back at AnkiPlus itself
 *   (`content://.../data/data/com.mahmoudtarek.cardplus/...` through a permissive provider, or a `file:`
 *   URI straight into the app's private directory). Copying that into the collection turns the
 *   note editor into a way to read the app's own collection, backups and saved quizzes back out.
 * * What the bytes are. The provider's declared MIME type is not trustworthy, so the file's
 *   leading bytes are checked against the image formats AnkiPlus accepts.
 *
 * Kept free of Android types so it can be unit tested on the JVM.
 */
object PickedMediaValidator {
    /** Bytes needed to identify every format below. */
    const val HEADER_SIZE = 16

    /**
     * True when [path] resolves inside one of [privateRoots]: the app's own data, files, cache or
     * database directories.
     *
     * A path carrying a NUL byte counts as private: file systems truncate at it, so the visible
     * path and the resolved one can differ.
     */
    fun isInsidePrivateStorage(
        path: String?,
        privateRoots: List<File>,
    ): Boolean {
        val raw = path?.trim().orEmpty()
        if (raw.isEmpty()) return false
        if (raw.contains('\u0000')) return true
        val candidate =
            try {
                File(raw).canonicalFile
            } catch (e: IOException) {
                return true
            } catch (e: SecurityException) {
                return true
            }
        return privateRoots.any { root ->
            val canonicalRoot =
                try {
                    root.canonicalFile
                } catch (e: IOException) {
                    return@any false
                }
            candidate.path == canonicalRoot.path ||
                candidate.path.startsWith(canonicalRoot.path + File.separator)
        }
    }

    /**
     * Returns the image MIME type of [header] when its leading bytes match a supported image
     * format, or null when they do not.
     */
    fun sniffImageType(header: ByteArray): String? {
        if (header.size < 12) return null
        return when {
            header.startsWith(0xFF, 0xD8, 0xFF) -> "image/jpeg"
            header.startsWith(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) -> "image/png"
            header.startsWithAscii("GIF87a") || header.startsWithAscii("GIF89a") -> "image/gif"
            header.startsWithAscii("RIFF") && header.hasAsciiAt(8, "WEBP") -> "image/webp"
            header.startsWithAscii("BM") -> "image/bmp"
            header.hasAsciiAt(4, "ftyp") -> ftypBrand(header)
            else -> null
        }
    }

    /** HEIF family containers name their brand right after the `ftyp` box type. */
    private fun ftypBrand(header: ByteArray): String? {
        val brand = String(header, 8, 4, Charsets.US_ASCII)
        return when (brand) {
            "avif", "avis" -> "image/avif"
            "heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1" -> "image/heic"
            else -> null
        }
    }

    private fun ByteArray.startsWith(vararg expected: Int): Boolean {
        if (size < expected.size) return false
        return expected.indices.all { (this[it].toInt() and 0xFF) == expected[it] }
    }

    private fun ByteArray.startsWithAscii(value: String): Boolean = hasAsciiAt(0, value)

    private fun ByteArray.hasAsciiAt(
        offset: Int,
        value: String,
    ): Boolean {
        if (size < offset + value.length) return false
        return value.indices.all { this[offset + it] == value[it].code.toByte() }
    }
}

// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.utils

import java.io.File
import java.io.IOException

/**
 * Decides which URLs coming from card content may be loaded by the reviewer WebView.
 *
 * Cards legitimately point at their own media through `file://` URLs, so the reviewer has to
 * serve files. A card must not be able to use that to walk the rest of the device: without this
 * check, `file:///data/data/<package>/databases/collection.anki2` (or any other readable file)
 * would load in the WebView, and a shared deck could probe the device's file system.
 *
 * Kept free of Android types so it can be unit tested on the JVM.
 */
object CardUrlPolicy {
    private const val FILE_SCHEME = "file:"

    /** Schemes that never need to reach the WebView's file loader. */
    private const val DATA_SCHEME = "data:"

    /**
     * True if [url] is a `file:` URL that resolves inside [allowedDir].
     *
     * Anything that escapes [allowedDir] - through `..`, an encoded separator, or a NUL byte -
     * is refused, as is every other scheme.
     */
    fun isFileUrlAllowed(
        url: String,
        allowedDir: File,
    ): Boolean {
        val path = fileUrlPath(url) ?: return false
        val allowed =
            try {
                allowedDir.canonicalFile
            } catch (e: IOException) {
                return false
            }
        val candidate =
            try {
                File(path).canonicalFile
            } catch (e: IOException) {
                return false
            } catch (e: SecurityException) {
                return false
            }
        return candidate.path == allowed.path || candidate.path.startsWith(allowed.path + File.separator)
    }

    /** True if [url] carries inline content rather than a file system path. */
    fun isInlineDataUrl(url: String): Boolean = url.startsWith(DATA_SCHEME, ignoreCase = true)

    /** True if [url] asks the WebView for a local file. */
    fun isFileUrl(url: String): Boolean = url.startsWith(FILE_SCHEME, ignoreCase = true)

    /**
     * Extracts the file system path of a `file:` URL, or null when there is none.
     *
     * Handles `file:/path`, `file:///path` and `file://host/path`, and refuses anything carrying
     * a NUL byte, which some file systems truncate on.
     */
    private fun fileUrlPath(url: String): String? {
        if (!isFileUrl(url)) return null
        var rest = url.substring(FILE_SCHEME.length)
        // "//authority/path" - the authority is empty for the local file system.
        if (rest.startsWith("//")) {
            val afterAuthority = rest.substring(2)
            val slash = afterAuthority.indexOf('/')
            rest = if (slash < 0) return null else afterAuthority.substring(slash)
        }
        if (rest.isEmpty()) return null
        val decoded = percentDecode(rest)
        if (decoded.contains('\u0000')) return null
        if (!decoded.startsWith("/")) return null
        return decoded
    }

    /** Minimal %XX decoder: WebView may hand us an escaped path, and `File` does not decode it. */
    private fun percentDecode(value: String): String {
        if (value.indexOf('%') < 0) return value
        val out = StringBuilder(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%' && i + 2 < value.length) {
                val hex = value.substring(i + 1, i + 3).toIntOrNull(16)
                if (hex != null) {
                    out.append(hex.toChar())
                    i += 3
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }
}

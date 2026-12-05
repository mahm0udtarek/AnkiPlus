// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.utils

import android.content.Context
import java.util.TimeZone

/**
 * Removes local paths and timezone identifiers from text that leaves the app.
 *
 * The debug info copied from About, the database error report and the import failure report all
 * include this information, and none of it is needed to answer a bug report: the private
 * directories identify the install, and the timezone narrows down where the user is.
 */
object LogScrubber {
    const val PRIVATE_PATH_PLACEHOLDER = "<app-private>"
    const val TIMEZONE_PLACEHOLDER = "<timezone>"

    /** Directories which belong to this install and must not be shared. */
    fun privateDirectories(context: Context): List<String> {
        val directories =
            listOfNotNull(
                context.dataDir,
                context.filesDir,
                context.cacheDir,
                context.noBackupFilesDir,
                context.codeCacheDir,
                context.getDatabasePath(DATABASE_PROBE)?.parentFile,
                context.getExternalFilesDir(null),
            )
        return directories
            .flatMap { directory -> listOf(directory.path, runCatching { directory.canonicalPath }.getOrNull()) }
            .filterNotNull()
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /** Convenience overload for text built from [context]'s own directories. */
    fun scrub(
        context: Context,
        text: String,
    ): String = scrub(text, privateDirectories(context))

    /**
     * Replaces every occurrence of a private directory with [PRIVATE_PATH_PLACEHOLDER] and every
     * timezone identifier with [TIMEZONE_PLACEHOLDER].
     *
     * Timezone identifiers are only replaced when they are a whole token, so ordinary text which
     * happens to contain the same letters is left alone.
     */
    fun scrub(
        text: String,
        privatePaths: Collection<String>,
        timeZoneIds: Collection<String> = TimeZone.getAvailableIDs().asList(),
    ): String {
        if (text.isEmpty()) return text
        var scrubbed = text
        for (path in privatePaths.sortedByDescending { it.length }) {
            if (path.isEmpty()) continue
            scrubbed = scrubbed.replace(path, PRIVATE_PATH_PLACEHOLDER)
        }
        val zones = timeZoneIds.filter { it.contains('/') || it == UTC || it == GMT }
        for (zone in zones.sortedByDescending { it.length }) {
            scrubbed = timezonePattern(zone).replace(scrubbed, TIMEZONE_PLACEHOLDER)
        }
        return scrubbed
    }

    private fun timezonePattern(zone: String): Regex = Regex("(?<![A-Za-z0-9_/+-])${Regex.escape(zone)}(?![A-Za-z0-9_/+-])")

    private const val DATABASE_PROBE = "collection.anki2"
    private const val UTC = "UTC"
    private const val GMT = "GMT"
}

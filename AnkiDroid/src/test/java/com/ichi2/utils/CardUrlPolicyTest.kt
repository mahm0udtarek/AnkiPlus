// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.utils

import org.junit.Test
import java.io.File
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardUrlPolicyTest {
    private val mediaDir = File("/app/private/com.mahmoudtarek.cardplus/files/ankidroid/media")

    @Test
    fun `a media file is allowed`() {
        assertTrue(
            CardUrlPolicy.isFileUrlAllowed(
                "file:///app/private/com.mahmoudtarek.cardplus/files/ankidroid/media/photo.jpg",
                mediaDir,
            ),
        )
    }

    @Test
    fun `the media directory itself is allowed`() {
        assertTrue(
            CardUrlPolicy.isFileUrlAllowed(
                "file:///app/private/com.mahmoudtarek.cardplus/files/ankidroid/media",
                mediaDir,
            ),
        )
    }

    @Test
    fun `a file outside the media directory is refused`() {
        assertFalse(
            CardUrlPolicy.isFileUrlAllowed(
                "file:///app/private/com.mahmoudtarek.cardplus/databases/collection.anki2",
                mediaDir,
            ),
        )
    }

    @Test
    fun `a sibling directory sharing the media prefix is refused`() {
        assertFalse(
            CardUrlPolicy.isFileUrlAllowed(
                "file:///app/private/com.mahmoudtarek.cardplus/files/ankidroid/media-backup/photo.jpg",
                mediaDir,
            ),
        )
    }

    @Test
    fun `dot dot traversal out of the media directory is refused`() {
        assertFalse(
            CardUrlPolicy.isFileUrlAllowed(
                "file:///app/private/com.mahmoudtarek.cardplus/files/ankidroid/media/../../../databases/collection.anki2",
                mediaDir,
            ),
        )
    }

    @Test
    fun `percent encoded traversal is refused`() {
        assertFalse(
            CardUrlPolicy.isFileUrlAllowed(
                "file:///app/private/com.mahmoudtarek.cardplus/files/ankidroid/media/%2e%2e/%2e%2e/%2e%2e/databases/collection.anki2",
                mediaDir,
            ),
        )
    }

    @Test
    fun `a path carrying a nul byte is refused`() {
        assertFalse(
            CardUrlPolicy.isFileUrlAllowed(
                "file:///app/private/com.mahmoudtarek.cardplus/files/ankidroid/media/photo.jpg\u0000.png",
                mediaDir,
            ),
        )
    }

    @Test
    fun `a remote authority is refused`() {
        assertFalse(CardUrlPolicy.isFileUrlAllowed("file://example.com/etc/passwd", mediaDir))
    }

    @Test
    fun `other schemes are not file urls`() {
        assertFalse(CardUrlPolicy.isFileUrl("https://example.com/"))
        assertFalse(CardUrlPolicy.isFileUrl("content://com.example/photo"))
        assertTrue(CardUrlPolicy.isFileUrl("file:///external/photo.jpg"))
        assertTrue(CardUrlPolicy.isInlineDataUrl("data:image/png;base64,AAAA"))
        assertFalse(CardUrlPolicy.isInlineDataUrl("file:///external/photo.jpg"))
    }
}

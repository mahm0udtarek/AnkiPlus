// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.security

import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PickedMediaValidatorTest {
    private val dataDir = File("/app/private/com.mahmoudtarek.cardplus")
    private val privateRoots =
        listOf(
            dataDir,
            File(dataDir, "files"),
            File(dataDir, "cache"),
            File(dataDir, "databases"),
        )

    @Test
    fun `a path inside the app's own storage is refused`() {
        assertTrue(
            PickedMediaValidator.isInsidePrivateStorage(
                "/app/private/com.mahmoudtarek.cardplus/databases/collection.anki2",
                privateRoots,
            ),
        )
    }

    @Test
    fun `a traversal out of the cache into the app's storage is refused`() {
        assertTrue(
            PickedMediaValidator.isInsidePrivateStorage(
                "/app/private/com.mahmoudtarek.cardplus/cache/../databases/collection.anki2",
                privateRoots,
            ),
        )
    }

    @Test
    fun `a path carrying a nul byte is refused`() {
        assertTrue(
            PickedMediaValidator.isInsidePrivateStorage(
                "/external/photo.jpg\u0000/databases/collection.anki2",
                privateRoots,
            ),
        )
    }

    @Test
    fun `an ordinary external path is allowed`() {
        assertFalse(PickedMediaValidator.isInsidePrivateStorage("/external/DCIM/photo.jpg", privateRoots))
        assertFalse(PickedMediaValidator.isInsidePrivateStorage(null, privateRoots))
    }

    @Test
    fun `a png is recognised`() {
        val header = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0)
        assertEquals("image/png", PickedMediaValidator.sniffImageType(header))
    }

    @Test
    fun `a jpeg is recognised`() {
        val header = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0)
        assertEquals("image/jpeg", PickedMediaValidator.sniffImageType(header))
    }

    @Test
    fun `a gif is recognised`() {
        val header = "GIF89a".toByteArray() + ByteArray(6)
        assertEquals("image/gif", PickedMediaValidator.sniffImageType(header))
    }

    @Test
    fun `a webp is recognised`() {
        val header = "RIFF".toByteArray() + byteArrayOf(0, 0, 0, 0) + "WEBP".toByteArray() + ByteArray(4)
        assertEquals("image/webp", PickedMediaValidator.sniffImageType(header))
    }

    @Test
    fun `a heic is recognised`() {
        val header = byteArrayOf(0, 0, 0, 0x18) + "ftypheic".toByteArray() + ByteArray(4)
        assertEquals("image/heic", PickedMediaValidator.sniffImageType(header))
    }

    @Test
    fun `something that is not an image is refused`() {
        val header = "PK\u0003\u0004".toByteArray() + ByteArray(8)
        assertNull(PickedMediaValidator.sniffImageType(header))
        assertNull(PickedMediaValidator.sniffImageType(ByteArray(4)))
    }
}

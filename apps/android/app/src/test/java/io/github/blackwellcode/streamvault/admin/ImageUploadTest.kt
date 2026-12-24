package io.github.blackwellcode.streamvault.admin

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ImageUploadTest {
    private val log = mutableListOf<String>()
    private fun read(type: String?, bytes: ByteArray?, max: Int = 1024 * 1024) =
        readImage({ type }, { bytes?.inputStream() }, max) { msg, _ -> log += msg }

    @Test fun acceptsServerFormatsAndNamesThemByType() {
        mapOf("image/jpeg" to "image.jpg", "image/png" to "image.png", "image/webp" to "image.webp", "image/gif" to "image.gif").forEach { (type, name) ->
            val r = read(type, byteArrayOf(1, 2)) as ImageLoad.Ok
            assertEquals(name, r.filename)
            assertEquals(type, r.mime)
            assertArrayEquals(byteArrayOf(1, 2), r.bytes)
        }
    }

    @Test fun rejectsOtherTypesEmptyAndTooLarge() {
        assertEquals(ImageLoad.Failed("Only JPG, PNG, WEBP or GIF."), read("image/heic", byteArrayOf(1)))
        assertEquals(ImageLoad.Failed("Only JPG, PNG, WEBP or GIF."), read(null, byteArrayOf(1)))
        assertEquals(ImageLoad.Failed("The image is empty."), read("image/png", byteArrayOf()))
        assertTrue(read("image/png", ByteArray(1024 * 1024)) is ImageLoad.Ok)
        assertEquals(ImageLoad.Failed("The image is larger than 1 MB."), read("image/png", ByteArray(1024 * 1024 + 1)))
    }

    @Test fun readErrorsBecomeMessagesAndAreLogged() {
        assertEquals(ImageLoad.Failed("The image could not be read."), read("image/png", null))
        assertEquals(ImageLoad.Failed("The image could not be read."), readImage({ "image/png" }, { throw IOException("gone") }) { m, _ -> log += m })
        assertEquals(ImageLoad.Failed("No more access to the image, please choose it again."), readImage({ throw SecurityException("closed") }, { null }) { m, _ -> log += m })
        assertEquals(3, log.size)
    }
}

package dev.musaed.app.data.extract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Image identification, checked against real files: a PNG, a JPEG, a JPEG a phone stored sideways,
 * a WebP, a GIF, an AVIF, and two files that are not usable images at all.
 */
class ImageProbeTest {

    private fun fixture(name: String): ByteArray =
        javaClass.getResourceAsStream("/images/$name")?.use { it.readBytes() }
            ?: error("fixture $name is missing from src/test/resources/images")

    private fun supported(bytes: ByteArray): ImageProbe.ImageInfo {
        val result = ImageProbe.probe(bytes)
        assertTrue("expected a supported image, got $result", result is ImageProbe.Result.Supported)
        return (result as ImageProbe.Result.Supported).info
    }

    @Test
    fun `png is identified with its real size`() {
        val info = supported(fixture("photo.png"))
        assertEquals("image/png", info.mime)
        assertEquals("PNG", info.format)
        assertEquals(320, info.width)
        assertEquals(200, info.height)
    }

    @Test
    fun `jpeg is identified with its real size`() {
        val info = supported(fixture("photo.jpg"))
        assertEquals("image/jpeg", info.mime)
        assertEquals(640, info.width)
        assertEquals(480, info.height)
    }

    @Test
    fun `a jpeg stored sideways reports the size it is meant to be seen at`() {
        // The file holds 640x480 pixels with EXIF orientation 6, which means "rotate 90 degrees".
        val info = supported(fixture("photo-rotated.jpg"))
        assertEquals("image/jpeg", info.mime)
        assertEquals(480, info.width)
        assertEquals(640, info.height)
    }

    @Test
    fun `webp is identified with its real size`() {
        val info = supported(fixture("image.webp"))
        assertEquals("image/webp", info.mime)
        assertEquals(100, info.width)
        assertEquals(60, info.height)
    }

    @Test
    fun `gif is identified with its real size`() {
        val info = supported(fixture("image.gif"))
        assertEquals("image/gif", info.mime)
        assertEquals(40, info.width)
        assertEquals(30, info.height)
    }

    @Test
    fun `avif is identified with its real size`() {
        val info = supported(fixture("image.avif"))
        assertEquals("image/avif", info.mime)
        assertEquals(64, info.width)
        assertEquals(48, info.height)
    }

    @Test
    fun `a png header followed by rubbish is refused with a reason`() {
        val result = ImageProbe.probe(fixture("corrupt.png"))
        assertTrue("expected a refusal, got $result", result is ImageProbe.Result.Unsupported)
        val reason = (result as ImageProbe.Result.Unsupported).reason
        assertTrue("reason should say what is wrong: $reason", reason.contains("PNG"))
    }

    @Test
    fun `a text file with an image name is refused with a reason`() {
        val result = ImageProbe.probe(fixture("notes.txt"))
        assertTrue(result is ImageProbe.Result.Unsupported)
        val reason = (result as ImageProbe.Result.Unsupported).reason
        assertTrue("reason should list what was looked for: $reason", reason.contains("unrecognised image data"))
    }

    @Test
    fun `an empty file is refused with a reason`() {
        val result = ImageProbe.probe(ByteArray(0))
        assertTrue(result is ImageProbe.Result.Unsupported)
        assertTrue((result as ImageProbe.Result.Unsupported).reason.contains("too short"))
    }

    @Test
    fun `probing is deterministic`() {
        val bytes = fixture("photo.jpg")
        assertEquals(ImageProbe.probe(bytes), ImageProbe.probe(bytes))
    }

    @Test
    fun `every supported mime type is one the probe can actually return`() {
        val found = listOf("photo.png", "photo.jpg", "image.webp", "image.gif", "image.avif")
            .map { supported(fixture(it)).mime }
            .toSet()
        assertTrue(ImageProbe.SUPPORTED_MIME_TYPES.containsAll(found))
        assertFalse(found.isEmpty())
    }
}

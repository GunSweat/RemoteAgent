import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.gunsweat.remoteagent.data.SecureStore
import dev.gunsweat.remoteagent.data.ThemeMode
import dev.gunsweat.remoteagent.util.ScanArea
import dev.gunsweat.remoteagent.util.ScreenCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import kotlin.math.abs

class ScreenCodeTest {
    private val link = "https://abcdefghijklmnop.qrstuvwxyzabcdef.opentunnel.xyz/auth/connect/LuA5OIMBrs1ZWlvG6wRabo3o7sslk7mI"

    /** A screen with a code of 300 pixels at 700, 200. */
    private fun screen(inverted: Boolean = false): BufferedImage {
        val bits = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 300, 300, mapOf(EncodeHintType.MARGIN to 0))
        val rows = (0 until 300).filter { y -> (0 until 300).any { bits[it, y] } }
        val cols = (0 until 300).filter { x -> (0 until 300).any { bits[x, it] } }
        val image = BufferedImage(1920, 1080, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        val (back, front) = if (inverted) java.awt.Color.BLACK to java.awt.Color.WHITE else java.awt.Color.WHITE to java.awt.Color.BLACK
        g.color = back
        g.fillRect(0, 0, 1920, 1080)
        g.color = front
        for (y in rows.first()..rows.last()) for (x in cols.first()..cols.last()) {
            if (bits[x, y]) g.fillRect(700 + x - cols.first(), 200 + y - rows.first(), 1, 1)
        }
        g.dispose()
        size = cols.last() - cols.first() + 1
        return image
    }

    private var size = 0

    @Test
    fun findsTheCodeAndItsCorners() {
        for (inverted in listOf(false, true)) {
            val code = ScreenCode.find(screen(inverted), 600, 100, 600, 600)!!
            assertEquals(link, code.text)
            val want = floatArrayOf(700f, 200f, 700f + size, 200f, 700f + size, 200f + size, 700f, 200f + size)
            want.indices.forEach { assertTrue("corner $it: ${code.corners[it]} not ${want[it]}", abs(code.corners[it] - want[it]) < 8) }
        }
    }

    @Test
    fun countsOnlyWhatIsInTheSquare() {
        val code = ScreenCode.find(screen(), 500, 100, 700, 600)!!
        fun inside(part: Float) = ScanArea.coverage(code.corners, 700 - size * (1 - part), 199f, size.toFloat())
        assertTrue(inside(0.9f) >= ScanArea.NEEDED)
        assertTrue(inside(0.7f) < ScanArea.NEEDED)
    }

    @Test
    fun remembersComputersInAPrivateFile() {
        val file = java.io.File(kotlin.io.path.createTempDirectory().toFile(), "app/store.json")
        SecureStore(file).apply {
            saveRecent("https://one", "One", "secret")
            saveThemeMode(ThemeMode.DARK)
        }
        val again = SecureStore(file)
        assertEquals("secret", again.loadRecents().single().token)
        assertEquals(ThemeMode.DARK, again.themeMode())
        if (java.io.File.separatorChar == '/') {
            assertEquals("rw-------", java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(file.toPath())))
        }
        again.removeRecent("https://one")
        assertTrue(again.loadRecents().isEmpty())
    }
}

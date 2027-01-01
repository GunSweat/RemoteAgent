package dev.gunsweat.remoteagent.util

import java.awt.GraphicsEnvironment
import java.awt.Rectangle
import java.awt.Robot
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.math.roundToInt

/** One monitor and what is on it. */
class ScreenShot(val bounds: Rectangle, val image: BufferedImage) {
    companion object {
        fun all(): List<ScreenShot> {
            val screens = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices.map { it.defaultConfiguration.bounds }
            if (System.getenv("WAYLAND_DISPLAY").isNullOrEmpty()) {
                val robot = Robot()
                return screens.map { bounds ->
                    // The variant with the most pixels, for scaled monitors.
                    val best = robot.createMultiResolutionScreenCapture(bounds).resolutionVariants.maxBy { it.getWidth(null) }
                    ScreenShot(bounds, best as BufferedImage)
                }
            }
            // Wayland does not let programs look at the screen, the desktop's screenshot tool does.
            val whole = fromTool()
            val union = screens.reduce { a, b -> a.union(b) }
            val sx = whole.width.toDouble() / union.width
            val sy = whole.height.toDouble() / union.height
            return screens.map { b ->
                val x = ((b.x - union.x) * sx).roundToInt()
                val y = ((b.y - union.y) * sy).roundToInt()
                val w = (b.width * sx).roundToInt().coerceAtMost(whole.width - x)
                val h = (b.height * sy).roundToInt().coerceAtMost(whole.height - y)
                ScreenShot(b, whole.getSubimage(x, y, w, h))
            }
        }

        private fun fromTool(): BufferedImage {
            // A folder of its own, which only this user can open.
            val folder = kotlin.io.path.createTempDirectory("remoteagent").toFile()
            val file = File(folder, "screen.png")
            try {
                val tools = listOf(
                    listOf("spectacle", "-b", "-n", "-f", "-o", file.path),
                    listOf("grim", file.path),
                    listOf("gnome-screenshot", "-f", file.path),
                )
                for (tool in tools) {
                    val process = runCatching {
                        ProcessBuilder(tool).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
                    }.getOrNull() ?: continue
                    if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroy()
                    if (file.length() > 0) return ImageIO.read(file)
                }
                error("No screenshot tool found. Install spectacle, grim or gnome-screenshot.")
            } finally {
                file.delete()
                folder.delete()
            }
        }
    }
}

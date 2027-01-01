package dev.gunsweat.remoteagent.util

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.detector.FinderPattern
import java.awt.image.BufferedImage
import kotlin.math.hypot

/** A code seen in a picture, with x and y of its four corners going around it. */
class ScreenCode(val text: String, val corners: FloatArray) {
    companion object {
        /** Reads the code in a part of the picture. The corners are points of the whole picture. */
        fun find(image: BufferedImage, left: Int, top: Int, width: Int, height: Int): ScreenCode? {
            val x = left.coerceIn(0, image.width - 1)
            val y = top.coerceIn(0, image.height - 1)
            val w = (left + width).coerceAtMost(image.width) - x
            val h = (top + height).coerceAtMost(image.height) - y
            if (w < 21 || h < 21) return null
            val source = RGBLuminanceSource(w, h, image.getRGB(x, y, w, h, null, 0, w))
            val hints = mapOf(DecodeHintType.TRY_HARDER to true)
            val result = sequenceOf(source, source.invert()).firstNotNullOfOrNull {
                runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(it)), hints) }.getOrNull()
            } ?: return null
            // The reader gives the middles of the three big squares: bottom left, top left, top right.
            val (bl, tl, tr) = result.resultPoints
            val module = (tl as? FinderPattern)?.estimatedModuleSize ?: return null
            val grow = 1 + 7 * module / hypot(tr.x - tl.x, tr.y - tl.y)
            val middleX = (bl.x + tr.x) / 2
            val middleY = (bl.y + tr.y) / 2
            val points = listOf(tl.x to tl.y, tr.x to tr.y, bl.x + tr.x - tl.x to bl.y + tr.y - tl.y, bl.x to bl.y)
            val corners = points.flatMap { (px, py) -> listOf(x + middleX + (px - middleX) * grow, y + middleY + (py - middleY) * grow) }
            return ScreenCode(result.text, corners.toFloatArray())
        }
    }
}

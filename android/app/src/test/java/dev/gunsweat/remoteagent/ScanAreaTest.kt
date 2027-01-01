package dev.gunsweat.remoteagent

import dev.gunsweat.remoteagent.util.ScanArea
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ScanAreaTest {
    private fun square(x: Float, y: Float, size: Float) = floatArrayOf(x, y, x + size, y, x + size, y + size, x, y + size)

    @Test
    fun `measures how much of a code is in the square`() {
        assertEquals(1f, ScanArea.coverage(square(20f, 20f, 50f), 0f, 0f, 100f), 0.001f)
        assertEquals(0.5f, ScanArea.coverage(square(75f, 20f, 50f), 0f, 0f, 100f), 0.001f)
        assertEquals(0f, ScanArea.coverage(square(200f, 20f, 50f), 0f, 0f, 100f), 0.001f)
        // A code much larger than the square is not inside it either.
        assertEquals(0.25f, ScanArea.coverage(square(-50f, -50f, 200f), 0f, 0f, 100f), 0.001f)
    }

    @Test
    fun `undoes the rotation of the camera picture`() {
        val point = floatArrayOf(10f, 20f)
        assertArrayEquals(floatArrayOf(15f, 27f), ScanArea.toBuffer(point, 0, 5, 7, 100, 50), 0f)
        assertArrayEquals(floatArrayOf(25f, 47f), ScanArea.toBuffer(point, 90, 5, 7, 100, 50), 0f)
        assertArrayEquals(floatArrayOf(95f, 37f), ScanArea.toBuffer(point, 180, 5, 7, 100, 50), 0f)
        assertArrayEquals(floatArrayOf(85f, 17f), ScanArea.toBuffer(point, 270, 5, 7, 100, 50), 0f)
    }
}

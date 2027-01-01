package dev.gunsweat.remoteagent.util

/** Where a code has to be to count, and where the camera saw it. */
object ScanArea {
    /** How much of a code has to be inside the square. */
    const val NEEDED = 0.8f

    /**
     * The part of a code that lies inside the square, from 0 to 1.
     *
     * @param corners x and y of the four corners, going around the code
     */
    fun coverage(corners: FloatArray, left: Float, top: Float, side: Float): Float {
        val steps = 20
        var inside = 0
        for (i in 0 until steps) for (j in 0 until steps) {
            val u = (i + 0.5f) / steps
            val v = (j + 0.5f) / steps
            fun at(axis: Int): Float {
                val upper = corners[axis] + (corners[2 + axis] - corners[axis]) * u
                val lower = corners[6 + axis] + (corners[4 + axis] - corners[6 + axis]) * u
                return upper + (lower - upper) * v
            }
            if (at(0) in left..left + side && at(1) in top..top + side) inside++
        }
        return inside.toFloat() / (steps * steps)
    }

    /**
     * Turns points of the cut out and rotated picture, which the reader sees, back into points of
     * the camera's picture.
     */
    fun toBuffer(points: FloatArray, rotation: Int, left: Int, top: Int, width: Int, height: Int): FloatArray {
        val result = FloatArray(points.size)
        for (i in points.indices step 2) {
            val x = points[i]
            val y = points[i + 1]
            val (a, b) = when (rotation) {
                90 -> y to height - x
                180 -> width - x to height - y
                270 -> width - y to x
                else -> x to y
            }
            result[i] = a + left
            result[i + 1] = b + top
        }
        return result
    }
}

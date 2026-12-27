package com.autonion.automationcompanion.features.flow_automation.recorder

/** A rolling hash filters placements in linear time. Only a pixel-for-pixel comparison
 * can accept a placement, including when two different rectangles have the same hash. */
internal object ExactCropMatcher {
    private const val VERTICAL = 1000003L
    private const val HORIZONTAL = 1000033L

    fun uniqueOrigin(pixels: IntArray, width: Int, height: Int, crop: IntArray, w: Int, h: Int): Int =
        checkNotNull(findUniqueOrigin(pixels, width, height, crop, w, h)) { "The recorded image is missing." }

    fun findUniqueOrigin(pixels: IntArray, width: Int, height: Int, crop: IntArray, w: Int, h: Int): Int? {
        require(width > 0 && height > 0 && pixels.size.toLong() == width.toLong() * height)
        require(w > 0 && h > 0 && crop.size.toLong() == w.toLong() * h)
        check(w <= width && h <= height) { "The crop exceeds the search region." }
        require(crop.any { it != crop[0] }) { "Select a crop with a visible detail." }
        var verticalPower = 1L
        var horizontalPower = 1L
        repeat(h - 1) { verticalPower *= VERTICAL }
        repeat(w - 1) { horizontalPower *= HORIZONTAL }
        fun columns(source: IntArray, stride: Int) = LongArray(stride).also { hashes ->
            for (y in 0 until h) for (x in 0 until stride) {
                hashes[x] = hashes[x] * VERTICAL + source[y * stride + x]
            }
        }
        fun firstHash(columns: LongArray): Long {
            var hash = 0L
            for (x in 0 until w) hash = hash * HORIZONTAL + columns[x]
            return hash
        }
        val target = firstHash(columns(crop, w))
        val columns = columns(pixels, width)
        var found = -1
        for (y in 0..height - h) {
            var hash = firstHash(columns)
            for (x in 0..width - w) {
                if (x > 0) hash = (hash - columns[x - 1] * horizontalPower) * HORIZONTAL + columns[x + w - 1]
                if (hash != target) continue
                val start = y * width + x
                if ((0 until h).all { row -> (0 until w).all { col -> pixels[start + row * width + col] == crop[row * w + col] } }) {
                    check(found < 0) { "The image matches more than one location." }
                    found = start
                }
            }
            if (y < height - h) for (x in columns.indices) {
                columns[x] = (columns[x] - pixels[y * width + x] * verticalPower) * VERTICAL + pixels[(y + h) * width + x]
            }
        }
        return found.takeIf { it >= 0 }
    }
}

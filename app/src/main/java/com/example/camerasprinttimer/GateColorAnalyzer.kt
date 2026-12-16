package com.example.camerasprinttimer

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * Samples calibration colors and matches the centered, two-color flag gradient.
 * The center of the flag should line up with the red guide in the calibration UI.
 */
internal class GateColorAnalyzer(
    private val onFrameAnalyzed: (
        leftRgb: Int,
        rightRgb: Int,
        timestampNanos: Long,
        visibleGates: Set<GateId>
    ) -> Unit
) : ImageAnalysis.Analyzer {

    @Volatile
    private var detectionTargets: List<FlagDetectionTarget> = emptyList()

    fun setDetectionTargets(targets: List<FlagDetectionTarget>) {
        detectionTargets = targets
    }

    override fun analyze(image: ImageProxy) {
        try {
            if (image.planes.size < 3) return

            val leftRgb = averageRegionRgb(
                image = image,
                left = 0.10f,
                right = 0.45f,
                top = 0.25f,
                bottom = 0.75f
            )

            val rightRgb = averageRegionRgb(
                image = image,
                left = 0.55f,
                right = 0.90f,
                top = 0.25f,
                bottom = 0.75f
            )

            val targets = detectionTargets
            val visibleGates = targets
                .asSequence()
                .filter { target ->
                    matchesPalette(
                        image = image,
                        leftRgb = leftRgb,
                        rightRgb = rightRgb,
                        palette = target.palette
                    )
                }
                .map { it.id }
                .toSet()

            onFrameAnalyzed(
                leftRgb,
                rightRgb,
                image.imageInfo.timestamp,
                visibleGates
            )
        } finally {
            image.close()
        }
    }

    private fun matchesPalette(
        image: ImageProxy,
        leftRgb: Int,
        rightRgb: Int,
        palette: FlagPalette
    ): Boolean {
        val colorToleranceSquared = 90 * 90
        if (colorDistanceSquared(leftRgb, palette.leftRgb) > colorToleranceSquared ||
            colorDistanceSquared(rightRgb, palette.rightRgb) > colorToleranceSquared
        ) {
            return false
        }

        val expected = colorDifference(palette.leftRgb, palette.rightRgb)
        val expectedMagnitudeSquared =
            expected.red * expected.red +
                expected.green * expected.green +
                expected.blue * expected.blue
        if (expectedMagnitudeSquared < 30 * 30) return false

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val yStart = yBuffer.position()
        val uStart = uBuffer.position()
        val vStart = vBuffer.position()
        val displayWidth = if (image.imageInfo.rotationDegrees % 180 == 0) {
            image.width
        } else {
            image.height
        }
        // Use the 11-pixel-wide 1, 0, -1 response along the center boundary.
        val edgeOffset = 5f / displayWidth
        var matchingRows = 0

        for (row in 0 until 11) {
            val displayY = 0.25f + 0.5f * (row + 0.5f) / 11f
            val leftPoint = displayToImageCoordinates(
                0.5f - edgeOffset,
                displayY,
                image.imageInfo.rotationDegrees
            )
            val rightPoint = displayToImageCoordinates(
                0.5f + edgeOffset,
                displayY,
                image.imageInfo.rotationDegrees
            )
            val leftEdgeRgb = pixelRgb(
                image,
                leftPoint.first,
                leftPoint.second,
                yBuffer,
                uBuffer,
                vBuffer,
                yStart,
                uStart,
                vStart
            )
            val rightEdgeRgb = pixelRgb(
                image,
                rightPoint.first,
                rightPoint.second,
                yBuffer,
                uBuffer,
                vBuffer,
                yStart,
                uStart,
                vStart
            )
            val response = colorDifference(leftEdgeRgb, rightEdgeRgb)
            if (gradientMatches(response, expected)) {
                matchingRows++
            }
        }

        return matchingRows >= 6
    }

    private fun pixelRgb(
        image: ImageProxy,
        xFraction: Float,
        yFraction: Float,
        yBuffer: java.nio.ByteBuffer,
        uBuffer: java.nio.ByteBuffer,
        vBuffer: java.nio.ByteBuffer,
        yStart: Int,
        uStart: Int,
        vStart: Int
    ): Int {
        val x = (xFraction * image.width).toInt().coerceIn(0, image.width - 1)
        val y = (yFraction * image.height).toInt().coerceIn(0, image.height - 1)
        val yIndex = yStart + y * image.planes[0].rowStride + x * image.planes[0].pixelStride
        val uvX = x / 2
        val uvY = y / 2
        val uIndex = uStart + uvY * image.planes[1].rowStride +
            uvX * image.planes[1].pixelStride
        val vIndex = vStart + uvY * image.planes[2].rowStride +
            uvX * image.planes[2].pixelStride

        if (yIndex >= yBuffer.limit() ||
            uIndex >= uBuffer.limit() ||
            vIndex >= vBuffer.limit()
        ) {
            return 0xFF000000.toInt()
        }

        val luma = yBuffer.get(yIndex).toInt() and 0xFF
        val u = (uBuffer.get(uIndex).toInt() and 0xFF) - 128
        val v = (vBuffer.get(vIndex).toInt() and 0xFF) - 128
        val red = (luma + 1.402f * v).toInt().coerceIn(0, 255)
        val green = (luma - 0.344136f * u - 0.714136f * v)
            .toInt()
            .coerceIn(0, 255)
        val blue = (luma + 1.772f * u).toInt().coerceIn(0, 255)

        return (0xFF shl 24) or (red shl 16) or (green shl 8) or blue
    }

    private data class RgbDifference(
        val red: Int,
        val green: Int,
        val blue: Int
    )

    private fun colorDifference(first: Int, second: Int): RgbDifference {
        return RgbDifference(
            red = ((first shr 16) and 0xFF) - ((second shr 16) and 0xFF),
            green = ((first shr 8) and 0xFF) - ((second shr 8) and 0xFF),
            blue = (first and 0xFF) - (second and 0xFF)
        )
    }

    private fun colorDistanceSquared(first: Int, second: Int): Int {
        val difference = colorDifference(first, second)
        return difference.red * difference.red +
            difference.green * difference.green +
            difference.blue * difference.blue
    }

    private fun gradientMatches(
        response: RgbDifference,
        expected: RgbDifference
    ): Boolean {
        val dotProduct = response.red * expected.red +
            response.green * expected.green +
            response.blue * expected.blue
        val responseMagnitudeSquared =
            response.red * response.red +
                response.green * response.green +
                response.blue * response.blue
        if (dotProduct <= 0 || responseMagnitudeSquared < 25 * 25) return false

        val alignmentSquared = dotProduct.toDouble() * dotProduct /
            (responseMagnitudeSquared.toDouble() *
                (expected.red * expected.red +
                    expected.green * expected.green +
                    expected.blue * expected.blue))
        return alignmentSquared >= 0.36
    }

    private fun averageRegionRgb(
        image: ImageProxy,
        left: Float,
        right: Float,
        top: Float,
        bottom: Float
    ): Int {
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer

        val yStart = yBuffer.position()
        val uStart = uBuffer.position()
        val vStart = vBuffer.position()

        var redTotal = 0L
        var greenTotal = 0L
        var blueTotal = 0L
        var sampleCount = 0

        val sampleColumns = 16
        val sampleRows = 20

        for (row in 0 until sampleRows) {
            val displayY =
                top + (bottom - top) * (row + 0.5f) / sampleRows

            for (column in 0 until sampleColumns) {
                val displayX =
                    left + (right - left) * (column + 0.5f) / sampleColumns

                val (imageXFraction, imageYFraction) =
                    displayToImageCoordinates(
                        displayX,
                        displayY,
                        image.imageInfo.rotationDegrees
                    )

                val x = (imageXFraction * image.width)
                    .toInt()
                    .coerceIn(0, image.width - 1)

                val y = (imageYFraction * image.height)
                    .toInt()
                    .coerceIn(0, image.height - 1)

                val yIndex = yStart + y * yPlane.rowStride + x * yPlane.pixelStride
                val uvX = x / 2
                val uvY = y / 2
                val uIndex = uStart + uvY * uPlane.rowStride + uvX * uPlane.pixelStride
                val vIndex = vStart + uvY * vPlane.rowStride + uvX * vPlane.pixelStride

                if (yIndex >= yBuffer.limit() ||
                    uIndex >= uBuffer.limit() ||
                    vIndex >= vBuffer.limit()
                ) {
                    continue
                }

                val luma = yBuffer.get(yIndex).toInt() and 0xFF
                val u = (uBuffer.get(uIndex).toInt() and 0xFF) - 128
                val v = (vBuffer.get(vIndex).toInt() and 0xFF) - 128

                val red = (luma + 1.402f * v)
                    .toInt()
                    .coerceIn(0, 255)

                val green = (luma - 0.344136f * u - 0.714136f * v)
                    .toInt()
                    .coerceIn(0, 255)

                val blue = (luma + 1.772f * u)
                    .toInt()
                    .coerceIn(0, 255)

                redTotal += red
                greenTotal += green
                blueTotal += blue
                sampleCount++
            }
        }

        if (sampleCount == 0) return 0xFF000000.toInt()

        val red = (redTotal / sampleCount).toInt()
        val green = (greenTotal / sampleCount).toInt()
        val blue = (blueTotal / sampleCount).toInt()

        return (0xFF shl 24) or
            (red shl 16) or
            (green shl 8) or
            blue
    }

    private fun displayToImageCoordinates(
        displayX: Float,
        displayY: Float,
        rotationDegrees: Int
    ): Pair<Float, Float> {
        return when (rotationDegrees % 360) {
            90 -> displayY to (1f - displayX)
            180 -> (1f - displayX) to (1f - displayY)
            270 -> (1f - displayY) to displayX
            else -> displayX to displayY
        }
    }
}
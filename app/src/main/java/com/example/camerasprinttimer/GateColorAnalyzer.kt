package com.example.camerasprinttimer

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * Samples average colors from the left and right sides of the camera frame.
 * The center of the flag should line up with the red guide in the calibration UI.
 */
class GateColorAnalyzer(
    private val onColorsSampled: (leftRgb: Int, rightRgb: Int) -> Unit
) : ImageAnalysis.Analyzer {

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

            onColorsSampled(leftRgb, rightRgb)
        } finally {
            image.close()
        }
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
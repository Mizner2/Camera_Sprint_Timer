package com.example.camerasprinttimer

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * Samples calibration colors and scans the centered detection area for
 * calibrated two-color gradients at multiple pixel widths.
 */
internal class GateColorAnalyzer(
    private val onFrameAnalyzed: (
        leftRgb: Int,
        rightRgb: Int,
        timestampNanos: Long,
        visibleGates: Set<GateId>,
        boundaryLines: Map<GateId, DetectedBoundaryLine>
    ) -> Unit
) : ImageAnalysis.Analyzer {

    private val gradientOffsetsPixels = intArrayOf(1, 2, 3, 5, 8, 11)
    private val minimumBoundaryLengthPixels = 20
    private val minimumColorBrightness = 45
    private val lowLightColorToleranceSquared = 100 * 100
    private val minimumBrightnessRatio = 0.2f
    private val maximumBrightnessRatio = 5f
    private val minimumColorAlignmentSquared = 0.81

    @Volatile
    private var detectionTargets: List<FlagDetectionTarget> = emptyList()

    @Volatile
    private var calibrationSamplingEnabled = false

    fun setDetectionTargets(targets: List<FlagDetectionTarget>) {
        detectionTargets = targets
    }

    fun setCalibrationSamplingEnabled(enabled: Boolean) {
        calibrationSamplingEnabled = enabled
    }

    override fun analyze(image: ImageProxy) {
        try {
            if (image.planes.size < 3) return

            val targets = detectionTargets
            val shouldSampleCalibration = calibrationSamplingEnabled
            if (targets.isEmpty() && !shouldSampleCalibration) return

            val leftRgb = if (shouldSampleCalibration) {
                averageRegionRgb(
                    image = image,
                    left = FlagCalibrationRoi.left,
                    right = FlagCalibrationRoi.centerX - FlagCalibrationRoi.centerGap,
                    top = FlagCalibrationRoi.top,
                    bottom = FlagCalibrationRoi.bottom
                )
            } else {
                0
            }
            val rightRgb = if (shouldSampleCalibration) {
                averageRegionRgb(
                    image = image,
                    left = FlagCalibrationRoi.centerX + FlagCalibrationRoi.centerGap,
                    right = FlagCalibrationRoi.right,
                    top = FlagCalibrationRoi.top,
                    bottom = FlagCalibrationRoi.bottom
                )
            } else {
                0
            }

            val boundaryLines = buildMap {
                targets.forEach { target ->
                    detectBoundary(image, target.palette)?.let { boundary ->
                        put(target.id, boundary)
                    }
                }
            }

            onFrameAnalyzed(
                leftRgb,
                rightRgb,
                image.imageInfo.timestamp,
                boundaryLines.keys,
                boundaryLines
            )
        } finally {
            image.close()
        }
    }

    private fun detectBoundary(
        image: ImageProxy,
        palette: FlagPalette
    ): DetectedBoundaryLine? {
        val expected = colorDifference(palette.leftRgb, palette.rightRgb)
        val expectedMagnitudeSquared =
            expected.red * expected.red +
                expected.green * expected.green +
                expected.blue * expected.blue
        if (expectedMagnitudeSquared < 30 * 30) return null

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer
        val yStart = yBuffer.position()
        val uStart = uBuffer.position()
        val vStart = vBuffer.position()
        val isRotated = image.imageInfo.rotationDegrees % 180 != 0
        val displayWidth = if (isRotated) image.height else image.width
        val displayHeight = if (isRotated) image.width else image.height
        val verticalStep = (displayHeight / 240).coerceAtLeast(1)
        var consecutiveMatchingRows = 0
        var currentRunStart = 0f
        var currentRunEnd = 0f
        var longestRunStart = 0f
        var longestRunEnd = 0f
        var longestRunX = 0f
        var longestRunLength = 0
        val roiStartY = (FlagDetectionRoi.top * displayHeight).toInt()
        val roiEndY = (FlagDetectionRoi.bottom * displayHeight).toInt()
        val scanMarginPixels = gradientOffsetsPixels.last()
        val scanStartXPixel = (
            FlagDetectionRoi.left * displayWidth
            ).toInt().coerceAtLeast(scanMarginPixels)
        val scanEndXPixel = (
            FlagDetectionRoi.right * displayWidth
            ).toInt().coerceAtMost(displayWidth - scanMarginPixels - 1)
        if (scanStartXPixel > scanEndXPixel) return null
        val horizontalScanStepPixels =
            (displayWidth / 32).coerceIn(1, gradientOffsetsPixels.last() * 2)
        val scanCenterPixels = (
            scanStartXPixel..scanEndXPixel step horizontalScanStepPixels
        ).toMutableList()
        if (scanCenterPixels.last() != scanEndXPixel) {
            scanCenterPixels.add(scanEndXPixel)
        }

        fun matchesBoundaryAt(scanCenterX: Float, yFraction: Float): Boolean {
            for (offsetPixels in gradientOffsetsPixels) {
                val edgeOffset = offsetPixels.toFloat() / displayWidth
                val leftEdgeRgb = pixelRgb(
                    image,
                    scanCenterX - edgeOffset,
                    yFraction,
                    image.imageInfo.rotationDegrees,
                    yBuffer,
                    uBuffer,
                    vBuffer,
                    yStart,
                    uStart,
                    vStart
                )
                val rightEdgeRgb = pixelRgb(
                    image,
                    scanCenterX + edgeOffset,
                    yFraction,
                    image.imageInfo.rotationDegrees,
                    yBuffer,
                    uBuffer,
                    vBuffer,
                    yStart,
                    uStart,
                    vStart
                )

                if (colorMatchesUnderLighting(leftEdgeRgb, palette.leftRgb) &&
                    colorMatchesUnderLighting(rightEdgeRgb, palette.rightRgb) &&
                    gradientMatches(leftEdgeRgb, rightEdgeRgb, expected)
                ) {
                    return true
                }
            }
            return false
        }

        for (scanCenterPixel in scanCenterPixels) {
            val scanCenterX = (scanCenterPixel + 0.5f) / displayWidth
            consecutiveMatchingRows = 0
            for (displayY in roiStartY..roiEndY step verticalStep) {
                val yFraction = (displayY + 0.5f) / displayHeight
                if (matchesBoundaryAt(scanCenterX, yFraction)) {
                    if (consecutiveMatchingRows == 0) {
                        currentRunStart = yFraction
                    }
                    currentRunEnd = yFraction
                    consecutiveMatchingRows++
                } else {
                    if (consecutiveMatchingRows > longestRunLength) {
                        longestRunLength = consecutiveMatchingRows
                        longestRunStart = currentRunStart
                        longestRunEnd = currentRunEnd
                        longestRunX = scanCenterX
                    }
                    consecutiveMatchingRows = 0
                }
            }
            if (consecutiveMatchingRows > longestRunLength) {
                longestRunLength = consecutiveMatchingRows
                longestRunStart = currentRunStart
                longestRunEnd = currentRunEnd
                longestRunX = scanCenterX
            }
        }

        val longestRunPixels = if (longestRunLength == 0) {
            0
        } else {
            ((longestRunEnd - longestRunStart) * displayHeight).toInt() +
                verticalStep
        }
        val maximumBoundaryLengthPixels = displayHeight / 4
        return if (
            longestRunPixels in
                minimumBoundaryLengthPixels..maximumBoundaryLengthPixels
        ) {
            DetectedBoundaryLine(
                xFraction = longestRunX,
                startYFraction = longestRunStart,
                endYFraction = longestRunEnd
            )
        } else {
            null
        }
    }

    private fun pixelRgb(
        image: ImageProxy,
        displayXFraction: Float,
        displayYFraction: Float,
        rotationDegrees: Int,
        yBuffer: java.nio.ByteBuffer,
        uBuffer: java.nio.ByteBuffer,
        vBuffer: java.nio.ByteBuffer,
        yStart: Int,
        uStart: Int,
        vStart: Int
    ): Int {
        val x: Int
        val y: Int
        when (rotationDegrees % 360) {
            90 -> {
                x = (displayYFraction * image.width).toInt()
                y = ((1f - displayXFraction) * image.height).toInt()
            }
            180 -> {
                x = ((1f - displayXFraction) * image.width).toInt()
                y = ((1f - displayYFraction) * image.height).toInt()
            }
            270 -> {
                x = ((1f - displayYFraction) * image.width).toInt()
                y = (displayXFraction * image.height).toInt()
            }
            else -> {
                x = (displayXFraction * image.width).toInt()
                y = (displayYFraction * image.height).toInt()
            }
        }
        val pixelX = x.coerceIn(0, image.width - 1)
        val pixelY = y.coerceIn(0, image.height - 1)
        val yIndex = yStart + pixelY * image.planes[0].rowStride +
            pixelX * image.planes[0].pixelStride
        val uvX = pixelX / 2
        val uvY = pixelY / 2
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
        val red = ((first shr 16) and 0xFF) - ((second shr 16) and 0xFF)
        val green = ((first shr 8) and 0xFF) - ((second shr 8) and 0xFF)
        val blue = (first and 0xFF) - (second and 0xFF)
        return red * red + green * green + blue * blue
    }

    private fun colorMatchesUnderLighting(pixel: Int, reference: Int): Boolean {
        val pixelBrightness = colorBrightness(pixel)
        val referenceBrightness = colorBrightness(reference)
        if (pixelBrightness < minimumColorBrightness ||
            referenceBrightness < minimumColorBrightness
        ) {
            return colorDistanceSquared(pixel, reference) <=
                lowLightColorToleranceSquared
        }

        val brightnessRatio = pixelBrightness.toFloat() / referenceBrightness
        if (brightnessRatio !in minimumBrightnessRatio..maximumBrightnessRatio) {
            return false
        }

        val redPixel = (pixel shr 16) and 0xFF
        val greenPixel = (pixel shr 8) and 0xFF
        val bluePixel = pixel and 0xFF
        val redReference = (reference shr 16) and 0xFF
        val greenReference = (reference shr 8) and 0xFF
        val blueReference = reference and 0xFF
        val dotProduct =
            redPixel * redReference +
                greenPixel * greenReference +
                bluePixel * blueReference
        if (dotProduct <= 0) return false

        val pixelMagnitudeSquared =
            redPixel * redPixel +
                greenPixel * greenPixel +
                bluePixel * bluePixel
        val referenceMagnitudeSquared =
            redReference * redReference +
                greenReference * greenReference +
                blueReference * blueReference
        val alignmentSquared = dotProduct.toDouble() * dotProduct /
            (pixelMagnitudeSquared.toDouble() * referenceMagnitudeSquared)
        return alignmentSquared >= minimumColorAlignmentSquared
    }

    private fun colorBrightness(color: Int): Int {
        return ((color shr 16) and 0xFF) +
            ((color shr 8) and 0xFF) +
            (color and 0xFF)
    }

    private fun gradientMatches(
        first: Int,
        second: Int,
        expected: RgbDifference
    ): Boolean {
        val red = ((first shr 16) and 0xFF) - ((second shr 16) and 0xFF)
        val green = ((first shr 8) and 0xFF) - ((second shr 8) and 0xFF)
        val blue = (first and 0xFF) - (second and 0xFF)
        val dotProduct = red * expected.red +
            green * expected.green +
            blue * expected.blue
        val responseMagnitudeSquared =
            red * red + green * green + blue * blue
        if (dotProduct <= 0 || responseMagnitudeSquared < 12 * 12) return false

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
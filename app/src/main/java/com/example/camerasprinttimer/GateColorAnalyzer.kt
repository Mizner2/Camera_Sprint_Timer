package com.example.camerasprinttimer

import android.os.SystemClock
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * Samples calibration colors and scans the centered vertical line for calibrated
 * two-color gradients at multiple pixel widths.
 */
internal class GateColorAnalyzer(
    private val onFrameAnalyzed: (
        leftRgb: Int,
        rightRgb: Int,
        timestampNanos: Long,
        visibleGates: Set<GateId>,
        boundaryLines: Map<GateId, DetectedBoundaryLine>,
        analyzerFps: Float
    ) -> Unit
) : ImageAnalysis.Analyzer {

    private val gradientOffsetsPixels = intArrayOf(1, 2, 3, 5, 8, 11)
    private val horizontalScanOffsetsPixels = intArrayOf(-1, 0, 1)
    private val minimumBoundaryLengthPixels = 10
    private var fpsWindowStartNanos = 0L
    private var framesInFpsWindow = 0
    private var analyzerFps = 0f

    @Volatile
    private var detectionTargets: List<FlagDetectionTarget> = emptyList()

    fun setDetectionTargets(targets: List<FlagDetectionTarget>) {
        detectionTargets = targets
    }

    override fun analyze(image: ImageProxy) {
        try {
            val currentAnalyzerFps = updateAnalyzerFps()
            if (image.planes.size < 3) return

            val leftRgb = averageRegionRgb(
                image = image,
                left = FlagCalibrationRoi.left,
                right = FlagCalibrationRoi.centerX - FlagCalibrationRoi.centerGap,
                top = FlagCalibrationRoi.top,
                bottom = FlagCalibrationRoi.bottom
            )

            val rightRgb = averageRegionRgb(
                image = image,
                left = FlagCalibrationRoi.centerX + FlagCalibrationRoi.centerGap,
                right = FlagCalibrationRoi.right,
                top = FlagCalibrationRoi.top,
                bottom = FlagCalibrationRoi.bottom
            )

            val targets = detectionTargets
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
                boundaryLines,
                currentAnalyzerFps
            )
        } finally {
            image.close()
        }
    }

    private fun updateAnalyzerFps(): Float {
        val now = SystemClock.elapsedRealtimeNanos()
        if (fpsWindowStartNanos == 0L) {
            fpsWindowStartNanos = now
            framesInFpsWindow = 1
            return analyzerFps
        }

        framesInFpsWindow++
        val elapsedNanos = now - fpsWindowStartNanos
        if (elapsedNanos >= 1_000_000_000L) {
            analyzerFps =
                framesInFpsWindow * 1_000_000_000f / elapsedNanos.toFloat()
            fpsWindowStartNanos = now
            framesInFpsWindow = 0
        }
        return analyzerFps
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
        val verticalStep = (displayHeight / 320).coerceAtLeast(1)
        val colorToleranceSquared = 145 * 145
        var consecutiveMatchingRows = 0
        var currentRunStart = 0f
        var currentRunEnd = 0f
        var longestRunStart = 0f
        var longestRunEnd = 0f
        var longestRunLength = 0
        val roiStartY = (FlagCalibrationRoi.top * displayHeight).toInt()
        val roiEndY = (FlagCalibrationRoi.bottom * displayHeight).toInt()

        for (displayY in roiStartY..roiEndY step verticalStep) {
            val yFraction = (displayY + 0.5f) / displayHeight
            var rowMatches = false

            for (centerOffsetPixels in horizontalScanOffsetsPixels) {
                val scanCenterX = FlagCalibrationRoi.centerX +
                    centerOffsetPixels.toFloat() / displayWidth
                for (offsetPixels in gradientOffsetsPixels) {
                    val edgeOffset = offsetPixels.toFloat() / displayWidth
                    val leftPoint = displayToImageCoordinates(
                        scanCenterX - edgeOffset,
                        yFraction,
                        image.imageInfo.rotationDegrees
                    )
                    val rightPoint = displayToImageCoordinates(
                        scanCenterX + edgeOffset,
                        yFraction,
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

                    if (colorDistanceSquared(leftEdgeRgb, palette.leftRgb) <=
                        colorToleranceSquared &&
                        colorDistanceSquared(rightEdgeRgb, palette.rightRgb) <=
                        colorToleranceSquared &&
                        gradientMatches(
                            colorDifference(leftEdgeRgb, rightEdgeRgb),
                            expected
                        )
                    ) {
                        rowMatches = true
                        break
                    }
                }
                if (rowMatches) break
            }

            consecutiveMatchingRows = if (rowMatches) {
                if (consecutiveMatchingRows == 0) {
                    currentRunStart = yFraction
                }
                currentRunEnd = yFraction
                consecutiveMatchingRows + 1
            } else {
                if (consecutiveMatchingRows > longestRunLength) {
                    longestRunLength = consecutiveMatchingRows
                    longestRunStart = currentRunStart
                    longestRunEnd = currentRunEnd
                }
                0
            }
        }
        if (consecutiveMatchingRows > longestRunLength) {
            longestRunLength = consecutiveMatchingRows
            longestRunStart = currentRunStart
            longestRunEnd = currentRunEnd
        }

        return if (longestRunLength * verticalStep >=
            minimumBoundaryLengthPixels
        ) {
            DetectedBoundaryLine(longestRunStart, longestRunEnd)
        } else {
            null
        }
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
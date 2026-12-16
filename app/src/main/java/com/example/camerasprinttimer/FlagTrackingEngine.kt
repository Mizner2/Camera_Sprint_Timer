package com.example.camerasprinttimer

internal data class FlagPalette(
    val leftRgb: Int,
    val rightRgb: Int
)

internal enum class GateType {
    START,
    LAP,
    FINISH
}

internal data class GateId(
    val type: GateType,
    val lapId: Int? = null
)

internal data class FlagDetectionTarget(
    val id: GateId,
    val palette: FlagPalette
)

internal data class DetectedBoundaryLine(
    val startYFraction: Float,
    val endYFraction: Float
)

internal object FlagCalibrationRoi {
    const val left = 0.26f
    const val right = 0.74f
    const val top = 0.32f
    const val bottom = 0.68f
    const val centerX = 0.5f
    const val centerGap = 0.02f
}

internal data class TrackingEvent(
    val gateId: GateId,
    val elapsedMs: Long,
    val splitMs: Long
)

internal class FlagTrackingEngine {

    private val reappearanceWindowNanos = 200_000_000L
    private var gateIds: List<GateId> = emptyList()
    private val lastVisible = mutableMapOf<GateId, Boolean>()
    private val missingSinceNanos = mutableMapOf<GateId, Long>()
    private val missingFrameCounts = mutableMapOf<GateId, Int>()
    private var startedAtNanos: Long? = null
    private var lastSplitMs = 0L

    var isTracking = false
        private set

    var elapsedMs = 0L
        private set

    fun start(gates: List<GateId>) {
        gateIds = gates.distinct()
        lastVisible.clear()
        missingSinceNanos.clear()
        missingFrameCounts.clear()
        gateIds.forEach { lastVisible[it] = false }
        startedAtNanos = null
        lastSplitMs = 0L
        elapsedMs = 0L
        isTracking = true
    }

    fun onFrame(timestampNanos: Long, visibleGates: Set<GateId>): TrackingEvent? {
        if (!isTracking) return null

        val passedGates = mutableListOf<GateId>()
        gateIds.forEach { gateId ->
            val isVisible = gateId in visibleGates
            val wasVisible = lastVisible[gateId] == true

            if (wasVisible && !isVisible) {
                missingSinceNanos[gateId] = timestampNanos
                missingFrameCounts[gateId] = 1
            } else if (!wasVisible && !isVisible &&
                gateId in missingSinceNanos
            ) {
                missingFrameCounts[gateId] = 2
            } else if (!wasVisible && isVisible) {
                val missingSince = missingSinceNanos.remove(gateId)
                val missingFrames = missingFrameCounts.remove(gateId) ?: 0
                if (missingSince != null &&
                    missingFrames >= 2 &&
                    timestampNanos > missingSince &&
                    timestampNanos - missingSince < reappearanceWindowNanos
                ) {
                    passedGates += gateId
                }
            }

            lastVisible[gateId] = isVisible
        }

        val startedAt = startedAtNanos
        val eventGate = if (startedAt == null) {
            passedGates.firstOrNull { it.type == GateType.START }
        } else {
            passedGates.firstOrNull { it.type == GateType.FINISH }
                ?: passedGates.firstOrNull { it.type == GateType.LAP }
        } ?: return null

        if (startedAt == null) {
            startedAtNanos = timestampNanos
            elapsedMs = 0L
            lastSplitMs = 0L
            return TrackingEvent(eventGate, elapsedMs, 0L)
        }

        elapsedMs = ((timestampNanos - startedAt) / 1_000_000L)
            .coerceAtLeast(elapsedMs)
        val splitMs = elapsedMs - lastSplitMs
        lastSplitMs = elapsedMs

        if (eventGate.type == GateType.FINISH) {
            isTracking = false
        }

        return TrackingEvent(eventGate, elapsedMs, splitMs)
    }

    fun stop(timestampNanos: Long) {
        elapsedMs = elapsedAt(timestampNanos)
        isTracking = false
    }

    fun elapsedAt(timestampNanos: Long): Long {
        val startedAt = startedAtNanos ?: return elapsedMs
        if (!isTracking) return elapsedMs

        return ((timestampNanos - startedAt) / 1_000_000L)
            .coerceAtLeast(elapsedMs)
    }
}

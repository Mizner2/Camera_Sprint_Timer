package com.example.camerasprinttimer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.delay

private data class LapPoint(
    val id: Int,
    val distanceMeters: Double,
    val palette: FlagPalette? = null
)

private data class TimingRecord(
    val label: String,
    val splitMs: Long,
    val elapsedMs: Long
)

private enum class TrackingStatus(val buttonLabel: String) {
    READY("START TRACKING"),
    TRACKING("TRACKING MODE"),
    ENDED("TRACKING ENDED")
}

private data class CalibrationTarget(
    val kind: String,
    val lapId: Int? = null,
    val returnToLapMenu: Boolean = false
)

@Composable
fun CameraSprintTimerTheme(content: @Composable () -> Unit) {
    MaterialTheme(content = content)
}

class MainActivity : ComponentActivity() {

    private lateinit var cameraExecutor: ExecutorService
    private val tag = "MainActivity"

    private var hasCameraPermission by mutableStateOf(false)

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            hasCameraPermission = granted
            if (!granted) finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cameraExecutor = Executors.newSingleThreadExecutor()

        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }

        setContent {
            CameraSprintTimerTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = Color.Black
                ) {
                    if (hasCameraPermission) {
                        CameraScreen()
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Camera permission required",
                                color = Color.White
                            )
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun CameraScreen() {
        var previewView by remember {
            mutableStateOf<PreviewView?>(null)
        }
        var cameraProvider by remember {
            mutableStateOf<ProcessCameraProvider?>(null)
        }
        var latestSample by remember {
            mutableStateOf<FlagPalette?>(null)
        }
        val trackingEngine = remember {
            FlagTrackingEngine()
        }
        val timingRecords = remember {
            mutableStateListOf<TimingRecord>()
        }
        var trackingStatus by remember {
            mutableStateOf(TrackingStatus.READY)
        }
        var currentElapsedMs by remember {
            mutableStateOf(0L)
        }
        var analyzerFps by remember {
            mutableStateOf(0f)
        }
        var detectedGateIds by remember {
            mutableStateOf<Set<GateId>>(emptySet())
        }
        var detectedBoundaryLines by remember {
            mutableStateOf<Map<GateId, DetectedBoundaryLine>>(emptyMap())
        }

        var startPalette by remember {
            mutableStateOf<FlagPalette?>(null)
        }
        var finishPalette by remember {
            mutableStateOf<FlagPalette?>(null)
        }

        val lapPoints = remember {
            mutableStateListOf<LapPoint>()
        }
        var nextLapId by remember {
            mutableStateOf(1)
        }

        var segmentLengthMeters by remember {
            mutableStateOf<Double?>(null)
        }
        var segmentInput by remember {
            mutableStateOf("")
        }
        var showSegmentDialog by remember {
            mutableStateOf(false)
        }

        var lapDistanceInput by remember {
            mutableStateOf("")
        }
        var showLapMenu by remember {
            mutableStateOf(false)
        }

        var useTwoFlags by remember {
            mutableStateOf(false)
        }
        var calibrationTarget by remember {
            mutableStateOf<CalibrationTarget?>(null)
        }

        val frameAnalyzer = remember {
            GateColorAnalyzer {
                    leftRgb,
                    rightRgb,
                    timestampNanos,
                    visibleGates,
                    boundaryLines,
                    processedFps ->
                runOnUiThread {
                    latestSample = FlagPalette(leftRgb, rightRgb)
                    if (trackingStatus == TrackingStatus.TRACKING) {
                        if (analyzerFps != processedFps) {
                            analyzerFps = processedFps
                        }
                        if (detectedGateIds != visibleGates) {
                            detectedGateIds = visibleGates
                        }
                        if (detectedBoundaryLines != boundaryLines) {
                            detectedBoundaryLines = boundaryLines
                        }
                        val event = trackingEngine.onFrame(
                            timestampNanos,
                            visibleGates
                        )
                        if (event != null) {
                            currentElapsedMs = event.elapsedMs
                            when (event.gateId.type) {
                                GateType.START -> Unit
                                GateType.LAP -> {
                                    val lapIndex = lapPoints.indexOfFirst {
                                        it.id == event.gateId.lapId
                                    }
                                    val lapNumber = if (lapIndex >= 0) {
                                        lapIndex + 1
                                    } else {
                                        timingRecords.size + 1
                                    }
                                    timingRecords.add(
                                        TimingRecord(
                                            label = "Lap $lapNumber",
                                            splitMs = event.splitMs,
                                            elapsedMs = event.elapsedMs
                                        )
                                    )
                                }
                                GateType.FINISH -> {
                                    timingRecords.add(
                                        TimingRecord(
                                            label = "Finish",
                                            splitMs = event.splitMs,
                                            elapsedMs = event.elapsedMs
                                        )
                                    )
                                    trackingStatus = TrackingStatus.ENDED
                                }
                            }
                        }
                    }
                }
            }
        }

        val detectionTargets = buildList {
            startPalette?.let {
                add(FlagDetectionTarget(GateId(GateType.START), it))
            }
            lapPoints.forEach { lap ->
                lap.palette?.let {
                    add(
                        FlagDetectionTarget(
                            GateId(GateType.LAP, lap.id),
                            it
                        )
                    )
                }
            }
            finishPalette?.let {
                add(FlagDetectionTarget(GateId(GateType.FINISH), it))
            }
        }

        LaunchedEffect(trackingStatus) {
            if (trackingStatus == TrackingStatus.TRACKING) {
                while (trackingEngine.isTracking) {
                    currentElapsedMs = trackingEngine.elapsedAt(
                        SystemClock.elapsedRealtimeNanos()
                    )
                    delay(50)
                }
            } else {
                frameAnalyzer.setDetectionTargets(emptyList())
            }
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                PreviewView(context).apply {
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    previewView = this
                }
            }
        )

        LaunchedEffect(previewView) {
            if (previewView != null) {
                val providerFuture =
                    ProcessCameraProvider.getInstance(this@MainActivity)

                providerFuture.addListener(
                    {
                        try {
                            cameraProvider = providerFuture.get()
                        } catch (exception: Exception) {
                            Log.e(tag, "Failed to get camera provider", exception)
                        }
                    },
                    ContextCompat.getMainExecutor(this@MainActivity)
                )
            }
        }

        LaunchedEffect(cameraProvider, previewView) {
            val provider = cameraProvider
            val view = previewView

            if (provider == null || view == null) {
                return@LaunchedEffect
            }

            val preview = Preview.Builder()
                .build()
                .also { it.setSurfaceProvider(view.surfaceProvider) }

            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor, frameAnalyzer)
                }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(
                    this@MainActivity,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    analysis
                )
            } catch (exception: Exception) {
                Log.e(tag, "Failed to bind camera use cases", exception)
            }
        }

        val flagsCalibrated = startPalette != null &&
            finishPalette != null &&
            lapPoints.all { it.palette != null }
        val detectedFlagNames = detectionTargets
            .filter { it.id in detectedGateIds }
            .map { target ->
                when (target.id.type) {
                    GateType.START -> "Start"
                    GateType.FINISH -> "Finish"
                    GateType.LAP -> {
                        val lapIndex = lapPoints.indexOfFirst {
                            it.id == target.id.lapId
                        }
                        "Lap ${if (lapIndex >= 0) lapIndex + 1 else "?"}"
                    }
                }
            }
            .distinct()
            .joinToString(", ")
            .ifEmpty { "No flag detected" }
        val detectorStatusText = if (detectedFlagNames == "No flag detected") {
            detectedFlagNames
        } else {
            "Detected: $detectedFlagNames"
        }
        val detectedFlagsText = "$detectorStatusText\n" +
            "Analyzer FPS: ${formatFps(analyzerFps)}"

        Box(modifier = Modifier.fillMaxSize()) {
            if (trackingStatus == TrackingStatus.TRACKING &&
                detectedBoundaryLines.isNotEmpty()
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    detectedBoundaryLines.forEach { (gateId, boundary) ->
                        val color = when (gateId.type) {
                            GateType.START -> Color(0xFF00E676)
                            GateType.LAP -> Color(0xFFFFD740)
                            GateType.FINISH -> Color(0xFF40C4FF)
                        }
                        drawLine(
                            color = color,
                            start = Offset(
                                x = size.width * FlagCalibrationRoi.centerX,
                                y = size.height * boundary.startYFraction
                            ),
                            end = Offset(
                                x = size.width * FlagCalibrationRoi.centerX,
                                y = size.height * boundary.endYFraction
                            ),
                            strokeWidth = 3.dp.toPx()
                        )
                    }
                }
            }

            if (calibrationTarget == null) {
                MainControls(
                    startCalibrated = startPalette != null,
                    finishCalibrated = finishPalette != null,
                    segmentLengthMeters = segmentLengthMeters,
                    lapCount = lapPoints.size,
                    completedLapCount = timingRecords.count {
                        it.label.startsWith("Lap ")
                    },
                    useTwoFlags = useTwoFlags,
                    trackingStatus = trackingStatus,
                    detectorStatus = detectedFlagsText,
                    currentTime = formatTime(currentElapsedMs),
                    timingRecords = timingRecords,
                    canStartTracking = flagsCalibrated,
                    controlsEnabled = trackingStatus != TrackingStatus.TRACKING,
                    onCalibrateStart = {
                        latestSample = null
                        calibrationTarget = CalibrationTarget("START")
                    },
                    onCalibrateFinish = {
                        latestSample = null
                        calibrationTarget = CalibrationTarget("FINISH")
                    },
                    onOpenLaps = {
                        showLapMenu = true
                    },
                    onSegmentLength = {
                        segmentInput =
                            segmentLengthMeters?.let(::formatMeters) ?: ""
                        showSegmentDialog = true
                    },
                    onToggleFlagMode = {
                        if (trackingStatus != TrackingStatus.TRACKING) {
                            useTwoFlags = !useTwoFlags
                        }
                    },
                    onStartTracking = {
                        if (!useTwoFlags &&
                            flagsCalibrated &&
                            trackingStatus != TrackingStatus.TRACKING
                        ) {
                            timingRecords.clear()
                            currentElapsedMs = 0L
                            detectedGateIds = emptySet()
                            detectedBoundaryLines = emptyMap()
                            frameAnalyzer.setDetectionTargets(detectionTargets)
                            trackingEngine.start(detectionTargets.map { it.id })
                            trackingStatus = TrackingStatus.TRACKING
                        }
                    },
                    onEndTracking = {
                        if (trackingStatus == TrackingStatus.TRACKING) {
                            trackingEngine.stop(SystemClock.elapsedRealtimeNanos())
                            currentElapsedMs = trackingEngine.elapsedMs
                            detectedGateIds = emptySet()
                            detectedBoundaryLines = emptyMap()
                            trackingStatus = TrackingStatus.ENDED
                        }
                    }
                )
            } else {
                val target = calibrationTarget!!
                val targetName = if (target.kind == "LAP") {
                    val index = lapPoints.indexOfFirst { it.id == target.lapId }
                    "LAP ${if (index >= 0) index + 1 else 1}"
                } else {
                    target.kind
                }

                CalibrationScreen(
                    targetName = targetName,
                    sample = latestSample,
                    onCancel = {
                        val previousTarget = calibrationTarget
                        calibrationTarget = null
                        showLapMenu = previousTarget?.returnToLapMenu == true
                    },
                    onCalibrate = {
                        val currentTarget = calibrationTarget
                        val sample = latestSample

                        if (currentTarget != null && sample != null) {
                            when (currentTarget.kind) {
                                "START" -> startPalette = sample
                                "FINISH" -> finishPalette = sample
                                "LAP" -> {
                                    val index = lapPoints.indexOfFirst {
                                        it.id == currentTarget.lapId
                                    }
                                    if (index >= 0) {
                                        lapPoints[index] =
                                            lapPoints[index].copy(palette = sample)
                                    }
                                }
                            }

                            calibrationTarget = null
                            showLapMenu = currentTarget.returnToLapMenu
                        }
                    }
                )
            }
        }

        if (showSegmentDialog && calibrationTarget == null) {
            AlertDialog(
                onDismissRequest = { showSegmentDialog = false },
                title = { Text("Segment length") },
                text = {
                    OutlinedTextField(
                        value = segmentInput,
                        onValueChange = { segmentInput = it },
                        label = { Text("Distance in meters") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal
                        )
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val value = parseMeters(segmentInput)
                            if (value != null) {
                                segmentLengthMeters = value
                                showSegmentDialog = false
                            }
                        }
                    ) {
                        Text("Save")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSegmentDialog = false }) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showLapMenu && calibrationTarget == null) {
            AlertDialog(
                onDismissRequest = { showLapMenu = false },
                title = { Text("Lap distances") },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 420.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (lapPoints.isEmpty()) {
                            Text("No lap points added yet.")
                        }

                        lapPoints.forEachIndexed { index, lap ->
                            val calibrated = lap.palette != null

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(
                                        Color(0xFFEEEEEE),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Lap ${index + 1}: " +
                                        "${formatMeters(lap.distanceMeters)} m",
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (calibrated) {
                                        "Calibrated"
                                    } else {
                                        "Please calibrate"
                                    },
                                    color = if (calibrated) {
                                        Color(0xFF2E7D32)
                                    } else {
                                        Color(0xFFC62828)
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Button(
                                    onClick = {
                                        latestSample = null
                                        showLapMenu = false
                                        calibrationTarget = CalibrationTarget(
                                            kind = "LAP",
                                            lapId = lap.id,
                                            returnToLapMenu = true
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (calibrated) {
                                            Color(0xFF2E7D32)
                                        } else {
                                            Color(0xFFC62828)
                                        }
                                    )
                                ) {
                                    Text(
                                        if (calibrated) {
                                            "Recalibrate lap flag"
                                        } else {
                                            "Calibrate lap flag"
                                        }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = lapDistanceInput,
                            onValueChange = { lapDistanceInput = it },
                            label = { Text("New lap distance (m)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Decimal
                            )
                        )

                        Button(
                            onClick = {
                                val value = parseMeters(lapDistanceInput)
                                if (value != null) {
                                    lapPoints.add(
                                        LapPoint(
                                            id = nextLapId++,
                                            distanceMeters = value
                                        )
                                    )
                                    lapDistanceInput = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Add lap")
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showLapMenu = false }) {
                        Text("Done")
                    }
                }
            )
        }
    }

    @Composable
    private fun MainControls(
        startCalibrated: Boolean,
        finishCalibrated: Boolean,
        segmentLengthMeters: Double?,
        lapCount: Int,
        completedLapCount: Int,
        useTwoFlags: Boolean,
        trackingStatus: TrackingStatus,
        detectorStatus: String,
        currentTime: String,
        timingRecords: List<TimingRecord>,
        canStartTracking: Boolean,
        controlsEnabled: Boolean,
        onCalibrateStart: () -> Unit,
        onCalibrateFinish: () -> Unit,
        onOpenLaps: () -> Unit,
        onSegmentLength: () -> Unit,
        onToggleFlagMode: () -> Unit,
        onStartTracking: () -> Unit,
        onEndTracking: () -> Unit
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Color.Black.copy(alpha = 0.76f),
                        RoundedCornerShape(14.dp)
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "FLAG CALIBRATION",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )

                if (trackingStatus == TrackingStatus.TRACKING) {
                    OutlinedTextField(
                        value = detectorStatus,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Live flag detector") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusButton(
                        text = "START",
                        calibrated = startCalibrated,
                        modifier = Modifier.weight(1f),
                        enabled = controlsEnabled,
                        onClick = onCalibrateStart
                    )
                    StatusButton(
                        text = "FINISH",
                        calibrated = finishCalibrated,
                        modifier = Modifier.weight(1f),
                        enabled = controlsEnabled,
                        onClick = onCalibrateFinish
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NeutralButton(
                        text = segmentLengthMeters?.let {
                            "${formatMeters(it)} m"
                        } ?: "SEGMENT LENGTH",
                        modifier = Modifier.weight(1f),
                        enabled = controlsEnabled,
                        onClick = onSegmentLength
                    )
                    NeutralButton(
                        text = "LAP DISTANCES ($lapCount)",
                        modifier = Modifier.weight(1f),
                        enabled = controlsEnabled,
                        onClick = onOpenLaps
                    )
                    NeutralButton(
                        text = if (useTwoFlags) "2 FLAG MODE" else "1 FLAG MODE",
                        modifier = Modifier.weight(1f),
                        enabled = controlsEnabled,
                        onClick = onToggleFlagMode
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Color.Black.copy(alpha = 0.80f),
                        RoundedCornerShape(16.dp)
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = currentTime,
                    color = Color.White,
                    fontSize = 38.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Laps: $completedLapCount  |  Segment: " +
                        (segmentLengthMeters?.let { "${formatMeters(it)} m" } ?: "--"),
                    color = Color.LightGray,
                    fontSize = 14.sp
                )
                if (timingRecords.isNotEmpty()) {
                    Text(
                        text = "SPLIT TIMES",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                    TimingPlot(timingRecords)
                    timingRecords.takeLast(3).forEach { record ->
                        Text(
                            text = "${record.label}: ${formatTime(record.splitMs)} " +
                                "(total ${formatTime(record.elapsedMs)})",
                            color = Color.LightGray,
                            fontSize = 12.sp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Button(
                    onClick = onStartTracking,
                    enabled = trackingStatus != TrackingStatus.TRACKING &&
                        (canStartTracking || useTwoFlags),
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFB71C1C),
                        contentColor = Color.White
                    )
                ) {
                    Text(trackingStatus.buttonLabel, fontWeight = FontWeight.Bold)
                }
                if (trackingStatus == TrackingStatus.TRACKING) {
                    Button(
                        onClick = onEndTracking,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF455A64),
                            contentColor = Color.White
                        )
                    ) {
                        Text("END TRACKING", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    @Composable
    private fun TimingPlot(records: List<TimingRecord>) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(80.dp)
        ) {
            val inset = 8.dp.toPx()
            val plotWidth = (size.width - 2 * inset).coerceAtLeast(1f)
            val plotHeight = (size.height - 2 * inset).coerceAtLeast(1f)
            val maxSplit = (records.maxOfOrNull { it.splitMs } ?: 1L)
                .coerceAtLeast(1L)
                .toFloat()
            val points = records.mapIndexed { index, record ->
                val x = if (records.size == 1) {
                    inset + plotWidth / 2f
                } else {
                    inset + plotWidth * index / (records.size - 1)
                }
                val y = inset + plotHeight *
                    (1f - record.splitMs.toFloat() / maxSplit)
                Offset(x, y)
            }

            drawLine(
                color = Color.LightGray.copy(alpha = 0.6f),
                start = Offset(inset, size.height - inset),
                end = Offset(size.width - inset, size.height - inset),
                strokeWidth = 1.dp.toPx()
            )
            if (points.size > 1) {
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(
                    path = path,
                    color = Color(0xFF80CBC4),
                    style = Stroke(width = 2.dp.toPx())
                )
            }
            points.forEach { point ->
                drawCircle(
                    color = Color(0xFFFFC107),
                    radius = 4.dp.toPx(),
                    center = point
                )
            }
        }
    }

    @Composable
    private fun CalibrationScreen(
        targetName: String,
        sample: FlagPalette?,
        onCancel: () -> Unit,
        onCalibrate: () -> Unit
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(Color.Black.copy(alpha = 0.78f))
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Calibrating $targetName flag",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp
                )
                Text(
                    text = "Fit the flag inside the red square, with its color boundary on the center line.",
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Text(
                    text = "Place the left color on the left and the right color on the right.",
                    color = Color.LightGray,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxWidth(0.8f)
                    .aspectRatio(1f)
                    .border(2.dp, Color.Red),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .fillMaxSize()
                        .background(Color.Red)
                )
            }

            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.84f))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (sample != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "LEFT",
                            color = Color(sample.leftRgb),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "RIGHT",
                            color = Color(sample.rightRgb),
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Text(
                        text = "Waiting for camera color sample…",
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Button(
                    onClick = onCalibrate,
                    enabled = sample != null,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF2E7D32)
                    )
                ) {
                    Text("CALIBRATE")
                }

                TextButton(
                    onClick = onCancel,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Cancel", color = Color.White)
                }
            }
        }
    }

    @Composable
    private fun StatusButton(
        text: String,
        calibrated: Boolean,
        modifier: Modifier,
        enabled: Boolean = true,
        onClick: () -> Unit
    ) {
        Button(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (calibrated) {
                    Color(0xFF2E7D32)
                } else {
                    Color(0xFFC62828)
                },
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = if (calibrated) "$text ✓" else "CALIBRATE $text",
                textAlign = TextAlign.Center,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }

    @Composable
    private fun NeutralButton(
        text: String,
        modifier: Modifier,
        enabled: Boolean = true,
        onClick: () -> Unit
    ) {
        Button(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF263238),
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(8.dp)
        ) {
            Text(
                text = text,
                textAlign = TextAlign.Center,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }

    private fun parseMeters(text: String): Double? {
        return text.trim()
            .replace(',', '.')
            .toDoubleOrNull()
            ?.takeIf { it > 0.0 }
    }

    private fun formatMeters(meters: Double): String {
        return if (meters % 1.0 == 0.0) {
            meters.toLong().toString()
        } else {
            meters.toString()
        }
    }

    private fun formatTime(milliseconds: Long): String {
        val minutes = milliseconds / 60_000
        val seconds = milliseconds / 1_000 % 60
        val millis = milliseconds % 1_000
        return "%02d:%02d.%03d".format(minutes, seconds, millis)
    }

    private fun formatFps(fps: Float): String {
        return "%.1f".format(Locale.US, fps)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::cameraExecutor.isInitialized) {
            cameraExecutor.shutdown()
        }
    }
}
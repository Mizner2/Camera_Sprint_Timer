package com.example.camerasprinttimer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private data class FlagPalette(
    val leftRgb: Int,
    val rightRgb: Int
)

private data class LapPoint(
    val id: Int,
    val distanceMeters: Double,
    val palette: FlagPalette? = null
)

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
            GateColorAnalyzer { leftRgb, rightRgb ->
                runOnUiThread {
                    latestSample = FlagPalette(leftRgb, rightRgb)
                }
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

        Box(modifier = Modifier.fillMaxSize()) {
            if (calibrationTarget == null) {
                MainControls(
                    startCalibrated = startPalette != null,
                    finishCalibrated = finishPalette != null,
                    segmentLengthMeters = segmentLengthMeters,
                    lapCount = lapPoints.size,
                    useTwoFlags = useTwoFlags,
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
                        useTwoFlags = !useTwoFlags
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
        useTwoFlags: Boolean,
        onCalibrateStart: () -> Unit,
        onCalibrateFinish: () -> Unit,
        onOpenLaps: () -> Unit,
        onSegmentLength: () -> Unit,
        onToggleFlagMode: () -> Unit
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatusButton(
                        text = "START",
                        calibrated = startCalibrated,
                        modifier = Modifier.weight(1f),
                        onClick = onCalibrateStart
                    )
                    StatusButton(
                        text = "FINISH",
                        calibrated = finishCalibrated,
                        modifier = Modifier.weight(1f),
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
                        onClick = onSegmentLength
                    )
                    NeutralButton(
                        text = "LAP DISTANCES ($lapCount)",
                        modifier = Modifier.weight(1f),
                        onClick = onOpenLaps
                    )
                    NeutralButton(
                        text = if (useTwoFlags) "2 FLAG MODE" else "1 FLAG MODE",
                        modifier = Modifier.weight(1f),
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
                    text = "--:--.---",
                    color = Color.White,
                    fontSize = 38.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Laps: --  |  Segment: --",
                    color = Color.LightGray,
                    fontSize = 14.sp
                )
                Button(
                    onClick = { },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFFB71C1C),
                        contentColor = Color.White
                    )
                ) {
                    Text("START TRACKING", fontWeight = FontWeight.Bold)
                }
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
                    text = "Please point camera close so only the flag is on the camera view.",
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

            // The line separates the areas sampled as the flag's left and right colors.
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .fillMaxSize()
                    .padding(top = 20.dp),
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
        onClick: () -> Unit
    ) {
        Button(
            onClick = onClick,
            modifier = modifier,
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
        onClick: () -> Unit
    ) {
        Button(
            onClick = onClick,
            modifier = modifier,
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

    override fun onDestroy() {
        super.onDestroy()
        if (::cameraExecutor.isInitialized) {
            cameraExecutor.shutdown()
        }
    }
}
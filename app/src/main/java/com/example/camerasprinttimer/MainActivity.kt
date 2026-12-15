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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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

private data class LapPoint(
    val distanceMeters: Double,
    val calibrated: Boolean = false
)

@Composable
fun CameraSprintTimerTheme(content: @Composable () -> Unit) {
    MaterialTheme(content = content)
}

class MainActivity : ComponentActivity() {

    private lateinit var cameraExecutor: ExecutorService
    private val TAG = "MainActivity"

    private var hasCameraPermission by mutableStateOf(false)
    private var previewView: PreviewView? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                hasCameraPermission = true
                setupCamera()
            } else {
                finish()
            }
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
        } else {
            setupCamera()
        }

        setContent {
            CameraSprintTimerTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    if (hasCameraPermission) {
                        CameraPreview()
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Camera permission required",
                                color = Color.White,
                                modifier = Modifier.padding(24.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }

    private fun setupCamera() {
        val providerFuture =
            ProcessCameraProvider.getInstance(this@MainActivity)

        providerFuture.addListener({
            try {
                providerFuture.get()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to initialize camera provider", e)
            }
        }, ContextCompat.getMainExecutor(this@MainActivity))
    }

    @Composable
    fun CameraPreview() {
        var cameraProvider by remember {
            mutableStateOf<ProcessCameraProvider?>(null)
        }

        var segmentLengthMeters by remember {
            mutableStateOf<Double?>(null)
        }
        var showSegmentLengthDialog by remember {
            mutableStateOf(false)
        }
        var segmentLengthInput by remember {
            mutableStateOf("")
        }

        var showLapDistancesDialog by remember {
            mutableStateOf(false)
        }
        var lapDistanceInput by remember {
            mutableStateOf("")
        }
        val lapPoints = remember {
            mutableStateListOf<LapPoint>()
        }

        var useTwoFlags by remember {
            mutableStateOf(false)
        }

        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                PreviewView(context).also {
                    previewView = it
                    it.scaleType = PreviewView.ScaleType.FILL_CENTER
                }
            },
            update = {
                val providerFuture =
                    ProcessCameraProvider.getInstance(this@MainActivity)

                providerFuture.addListener({
                    try {
                        cameraProvider = providerFuture.get()
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to get camera provider", e)
                    }
                }, ContextCompat.getMainExecutor(this@MainActivity))
            }
        )

        LaunchedEffect(cameraProvider, previewView) {
            val provider = cameraProvider
            val view = previewView

            if (provider == null || view == null) {
                return@LaunchedEffect
            }

            val preview = Preview.Builder()
                .build()
                .also {
                    it.setSurfaceProvider(view.surfaceProvider)
                }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(
                    ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                )
                .setOutputImageFormat(
                    ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888
                )
                .build()
                .also {
                    it.setAnalyzer(
                        cameraExecutor,
                        GateColorAnalyzer()
                    )
                }

            try {
                provider.unbindAll()
                provider.bindToLifecycle(
                    this@MainActivity,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalyzer
                )
            } catch (e: Exception) {
                Log.e(TAG, "Use case binding failed", e)
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Color.Black.copy(alpha = 0.72f),
                            RoundedCornerShape(14.dp)
                        )
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "CALIBRATION",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PlaceholderButton(
                            text = "START SIGN",
                            modifier = Modifier.weight(1f)
                        )
                        PlaceholderButton(
                            text = "LAP SIGN",
                            modifier = Modifier.weight(1f)
                        )
                        PlaceholderButton(
                            text = "FINISH SIGN",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PlaceholderButton(
                            text = segmentLengthMeters?.let {
                                "LENGTH: ${formatMeters(it)} m"
                            } ?: "SEGMENT LENGTH",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                segmentLengthInput =
                                    segmentLengthMeters?.let(::formatMeters) ?: ""
                                showSegmentLengthDialog = true
                            }
                        )

                        PlaceholderButton(
                            text = "LAP DISTANCES (${lapPoints.size})",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                lapDistanceInput = ""
                                showLapDistancesDialog = true
                            }
                        )

                        PlaceholderButton(
                            text = if (useTwoFlags) {
                                "2 FLAG MODE"
                            } else {
                                "1 FLAG MODE"
                            },
                            modifier = Modifier.weight(1f),
                            onClick = {
                                useTwoFlags = !useTwoFlags
                            }
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Color.Black.copy(alpha = 0.78f),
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
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )

                    Text(
                        text = "Laps: --  |  Segment: --",
                        color = Color.LightGray,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )

                    Button(
                        onClick = { },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFFB71C1C),
                            contentColor = Color.White
                        )
                    ) {
                        Text(
                            text = "START TRACKING",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (showSegmentLengthDialog) {
            AlertDialog(
                onDismissRequest = {
                    showSegmentLengthDialog = false
                },
                title = {
                    Text("Segment length")
                },
                text = {
                    OutlinedTextField(
                        value = segmentLengthInput,
                        onValueChange = { segmentLengthInput = it },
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
                            val parsed = segmentLengthInput
                                .trim()
                                .replace(',', '.')
                                .toDoubleOrNull()

                            if (parsed != null && parsed > 0.0) {
                                segmentLengthMeters = parsed
                                showSegmentLengthDialog = false
                            }
                        }
                    ) {
                        Text("Save")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            showSegmentLengthDialog = false
                        }
                    ) {
                        Text("Cancel")
                    }
                }
            )
        }

        if (showLapDistancesDialog) {
            AlertDialog(
                onDismissRequest = {
                    showLapDistancesDialog = false
                },
                title = {
                    Text("Lap distances")
                },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (lapPoints.isEmpty()) {
                            Text("No lap points added yet.")
                        } else {
                            lapPoints.forEachIndexed { index, lap ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Lap ${index + 1}: " +
                                            "${formatMeters(lap.distanceMeters)} m"
                                    )
                                    Text(
                                        text = if (lap.calibrated) {
                                            "Calibrated"
                                        } else {
                                            "Please calibrate"
                                        },
                                        color = if (lap.calibrated) {
                                            Color(0xFF2E7D32)
                                        } else {
                                            Color(0xFFC62828)
                                        },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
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
                                val parsed = lapDistanceInput
                                    .trim()
                                    .replace(',', '.')
                                    .toDoubleOrNull()

                                if (parsed != null && parsed > 0.0) {
                                    lapPoints.add(
                                        LapPoint(distanceMeters = parsed)
                                    )
                                    lapDistanceInput = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("ADD LAP")
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showLapDistancesDialog = false
                        }
                    ) {
                        Text("Done")
                    }
                }
            )
        }
    }

    @Composable
    private fun PlaceholderButton(
        text: String,
        modifier: Modifier,
        onClick: () -> Unit = {}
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
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center
            )
        }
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
        cameraExecutor.shutdown()
    }
}
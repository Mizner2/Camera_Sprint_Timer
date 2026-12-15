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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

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
                        Log.e(
                            TAG,
                            "Failed to get camera provider",
                            e
                        )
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
                    .padding(
                        horizontal = 12.dp,
                        vertical = 12.dp
                    ),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                CalibrationPanel()

                TrackingPanel()
            }
        }
    }

    @Composable
    private fun CalibrationPanel() {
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
                    "START SIGN",
                    Modifier.weight(1f)
                )
                PlaceholderButton(
                    "LAP SIGN",
                    Modifier.weight(1f)
                )
                PlaceholderButton(
                    "FINISH SIGN",
                    Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PlaceholderButton(
                    "SEGMENT LENGTH",
                    Modifier.weight(1f)
                )
                PlaceholderButton(
                    "LAP DISTANCES",
                    Modifier.weight(1f)
                )
                PlaceholderButton(
                    "1 / 2 FLAGS",
                    Modifier.weight(1f)
                )
            }
        }
    }

    @Composable
    private fun TrackingPanel() {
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

    @Composable
    private fun PlaceholderButton(
        text: String,
        modifier: Modifier
    ) {
        Button(
            onClick = { },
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

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}
package com.example.camerasprinttimer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.camerasprinttimer.ui.theme.CameraSprintTimerTheme
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private lateinit var cameraExecutor: ExecutorService

    private val TAG = "MainActivity"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        cameraExecutor = Executors.newSingleThreadExecutor()

        val permissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) {
                    setupCamera()
                } else {
                    // Permission denied, finish app
                    finish()
                }
            }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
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
                    CameraPreview()
                }
            }
        }
    }

    private var _previewView: PreviewView? = null

    @Composable
    fun CameraPreview() {
        var fps by remember { mutableStateOf(0.0f) }
        var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
        var previewUseCase by remember { mutableStateOf<Preview?>(null) }
        var analysisUseCase by remember { mutableStateOf<ImageAnalysis?>(null) }

        AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
            PreviewView(context).also {
                _previewView = it
                it.scaleType = PreviewView.ScaleType.FILL_CENTER
            }
        }, update = {
            val providerFuture = ProcessCameraProvider.getInstance(this@MainActivity)
            providerFuture.addListener({
                try {
                    cameraProvider = providerFuture.get()
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to get camera provider", e)
                }
            }, ContextCompat.getMainExecutor(this@MainActivity))
        })

        LaunchedEffect(cameraProvider, _previewView) {
            if (cameraProvider == null || _previewView == null) return@LaunchedEffect

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

            val preview = Preview.Builder()
                .build()
                .also {
                    it.setSurfaceProvider(_previewView!!.surfaceProvider)
                }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                .build()
                .also {
                    it.setAnalyzer(cameraExecutor, GateColorAnalyzer())
                }

            try {
                cameraProvider!!.unbindAll()
                cameraProvider!!.bindToLifecycle(
                    this@MainActivity,
                    cameraSelector,
                    preview,
                    imageAnalyzer
                )
                previewUseCase = preview
                analysisUseCase = imageAnalyzer
            } catch (e: Exception) {
                Log.e(TAG, "Use case binding failed", e)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}

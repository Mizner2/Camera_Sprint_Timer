package com.example.camerasprinttimer

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

class GateColorAnalyzer : ImageAnalysis.Analyzer {
    override fun analyze(image: ImageProxy) {
        // CV intentionally not implemented yet.
        image.close()
    }
}
package com.example.camerasprinttimer

import android.graphics.ImageFormat
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class GateColorAnalyzer : ImageAnalysis.Analyzer {

    private var lastAnalysisTime = 0L

    /** Dummy analyzer for now, logs FPS */
    override fun analyze(image: ImageProxy) {
        if (image.format != ImageFormat.YUV_420_888) {
            image.close()
            return
        }
        val now = System.currentTimeMillis()
        if (lastAnalysisTime > 0) {
            val delta = now - lastAnalysisTime
            if (delta > 0) {
                val fps = 1000.0 / delta
                // Log FPS for debug, can be removed later
                println("Analyzer FPS: $fps")
            }
        }
        lastAnalysisTime = now
        // For production: implement optimized HSV detection as per detailed spec.
        image.close()
    }

}

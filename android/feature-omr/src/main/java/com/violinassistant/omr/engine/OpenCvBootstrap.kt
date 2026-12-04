package com.violinassistant.omr.engine

import org.opencv.android.OpenCVLoader

object OpenCvBootstrap {
    @Volatile
    private var loaded = false

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(this) {
            if (!loaded) loaded = OpenCVLoader.initLocal()
        }
        return loaded
    }
}

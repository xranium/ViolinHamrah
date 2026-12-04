package com.violinassistant.omr.engine

import com.violinassistant.omr.OmrEngine

object OmrEngineFactory {
    fun create(): OmrEngine = DeepLearningOnnxOmrEngine()
}

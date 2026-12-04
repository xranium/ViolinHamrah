package com.violinassistant.app.omr

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.Composable
import com.violinassistant.app.BuildConfig
import com.violinassistant.app.data.ScoreEntity
import com.violinassistant.omr.OmrActivityContract
import com.violinassistant.omr.OmrLaunchInput
import com.violinassistant.omr.OmrScanOutput

object OmrBridge {
    val isEnabled: Boolean get() = BuildConfig.ENABLE_OMR

    @Composable
    fun rememberLauncher(onSaved: (OmrScanOutput) -> Unit): OmrLauncher? {
        if (!isEnabled) return null
        val launcher = rememberLauncherForActivityResult(OmrActivityContract()) { result ->
            if (result != null) onSaved(result)
        }
        return OmrLauncher(
            openScanner = { launcher.launch(OmrLaunchInput()) },
            openEditor = { score ->
                launcher.launch(
                    OmrLaunchInput(
                        scoreId = score.id,
                        initialTitle = score.title,
                        initialXml = score.xmlContent
                    )
                )
            }
        )
    }
}

class OmrLauncher(
    val openScanner: () -> Unit,
    val openEditor: (ScoreEntity) -> Unit
)

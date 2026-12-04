package com.violinassistant.omr

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.result.contract.ActivityResultContract
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.ui.OmrScannerActivity

data class OmrLaunchInput(
    val scoreId: String? = null,
    val initialTitle: String? = null,
    val initialXml: String? = null
)

data class OmrScanOutput(
    val scoreId: String?,
    val title: String,
    val composer: String,
    val xmlContent: String
)

class OmrActivityContract : ActivityResultContract<OmrLaunchInput, OmrScanOutput?>() {
    override fun createIntent(context: Context, input: OmrLaunchInput): Intent =
        Intent(context, OmrScannerActivity::class.java).apply {
            input.scoreId?.let { putExtra(EXTRA_SCORE_ID, it) }
            input.initialTitle?.let { putExtra(EXTRA_TITLE, it) }
            input.initialXml?.let { putExtra(EXTRA_XML, it) }
        }

    override fun parseResult(resultCode: Int, intent: Intent?): OmrScanOutput? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        val xml = intent.getStringExtra(EXTRA_XML) ?: return null
        return OmrScanOutput(
            scoreId = intent.getStringExtra(EXTRA_SCORE_ID),
            title = intent.getStringExtra(EXTRA_TITLE) ?: "قطعه اسکن‌شده",
            composer = intent.getStringExtra(EXTRA_COMPOSER) ?: "اسکن دوربین",
            xmlContent = xml
        )
    }

    companion object {
        const val EXTRA_SCORE_ID = "omr_score_id"
        const val EXTRA_TITLE = "omr_title"
        const val EXTRA_COMPOSER = "omr_composer"
        const val EXTRA_XML = "omr_xml"
    }
}

sealed interface OmrEngineStatus {
    data object Ready : OmrEngineStatus
    data class NeedsModelDownload(
        val totalSizeMb: Int,
        val titleFa: String,
        val messageFa: String
    ) : OmrEngineStatus
    data class Error(val messageFa: String) : OmrEngineStatus
}

interface OmrEngine {
    val engineNameFa: String
    fun checkReadiness(context: Context): OmrEngineStatus
    suspend fun ensureModelsReady(context: Context, onProgress: (Float, String) -> Unit)
    suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        onProgress: (Float, String) -> Unit
    ): EditableScore
}

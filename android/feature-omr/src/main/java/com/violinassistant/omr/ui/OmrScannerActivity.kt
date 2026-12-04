package com.violinassistant.omr.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.violinassistant.omr.OmrActivityContract
import com.violinassistant.omr.OmrEngineStatus
import com.violinassistant.omr.engine.OmrEngineFactory
import com.violinassistant.omr.model.EditableScore
import com.violinassistant.omr.musicxml.MusicXmlDraftParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private enum class OmrStep { CAPTURE, CROP, EDITOR }

class OmrScannerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val editScoreId = intent.getStringExtra(OmrActivityContract.EXTRA_SCORE_ID)
        val initialTitle = intent.getStringExtra(OmrActivityContract.EXTRA_TITLE) ?: "قطعه"
        val initialXml = intent.getStringExtra(OmrActivityContract.EXTRA_XML)

        val engine = OmrEngineFactory.create()

        setContent {
            val scheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                MaterialTheme(colorScheme = scheme) {
                    val scope = rememberCoroutineScope()
                    var step by remember { mutableStateOf(if (initialXml != null) OmrStep.EDITOR else OmrStep.CAPTURE) }
                    var capturedBmp by remember { mutableStateOf<Bitmap?>(null) }
                    var croppedBmp by remember { mutableStateOf<Bitmap?>(null) }
                    var editableScore by remember {
                        mutableStateOf(
                            initialXml?.let { runCatching { MusicXmlDraftParser.fromXml(it, initialTitle) }.getOrNull() }
                                ?: EditableScore(title = initialTitle)
                        )
                    }
                    var downloadPrompt by remember { mutableStateOf<OmrEngineStatus.NeedsModelDownload?>(null) }
                    var processingState by remember { mutableStateOf<Pair<Float, String>?>(null) }
                    var scanError by remember { mutableStateOf<String?>(null) }
                    var activeJob by remember { mutableStateOf<Job?>(null) }

                    fun formatError(t: Throwable): String {
                        val detail = t.message?.takeIf { it.isNotBlank() } ?: t::class.java.simpleName
                        return when (t) {
                            is UnsatisfiedLinkError -> "کتابخانه بومی هوش مصنوعی بارگذاری نشد:\n$detail"
                            is OutOfMemoryError -> "حافظه گوشی برای پردازش این تصویر کافی نبود. تصویر کوچک‌تر یا برش‌خورده امتحان کنید."
                            else -> detail
                        }
                    }

                    fun startRecognition(bmp: Bitmap) {
                        activeJob?.cancel()
                        activeJob = scope.launch {
                            try {
                                when (val st = engine.checkReadiness(this@OmrScannerActivity)) {
                                    is OmrEngineStatus.NeedsModelDownload -> {
                                        processingState = null
                                        downloadPrompt = st
                                        return@launch
                                    }
                                    is OmrEngineStatus.Error -> {
                                        scanError = st.messageFa
                                        return@launch
                                    }
                                    OmrEngineStatus.Ready -> Unit
                                }
                                processingState = 0.05f to "شروع تحلیل نت..."
                                val recognized = engine.recognize(this@OmrScannerActivity, bmp) { p, msg ->
                                    processingState = p to msg
                                }
                                processingState = null
                                editableScore = recognized
                                step = OmrStep.EDITOR
                            } catch (ce: CancellationException) {
                                processingState = null
                                throw ce
                            } catch (t: Throwable) {
                                processingState = null
                                scanError = formatError(t)
                            }
                        }
                    }

                    BackHandler(enabled = step != OmrStep.CAPTURE) {
                        if (step == OmrStep.CROP) step = OmrStep.CAPTURE
                        else if (initialXml != null) finish() else step = OmrStep.CROP
                    }

                    when (step) {
                        OmrStep.CAPTURE -> CameraScannerView(
                            engineBadge = engine.engineNameFa,
                            onBitmapCaptured = { bmp -> capturedBmp = bmp; step = OmrStep.CROP },
                            onBack = { finish() }
                        )
                        OmrStep.CROP -> {
                            val src = capturedBmp
                            if (src == null) step = OmrStep.CAPTURE
                            else CropRotateScreen(
                                sourceBitmap = src,
                                onConfirmCrop = { cropped -> croppedBmp = cropped; startRecognition(cropped) },
                                onRetake = { step = OmrStep.CAPTURE }
                            )
                        }
                        OmrStep.EDITOR -> OmrNoteEditorScreen(
                            initialScore = editableScore,
                            onSave = { saved, xml ->
                                setResult(
                                    Activity.RESULT_OK,
                                    Intent().apply {
                                        editScoreId?.let { putExtra(OmrActivityContract.EXTRA_SCORE_ID, it) }
                                        putExtra(OmrActivityContract.EXTRA_TITLE, saved.title.ifBlank { "قطعه اسکن‌شده" })
                                        putExtra(OmrActivityContract.EXTRA_COMPOSER, "اسکن دوربین")
                                        putExtra(OmrActivityContract.EXTRA_XML, xml)
                                    }
                                )
                                finish()
                            },
                            onCancel = { if (initialXml != null) finish() else step = OmrStep.CAPTURE }
                        )
                    }

                    downloadPrompt?.let { req ->
                        ModelDownloadConfirmDialog(
                            title = req.titleFa,
                            message = req.messageFa,
                            sizeMb = req.totalSizeMb,
                            onConfirmDownload = {
                                downloadPrompt = null
                                val bmp = croppedBmp ?: return@ModelDownloadConfirmDialog
                                activeJob?.cancel()
                                activeJob = scope.launch {
                                    try {
                                        processingState = 0.01f to "آغاز دانلود..."
                                        engine.ensureModelsReady(this@OmrScannerActivity) { p, m -> processingState = p * 0.55f to m }
                                        val rec = engine.recognize(this@OmrScannerActivity, bmp) { p, m -> processingState = (0.55f + p * 0.45f) to m }
                                        processingState = null
                                        editableScore = rec
                                        step = OmrStep.EDITOR
                                    } catch (ce: CancellationException) {
                                        processingState = null
                                        throw ce
                                    } catch (t: Throwable) {
                                        processingState = null
                                        scanError = formatError(t)
                                    }
                                }
                            },
                            onCancel = { downloadPrompt = null }
                        )
                    }

                    processingState?.let { (p, msg) ->
                        OmrProcessingDialog(progress = p, statusText = msg, onCancel = { activeJob?.cancel(); processingState = null })
                    }

                    scanError?.let { err ->
                        AlertDialog(
                            onDismissRequest = { scanError = null },
                            title = { Text("نتیجه اسکن") },
                            text = { Text(err) },
                            confirmButton = {
                                Button(onClick = { scanError = null; editableScore = EditableScore(); step = OmrStep.EDITOR }) {
                                    Text("ویرایش دستی")
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { scanError = null }) { Text("اصلاح کادر") }
                            }
                        )
                    }
                }
            }
        }
    }
}

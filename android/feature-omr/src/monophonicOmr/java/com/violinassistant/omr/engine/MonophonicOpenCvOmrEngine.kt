package com.violinassistant.omr.engine

import android.content.Context
import android.graphics.Bitmap
import com.violinassistant.omr.OmrEngine
import com.violinassistant.omr.OmrEngineStatus
import com.violinassistant.omr.model.EditableScore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

class MonophonicOpenCvOmrEngine : OmrEngine {
    override val engineNameFa: String = "تشخیص کلاسیک آفلاین (Mono OMR)"

    override fun checkReadiness(context: Context): OmrEngineStatus = OmrEngineStatus.Ready

    override suspend fun ensureModelsReady(context: Context, onProgress: (Float, String) -> Unit) {
        onProgress(1f, "آماده")
    }

    override suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        onProgress: (Float, String) -> Unit
    ): EditableScore = withContext(Dispatchers.Default) {
        coroutineContext.ensureActive()
        onProgress(0.12f, "آماده‌سازی تصویر و تصحیح نور...")
        val scaled = BinaryImageUtils.scaleMaxDimension(bitmap, maxDim = 1800)
        val w = scaled.width
        val h = scaled.height
        val gray = BinaryImageUtils.bitmapToGray(scaled)

        coroutineContext.ensureActive()
        val rawMask = BinaryImageUtils.adaptiveBinarize(gray, w, h, windowRadius = 24, biasRatio = 0.85)

        onProgress(0.32f, "تنظیم زاویه برگه...")
        coroutineContext.ensureActive()
        val skewDeg = BinaryImageUtils.estimateSkewAngleDeg(rawMask, w, h)
        val deskewed = BinaryImageUtils.rotateBinary(rawMask, w, h, skewDeg)

        onProgress(0.55f, "تشخیص خطوط حامل در کل صفحه...")
        coroutineContext.ensureActive()
        val staffResult = StaffLineDetector.detectPageStaves(deskewed, w, h)
        check(staffResult.staves.isNotEmpty()) {
            "خطوط حامل در تصویر تشخیص داده نشد. لطفاً برگه را کامل‌تر، صاف و با نور کافی در کادر قرار دهید."
        }

        onProgress(0.75f, "حذف خطوط حامل و استخراج نت‌ها...")
        coroutineContext.ensureActive()
        val noStaff = StaffLineDetector.removeStaffLines(deskewed, w, h, staffResult)
        val allNotes = staffResult.staves.flatMapIndexed { idx, trackedStaff ->
            coroutineContext.ensureActive()
            MonophonicSymbolExtractor.extractNotesFromStaff(noStaff, w, h, trackedStaff, idx)
        }

        check(allNotes.isNotEmpty()) {
            "خطوط حامل شناسایی شد اما نتی استخراج نشد. لطفاً عکس واضح‌تر ثبت کنید یا به صورت دستی وارد نمایید."
        }

        onProgress(1f, "تکمیل اسکن کل برگه")
        EditableScore(
            title = "قطعه اسکن‌شده (Mono)",
            tempoBpm = 80,
            beatsPerMeasure = 4,
            beatType = 4,
            fifths = 0,
            notes = allNotes
        )
    }
}

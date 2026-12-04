package com.violinassistant.omr.engine

import android.content.Context
import android.graphics.Bitmap
import com.violinassistant.omr.OmrEngine
import com.violinassistant.omr.OmrEngineStatus
import com.violinassistant.omr.model.EditableScore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

class MonophonicOpenCvOmrEngine : OmrEngine {
    override val engineNameFa: String = "تشخیص تک‌صدایی آفلاین (OpenCV)"

    override fun checkReadiness(context: Context): OmrEngineStatus =
        if (OpenCvBootstrap.ensureLoaded()) OmrEngineStatus.Ready
        else OmrEngineStatus.Error("بارگذاری کتابخانه OpenCV ناموفق بود.")

    override suspend fun ensureModelsReady(context: Context, onProgress: (Float, String) -> Unit) {
        onProgress(1f, "آماده")
    }

    override suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        onProgress: (Float, String) -> Unit
    ): EditableScore = withContext(Dispatchers.Default) {
        check(OpenCvBootstrap.ensureLoaded()) { "OpenCV در دسترس نیست." }
        onProgress(0.15f, "آماده‌سازی و بهبود کنتراست تصویر...")

        val rgba = Mat()
        Utils.bitmapToMat(bitmap, rgba)
        val targetW = 1400.0
        val scale = if (rgba.cols() > 1400) targetW / rgba.cols() else 1.0
        val resized = Mat()
        Imgproc.resize(rgba, resized, Size((rgba.cols() * scale).roundToInt().toDouble(), (rgba.rows() * scale).roundToInt().toDouble()))
        rgba.release()

        val gray = Mat()
        Imgproc.cvtColor(resized, gray, Imgproc.COLOR_RGBA2GRAY)
        resized.release()

        // Smooth illumination gradient + adaptive binarization (white foreground ink = 255)
        val bg = Mat()
        Imgproc.GaussianBlur(gray, bg, Size(45.0, 45.0), 0.0)
        val norm = Mat()
        Core.divide(gray, bg, norm, 255.0)
        gray.release(); bg.release()

        val inkMask = Mat()
        Imgproc.adaptiveThreshold(norm, inkMask, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY_INV, 29, 10.0)
        norm.release()

        onProgress(0.45f, "تشخیص خطوط حامل...")
        val horizKernelW = (inkMask.cols() / 18).coerceAtLeast(24)
        val horizKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(horizKernelW.toDouble(), 1.0))
        val staffMask = Mat()
        Imgproc.morphologyEx(inkMask, staffMask, Imgproc.MORPH_OPEN, horizKernel)
        horizKernel.release()

        val rowPeaks = findStaffRowPeaks(staffMask)
        val staves = StaffPitchMapper.clusterStaffRowCandidates(rowPeaks, inkMask.rows())

        onProgress(0.72f, "استخراج نت‌ها و ریتم...")
        val noStaff = Mat()
        Core.subtract(inkMask, staffMask, noStaff)
        inkMask.release(); staffMask.release()

        // Heal small stem/notehead breaks caused by staff subtraction
        val vHeal = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(1.0, 3.0))
        Imgproc.morphologyEx(noStaff, noStaff, Imgproc.MORPH_CLOSE, vHeal)
        vHeal.release()

        val allNotes = staves.flatMapIndexed { idx, staff ->
            MonophonicSymbolExtractor.extractNotesFromStaff(noStaff, staff, idx)
        }
        noStaff.release()
        check(staves.isNotEmpty() && allNotes.isNotEmpty()) {
            "نتی روی خطوط حامل تشخیص داده نشد. لطفاً برگه را با نور کافی و زاویه مستقیم اسکن کنید یا به صورت دستی وارد کنید."
        }

        onProgress(1f, "تکمیل اسکن")
        EditableScore(
            title = "قطعه اسکن‌شده (Mono)",
            tempoBpm = 80,
            beatsPerMeasure = 4,
            beatType = 4,
            fifths = 0,
            notes = allNotes
        )
    }

    private fun findStaffRowPeaks(staffMask: Mat): List<Double> {
        val rowSum = Mat()
        Core.reduce(staffMask, rowSum, 1, Core.REDUCE_SUM, org.opencv.core.CvType.CV_32S)
        val minInk = staffMask.cols() * 255.0 * 0.24
        val peaks = mutableListOf<Double>()
        for (y in 1 until rowSum.rows() - 1) {
            val v = rowSum.get(y, 0)[0]
            if (v >= minInk && v >= rowSum.get(y - 1, 0)[0] && v >= rowSum.get(y + 1, 0)[0]) {
                peaks.add(y.toDouble())
            }
        }
        rowSum.release()
        return peaks
    }
}

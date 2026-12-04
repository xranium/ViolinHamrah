package com.violinassistant.omr.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

object OmrModelManager {
    private const val MODEL_1_NAME = "1st_model.onnx"
    private const val MODEL_2_NAME = "2nd_model.onnx"
    private const val MODEL_1_URL = "https://github.com/BreezeWhite/oemer/releases/download/checkpoints/1st_model.onnx"
    private const val MODEL_2_URL = "https://github.com/BreezeWhite/oemer/releases/download/checkpoints/2nd_model.onnx"
    private const val MIN_MODEL_1_BYTES = 50_000_000L
    private const val MIN_MODEL_2_BYTES = 25_000_000L
    const val APPROX_TOTAL_MB = 109

    fun model1File(context: Context): File = File(modelDir(context), MODEL_1_NAME)
    fun model2File(context: Context): File = File(modelDir(context), MODEL_2_NAME)

    fun areModelsDownloaded(context: Context): Boolean {
        val m1 = model1File(context)
        val m2 = model2File(context)
        return m1.exists() && m1.length() >= MIN_MODEL_1_BYTES &&
            m2.exists() && m2.length() >= MIN_MODEL_2_BYTES
    }

    suspend fun downloadModels(
        context: Context,
        onProgress: (Float, String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val dir = modelDir(context).apply { mkdirs() }
        val client = OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

        val targets = listOf(
            Triple(MODEL_1_URL, File(dir, MODEL_1_NAME), 71f),
            Triple(MODEL_2_URL, File(dir, MODEL_2_NAME), 38f)
        )
        var completedMb = 0f
        for ((idx, item) in targets.withIndex()) {
            val (url, dest, approxMb) = item
            if (dest.exists() && dest.length() >= if (idx == 0) MIN_MODEL_1_BYTES else MIN_MODEL_2_BYTES) {
                completedMb += approxMb
                onProgress((completedMb / APPROX_TOTAL_MB).coerceIn(0f, 1f), "مدل ${idx + 1} از ۲ آماده است")
                continue
            }
            downloadSingle(client, url, dest) { bytesRead, totalBytes ->
                val curMb = bytesRead / (1024f * 1024f)
                val stepTotalMb = if (totalBytes > 0L) totalBytes / (1024f * 1024f) else approxMb
                val overall = ((completedMb + curMb) / APPROX_TOTAL_MB).coerceIn(0f, 0.99f)
                val msg = String.format("دریافت مدل %d از ۲ (%.1f از %.1f مگابایت)...", idx + 1, curMb, stepTotalMb)
                onProgress(overall, msg)
            }
            completedMb += approxMb
        }
        onProgress(1f, "مدل‌های هوش مصنوعی با موفقیت ذخیره شدند")
    }

    private suspend fun downloadSingle(
        client: OkHttpClient,
        url: String,
        dest: File,
        onChunk: (Long, Long) -> Unit
    ) {
        val tmp = File(dest.parentFile, "${dest.name}.part")
        if (tmp.exists()) tmp.delete()
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "خطا در دانلود مدل (کد ${resp.code})" }
            val body = resp.body ?: error("پاسخ سرور خالی بود")
            val total = body.contentLength()
            val buf = ByteArray(32 * 1024)
            var downloaded = 0L
            try {
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            output.write(buf, 0, n)
                            downloaded += n
                            onChunk(downloaded, total)
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                check(tmp.renameTo(dest)) { "خطا در ذخیره فایل مدل روی حافظه" }
            } catch (t: Throwable) {
                tmp.delete()
                throw t
            }
        }
    }

    private fun modelDir(context: Context): File = File(context.filesDir, "omr_models")
}

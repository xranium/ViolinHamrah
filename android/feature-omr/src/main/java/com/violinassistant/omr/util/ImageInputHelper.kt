package com.violinassistant.omr.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlin.math.roundToInt

object ImageInputHelper {
    private const val MAX_DECODE_DIM = 2200

    fun isPdfUri(context: Context, uri: Uri): Boolean {
        val mime = context.contentResolver.getType(uri).orEmpty()
        if (mime.contains("pdf", ignoreCase = true)) return true
        return uri.toString().endsWith(".pdf", ignoreCase = true)
    }

    fun getPdfPageCount(context: Context, uri: Uri): Int =
        openPdfPfd(context, uri)?.use { pfd ->
            PdfRenderer(pfd).use { it.pageCount }
        } ?: 0

    fun renderPdfPage(context: Context, uri: Uri, pageIndex: Int, targetWidth: Int = 1800): Bitmap? {
        return openPdfPfd(context, uri)?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                if (pageIndex !in 0 until renderer.pageCount) return@use null
                renderer.openPage(pageIndex).use { page ->
                    val scale = (targetWidth.toFloat() / page.width.coerceAtLeast(1)).coerceIn(1f, 3.2f)
                    val w = (page.width * scale).roundToInt().coerceIn(400, 2400)
                    val h = (page.height * scale).roundToInt().coerceIn(400, 3200)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    canvas.drawColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bmp
                }
            }
        }
    }

    fun decodeBitmapFromUri(context: Context, uri: Uri): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        val maxDim = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
        var sample = 1
        while (maxDim / sample > MAX_DECODE_DIM) sample *= 2

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return null

        val rot = readExifRotation(context, uri)
        return if (rot != 0) rotateBitmap(raw, rot) else raw
    }

    fun rotateBitmap(src: Bitmap, degrees: Int): Bitmap {
        val normalized = ((degrees % 360) + 360) % 360
        if (normalized == 0) return src
        val matrix = Matrix().apply { postRotate(normalized.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    fun cropBitmap(src: Bitmap, leftFrac: Float, topFrac: Float, rightFrac: Float, bottomFrac: Float): Bitmap {
        val l = (leftFrac.coerceIn(0f, 0.9f) * src.width).roundToInt()
        val t = (topFrac.coerceIn(0f, 0.9f) * src.height).roundToInt()
        val r = (rightFrac.coerceIn(leftFrac + 0.08f, 1f) * src.width).roundToInt().coerceAtMost(src.width)
        val b = (bottomFrac.coerceIn(topFrac + 0.08f, 1f) * src.height).roundToInt().coerceAtMost(src.height)
        val w = (r - l).coerceAtLeast(32)
        val h = (b - t).coerceAtLeast(32)
        return Bitmap.createBitmap(src, l, t, w, h)
    }

    private fun readExifRotation(context: Context, uri: Uri): Int = runCatching {
        context.contentResolver.openInputStream(uri)?.use { stream ->
            when (ExifInterface(stream).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90
                ExifInterface.ORIENTATION_ROTATE_180 -> 180
                ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } ?: 0
    }.getOrDefault(0)

    private fun openPdfPfd(context: Context, uri: Uri): ParcelFileDescriptor? = runCatching {
        context.contentResolver.openFileDescriptor(uri, "r")
    }.getOrNull()
}

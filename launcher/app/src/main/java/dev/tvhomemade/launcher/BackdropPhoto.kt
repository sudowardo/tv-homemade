package dev.tvhomemade.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

/**
 * Optional personal photo shown behind the home screen. It is pushed to the TV with
 * tools/set-photo.ps1 instead of being bundled, so the APK and the repo stay free of personal content.
 */
object BackdropPhoto {

    const val FILE_NAME = "backdrop.jpg"

    // Pre-scaled to the 350x400 dp slot's 7:8 aspect ratio so the bitmap stays ~1.2 MB and needs no
    // GPU offscreen layer for the soft-edge mask.
    private const val OUT_WIDTH = 525
    private const val OUT_HEIGHT = 600
    private const val PHOTO_ALPHA = 153 // ~0.6f

    /** Null when no photo has been pushed. Throws if a file is there but is not a readable image. */
    fun load(context: Context): ImageBitmap? {
        val file = file(context)
        if (!file.isFile) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "${file.path} is not a readable image" }

        var sampleSize = 1
        while (bounds.outWidth / (sampleSize * 2) >= OUT_WIDTH && bounds.outHeight / (sampleSize * 2) >= OUT_HEIGHT) {
            sampleSize *= 2
        }
        val decoded = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sampleSize })
            ?: error("Could not decode ${file.path}")
        return bakeFaded(decoded).asImageBitmap()
    }

    /** Center-crops with TopCenter alignment, applies 0.6 alpha and bakes the edge fade once in CPU. */
    private fun bakeFaded(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(OUT_WIDTH, OUT_HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val scale = maxOf(OUT_WIDTH.toFloat() / src.width, OUT_HEIGHT.toFloat() / src.height)
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate((OUT_WIDTH - src.width * scale) / 2f, 0f)
        }
        val photoPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = PHOTO_ALPHA }
        canvas.drawBitmap(src, matrix, photoPaint)
        src.recycle()

        val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        maskPaint.shader = LinearGradient(
            0f, 0f, OUT_WIDTH.toFloat(), 0f,
            intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, 0.3f, 0.7f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, OUT_WIDTH.toFloat(), OUT_HEIGHT.toFloat(), maskPaint)

        maskPaint.shader = LinearGradient(
            0f, 0f, 0f, OUT_HEIGHT.toFloat(),
            intArrayOf(Color.TRANSPARENT, Color.BLACK, Color.BLACK, Color.TRANSPARENT),
            floatArrayOf(0f, 0.12f, 0.5f, 0.85f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, OUT_WIDTH.toFloat(), OUT_HEIGHT.toFloat(), maskPaint)
        return out
    }

    /**
     * App-specific external storage: adb can write here and the app can read it without any
     * storage permission. Calling getExternalFilesDir also creates the folder for the push.
     */
    private fun file(context: Context): File {
        val dir = context.getExternalFilesDir(null) ?: error("App-specific storage is not available")
        return File(dir, FILE_NAME)
    }
}

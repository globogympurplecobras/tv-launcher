package uk.jon.launcher

import android.graphics.Bitmap
import android.media.FaceDetector
import android.util.Log
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap

/**
 * Finds the people in a backdrop, so a narrow door can be centred on them rather than on the middle of the picture.
 * Android's own face finder first (it needs to see both eyes); failing that, wherever skin colours gather, as long
 * as there's a believable amount. Otherwise the middle. All on the device. Slow-ish: call off the main thread.
 */
object PictureFocus {
    private const val MAX_FACES = 8
    private const val WINDOW = 0.2f   // about what a closed door shows

    fun find(image: ImageBitmap): Float = runCatching {
        val source = image.asAndroidBitmap()
        val small = shrink(source, 640)
        val found = faces(small).ifEmpty { faces(shrink(source, 1280)) }.ifEmpty { skin(small) }
        focalPoint(found, WINDOW)
    }.onFailure { Log.i("PictureFocus", "Couldn't look for faces: ${it.javaClass.simpleName}") }.getOrDefault(0.5f)

    /** The face finder only takes RGB_565 pictures with an even width. */
    private fun shrink(source: Bitmap, target: Int): Bitmap {
        val width = minOf(target, source.width) / 2 * 2
        val height = (source.height * width / source.width).coerceAtLeast(1)
        val scaled = if (width == source.width) source else Bitmap.createScaledBitmap(source, width, height, true)
        return if (scaled.config == Bitmap.Config.RGB_565) scaled else scaled.copy(Bitmap.Config.RGB_565, false)
    }

    private fun faces(picture: Bitmap): List<Interest> {
        val slots = arrayOfNulls<FaceDetector.Face>(MAX_FACES)
        val count = FaceDetector(picture.width, picture.height, MAX_FACES).findFaces(picture, slots)
        val at = android.graphics.PointF()
        return slots.take(count).filterNotNull().filter { it.confidence() > 0.45f }.map {
            it.getMidPoint(at)
            Interest(at.x / picture.width, it.eyesDistance() * it.confidence())   // bigger faces matter more
        }
    }

    private fun skin(picture: Bitmap): List<Interest> {
        val columns = 40
        val counts = IntArray(columns)
        val row = IntArray(picture.width)
        var looked = 0
        for (y in 0 until picture.height step 4) {
            picture.getPixels(row, 0, picture.width, 0, y, picture.width, 1)
            for (x in row.indices step 4) {
                looked++
                if (looksLikeSkin(row[x])) counts[x * columns / picture.width]++
            }
        }
        // Next to none is nobody; a lot is a desert or a sunset.
        val share = counts.sum() / looked.toFloat()
        if (share < 0.01f || share > 0.25f) return emptyList()
        return counts.mapIndexed { i, n -> Interest((i + 0.5f) / columns, n.toFloat()) }
    }
}

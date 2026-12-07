package com.personal.friday.sentry

import android.graphics.Bitmap
import kotlin.math.abs

/** A tiny summary of a frame, enough to tell one reel from the next. */
internal class ReelFingerprint(private val videoLum: IntArray, private val overlayLum: IntArray) {

    /** Average brightness difference of the caption area and of the video. */
    fun differenceFrom(other: ReelFingerprint): Pair<Float, Float> {
        var overlayDiffSum = 0
        for (i in overlayLum.indices) {
            overlayDiffSum += abs(overlayLum[i] - other.overlayLum[i])
        }
        val overlayMAD = overlayDiffSum.toFloat() / overlayLum.size

        var videoDiffSum = 0
        for (i in videoLum.indices) {
            videoDiffSum += abs(videoLum[i] - other.videoLum[i])
        }
        val videoMAD = videoDiffSum.toFloat() / videoLum.size

        return Pair(overlayMAD, videoMAD)
    }

    companion object {
        fun of(bitmap: Bitmap): ReelFingerprint {
            val width = bitmap.width
            val height = bitmap.height

            // 1. Video center region: x: 10%..90%, y: 15%..75%
            val videoCropX = (width * 0.10f).toInt()
            val videoCropY = (height * 0.15f).toInt()
            val videoCropW = ((width * 0.80f).toInt()).coerceAtLeast(16)
            val videoCropH = ((height * 0.60f).toInt()).coerceAtLeast(16)
            val videoCrop = Bitmap.createBitmap(bitmap, videoCropX, videoCropY, videoCropW, videoCropH)
            val videoThumb = Bitmap.createScaledBitmap(videoCrop, 16, 16, false)
            if (videoCrop != bitmap) videoCrop.recycle()

            val videoLum = IntArray(256)

            var idx = 0
            for (y in 0 until 16) {
                for (x in 0 until 16) {
                    val p = videoThumb.getPixel(x, y)
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    videoLum[idx++] = (r * 299 + g * 587 + b * 114) / 1000
                }
            }
            videoThumb.recycle()

            // 2. Caption/Creator Overlay zone: x: 5%..75%, y: 72%..88%
            val overlayCropX = (width * 0.05f).toInt()
            val overlayCropY = (height * 0.72f).toInt()
            val overlayCropW = ((width * 0.70f).toInt()).coerceAtLeast(16)
            val overlayCropH = ((height * 0.16f).toInt()).coerceAtLeast(8)
            val overlayCrop = Bitmap.createBitmap(bitmap, overlayCropX, overlayCropY, overlayCropW, overlayCropH)
            val overlayThumb = Bitmap.createScaledBitmap(overlayCrop, 16, 8, false)
            if (overlayCrop != bitmap) overlayCrop.recycle()

            val overlayLum = IntArray(128)
            idx = 0
            for (y in 0 until 8) {
                for (x in 0 until 16) {
                    val p = overlayThumb.getPixel(x, y)
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    overlayLum[idx++] = (r * 299 + g * 587 + b * 114) / 1000
                }
            }
            overlayThumb.recycle()

            return ReelFingerprint(
                videoLum = videoLum,
                overlayLum = overlayLum
            )
        }
    }
}

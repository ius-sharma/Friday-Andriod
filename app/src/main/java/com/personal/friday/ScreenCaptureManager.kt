package com.personal.friday

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.util.DisplayMetrics
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class ScreenCaptureManager(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val onStopped: (ScreenCaptureManager) -> Unit
) {
    private val readerLock = Any()
    private var imageReader: ImageReader? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var screenWidth = 720
    private var screenHeight = 1280
    private var screenDensity = 320

    init {
        setupDimensions()
        setupVirtualDisplay()
    }

    private fun setupDimensions() {
        val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        screenDensity = metrics.densityDpi
    }

    @SuppressLint("WrongConstant")
    private fun setupVirtualDisplay() {
        try {
            mediaProjection.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() {
                    android.util.Log.i("ScreenCaptureManager", "MediaProjection session ended")
                    onStopped(this@ScreenCaptureManager)
                }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        } catch (e: Exception) {
            android.util.Log.w("ScreenCaptureManager", "MediaProjection callback note", e)
        }

        imageReader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "FridayScreenCapture",
            screenWidth,
            screenHeight,
            screenDensity,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            null
        )
    }

    /**
     * Takes a picture of what is on screen now. Frames nobody collected stay queued, so without
     * draining first this could return an app the user has already left.
     */
    suspend fun captureFreshScreen(): Bitmap? {
        drainBuffer()
        return captureScreen()
    }

    fun drainBuffer() = synchronized(readerLock) {
        try {
            var image: Image?
            do {
                image = imageReader?.acquireLatestImage()
                image?.close()
            } while (image != null)
        } catch (_: Exception) {}
    }

    suspend fun captureScreen(): Bitmap? = withContext(Dispatchers.IO) {
        // Wait brief frame time to ensure VirtualDisplay rendered current frame
        delay(120)
        copyLatestFrame() ?: run {
            delay(100)
            copyLatestFrame()
        }
    }

    /** Holds the lock while copying: closing the reader under a frame being read crashes the app. */
    private fun copyLatestFrame(): Bitmap? = synchronized(readerLock) {
        try {
            imageReader?.acquireLatestImage()?.use { image ->
                val plane = image.planes[0]
                val rowPadding = plane.rowStride - plane.pixelStride * screenWidth
                val bitmap = Bitmap.createBitmap(
                    screenWidth + rowPadding / plane.pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888
                )
                bitmap.copyPixelsFromBuffer(plane.buffer)
                if (rowPadding == 0) return@use bitmap

                // Crop out padding
                val cleanBitmap = Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight)
                bitmap.recycle()
                cleanBitmap
            }
        } catch (e: Exception) {
            android.util.Log.w("ScreenCaptureManager", "Could not read the screen", e)
            null
        }
    }

    fun release() = synchronized(readerLock) {
        try {
            virtualDisplay?.release()
            virtualDisplay = null
            imageReader?.close()
            imageReader = null
            mediaProjection.stop()
        } catch (e: Exception) {
            android.util.Log.w("ScreenCaptureManager", "Error releasing screen capture", e)
        }
    }
}

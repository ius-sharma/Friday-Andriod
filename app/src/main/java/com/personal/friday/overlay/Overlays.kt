package com.personal.friday.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import com.personal.friday.R

internal fun inflateOverlay(context: Context, layout: Int): View =
    LayoutInflater.from(ContextThemeWrapper(context, R.style.Theme_Friday)).inflate(layout, null)

internal fun overlayParams(width: Int, flags: Int) = WindowManager.LayoutParams(
    width,
    WindowManager.LayoutParams.WRAP_CONTENT,
    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
    flags,
    PixelFormat.TRANSLUCENT
)

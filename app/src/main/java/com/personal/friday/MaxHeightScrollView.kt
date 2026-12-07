package com.personal.friday

import android.content.Context
import android.util.AttributeSet
import android.widget.ScrollView

/** Keeps long answers from pushing the input row off the overlay card. */
class MaxHeightScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ScrollView(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val limit = (MAX_HEIGHT_DP * resources.displayMetrics.density).toInt()
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val height = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) limit else minOf(limit, available)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST))
    }

    private companion object {
        const val MAX_HEIGHT_DP = 260
    }
}

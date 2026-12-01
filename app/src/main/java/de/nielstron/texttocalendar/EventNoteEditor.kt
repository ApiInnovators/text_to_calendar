package de.nielstron.texttocalendar

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.graphics.ColorUtils
import kotlin.math.roundToInt

/** Draw a shadow against each edge that has more lines beyond it. */
class EventNoteEditor(context: Context, attrs: AttributeSet) : AppCompatEditText(context, attrs) {
    private val depth = (16 * resources.displayMetrics.density).roundToInt()
    private val shadowColors = intArrayOf(
        ColorUtils.setAlphaComponent(currentTextColor, 52),
        ColorUtils.setAlphaComponent(currentTextColor, 0),
    )
    private val topShadow = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, shadowColors)
    private val bottomShadow = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, shadowColors)

    override fun onDraw(canvas: Canvas) {
        val left = scrollX + paddingLeft
        val right = scrollX + width - paddingRight
        if (canScrollVertically(-1)) {
            val top = scrollY + compoundPaddingTop
            topShadow.setBounds(left, top, right, top + depth)
            topShadow.draw(canvas)
        }
        if (canScrollVertically(1)) {
            val bottom = scrollY + height - compoundPaddingBottom
            bottomShadow.setBounds(left, bottom - depth, right, bottom)
            bottomShadow.draw(canvas)
        }
        super.onDraw(canvas)
    }
}

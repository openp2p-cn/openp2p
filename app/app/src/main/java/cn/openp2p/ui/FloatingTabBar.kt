package cn.openp2p.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.animation.PathInterpolatorCompat
import cn.openp2p.R

internal data class FloatingTabItem(
    val id: Int,
    @StringRes val labelRes: Int,
    @DrawableRes val iconRes: Int
)

internal class FloatingTabBar(context: Context) : FrameLayout(context) {
    private val items = mutableListOf<FloatingTabItem>()
    private val itemViews = mutableListOf<TabSlot>()
    private val indicator = View(context)
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private var selectedId = 0
    private var indicatorPosition = 0f
    private var indicatorAnimator: ValueAnimator? = null
    private var onTabSelected: ((Int) -> Unit)? = null
    private val easeOut = PathInterpolatorCompat.create(0.2f, 0.9f, 0.2f, 1.0f)

    private class TabSlot(
        val id: Int,
        val container: LinearLayout,
        val icon: AppCompatImageView,
        val label: TextView
    )

    init {
        setPadding(context.dp(4), context.dp(4), context.dp(4), context.dp(4))
        clipChildren = false
        clipToPadding = false
        indicator.background = GradientDrawable().apply {
            setColor(AppearancePreferences.softColor(context))
            cornerRadius = context.dp(24).toFloat()
        }
        addView(indicator, LayoutParams(0, LayoutParams.MATCH_PARENT, Gravity.START or Gravity.CENTER_VERTICAL))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun setOnTabSelectedListener(listener: (Int) -> Unit) {
        onTabSelected = listener
    }

    fun setItems(newItems: List<FloatingTabItem>, initialSelectedId: Int) {
        indicatorAnimator?.cancel()
        items.clear()
        items.addAll(newItems)
        itemViews.clear()
        row.removeAllViews()
        indicator.background = GradientDrawable().apply {
            setColor(AppearancePreferences.softColor(context))
            cornerRadius = context.dp(24).toFloat()
        }
        newItems.forEach { item ->
            val labelText = context.getString(item.labelRes)
            val iconView = AppCompatImageView(context).apply {
                setImageResource(item.iconRes)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val labelView = TextView(context).apply {
                text = labelText
                textSize = 11f
                maxLines = 1
                gravity = Gravity.CENTER
            }
            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                contentDescription = labelText
                isClickable = true
                isFocusable = true
                addView(iconView, LinearLayout.LayoutParams(context.dp(22), context.dp(22)))
                addView(labelView, LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(2) })
                setOnClickListener {
                    if (selectedId != item.id) {
                        onTabSelected?.invoke(item.id)
                    } else {
                        pulseSlot(item.id)
                    }
                }
            }
            itemViews += TabSlot(item.id, container, iconView, labelView)
            row.addView(container, LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        selectedId = initialSelectedId
        indicatorPosition = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0).toFloat()
        updateColors()
        positionIndicator()
    }

    fun setSelected(id: Int, animate: Boolean = true) {
        val targetIndex = items.indexOfFirst { it.id == id }
        if (targetIndex < 0) return
        val changed = selectedId != id
        selectedId = id
        updateColors()
        if (changed && animate) {
            pulseSlot(id)
        }
        if (!animate) {
            indicatorAnimator?.cancel()
            indicatorPosition = targetIndex.toFloat()
            positionIndicator()
        }
    }

    fun setScrollPosition(position: Float) {
        if (items.isEmpty()) return
        indicatorAnimator?.cancel()
        indicatorPosition = position.coerceIn(0f, (items.size - 1).toFloat())
        positionIndicator()
    }

    fun animateIndicatorTo(id: Int) {
        val targetIndex = items.indexOfFirst { it.id == id }
        if (targetIndex < 0) return
        indicatorAnimator?.cancel()
        val start = indicatorPosition
        val end = targetIndex.toFloat()
        if (start == end) {
            positionIndicator()
            return
        }
        indicatorAnimator = ValueAnimator.ofFloat(start, end).apply {
            duration = 260L
            interpolator = easeOut
            addUpdateListener {
                indicatorPosition = it.animatedValue as Float
                positionIndicator()
            }
            start()
        }
    }

    private fun pulseSlot(id: Int) {
        val slot = itemViews.firstOrNull { it.id == id } ?: return
        slot.icon.animate().cancel()
        slot.icon.scaleX = 0.88f
        slot.icon.scaleY = 0.88f
        slot.icon.animate()
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(220L)
            .setInterpolator(easeOut)
            .start()
    }

    private fun updateColors() {
        val activeColor = AppearancePreferences.color(context)
        val inactiveColor = context.color(R.color.text_secondary)
        itemViews.forEach { slot ->
            val active = slot.id == selectedId
            val tint = if (active) activeColor else inactiveColor
            slot.icon.setColorFilter(tint)
            slot.label.setTextColor(tint)
            slot.label.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            slot.container.isSelected = active
        }
    }

    private fun positionIndicator() {
        val count = items.size
        val contentWidth = width - paddingLeft - paddingRight
        if (count <= 0 || contentWidth <= 0) {
            indicator.visibility = View.INVISIBLE
            return
        }
        indicator.visibility = View.VISIBLE
        val slotWidth = contentWidth.toFloat() / count
        val targetWidth = slotWidth.toInt().coerceAtLeast(1)
        val params = indicator.layoutParams
        if (params.width != targetWidth) {
            params.width = targetWidth
            indicator.layoutParams = params
        }
        indicator.translationX = indicatorPosition * slotWidth
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        positionIndicator()
    }

    override fun onDetachedFromWindow() {
        indicatorAnimator?.cancel()
        super.onDetachedFromWindow()
    }
}

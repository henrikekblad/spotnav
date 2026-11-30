package se.sensnology.spotnav.ui.common

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import se.sensnology.spotnav.R

/**
 * A fold as the house page draws its sections: a chevron and [title] that open or close [body] under it, read as a
 * button that expands or collapses. [open] is how it starts; [toggled] hears each change (to remember it). Nothing is
 * added while [body] is empty.
 */
internal fun ViewScope.fold(parent: LinearLayout, title: String, body: LinearLayout, open: Boolean, toggled: (Boolean) -> Unit = {}) {
    if (body.childCount == 0) return
    var shown = open
    val chevron = ImageView(context).apply {
        setImageResource(R.drawable.ic_chevron)
        imageTintList = ColorStateList.valueOf(dark)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    val heading = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(40)
        isClickable = true
        isFocusable = true
        TypedValue().also { context.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }
            .takeIf { it.resourceId != 0 }?.let { setBackgroundResource(it.resourceId) }
        addView(chevron, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(6) })
        addView(TextView(context).apply { text = title; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setTextColor(dark) })
    }
    fun show() {
        chevron.rotation = if (shown) 0f else -90f
        body.visibility = if (shown) View.VISIBLE else View.GONE
    }
    heading.accessibilityDelegate = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
            info.addAction(if (shown) AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE else AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND)
        }

        override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean = when (action) {
            AccessibilityNodeInfo.ACTION_EXPAND, AccessibilityNodeInfo.ACTION_COLLAPSE -> host.performClick()
            else -> super.performAccessibilityAction(host, action, args)
        }
    }
    heading.setOnClickListener {
        shown = !shown
        toggled(shown)
        show()
    }
    show()
    val wide = { LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) }
    parent.addView(heading, wide().apply { topMargin = dp(4) })
    parent.addView(body, wide())
}

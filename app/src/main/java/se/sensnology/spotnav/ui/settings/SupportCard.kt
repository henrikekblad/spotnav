package se.sensnology.spotnav.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import se.sensnology.spotnav.R
import se.sensnology.spotnav.ha.session.HaSession
import se.sensnology.spotnav.ui.common.ViewScope
import se.sensnology.spotnav.ui.common.card
import se.sensnology.spotnav.ui.common.cardWords
import se.sensnology.spotnav.ui.common.weight
import se.sensnology.spotnav.ui.yearreview.YearReviewHost

/**
 * Settings → Support, the last card: the year with SpotNav (only while Home Assistant offers it), the documentation
 * and where to report a problem. Every row looks the same; the mark at its end says where it leads: a chevron opens
 * something in the app, the link mark opens the browser. The links need no Home Assistant, so the card always shows.
 */
internal class SupportCard(private val scope: ViewScope, parent: LinearLayout) {
    private val body = scope.card(parent, scope.cardWords().say("settings.section.support"), R.drawable.ic_help).body
    private val rows = LinearLayout(scope.context).apply { orientation = LinearLayout.VERTICAL }

    init {
        body.addView(rows, wide())
        addRow(scope.t(R.string.documentation), external = true) { browse(DOCS_URL) }
        addRow(scope.t(R.string.report_issue), external = true) { browse(ISSUES_URL) }
    }

    /** The year's row, first in the card, shown while the review's answer for [door] says so. */
    fun addYearReview(session: HaSession, door: String) {
        val (row, label) = addRow("", external = false, first = true) { YearReviewHost.open(scope, session, door) }
        fun render() {
            val words = YearReviewHost.rowLabel(scope, door)
            row.visibility = if (words == null) View.GONE else View.VISIBLE
            label.text = words
        }
        val listener: () -> Unit = { render() }
        body.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                YearReviewHost.listen(door, listener)
                render()
                YearReviewHost.load(scope.context, session, door)
            }

            override fun onViewDetachedFromWindow(v: View) = YearReviewHost.unlisten(door, listener)
        })
        render()
    }

    private fun addRow(words: String, external: Boolean, first: Boolean = false, onTap: () -> Unit): Pair<View, TextView> = with(scope) {
        val label = TextView(context).apply {
            text = words
            textSize = 15f
            setTextColor(dark)
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            isClickable = true
            isFocusable = true
            val ripple = TypedValue()
            if (context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) setBackgroundResource(ripple.resourceId)
            setOnClickListener { onTap() }
            addView(label, weight())
            addView(ImageView(context).apply {
                setImageResource(if (external) R.drawable.ic_external_link else R.drawable.ic_chevron)
                // The chevron is drawn pointing down.
                if (!external) rotation = -90f
                imageTintList = ColorStateList.valueOf(accent)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, (if (external) dp(16) else dp(20)).let { size ->
                // Both marks are centred in the same 20 dp column.
                LinearLayout.LayoutParams(size, size).apply {
                    marginStart = dp(8) + (dp(20) - size) / 2
                    marginEnd = (dp(20) - size) / 2
                }
            })
        }
        if (first) rows.addView(row, 0, wide()) else rows.addView(row, wide())
        row to label
    }

    private fun wide() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    /** Open [address] in the browser; on a phone without one, show the address. */
    private fun browse(address: String) {
        try {
            scope.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
        } catch (noBrowser: ActivityNotFoundException) {
            Toast.makeText(scope.context, address, Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val DOCS_URL = "https://spotnav.sensnology.se/docs/app"
        const val ISSUES_URL = "https://github.com/henrikekblad/spotnav/issues"
    }
}

package io.github.sudiptokumar.reader

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import kotlin.math.max

/**
 * The opaque cover an export runs behind, as Decks covers its capture: a
 * native view over the whole screen, above the WebView, so the slide stood
 * on the export stage underneath is never seen and nothing flashes from
 * slide to slide. WebView.draw() still renders that stage into the capture
 * bitmap exactly as before.
 *
 * The cover is Decks' minimal one in Reader's colours: brand header, EXPORT
 * / Export slides, the PNG/JPG/PDF pills with the picked format filled, how
 * many slides are picked, then one slim solid loading line with the percent
 * after its end ("----------- 99%"), a small caption and a full-width
 * Cancel button. Done fills the line to exactly 100% and the button becomes
 * Close; an error keeps the fraction reached, recoloured.
 */
private const val EXPORT_WORKING = 0
private const val EXPORT_DONE = 1
private const val EXPORT_ERROR = 2

internal class ExportOverlay(
    private val activity: Activity,
    private val onCancel: () -> Unit,
    private val onClose: () -> Unit = {},
) {
    private var root: LinearLayout? = null
    private var pills: List<TextView> = emptyList()
    private var selection: TextView? = null
    private var bar: ExportBarView? = null
    private var percent: TextView? = null
    private var message: TextView? = null
    private var action: Button? = null
    private var percentShown = 0
    private var percentAnimator: ValueAnimator? = null
    private var done = false
    private var cancelling = false

    // Decks' Back chain over the cover: while exporting it cancels, once
    // done it closes the cover and the sheet stands again behind it
    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (done) close() else requestCancel()
        }
    }

    private fun close() {
        dismiss()
        onClose()
    }

    private fun requestCancel() {
        if (done || cancelling) return
        cancelling = true
        action?.apply {
            text = "Cancelling…"
            isEnabled = false
        }
        message?.text = "Cancelling after this slide…"
        onCancel()
    }

    val isShowing: Boolean get() = root?.parent != null

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private fun colour(id: Int): Int = ContextCompat.getColor(activity, id)

    private fun reducedMotion(): Boolean = runCatching {
        Settings.Global.getFloat(
            activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
    }.getOrDefault(false)

    /** Stands the cover over the screen. Call before any slide is captured. */
    fun show(format: String, picked: Int, total: Int) {
        dismiss()
        done = false
        cancelling = false
        percentShown = 0
        val cover = build()
        root = cover
        val content = activity.findViewById<FrameLayout>(android.R.id.content)
        content.addView(
            cover,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        cover.bringToFront()
        cover.elevation = dp(24).toFloat()
        val host = activity as? ComponentActivity
        host?.onBackPressedDispatcher?.addCallback(host, backCallback)
        backCallback.isEnabled = true
        stylePills(format)
        selection?.text = "$picked / $total slides selected"
        percent?.text = "0%"
        message?.text = "Exporting $format…"
        bar?.setProgress(0f, EXPORT_WORKING, reducedMotion())
        action?.apply {
            text = "Cancel"
            isEnabled = true
        }
        styleAction(primary = false)
    }

    /**
     * The slide now being rendered, 1-based over the slides picked. The
     * percent counts up fast to that slide and no further, so it never runs
     * ahead of the work.
     */
    fun update(position: Int, picked: Int, caption: String) {
        if (!isShowing || done) return
        bar?.contentDescription = "Export progress, ${exportPercent(position, picked)}%"
        animatePercent(exportPercent(position, picked))
        bar?.setProgress(exportFraction(position, picked), EXPORT_WORKING, reducedMotion())
        message?.text = caption
    }

    /** Done or stopped: the line fills to 100%, or keeps its place in red. */
    fun finish(success: Boolean, caption: String) {
        if (!isShowing) return
        done = true
        if (success) animatePercent(100)
        bar?.setProgress(
            if (success) 1f else bar?.displayed ?: 0f,
            if (success) EXPORT_DONE else EXPORT_ERROR,
            reducedMotion(),
        )
        message?.text = caption
        action?.apply {
            text = "Close"
            isEnabled = true
        }
        styleAction(primary = true)
    }

    fun dismiss() {
        backCallback.isEnabled = false
        backCallback.remove()
        percentAnimator?.cancel()
        percentAnimator = null
        bar?.cancelAnimation()
        (root?.parent as? ViewGroup)?.removeView(root)
        root = null
    }

    private fun animatePercent(target: Int) {
        val label = percent ?: return
        percentAnimator?.cancel()
        if (reducedMotion() || target <= percentShown) {
            percentShown = target
            label.text = "$target%"
            return
        }
        percentAnimator = ValueAnimator.ofInt(percentShown, target).apply {
            duration = 320
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                percentShown = it.animatedValue as Int
                percent?.text = "$percentShown%"
            }
            start()
        }
    }

    private fun stylePills(format: String) {
        for (pill in pills) {
            val selected = pill.text.toString().equals(format, ignoreCase = true)
            pill.background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                if (selected) {
                    setColor(colour(R.color.reader_primary))
                } else {
                    setColor(0)
                    setStroke(max(1, dp(1)), colour(R.color.reader_outline_variant))
                }
            }
            pill.setTextColor(
                colour(if (selected) R.color.reader_on_primary else R.color.reader_on_surface)
            )
            pill.isSelected = selected
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                pill.stateDescription = if (selected) "Selected" else "Not selected"
            }
        }
    }

    private fun styleAction(primary: Boolean) {
        val button = action ?: return
        button.background = GradientDrawable().apply {
            cornerRadius = dp(9).toFloat()
            if (primary) {
                setColor(colour(R.color.reader_primary))
            } else {
                setColor(0)
                setStroke(max(1, dp(1)), colour(R.color.reader_outline_variant))
            }
        }
        button.setTextColor(
            colour(if (primary) R.color.reader_on_primary else R.color.reader_on_surface)
        )
    }

    private fun text(size: Float, colourId: Int, bold: Boolean = false): TextView =
        TextView(activity).apply {
            textSize = size
            setTextColor(colour(colourId))
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun build(): LinearLayout {
        val cover = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.TOP
            setBackgroundColor(colour(R.color.reader_surface))
            setPadding(dp(20), dp(28), dp(20), dp(24))
            isClickable = true
            isFocusable = true
        }

        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            ImageView(activity).apply { setImageResource(R.mipmap.ic_launcher) },
            LinearLayout.LayoutParams(dp(40), dp(40)),
        )
        header.addView(
            text(24f, R.color.reader_on_surface, bold = true).apply { text = "Reader" },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { leftMargin = dp(12) },
        )
        cover.addView(
            header,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ),
        )
        cover.addView(
            View(activity).apply { setBackgroundColor(colour(R.color.reader_outline_variant)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, max(1, dp(1)))
                .apply { topMargin = dp(18) },
        )

        cover.addView(
            text(11f, R.color.reader_on_surface_variant, bold = true).apply {
                text = "EXPORT"
                letterSpacing = 0.12f
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(22) },
        )
        cover.addView(
            text(28f, R.color.reader_on_surface, bold = true).apply { text = "Export slides" },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) },
        )

        val pillRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        pills = listOf("PNG", "JPG", "PDF").mapIndexed { index, format ->
            text(16f, R.color.reader_on_surface, bold = true).apply {
                text = format
                gravity = Gravity.CENTER
            }.also { pill ->
                pillRow.addView(
                    pill,
                    LinearLayout.LayoutParams(0, dp(46), 1f)
                        .apply { if (index > 0) leftMargin = dp(10) },
                )
            }
        }
        cover.addView(
            pillRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) },
        )

        selection = text(14f, R.color.reader_on_surface_variant)
        cover.addView(
            selection,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(20) },
        )

        // The loading line, then the percent after its end. The percent slot
        // is wide enough for "100%" on one line, so it is never clipped.
        val barRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        bar = ExportBarView(activity).apply {
            // Decks' sheet bar is a progressbar; the cover's line is one too
            contentDescription = "Export progress"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(
                    host: View,
                    info: android.view.accessibility.AccessibilityNodeInfo,
                ) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = "android.widget.ProgressBar"
                }
            }
        }.also {
            barRow.addView(it, LinearLayout.LayoutParams(0, dp(8), 1f))
        }
        percent = text(19f, R.color.reader_on_surface, bold = true).apply {
            text = "0%"
            gravity = Gravity.END
            fontFeatureSettings = "tnum"
            isSingleLine = true
            includeFontPadding = false
        }
        barRow.addView(
            percent,
            LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { leftMargin = dp(10) },
        )
        cover.addView(
            barRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(34) },
        )

        message = text(14f, R.color.reader_on_surface_variant).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        cover.addView(
            message,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) },
        )

        action = Button(activity).apply {
            isAllCaps = false
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                when {
                    done -> close()
                    cancelling -> Unit
                    else -> requestCancel()
                }
            }
        }
        cover.addView(
            action,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
                .apply { topMargin = dp(24) },
        )
        return cover
    }

    /**
     * One slim solid loading line, no stripes and no dot on its tip: at 100%
     * it reads as a complete bar end to end, with no grey tip left over.
     */
    private inner class ExportBarView(context: android.content.Context) : View(context) {
        var displayed = 0f
            private set
        private var state = EXPORT_WORKING
        private var animator: ValueAnimator? = null

        fun setProgress(fraction: Float, newState: Int, instant: Boolean) {
            state = newState
            val target = fraction.coerceIn(0f, 1f)
            animator?.cancel()
            if (instant) {
                displayed = target
                invalidate()
                return
            }
            animator = ValueAnimator.ofFloat(displayed, target).apply {
                duration = 180
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    displayed = it.animatedValue as Float
                    invalidate()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        displayed = target
                        invalidate()
                    }
                })
                start()
            }
        }

        fun cancelAnimation() {
            animator?.cancel()
            animator = null
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val radius = height / 2f
            val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colour(R.color.reader_surface_variant)
            }
            canvas.drawRoundRect(
                RectF(0f, 0f, width.toFloat(), height.toFloat()), radius, radius, track
            )
            val fillWidth = width * displayed
            if (fillWidth <= 0f) return
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colour(
                    if (state == EXPORT_ERROR) R.color.reader_error else R.color.reader_primary
                )
            }
            canvas.save()
            canvas.clipRect(0f, 0f, fillWidth, height.toFloat())
            canvas.drawRoundRect(
                RectF(0f, 0f, max(fillWidth, height.toFloat()), height.toFloat()),
                radius, radius, fill,
            )
            canvas.restore()
        }

    }
}

package io.github.sudiptokumar.reader

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max

/**
 * Decks' export sheet, in Reader's colours: the format cards with their
 * descriptions and selected state, Select slides with the Select all /
 * Clear selection toggle, the 4-column numbered chip grid, "N of M
 * selected" and the Export button naming what it will do. Under the
 * footer stands Decks' progress wrap, the slim line with the percent
 * after its end and the caption under it, mirroring the opaque cover
 * while an export runs and keeping the result when the sheet stands
 * again after it. On a wide screen the sheet is capped at 520dp and
 * centred, as Decks caps it at 600px; on a phone it is the bottom sheet.
 */
internal class ExportSheet(
    private val activity: Activity,
    private val total: Int,
    private val onExport: (format: Int, picked: List<Int>) -> Unit,
) {
    var format = 0
        private set
    private val selected = (0 until total).toMutableSet()
    private var exporting = false

    private val dialog = Dialog(activity)
    private val formatCards = mutableListOf<LinearLayout>()
    private val chips = mutableListOf<Button>()
    private lateinit var selectToggle: Button
    private lateinit var selectionCount: TextView
    private lateinit var startButton: Button
    private lateinit var progressWrap: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var progressPercent: TextView
    private lateinit var progressCaption: TextView
    private var percentShown = 0
    private var percentAnimator: ValueAnimator? = null

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()

    private fun colour(id: Int): Int = ContextCompat.getColor(activity, id)

    private fun reducedMotion(): Boolean = runCatching {
        Settings.Global.getFloat(
            activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) == 0f
    }.getOrDefault(false)

    private fun text(size: Float, colourId: Int, bold: Boolean = false): TextView =
        TextView(activity).apply {
            textSize = size
            setTextColor(colour(colourId))
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun cardBackground(selected: Boolean): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(3).toFloat()
            if (selected) {
                setColor(colour(R.color.reader_primary_container))
                setStroke(max(2, dp(2)), colour(R.color.reader_primary))
            } else {
                setColor(colour(R.color.reader_surface))
                setStroke(max(1, dp(1)), colour(R.color.reader_outline_variant))
            }
        }

    init {
        val sheet = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colour(R.color.reader_surface_container_lowest))
            setPadding(dp(18), dp(20), dp(18), dp(18))
        }

        val heading = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val headingText = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
        }
        headingText.addView(text(10f, R.color.reader_primary, bold = true).apply {
            text = "READER / EXPORT"
            letterSpacing = 0.13f
        })
        headingText.addView(text(25f, R.color.reader_on_surface, bold = true).apply {
            text = "Export slides"
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })
        headingText.addView(text(13f, R.color.reader_on_surface_variant).apply {
            text = "$total slides · saved locally to Downloads"
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4) })
        heading.addView(headingText, LinearLayout.LayoutParams(0,
            ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        heading.addView(Button(activity).apply {
            text = "×"
            textSize = 22f
            isAllCaps = false
            contentDescription = "Close export"
            background = cardBackground(false)
            setTextColor(colour(R.color.reader_on_surface))
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        sheet.addView(heading)

        val formatRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val formats = listOf(
            "PNG" to "Best quality",
            "JPG" to "Smaller files",
            "PDF" to "Full slides, one file",
        )
        formats.forEachIndexed { index, (name, description) ->
            val card = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(13), dp(13), dp(13), dp(13))
                contentDescription = "$name, $description"
                setOnClickListener {
                    format = index
                    refresh()
                }
            }
            card.addView(text(15f, R.color.reader_on_surface, bold = true).apply {
                text = name
            })
            card.addView(text(12f, R.color.reader_on_surface_variant).apply {
                text = description
            })
            formatCards += card
            formatRow.addView(card, LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (index > 0) leftMargin = dp(9)
            })
        }
        sheet.addView(formatRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(20) })

        val selectionRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        selectionRow.addView(text(14f, R.color.reader_on_surface, bold = true).apply {
            text = "Select slides"
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        selectToggle = Button(activity).apply {
            isAllCaps = false
            textSize = 13f
            setTextColor(colour(R.color.reader_primary))
            background = null
            setOnClickListener {
                if (selected.size == total) selected.clear()
                else selected.addAll(0 until total)
                refresh()
            }
        }
        selectionRow.addView(selectToggle)
        sheet.addView(selectionRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })

        val grid = GridLayout(activity).apply {
            columnCount = 4
        }
        for (i in 0 until total) {
            val chip = Button(activity).apply {
                text = "${i + 1}"
                isAllCaps = false
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                minWidth = 0
                minimumWidth = 0
                contentDescription = "Select slide ${i + 1}"
                setOnClickListener {
                    if (i in selected) selected.remove(i) else selected.add(i)
                    refresh()
                }
            }
            chips += chip
            grid.addView(chip, GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
            ).apply {
                width = 0
                height = dp(48)
                setMargins(dp(4), dp(4), dp(4), dp(4))
            })
        }
        val gridScroll = ScrollView(activity).apply { addView(grid) }
        sheet.addView(gridScroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            minOf(dp(48) * ((total + 3) / 4), dp(300)),
        ))

        selectionCount = text(12f, R.color.reader_on_surface_variant)
        sheet.addView(selectionCount, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(14) })

        startButton = Button(activity).apply {
            isAllCaps = false
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                if (selected.isEmpty() || exporting) return@setOnClickListener
                onExport(format, selected.sorted())
            }
        }
        sheet.addView(startButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(50)
        ).apply { topMargin = dp(10) })

        progressWrap = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val progressRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        progressBar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            contentDescription = "Export progress"
        }
        progressRow.addView(progressBar, LinearLayout.LayoutParams(0, dp(10), 1f))
        progressPercent = text(19f, R.color.reader_on_surface, bold = true).apply {
            text = "0%"
            gravity = Gravity.END
            fontFeatureSettings = "tnum"
            isSingleLine = true
        }
        progressRow.addView(progressPercent, LinearLayout.LayoutParams(
            dp(78), ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        progressWrap.addView(progressRow)
        progressCaption = text(13f, R.color.reader_on_surface_variant).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        progressWrap.addView(progressCaption, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })
        sheet.addView(progressWrap, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(16) })

        val scroll = ScrollView(activity).apply { addView(sheet) }
        // Decks pads its sheet by the safe-area inset at the foot, so
        // the Export button never sits under the navigation bar
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { _, insets ->
            val foot = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom
            sheet.setPadding(dp(18), dp(20), dp(18), dp(18) + foot)
            insets
        }
        dialog.setContentView(scroll)
        dialog.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            val wide = activity.resources.configuration.smallestScreenWidthDp >= 600
            setLayout(
                if (wide) minOf(dp(520),
                    activity.resources.displayMetrics.widthPixels - dp(40))
                else WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
            )
            setGravity(if (wide) Gravity.CENTER else Gravity.BOTTOM)
        }
        refresh()
    }

    private fun refresh() {
        formatCards.forEachIndexed { index, card ->
            val isSelected = index == format
            card.background = cardBackground(isSelected)
            card.isSelected = isSelected
            if (Build.VERSION.SDK_INT >= 30) {
                card.stateDescription = if (isSelected) "Selected" else "Not selected"
            }
        }
        chips.forEachIndexed { index, chip ->
            val isSelected = index in selected
            chip.background = cardBackground(isSelected)
            chip.setTextColor(colour(R.color.reader_on_surface))
            chip.isSelected = isSelected
            if (Build.VERSION.SDK_INT >= 30) {
                chip.stateDescription = if (isSelected) "Selected" else "Not selected"
            }
        }
        selectToggle.text = selectAllLabel(selected.size, total)
        selectionCount.text = "${selected.size} of $total selected"
        startButton.text = exportStartLabel(format, selected.size, exporting)
        startButton.isEnabled = selected.isNotEmpty() && !exporting
        startButton.background = GradientDrawable().apply {
            cornerRadius = dp(3).toFloat()
            setColor(colour(
                if (startButton.isEnabled) R.color.reader_primary
                else R.color.reader_outline_variant
            ))
        }
        startButton.setTextColor(colour(R.color.reader_surface_container_lowest))
    }

    fun show() {
        refresh()
        if (!dialog.isShowing) dialog.show()
    }

    fun hide() {
        if (dialog.isShowing) dialog.hide()
    }

    val isShowing: Boolean get() = dialog.isShowing

    /**
     * The sheet's bar mirroring the cover, as Decks mirrors it: the
     * percent counts up fast to the slide being rendered and no further,
     * done fills to 100, an error keeps the fraction reached.
     */
    fun setProgress(state: Int, position: Int, picked: Int, message: String) {
        exporting = state == 0
        progressWrap.visibility = View.VISIBLE
        val target = if (state == 1) 100 else exportPercent(position, picked)
        progressBar.progress = target
        progressBar.contentDescription = "Export progress, $target%"
        progressCaption.text = message
        percentAnimator?.cancel()
        if (reducedMotion() || target <= percentShown) {
            percentShown = target
            progressPercent.text = "$target%"
        } else {
            percentAnimator = ValueAnimator.ofInt(percentShown, target).apply {
                duration = 320
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    percentShown = it.animatedValue as Int
                    progressPercent.text = "$percentShown%"
                }
                start()
            }
        }
        refresh()
    }

    fun resetProgress() {
        exporting = false
        percentShown = 0
        progressPercent.text = "0%"
        progressBar.progress = 0
        progressCaption.text = ""
        progressWrap.visibility = View.GONE
        refresh()
    }
}

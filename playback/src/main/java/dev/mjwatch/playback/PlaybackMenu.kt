package dev.mjwatch.playback

import dev.mjwatch.core.appText
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Build
import android.graphics.drawable.ColorDrawable
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.updateLayoutParams
import kotlin.math.roundToInt

internal data class PlaybackMenuRow(
    val label: String,
    val icon: ImageVector? = null,
    val value: String? = null,
    val selected: Boolean = false,
    val opensMenu: Boolean = false,
    val detail: String? = null,
)

private const val TEXT = 0xFFF4F4FA.toInt()
private const val MUTED = 0xFFB6BACD.toInt()
private val ACCENT = PlayerMint.toArgb()

/** Uses native list selection so Android TV and accessibility can navigate the same rows as touch. */
internal fun createPlaybackMenu(
    context: Context,
    title: String,
    rows: List<PlaybackMenuRow>,
    tv: Boolean,
    subtitle: String? = null,
    toggleRows: Boolean = false,
    onCredits: (() -> Unit)? = null,
    selection: Int = 0,
    preview: SubtitleAppearancePreview?,
    animate: Boolean,
    nested: Boolean,
    appearanceAction: Pair<String, () -> Unit>?,
    focusAppearance: Boolean,
    back: () -> Unit,
    choose: (Int, Boolean) -> Unit,
): AlertDialog {
    val theme = if (tv) R.style.TvPlaybackMenuTheme else android.R.style.Theme_Material_Dialog_Alert
    val themed = ContextThemeWrapper(context, theme)
    val density = context.resources.displayMetrics.density
    fun dp(value: Int) = (value * density).roundToInt()
    fun surface(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun focusBackground(color: Int = android.graphics.Color.TRANSPARENT) = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), surface(0x20FFFFFF, 12).apply { setStroke(dp(2), TEXT) })
        addState(intArrayOf(), surface(color, 12))
    }

    fun text(color: Int, size: Float, weight: Boolean = false) = TextView(themed).apply {
        setTextColor(color)
        textSize = size
        if (weight) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    // The player uses flat Material ImageVectors. Rasterize each icon once for this native list.
    val icons = mutableMapOf<Pair<ImageVector, Int>, Bitmap>()
    fun ImageView.bind(vector: ImageVector?, color: Int) {
        setImageBitmap(vector?.let {
            icons.getOrPut(it to color) {
                val pixels = dp(24)
                Bitmap.createBitmap(pixels, pixels, Bitmap.Config.ARGB_8888).also { bitmap ->
                    val canvas = Canvas(bitmap)
                    canvas.scale(pixels / it.viewportWidth, pixels / it.viewportHeight)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
                    for (node in it.root) if (node is VectorPath) {
                        val path = PathParser().addPathNodes(node.pathData).toPath()
                        path.fillType = node.pathFillType
                        canvas.drawPath(path.asAndroidPath(), paint)
                    }
                }
            }
        })
    }
    fun iconView() = ImageView(themed).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    val header = LinearLayout(themed).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(8), dp(12), dp(8))
        addView(LinearLayout(themed).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(TEXT, if (tv) 26f else 24f, weight = true).apply {
                this.text = title
                ViewCompat.setAccessibilityHeading(this, true)
            })
            if (subtitle != null) addView(text(MUTED, 14f).apply { this.text = subtitle })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(iconView().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = appText(if (nested) R.string.player_back else R.string.player_close)
            isFocusable = true
            this.background = focusBackground()
            bind(if (nested) Icons.AutoMirrored.Outlined.ArrowBack else Icons.Outlined.Close, TEXT)
            setOnClickListener { back() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    data class RowViews(val icon: ImageView, val label: TextView, val detail: TextView, val value: TextView, val end: ImageView)
    val checked = BooleanArray(rows.size) { rows[it].selected }
    val adapter = object : ArrayAdapter<String>(themed, android.R.layout.simple_list_item_1, rows.map { it.label }) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LinearLayout(themed).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                val row = RowViews(iconView(), text(TEXT, 17f, weight = true), text(MUTED, 14f), text(MUTED, 14f), iconView())
                addView(row.icon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) })
                addView(LinearLayout(themed).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(row.label.apply { maxLines = 3 })
                    addView(row.detail.apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(row.value, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = dp(12) })
                addView(row.end, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(10) })
                tag = row
            }
            val views = view.tag as RowViews
            val row = rows[position]
            views.icon.visibility = if (row.icon == null) View.GONE else View.VISIBLE
            views.icon.bind(row.icon, if (checked[position]) ACCENT else MUTED)
            view.background = InsetDrawable(
                if (checked[position]) surface(0xFF232332.toInt(), 12) else surface(android.graphics.Color.TRANSPARENT, 12),
                dp(2), dp(3), dp(2), dp(3),
            )
            view.setPadding(dp(20), dp(6), dp(20), dp(6))
            views.label.text = row.label
            views.detail.text = row.detail
            views.detail.visibility = if (row.detail == null) View.GONE else View.VISIBLE
            ViewCompat.setStateDescription(view, when {
                toggleRows && !row.opensMenu -> if (checked[position]) appText(R.string.player_enabled) else appText(R.string.player_disabled)
                checked[position] -> appText(R.string.player_selected)
                else -> null
            })
            views.value.setTextColor(if (checked[position]) ACCENT else MUTED)
            views.value.text = row.value
            views.value.maxWidth = dp(110)
            views.value.visibility = if (row.value == null) View.GONE else View.VISIBLE
            val end = when {
                toggleRows && !row.opensMenu -> if (checked[position]) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank
                checked[position] && row.value == null -> Icons.Outlined.Check
                row.opensMenu -> Icons.AutoMirrored.Outlined.KeyboardArrowRight
                else -> null
            }
            views.end.visibility = if (end == null) View.GONE else View.VISIBLE
            views.end.bind(end, if (checked[position]) ACCENT else MUTED)
            return view
        }
    }

    val appearanceButton = appearanceAction?.let { (label, action) ->
        text(TEXT, 17f, weight = true).apply {
            id = R.id.playback_menu_appearance
            this.text = label
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(16), 0, dp(16), 0)
            isFocusable = true
            background = focusBackground(0xFF232332.toInt())
            setOnClickListener { action() }
        }
    }
    val builder = AlertDialog.Builder(context, theme).setCustomTitle(header).setAdapter(adapter, null)
    if (onCredits != null) builder.setNeutralButton("SkipDB · ODbL") { _, _ -> onCredits() }
    val dialog = builder.create()
    dialog.create()
    dialog.setCanceledOnTouchOutside(false)
    dialog.setOnKeyListener { _, keyCode, event ->
        if (tv && appearanceButton != null && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && dialog.listView.hasFocus()) {
            if (event.action == KeyEvent.ACTION_DOWN) appearanceButton.requestFocus()
            return@setOnKeyListener true
        }
        if (keyCode != KeyEvent.KEYCODE_BACK) return@setOnKeyListener false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) back()
        true
    }
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        clearFlags(LayoutParams.FLAG_DIM_BEHIND)
        setGravity(Gravity.RIGHT or Gravity.TOP)
        WindowCompat.setDecorFitsSystemWindows(this, false)
        if (Build.VERSION.SDK_INT >= 30) {
            attributes = attributes.apply {
                setFitInsetsTypes(0)
                if (tv || Build.VERSION.SDK_INT >= 35) {
                    layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                }
            }
        }
        val screenWidth = context.resources.configuration.screenWidthDp
        val ratio = if (tv) .39f else .52f
        val panelWidth = dp(maxOf(320, (screenWidth * ratio).roundToInt()).coerceAtMost(screenWidth))
        val matchParent = ViewGroup.LayoutParams.MATCH_PARENT
        setLayout(matchParent, matchParent)
        val motionEnabled = ValueAnimator.areAnimatorsEnabled()
        // The activity restores TV controls and focus as soon as the dialog is dismissed.
        setWindowAnimations(if (motionEnabled && !tv) R.style.PlaybackMenuWindowMotion else 0)
        val content = decorView.findViewById<FrameLayout>(android.R.id.content)
        val menu = content.getChildAt(0)
        val sheet = FrameLayout(themed).apply {
            id = R.id.playback_menu_sheet
            setBackgroundColor(0xFF161622.toInt())
            isClickable = true
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.setOnClickListener { dialog.dismiss() }
        content.isFocusable = false
        content.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        content.removeView(menu)
        content.setBackgroundColor(0x52080910)
        sheet.addView(menu, FrameLayout.LayoutParams(matchParent, matchParent))
        appearanceButton?.let {
            sheet.addView(it, FrameLayout.LayoutParams(matchParent, dp(52), Gravity.BOTTOM).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
                bottomMargin = dp(12)
            })
        }
        if (appearanceButton != null && rows.isNotEmpty()) {
            dialog.listView.doOnLayout { list ->
                val children = dialog.listView
                if (children.firstVisiblePosition == 0 && children.childCount == rows.size) {
                    val last = children.getChildAt(children.childCount - 1)
                    if (last.bottom <= list.height) {
                        val listLocation = IntArray(2)
                        val sheetLocation = IntArray(2)
                        list.getLocationInWindow(listLocation)
                        sheet.getLocationInWindow(sheetLocation)
                        appearanceButton.updateLayoutParams<FrameLayout.LayoutParams> {
                            gravity = Gravity.TOP
                            topMargin = listLocation[1] - sheetLocation[1] + last.bottom + dp(8)
                        }
                    }
                }
            }
        }
        val previewWidth = (dp(screenWidth) - panelWidth).coerceAtLeast(0)
        val sample = preview?.createView(themed)?.takeIf { previewWidth >= dp(180) }
        if (sample != null) content.addView(sample, FrameLayout.LayoutParams(previewWidth, matchParent, Gravity.LEFT))
        content.addView(sheet, FrameLayout.LayoutParams(panelWidth, matchParent, Gravity.RIGHT))
        if (motionEnabled) {
            sheet.alpha = if (animate) .9f else .78f
            sheet.translationX = if (animate) dp(16).toFloat() else 0f
            sheet.animate().alpha(1f).translationX(0f)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .setDuration(if (animate) 180L else 120L).start()
        }
        ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            menu.updateLayoutParams<FrameLayout.LayoutParams> {
                setMargins(if (panelWidth < dp(screenWidth)) 0 else cutout.left, cutout.top, cutout.right,
                    cutout.bottom + if (appearanceButton != null) dp(72) else 0)
            }
            appearanceButton?.updateLayoutParams<FrameLayout.LayoutParams> {
                bottomMargin = dp(12) + cutout.bottom
                marginEnd = dp(20) + cutout.right
            }
            insets
        }
        WindowCompat.getInsetsController(this, decorView).hide(WindowInsetsCompat.Type.systemBars())
    }
    dialog.listView.apply {
        divider = null
        clipToPadding = false
        setPadding(dp(16), 0, dp(16), dp(8))
        setDrawSelectorOnTop(false)
        selector = InsetDrawable(surface(0x18FFFFFF, 12).apply {
            if (tv) setStroke(dp(2), TEXT)
        }, dp(2), dp(3), dp(2), dp(3))
        setDrawSelectorOnTop(tv)
        setOnItemClickListener { _, _, index, _ ->
            if (toggleRows && !rows[index].opensMenu) {
                checked[index] = !checked[index]
                choose(index, checked[index])
                adapter.notifyDataSetChanged()
            } else {
                choose(index, true)
                if (!rows[index].opensMenu) dialog.dismiss()
            }
        }
        if (tv) post {
            if (appearanceButton != null && (focusAppearance || rows.isEmpty())) {
                appearanceButton.requestFocus()
            } else if (rows.isNotEmpty()) {
                requestFocus()
                setSelection(selection.coerceIn(rows.indices))
            }
        } else if (rows.isNotEmpty() && selection >= 4) {
            setSelectionFromTop(selection, dp(54))
        }
    }
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
        setTextColor(MUTED)
        setOnClickListener { onCredits?.invoke() }
    }
    return dialog
}

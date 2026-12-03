package dev.mjwatch.playback

import dev.mjwatch.core.appText
import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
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
import android.view.animation.AnimationUtils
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
    background: PlaybackMenuBackground,
    animate: Boolean,
    headerAction: Pair<String, () -> Unit>?,
    focusHeaderAction: Boolean,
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
    fun highlight() = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(0xC01D7757.toInt(), 0xC0185274.toInt()),
    ).apply { cornerRadius = dp(16).toFloat() }

    fun focusBackground() = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), surface(0x20FFFFFF, 12).apply { setStroke(dp(2), TEXT) })
        addState(intArrayOf(), surface(android.graphics.Color.TRANSPARENT, 12))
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
            addView(text(TEXT, 22f, weight = true).apply {
                this.text = title
                ViewCompat.setAccessibilityHeading(this, true)
            })
            if (subtitle != null) addView(text(MUTED, 14f).apply { this.text = subtitle })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(iconView().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = appText(R.string.player_close)
            isFocusable = true
            this.background = focusBackground()
            bind(Icons.Outlined.Close, TEXT)
            setOnClickListener { back() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
    }

    data class RowViews(val icon: ImageView, val label: TextView, val value: TextView, val end: ImageView)
    val checked = BooleanArray(rows.size) { rows[it].selected }
    val adapter = object : ArrayAdapter<String>(themed, android.R.layout.simple_list_item_1, rows.map { it.label }) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LinearLayout(themed).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(52)
                val row = RowViews(iconView(), text(TEXT, 16f), text(MUTED, 14f), iconView())
                addView(row.icon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) })
                addView(row.label.apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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
                if (checked[position]) highlight() else surface(0x22FFFFFF, 16),
                dp(2), dp(3), dp(2), dp(3),
            )
            view.setPadding(dp(20), dp(6), dp(20), dp(6))
            views.label.text = row.label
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

    val headerButton = headerAction?.let { (label, action) ->
        text(TEXT, 16f).apply {
            this.text = label
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(16), 0, dp(16), 0)
            isFocusable = true
            this.background = focusBackground()
            setOnClickListener { action() }
        }
    }
    val panelHeader = LinearLayout(themed).apply {
        orientation = LinearLayout.VERTICAL
        addView(header)
        if (headerButton != null) {
            addView(headerButton, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), 0, dp(16), dp(4)) })
        }
    }
    val builder = AlertDialog.Builder(context, theme).setCustomTitle(panelHeader).setAdapter(adapter, null)
    if (onCredits != null) builder.setNeutralButton("SkipDB · ODbL") { _, _ -> onCredits() }
    val dialog = builder.create()
    dialog.create()
    dialog.setCanceledOnTouchOutside(false)
    dialog.setOnKeyListener { _, keyCode, event ->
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
        val panelWidth = dp(maxOf(320, (screenWidth * .37f).roundToInt()).coerceAtMost(screenWidth))
        val matchParent = ViewGroup.LayoutParams.MATCH_PARENT
        setLayout(matchParent, matchParent)
        setWindowAnimations(0)
        val content = decorView.findViewById<FrameLayout>(android.R.id.content)
        val menu = content.getChildAt(0)
        val sheet = FrameLayout(themed).apply {
            id = R.id.playback_menu_sheet
            isClickable = true
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.setOnClickListener { dialog.dismiss() }
        content.isFocusable = false
        content.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        content.removeView(menu)
        sheet.addView(background, FrameLayout.LayoutParams(matchParent, matchParent))
        sheet.addView(menu, FrameLayout.LayoutParams(matchParent, matchParent))
        content.addView(sheet, FrameLayout.LayoutParams(panelWidth, matchParent, Gravity.RIGHT))
        if (animate && ValueAnimator.areAnimatorsEnabled()) {
            sheet.startAnimation(AnimationUtils.loadAnimation(themed, R.anim.playback_panel_enter))
        }
        ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            menu.updateLayoutParams<FrameLayout.LayoutParams> {
                setMargins(if (panelWidth < dp(screenWidth)) 0 else cutout.left, cutout.top, cutout.right, cutout.bottom)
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
        selector = InsetDrawable(highlight().apply {
            alpha = if (tv) 155 else 90
            if (tv) setStroke(dp(3), TEXT)
        }, dp(2), dp(3), dp(2), dp(3))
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
        if (tv && !(focusHeaderAction && headerButton?.requestFocus() == true)) requestFocus()
        if (rows.isNotEmpty()) {
            val index = selection.coerceIn(rows.indices)
            if (tv) setSelection(index) else setSelectionFromTop(index, 0)
        }
    }
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.apply {
        setTextColor(MUTED)
        setOnClickListener { onCredits?.invoke() }
    }
    return dialog
}

/** A frame belongs to a single panel session and is aligned in screen coordinates. */
internal data class PlaybackMenuFrame(val bitmap: Bitmap, val bounds: Rect)

internal class PlaybackMenuBackground(context: Context, tv: Boolean) : FrameLayout(context) {
    private val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.MATRIX
        if (tv) alpha = 0.35f
    }
    private var boundFrame: PlaybackMenuFrame? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (!tv) setBackgroundColor(android.graphics.Color.BLACK)
        addView(image, LayoutParams(-1, -1))
        addView(View(context).apply { setBackgroundColor(0xBA202122.toInt()) }, LayoutParams(-1, -1))
    }

    fun bind(frame: PlaybackMenuFrame?) {
        boundFrame = frame
        image.setImageDrawable(null)
        if (Build.VERSION.SDK_INT < 31 || frame == null) return
        doOnLayout {
            if (boundFrame !== frame) return@doOnLayout
            val location = IntArray(2)
            getLocationOnScreen(location)
            image.imageMatrix = Matrix().apply {
                setScale(frame.bounds.width().toFloat() / frame.bitmap.width,
                    frame.bounds.height().toFloat() / frame.bitmap.height)
                postTranslate((frame.bounds.left-location[0]).toFloat(), (frame.bounds.top-location[1]).toFloat())
            }
            val radius = 22 * resources.displayMetrics.density
            image.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
            image.setImageBitmap(frame.bitmap)
        }
    }
}

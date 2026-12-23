package dev.mjwatch.playback

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams
import android.view.animation.PathInterpolator
import android.widget.AbsListView
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Close
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorPath
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import dev.mjwatch.core.appText
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class PlaybackMenuRow(
    val label: String,
    val icon: ImageVector? = null,
    val value: String? = null,
    val selected: Boolean = false,
    val opensMenu: Boolean = false,
    val detail: String? = null,
    val toggle: Boolean = false,
)

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val TV_TEXT = 0xFFF4F4FA.toInt()
private const val PHONE_TEXT = 0xFFF6F7FA.toInt()
private const val TV_MUTED = 0xFFB6BACD.toInt()
private const val PHONE_MUTED = 0xFFBBC1CF.toInt()
private const val TV_MINT = 0xFF50E3C2.toInt()
private const val PHONE_MINT = 0xFF46E8C5.toInt()
private const val ICON_MINT = 0xFF31F5C8.toInt()
private val menuEntrance = PathInterpolator(.333f, .667f, .667f, 1f)

/** ListView adds selector padding to every row. Keep the inset visual only, and
 * remove the outline when focus moves to the header or the footer. */
internal fun AbsListView.playerSelector(drawable: Drawable, inset: Int = 0, tv: Boolean = true) {
    selector = object : InsetDrawable(drawable, 0, inset, 0, inset) {
        override fun getPadding(padding: Rect): Boolean {
            padding.setEmpty()
            return false
        }

        override fun draw(canvas: Canvas) {
            if (!tv || this@playerSelector.hasFocus()) super.draw(canvas)
        }
    }
    setDrawSelectorOnTop(tv)
}

private class MenuAppearance(context: Context, val tv: Boolean) {
    val context = ContextThemeWrapper(context, R.style.TvPlaybackMenuTheme)
    private val density = context.resources.displayMetrics.density
    val text = if (tv) TV_TEXT else PHONE_TEXT
    val muted = if (tv) TV_MUTED else PHONE_MUTED
    val accent = if (tv) TV_MINT else PHONE_MINT
    val gutter = if (tv) 18 else 12
    private val icons = mutableMapOf<Pair<ImageVector, Int>, Bitmap>()

    fun dp(value: Int) = (value * density).roundToInt()

    fun surface(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    fun buttonBackground(color: Int, radius: Int, inset: Int = 0) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), InsetDrawable(surface(0xFF343441.toInt(), radius).apply {
            setStroke(dp(2), TV_TEXT)
        }, dp(inset)))
        addState(intArrayOf(android.R.attr.state_pressed), InsetDrawable(surface(0x27FFFFFF, radius), dp(inset)))
        addState(intArrayOf(), InsetDrawable(surface(color, radius), dp(inset)))
    }

    fun label(size: Float, color: Int = text, medium: Boolean = false) = TextView(context).apply {
        setTextColor(color)
        textSize = size
        includeFontPadding = false
        if (medium) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun icon() = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun bind(view: ImageView, vector: ImageVector?, color: Int) {
        view.setImageBitmap(vector?.let {
            icons.getOrPut(it to color) {
                val size = dp(24)
                Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
                    bitmap.density = context.resources.displayMetrics.densityDpi
                    val canvas = Canvas(bitmap)
                    canvas.scale(size / it.viewportWidth, size / it.viewportHeight)
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
                    for (node in it.root) if (node is VectorPath) {
                        val path = PathParser().addPathNodes(node.pathData).toPath()
                        path.fillType = node.pathFillType
                        canvas.drawPath(path.asAndroidPath(), paint)
                    }
                }
            }
        })
        view.scaleX = if (vector?.autoMirror == true && view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
    }
}

private class MenuSwitch(private val appearance: MenuAppearance) : View(appearance.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var checked = false
        set(value) {
            field = value
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val radius = height / 2f
        paint.color = if (checked) appearance.accent else 0x3BFFFFFF
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, paint)
        paint.color = if (checked) 0xFF112323.toInt() else 0xEBFFFFFF.toInt()
        val thumbX = if (checked == (layoutDirection != LAYOUT_DIRECTION_RTL)) width - radius else radius
        canvas.drawCircle(thumbX, radius, radius - appearance.dp(3), paint)
    }
}

private data class MenuRowViews(
    val icon: ImageView,
    val label: TextView,
    val detail: TextView,
    val value: TextView,
    val mark: ImageView,
    val toggle: MenuSwitch,
)

private class PlaybackMenuAdapter(
    private val appearance: MenuAppearance,
    private val rows: List<PlaybackMenuRow>,
    private val toggleRows: Boolean,
) : ArrayAdapter<String>(appearance.context, android.R.layout.simple_list_item_1, rows.map { it.label }) {
    private val checked = BooleanArray(rows.size) { rows[it].selected }
    private val tv = appearance.tv
    private fun dp(value: Int) = appearance.dp(value)

    fun isToggle(position: Int) = rows[position].toggle || toggleRows && !rows[position].opensMenu

    fun toggle(position: Int): Boolean {
        checked[position] = !checked[position]
        notifyDataSetChanged()
        return checked[position]
    }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView as? LinearLayout ?: newRow()
        val views = view.tag as MenuRowViews
        val row = rows[position]
        val active = checked[position]
        val toggle = isToggle(position)
        val drawSwitch = toggle && (!tv || row.toggle)
        val selected = active && !toggle
        val showCheck = selected || toggle && !drawSwitch
        val mark = when {
            drawSwitch -> null
            toggle -> if (active) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank
            selected && (!tv || row.value == null) -> Icons.Outlined.Check
            row.opensMenu -> Icons.AutoMirrored.Outlined.KeyboardArrowRight
            else -> null
        }

        view.background = InsetDrawable(
            appearance.surface(when {
                selected && !tv -> 0xFF223A3C.toInt()
                selected || tv && active && !drawSwitch -> 0xFF232332.toInt()
                else -> Color.TRANSPARENT
            }, 12), 0, dp(if (tv) 3 else 0), 0, dp(if (tv) 3 else 0),
        )
        view.setPaddingRelative(dp(if (tv) 18 else if (row.icon != null) 13 else 17), dp(5),
            dp(if (tv) 18 else 16), dp(5))
        views.icon.visibility = if (row.icon != null) View.VISIBLE else View.GONE
        appearance.bind(views.icon, row.icon, if (active) ICON_MINT else TV_MUTED)
        views.label.text = row.label
        views.label.setTextColor(if (selected && !tv) PHONE_MINT else appearance.text)
        views.detail.text = row.detail
        views.detail.visibility = if (row.detail != null) View.VISIBLE else View.GONE
        views.value.text = row.value
        views.value.setTextColor(if (selected) appearance.accent else appearance.muted)
        views.value.visibility = if (row.value != null && !drawSwitch) View.VISIBLE else View.GONE
        views.mark.visibility = if (mark != null) View.VISIBLE else View.GONE
        views.mark.updateLayoutParams<LinearLayout.LayoutParams> {
            marginStart = dp(if (row.value != null) if (tv && row.opensMenu) -3 else 8 else 0)
        }
        appearance.bind(views.mark, mark, when {
            showCheck && active && tv -> TV_MINT
            showCheck && active -> ICON_MINT
            else -> TV_MUTED
        })
        views.toggle.visibility = if (drawSwitch) View.VISIBLE else View.GONE
        views.toggle.checked = active
        ViewCompat.setStateDescription(view, when {
            toggle -> appText(if (active) R.string.player_enabled else R.string.player_disabled)
            selected -> appText(R.string.player_selected)
            else -> null
        })
        return view
    }

    private fun newRow() = LinearLayout(appearance.context).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(if (tv) 52 else 48)
        val views = MenuRowViews(
            appearance.icon(),
            appearance.label(if (tv) 17f else 16f, medium = true),
            appearance.label(13f, appearance.muted),
            appearance.label(14f, appearance.muted),
            appearance.icon(),
            MenuSwitch(appearance),
        )
        addView(views.icon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(if (tv) 15 else 12) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(views.label.apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
            addView(views.detail.apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(views.value.apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxWidth = dp(if (tv) 100 else 104)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(8) })
        addView(views.mark, LinearLayout.LayoutParams(dp(24), dp(24)))
        addView(views.toggle, LinearLayout.LayoutParams(dp(if (tv) 40 else 42), dp(if (tv) 22 else 24)))
        tag = views
    }
}

private class PlaybackMenuSurface(
    appearance: MenuAppearance,
    private val close: () -> Unit,
) : FrameLayout(appearance.context) {
    private val swipeEnabled = !appearance.tv
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val dismissDistance = appearance.dp(56)
    private var startX = 0f
    private var startY = 0f

    init {
        id = R.id.playback_menu_sheet
        background = appearance.surface(0xFA141822.toInt(), 22)
        foreground = appearance.surface(Color.TRANSPARENT, 22).apply {
            setStroke(appearance.dp(1), if (appearance.tv) 0x1CFFFFFF else 0x1AFFFFFF)
        }
        clipToOutline = true
        isClickable = true
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (swipeEnabled && event.pointerCount == 1) when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - startX
                if (dx > touchSlop && dx > abs(event.y - startY)) return true
            }
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (swipeEnabled && event.pointerCount == 1 && event.actionMasked == MotionEvent.ACTION_UP &&
            event.x - startX > dismissDistance && event.x - startX > abs(event.y - startY)
        ) {
            close()
            return true
        }
        return super.onTouchEvent(event)
    }
}

/** Uses a native list so touch, remote and accessibility share selection and scrolling. */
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
    val style = MenuAppearance(context, tv)
    val themed = style.context
    fun dp(value: Int) = style.dp(value)
    val motionEnabled = ValueAnimator.areAnimatorsEnabled()
    val adapter = PlaybackMenuAdapter(style, rows, toggleRows)
    val dialog = AlertDialog.Builder(context, R.style.TvPlaybackMenuTheme).setAdapter(adapter, null).create()
    dialog.create()
    dialog.setCanceledOnTouchOutside(false)
    val close = dialog::dismiss
    val list = dialog.listView
    (list.parent as? ViewGroup)?.removeView(list)

    fun headerButton(icon: ImageVector, label: Int, action: () -> Unit) = style.icon().apply {
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = appText(label)
        isFocusable = true
        background = style.buttonBackground(if (tv) 0x14FFFFFF else 0x13FFFFFF, 18, inset = 6)
        style.bind(this, icon, TV_TEXT)
        setOnClickListener { action() }
    }

    val backButton = if (nested) headerButton(Icons.AutoMirrored.Outlined.ArrowBack, R.string.player_back, back) else null
    val closeButton = if (nested) null else headerButton(Icons.Outlined.Close, R.string.player_close, close)
    val headerControl = checkNotNull(backButton ?: closeButton)
    val body = LinearLayout(themed).apply {
        orientation = LinearLayout.VERTICAL
        addView(FrameLayout(themed).apply {
            minimumHeight = dp(if (tv) 58 else 59)
            addView(LinearLayout(themed).apply {
                orientation = LinearLayout.VERTICAL
                if (tv && subtitle != null) setPadding(0, 0, 0, dp(7))
                addView(style.label(if (tv) 22f else 21f, medium = tv).apply {
                    text = title
                    if (!tv) typeface = Typeface.DEFAULT_BOLD
                    ViewCompat.setAccessibilityHeading(this, true)
                }, LinearLayout.LayoutParams(MATCH, WRAP).apply {
                    marginStart = dp(if (nested) if (tv) 44 else 43 else 0)
                    marginEnd = if (nested) 0 else dp(if (tv) 36 else 34)
                })
                if (tv && subtitle != null) addView(style.label(14f, TV_MUTED).apply {
                    text = subtitle
                    maxWidth = dp(315)
                }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
            }, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP).apply {
                marginStart = dp(if (tv) 20 else 22)
                marginEnd = dp(if (tv) 20 else 22)
                topMargin = dp(if (tv) 12 else 17)
            })
            backButton?.let {
                addView(it, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.START).apply {
                    marginStart = dp(if (tv) 7 else 8)
                    topMargin = dp(if (tv) 1 else 6)
                })
            }
            closeButton?.let {
                addView(it, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.END).apply {
                    marginEnd = dp(if (tv) 6 else 8)
                    topMargin = dp(if (tv) 1 else 6)
                })
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP))
        addView(View(themed).apply { setBackgroundColor(if (tv) 0x1AFFFFFF else 0x1CFFFFFF) },
            LinearLayout.LayoutParams(MATCH, dp(1)).apply {
                marginStart = dp(20)
                marginEnd = dp(20)
            })
        if (!tv && subtitle != null) addView(style.label(if (rows.isEmpty()) 16f else 14f, style.muted).apply {
            text = subtitle
            if (rows.isNotEmpty()) maxWidth = dp(280)
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply {
            marginStart = dp(22)
            marginEnd = dp(22)
            topMargin = dp(if (rows.isEmpty()) 25 else 12)
        })
    }

    val appearanceButton = appearanceAction?.let { (label, action) ->
        LinearLayout(themed).apply {
            id = R.id.playback_menu_appearance
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPaddingRelative(dp(16), 0, dp(if (tv) 16 else 18), 0)
            isFocusable = true
            background = style.buttonBackground(if (tv) 0xFF232332.toInt() else 0x12FFFFFF, if (tv) 12 else 13)
            addView(style.label(if (tv) 17f else 16f, medium = true).apply {
                text = label
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            if (!tv) addView(style.icon().apply {
                style.bind(this, Icons.AutoMirrored.Outlined.KeyboardArrowRight, TV_MUTED)
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            contentDescription = label
            setOnClickListener { action() }
        }
    }
    val creditsButton = onCredits?.let { action ->
        style.label(14f, style.muted, medium = !tv).apply {
            text = "SkipDB · ODbL"
            gravity = Gravity.CENTER
            setPaddingRelative(dp(if (tv) 22 else 12), 0, dp(if (tv) 22 else 12), 0)
            isFocusable = true
            background = style.buttonBackground(if (tv) 0xFF2E2E3A.toInt() else Color.TRANSPARENT, 24)
            setOnClickListener { action() }
        }
    }
    val footer = appearanceButton ?: creditsButton
    val phoneEmpty = !tv && rows.isEmpty()
    val phoneScrollbarInset = if (tv) 0 else 6
    list.apply {
        divider = null
        dividerHeight = 0
        setPaddingRelative(0, 0, dp(phoneScrollbarInset), 0)
        clipToPadding = !tv
        isVerticalScrollBarEnabled = !tv
        isScrollbarFadingEnabled = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        scrollBarSize = dp(3)
        if (!tv && Build.VERSION.SDK_INT >= 29) {
            verticalScrollbarThumbDrawable = style.surface(0x47FFFFFF, 2)
        }
        playerSelector(style.surface(if (tv) 0x17FFFFFF else 0x11FFFFFF, 12).apply {
            if (tv) setStroke(dp(2), TV_TEXT)
        }, inset = if (tv) dp(3) else 0, tv = tv)
        setOnItemClickListener { _, _, index, _ ->
            if (adapter.isToggle(index)) {
                choose(index, adapter.toggle(index))
            } else {
                choose(index, true)
                if (!rows[index].opensMenu) close()
            }
        }
        visibility = if (phoneEmpty) View.GONE else View.VISIBLE
        isFocusable = rows.isNotEmpty()
    }

    body.addView(list, LinearLayout.LayoutParams(MATCH, 0, 1f).apply {
        marginStart = dp(style.gutter)
        marginEnd = dp(style.gutter - phoneScrollbarInset)
        topMargin = dp(if (tv) 6 else if (subtitle != null) 13 else 8)
        if (footer == null) bottomMargin = dp(if (tv) 10 else 12)
    })
    if (appearanceButton != null) body.addView(appearanceButton, LinearLayout.LayoutParams(MATCH, WRAP).apply {
        marginStart = dp(if (tv) 20 else 16)
        marginEnd = marginStart
        topMargin = dp(if (phoneEmpty && subtitle != null) 25 else 8)
        bottomMargin = dp(if (tv) 16 else 12)
    })
    if (creditsButton != null) body.addView(creditsButton, LinearLayout.LayoutParams(WRAP, dp(48)).apply {
        gravity = if (tv) Gravity.END else Gravity.START
        marginStart = dp(12)
        marginEnd = dp(34)
        bottomMargin = dp(if (tv) 14 else 5)
    })

    val sheet = PlaybackMenuSurface(style, close).apply {
        addView(body, FrameLayout.LayoutParams(MATCH, MATCH))
    }
    val sample = preview?.createView(themed, tv)
    val content = FrameLayout(themed).apply {
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val scrim = View(themed).apply {
            setBackgroundColor(if (tv) 0x52080910 else 0x5705080F)
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnClickListener { close() }
        }
        addView(scrim, FrameLayout.LayoutParams(MATCH, MATCH))
        sample?.let { addView(it, FrameLayout.LayoutParams(0, MATCH, Gravity.LEFT)) }
        addView(sheet, FrameLayout.LayoutParams(WRAP, MATCH, Gravity.RIGHT))
    }
    dialog.setContentView(content)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        clearFlags(LayoutParams.FLAG_DIM_BEHIND)
        WindowCompat.setDecorFitsSystemWindows(this, false)
        if (Build.VERSION.SDK_INT >= 30) {
            attributes = attributes.apply {
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        setLayout(MATCH, MATCH)
        setWindowAnimations(if (motionEnabled) R.style.PlaybackMenuWindowMotion else 0)
        WindowCompat.getInsetsController(this, decorView).hide(WindowInsetsCompat.Type.systemBars())
    }

    val horizontalMargin = 12
    val verticalMargin = if (tv) 10 else 12
    val maxWidth = if (tv) 374 else 430
    val widthRatio = if (tv) .39f else .493f
    fun resizePanel(width: Int, insets: WindowInsetsCompat?) {
        val cutout = insets?.getInsets(WindowInsetsCompat.Type.displayCutout())
        val left = cutout?.left ?: 0
        val right = cutout?.right ?: 0
        val top = cutout?.top ?: 0
        val bottom = cutout?.bottom ?: 0
        val available = (width - left - right - dp(horizontalMargin * 2)).coerceAtLeast(1)
        val panelWidth = (width * widthRatio).roundToInt()
            .coerceIn(dp(320), dp(maxWidth)).coerceAtMost(available)
        sheet.updateLayoutParams<FrameLayout.LayoutParams> {
            this.width = panelWidth
            setMargins(0, dp(verticalMargin) + top, dp(horizontalMargin) + right, dp(verticalMargin) + bottom)
        }
        sample?.updateLayoutParams<FrameLayout.LayoutParams> {
            this.width = (width - panelWidth - right - if (tv) 0 else dp(horizontalMargin)).coerceAtLeast(0)
            leftMargin = left
            this.width = (this.width - left).coerceAtLeast(0)
        }
        sample?.visibility = if (width - panelWidth - left - right >= dp(180)) View.VISIBLE else View.GONE
    }
    resizePanel(dp(context.resources.configuration.screenWidthDp), null)
    ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
        if (content.width > 0) resizePanel(content.width, insets)
        insets
    }
    content.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left != oldRight - oldLeft) resizePanel(right - left, ViewCompat.getRootWindowInsets(content))
    }
    if (animate && motionEnabled) {
        sheet.alpha = .9f
        sheet.translationX = dp(16).toFloat()
        sheet.animate().alpha(1f).translationX(0f).setInterpolator(menuEntrance).setDuration(180L).start()
    }

    var lastFocus = if (rows.isEmpty()) 0 else selection.coerceIn(rows.indices)
    fun focusList(index: Int = lastFocus) {
        if (rows.isNotEmpty()) {
            list.requestFocus()
            list.setSelection(index.coerceIn(rows.indices))
        }
    }
    dialog.setOnKeyListener { _, keyCode, event ->
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) back()
            return@setOnKeyListener true
        }
        if (!tv || event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
        when {
            list.hasFocus() && keyCode == KeyEvent.KEYCODE_DPAD_UP && list.selectedItemPosition <= 0 -> {
                lastFocus = 0
                headerControl.requestFocus()
            }
            list.hasFocus() && keyCode == KeyEvent.KEYCODE_DPAD_DOWN && list.selectedItemPosition == rows.lastIndex && footer != null -> {
                lastFocus = rows.lastIndex
                footer.requestFocus()
            }
            list.hasFocus() && keyCode == KeyEvent.KEYCODE_DPAD_LEFT && backButton != null -> {
                lastFocus = list.selectedItemPosition
                backButton.requestFocus()
            }
            list.hasFocus() && keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && (appearanceButton != null || closeButton != null) -> {
                lastFocus = list.selectedItemPosition
                (appearanceButton ?: closeButton)?.requestFocus() == true
            }
            footer?.hasFocus() == true && keyCode == KeyEvent.KEYCODE_DPAD_UP -> {
                if (rows.isEmpty()) headerControl.requestFocus() else focusList(lastFocus)
                true
            }
            headerControl.hasFocus() && keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> {
                if (rows.isEmpty()) footer?.requestFocus() else focusList()
                true
            }
            else -> false
        }
    }
    if (tv) list.post {
        when {
            appearanceButton != null && (focusAppearance || rows.isEmpty()) -> appearanceButton.requestFocus()
            rows.isNotEmpty() -> focusList()
            else -> headerControl.requestFocus()
        }
    } else if (rows.isNotEmpty() && selection >= 4) {
        list.setSelectionFromTop(selection.coerceIn(rows.indices), dp(48))
    }
    return dialog
}

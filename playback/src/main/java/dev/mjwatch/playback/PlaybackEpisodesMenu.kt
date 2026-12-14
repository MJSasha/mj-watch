package dev.mjwatch.playback

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.net.Uri
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import dev.mjwatch.core.appText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal data class PlaybackEpisodeSeason(
    val label: String,
    val rows: List<PlaybackEpisodeMenuItem>,
)

internal data class PlaybackEpisodeMenuItem(
    val index: Int,
    val title: String,
    val number: Int?,
    val artwork: String?,
    val current: Boolean,
    val progress: Float = 0f,
    val filename: String? = null,
)

private const val EPISODE_PANEL = 0xFF161622.toInt()
private const val EPISODE_ARTWORK = 0xFF161B24.toInt()
private const val EPISODE_MUTED = 0xFFBDC7D3.toInt()
private const val EPISODE_MINT = 0xFF31F5C8.toInt()
private const val SEASON_SELECTED = 0xFF06543F.toInt()
private const val SEASON_UNSELECTED = 0xFF21212E.toInt()

/** The episode shelf keeps season selection inside the same player window. */
internal fun createPlaybackEpisodesMenu(
    context: Context,
    title: String,
    tv: Boolean,
    seasons: List<PlaybackEpisodeSeason>,
    initialSeason: Int,
    back: () -> Unit,
    choose: (Int) -> Unit,
    imageLoader: ImageLoader? = null,
): AlertDialog {
    val themed = ContextThemeWrapper(context, R.style.TvPlaybackMenuTheme)
    val configuration = context.resources.configuration
    val portrait = configuration.screenHeightDp > configuration.screenWidthDp
    val shelf = tv || portrait
    val widthDp = configuration.screenWidthDp
    val panelWidthDp = if (shelf) widthDp else (widthDp * .55f).roundToInt().coerceAtMost(490)
    val columns = when {
        tv && widthDp >= 800 -> 4
        tv && widthDp >= 560 -> 3
        else -> 2
    }
    val spacing = if (tv) 16 else 10
    val horizontalPadding = if (tv) 32 else 16
    val tileWidthDp = (panelWidthDp - horizontalPadding * 2 - 12 - (columns - 1) * spacing) / columns
    val decelerate = DecelerateInterpolator()
    val closeId = View.generateViewId()
    val gridId = android.R.id.list
    val artworkScope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    val tabs = mutableListOf<TextView>()
    var seasonIndex = initialSeason
    var rows = seasons[seasonIndex].rows
    var artworkGrid = rows.any { it.artwork != null }

    fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
    fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    fun focusShape(color: Int, radius: Int) = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), shape(color, radius).apply {
            setStroke(dp(2), Color.WHITE)
        })
        addState(intArrayOf(), shape(color, radius))
    }
    fun label(color: Int, size: Float, weight: Int = Typeface.NORMAL) = TextView(themed).apply {
        setTextColor(color)
        textSize = size
        setTypeface(typeface, weight)
    }

    val header = LinearLayout(themed).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(label(Color.WHITE, if (tv) 24f else 22f, Typeface.BOLD).apply {
            text = title
            ViewCompat.setAccessibilityHeading(this, true)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }
    val close = ImageButton(themed).apply {
        id = closeId
        contentDescription = appText(R.string.player_close)
        setImageResource(android.R.drawable.ic_menu_close_clear_cancel)
        imageTintList = ColorStateList.valueOf(Color.WHITE)
        background = focusShape(SEASON_UNSELECTED, 12)
        setOnClickListener { back() }
    }
    header.addView(close, LinearLayout.LayoutParams(dp(48), dp(48)))
    val seasonStrip = LinearLayout(themed).apply {
        gravity = Gravity.CENTER_VERTICAL
    }
    val scrollTabs = HorizontalScrollView(themed).apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(seasonStrip)
        visibility = if (seasons.size > 1) View.VISIBLE else View.GONE
    }

    val grid = GridView(themed).apply {
        id = gridId
        defaultFocusHighlightEnabled = false
        clipToPadding = false
        setPadding(dp(6), dp(6), dp(6), dp(6))
        verticalSpacing = dp(spacing)
        horizontalSpacing = dp(spacing)
        stretchMode = GridView.STRETCH_COLUMN_WIDTH
        isVerticalScrollBarEnabled = false
        setSelector(if (tv) shape(Color.TRANSPARENT, 21).apply {
            setStroke(dp(3), Color.WHITE)
        } else ColorDrawable(Color.TRANSPARENT))
        setDrawSelectorOnTop(tv)
    }
    val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position)
            val recycled = (convertView as? EpisodeMenuTile)?.takeIf { it.artwork == artworkGrid }
            return (recycled ?: EpisodeMenuTile(themed, artworkGrid, tv, artworkScope)).apply {
                layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                bind(item, imageLoader, dp(tileWidthDp))
            }
        }
    }
    grid.adapter = adapter

    val panel = LinearLayout(themed).apply {
        id = R.id.playback_menu_sheet
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = false
        defaultFocusHighlightEnabled = false
        setBackgroundColor(EPISODE_PANEL)
        setPadding(dp(horizontalPadding), dp(10), dp(horizontalPadding), dp(12))
        addView(header)
        addView(scrollTabs, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(4)
        })
        addView(grid, LinearLayout.LayoutParams(-1, 0))
    }

    fun gridStart() = rows.indexOfFirst { it.current }.coerceAtLeast(0)
    fun updateSeason(index: Int) {
        val changed = index != seasonIndex
        if (changed) {
            grid.adapter = null
            seasonIndex = index
            rows = seasons[index].rows
            artworkGrid = rows.any { it.artwork != null }
        }
        grid.numColumns = if (artworkGrid) columns else 1
        if (changed) grid.adapter = adapter
        val rowDp = if (artworkGrid) (tileWidthDp / 1.25f).roundToInt() else (74 * configuration.fontScale.coerceAtLeast(1f)).roundToInt()
        val maxHeight = (configuration.screenHeightDp * if (shelf) .57f else .64f).roundToInt()
        val requestedHeight = if (shelf && artworkGrid && tv) rowDp else {
            val rowCount = (rows.size + grid.numColumns - 1) / grid.numColumns
            rowCount * rowDp + (rowCount - 1).coerceAtLeast(0) * spacing
        }
        grid.updateLayoutParams<LinearLayout.LayoutParams> {
            height = dp(if (shelf) requestedHeight.coerceAtMost(maxHeight) + 12 else 0)
            weight = if (shelf) 0f else 1f
        }
        tabs.forEachIndexed { tabIndex, tab ->
            tab.isSelected = tabIndex == index
            tab.setTextColor(if (tab.isSelected) EPISODE_MINT else EPISODE_MUTED)
            tab.background = focusShape(if (tab.isSelected) SEASON_SELECTED else SEASON_UNSELECTED, 40)
        }
        if (tv) grid.setSelection(gridStart())
        else if (gridStart() > 0) grid.post {
            grid.smoothScrollToPositionFromTop(gridStart(), 0, 0)
        }
        if (changed && ValueAnimator.areAnimatorsEnabled()) {
            grid.animate().cancel()
            grid.alpha = .64f
            grid.animate().alpha(1f).setDuration(160).setInterpolator(decelerate).start()
        }
    }

    if (seasons.size > 1) seasons.forEachIndexed { index, season ->
        val tab = label(EPISODE_MUTED, 14f, Typeface.BOLD).apply {
            id = View.generateViewId()
            text = season.label
            minimumHeight = dp(48)
            setPadding(dp(14), 0, dp(14), 0)
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            nextFocusDownId = gridId
            setOnClickListener { updateSeason(index) }
            setOnFocusChangeListener { _, focused -> if (tv && focused) updateSeason(index) }
            setOnKeyListener { _, keyCode, event ->
                if (keyCode != KeyEvent.KEYCODE_DPAD_DOWN) false
                else {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        grid.requestFocus()
                        grid.setSelection(gridStart())
                    }
                    true
                }
            }
        }
        tabs += tab
        seasonStrip.addView(tab, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
    }
    tabs.forEachIndexed { index, tab ->
        tab.nextFocusLeftId = tabs.getOrNull(index - 1)?.id ?: tab.id
        tab.nextFocusRightId = tabs.getOrNull(index + 1)?.id ?: closeId
    }
    close.setOnKeyListener { _, keyCode, event ->
        if (!tv || keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_DOWN) false
        else {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) tabs.getOrNull(seasonIndex)?.requestFocus()
                else {
                    grid.requestFocus()
                    grid.setSelection(gridStart())
                }
            }
            true
        }
    }
    // Align short seasons next to the title. On narrow phones give the strip its own row.
    if (panelWidthDp >= 312 && seasons.size > 1) {
        panel.removeView(scrollTabs)
        header.addView(scrollTabs, 1, LinearLayout.LayoutParams(0, -2, 2f).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        })
        header.getChildAt(0).layoutParams = LinearLayout.LayoutParams(-2, -2)
    }

    updateSeason(initialSeason)
    val dialog = AlertDialog.Builder(context, R.style.TvPlaybackMenuTheme).create()
    dialog.create()
    val page = FrameLayout(themed).apply {
        setBackgroundColor(0x62090910)
        isFocusable = false
        setOnClickListener { back() }
        addView(panel, FrameLayout.LayoutParams(
            if (shelf) -1 else dp(panelWidthDp),
            if (shelf) -2 else -1,
            if (shelf) Gravity.BOTTOM else Gravity.END,
        ))
    }
    page.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) = Unit
        override fun onViewDetachedFromWindow(view: View) { artworkScope.cancel() }
    })
    dialog.setContentView(page)
    dialog.setCanceledOnTouchOutside(false)
    val motionEnabled = ValueAnimator.areAnimatorsEnabled()
    if (motionEnabled) {
        panel.alpha = .75f
        if (shelf) panel.translationY = dp(16).toFloat()
        else panel.translationX = dp(16).toFloat()
    }
    dialog.setOnShowListener {
        if (motionEnabled) {
            panel.animate().alpha(1f).translationX(0f).translationY(0f)
                .setDuration(200).setInterpolator(decelerate).start()
        }
        if (tv) grid.post {
            if (dialog.isShowing) {
                grid.requestFocus()
                grid.setSelection(gridStart())
            }
        }
    }
    grid.setOnItemClickListener { _, _, position, _ ->
        choose(rows[position].index)
        dialog.dismiss()
    }
    grid.setOnKeyListener { _, keyCode, event ->
        val firstRow = grid.selectedItemPosition < grid.numColumns
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP && firstRow && grid.firstVisiblePosition == 0) {
            if (event.action == KeyEvent.ACTION_DOWN) (tabs.getOrNull(seasonIndex) ?: close).requestFocus()
            true
        } else false
    }
    dialog.setOnKeyListener { _, keyCode, event ->
        if (keyCode != KeyEvent.KEYCODE_BACK) false
        else {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) back()
            true
        }
    }
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        WindowCompat.setDecorFitsSystemWindows(this, false)
        if (Build.VERSION.SDK_INT >= 30) {
            attributes = attributes.apply {
                setFitInsetsTypes(0)
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        setLayout(-1, -1)
        setWindowAnimations(if (ValueAnimator.areAnimatorsEnabled()) R.style.PlaybackMenuWindowMotion else 0)
        WindowCompat.getInsetsController(this, decorView).hide(WindowInsetsCompat.Type.systemBars())
    }
    ViewCompat.setOnApplyWindowInsetsListener(page) { _, insets ->
        val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
        panel.setPadding(
            dp(horizontalPadding) + if (shelf) cutout.left else 0,
            dp(10) + if (shelf) 0 else cutout.top,
            dp(horizontalPadding) + cutout.right,
            dp(12) + cutout.bottom,
        )
        insets
    }
    if (tv) {
        grid.requestFocus()
        grid.setSelection(gridStart())
    }
    return dialog
}

private class EpisodeMenuTile(
    context: Context,
    val artwork: Boolean,
    private val tv: Boolean,
    private val artworkScope: CoroutineScope,
) : FrameLayout(context) {
    private val content = object : FrameLayout(context) {
        private val rounded = Path()

        override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
            super.onSizeChanged(width, height, oldWidth, oldHeight)
            val radius = dp(16).toFloat()
            rounded.reset()
            rounded.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), radius, radius, Path.Direction.CW)
        }

        override fun dispatchDraw(canvas: Canvas) {
            val save = canvas.save()
            canvas.clipPath(rounded)
            super.dispatchDraw(canvas)
            canvas.restoreToCount(save)
        }
    }
    private val poster = ImageView(context)
    private val badge = TextView(context)
    private val caption = TextView(context)
    private val filename = TextView(context)
    private val current = TextView(context)
    private val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal)
    private var currentEpisode = false
    private var artworkUri: String? = null
    private var artworkRequest: Job? = null

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    init {
        val focusClearance = if (tv) dp(5) else 0
        setPadding(focusClearance, focusClearance, focusClearance, focusClearance)
        content.background = shape(if (artwork) EPISODE_ARTWORK else EPISODE_PANEL, 16)
        addView(content, LayoutParams(-1, -1))
        minimumHeight = dp(58)
        isFocusable = false
        if (artwork) {
            poster.scaleType = ImageView.ScaleType.CENTER_CROP
            poster.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            content.addView(poster, LayoutParams(-1, -1))
            badge.apply {
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                setTextColor(Color.WHITE)
                background = shape(0xCC161B24.toInt(), 30)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        val details = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(if (artwork) 30 else 8), dp(12), dp(if (artwork) 12 else 8))
            if (artwork) background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, 0xA8161B24.toInt(), 0xE5161B24.toInt()),
            )
            caption.apply {
                setTypeface(typeface, Typeface.BOLD)
                textSize = 16f
                setTextColor(Color.WHITE)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            addView(caption)
            if (!artwork) addView(filename.apply {
                textSize = 13f
                setTextColor(EPISODE_MUTED)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            current.apply {
                textSize = 13f
                setTextColor(EPISODE_MINT)
            }
            addView(current)
            if (artwork) {
                progress.max = 1000
                progress.progressTintList = ColorStateList.valueOf(EPISODE_MINT)
                progress.progressBackgroundTintList = ColorStateList.valueOf(0x55FFFFFF)
                progress.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                addView(progress, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(4) })
            }
        }
        content.addView(details, LayoutParams(-1, -2, Gravity.BOTTOM))
        if (artwork) content.addView(badge, LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            marginStart = dp(10)
            topMargin = dp(10)
        })
    }

    fun bind(item: PlaybackEpisodeMenuItem, imageLoader: ImageLoader?, imageWidth: Int) {
        currentEpisode = item.current
        caption.text = item.title
        if (artwork) {
            if (artworkUri != item.artwork) loadArtwork(item.artwork, imageLoader, imageWidth)
            badge.visibility = if (item.number == null) View.GONE else View.VISIBLE
            badge.text = item.number?.toString()?.padStart(2, '0')
            progress.visibility = if (item.current && item.progress > 0f) View.VISIBLE else View.GONE
            progress.progress = (item.progress.coerceIn(0f, 1f) * 1000).roundToInt()
        } else {
            content.background = shape(if (item.current) SEASON_UNSELECTED else EPISODE_PANEL, 16)
            val path = item.filename?.takeUnless { it.isBlank() || it == item.title }
            filename.text = path
            filename.visibility = if (path == null) View.GONE else View.VISIBLE
        }
        current.visibility = if (item.current) View.VISIBLE else View.GONE
        current.text = appText(R.string.player_currently_playing)
        contentDescription = listOfNotNull(
            item.number?.let { appText(R.string.player_episode, it) },
            item.title,
            item.filename?.takeIf { !artwork },
            current.text.takeIf { item.current },
        ).distinct().joinToString(". ")
    }

    private fun loadArtwork(uri: String?, loader: ImageLoader?, imageWidth: Int) {
        artworkRequest?.cancel()
        artworkUri = uri
        poster.setImageDrawable(null)
        if (uri == null) return
        if (uri.startsWith("android.resource://${context.packageName}/")) {
            poster.setImageURI(Uri.parse(uri))
            return
        }
        if (loader == null) return
        // GridView measures and detaches a spare first child before laying out its rows.
        // Supply the tile size so decoding doesn't depend on that recycled view's layout.
        val width = imageWidth.coerceAtLeast(1)
        artworkRequest = artworkScope.launch {
            val request = ImageRequest.Builder(context.applicationContext)
                .data(uri)
                .size(width, (width / 1.25f).roundToInt().coerceAtLeast(1))
                .build()
            val result = loader.execute(request)
            if (result is SuccessResult && uri == artworkUri) poster.setImageDrawable(result.drawable)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = View.MeasureSpec.getSize(widthMeasureSpec)
        val heightSpec = if (artwork && width > 0) {
            View.MeasureSpec.makeMeasureSpec((width / 1.25f).roundToInt(), View.MeasureSpec.EXACTLY)
        } else {
            val rowHeight = dp((74 * resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt())
            View.MeasureSpec.makeMeasureSpec(rowHeight, View.MeasureSpec.EXACTLY)
        }
        super.onMeasure(widthMeasureSpec, heightSpec)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isSelected = currentEpisode
    }
}

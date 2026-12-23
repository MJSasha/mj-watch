package dev.mjwatch.playback

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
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
import android.widget.AdapterView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updateLayoutParams
import coil.ImageLoader
import coil.dispose
import coil.load
import dev.mjwatch.core.appText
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

private const val PANEL = 0xFA141822.toInt()
private const val TEXT = 0xFFF6F7FA.toInt()
private const val PHONE_MUTED = 0xFFBBC1CF.toInt()
private const val PHONE_ACCENT = 0xFF46E8C5.toInt()
private const val TV_MUTED = 0xFFBDC7D3.toInt()
private const val TV_ACCENT = 0xFF31F5C8.toInt()
private const val TV_LIST_TEXT = 0xFFF4F4FA.toInt()
private const val TV_LIST_MUTED = 0xFFB6BACD.toInt()
private const val TV_LIST_ACCENT = 0xFF50E3C2.toInt()
private const val ARTWORK = 0xFF161B24.toInt()

/** Keeps the season picker inside the player and opens the current episode in its season. */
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
    val dialog = AlertDialog.Builder(context, R.style.TvPlaybackMenuTheme).create()
    dialog.create()
    fun dp(value: Int) = themed.episodeDp(value)
    val configuration = context.resources.configuration
    val phoneWidth = minOf(430, configuration.screenWidthDp - 24).coerceAtLeast(0)
    val fontScale = configuration.fontScale.coerceAtLeast(1f)
    val listRowHeight = dp(((if (tv) 74 else 96) * fontScale).roundToInt())
    val motionEnabled = ValueAnimator.areAnimatorsEnabled()
    var seasonIndex = initialSeason
    var rows = seasons[seasonIndex].rows
    var useCarousel = tv && rows.any { it.artwork != null }
    var episodePosition = rows.currentPosition()
    var viewportWidth = dp(configuration.screenWidthDp - 76)
    var cutout = Insets.NONE

    val close = ImageButton(themed).apply {
        tag = "player-episodes-close"
        contentDescription = appText(R.string.player_close)
        defaultFocusHighlightEnabled = false
        isFocusableInTouchMode = tv
        setPadding(0, 0, 0, 0)
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(EpisodeCloseIcon(themed, tv))
        background = if (tv) themed.episodeActionBackground(0xFF21212E.toInt(), 12, focus = true)
        else InsetDrawable(themed.episodeActionBackground(0x13FFFFFF, 18), dp(6))
        setOnClickListener { back() }
    }
    val heading = themed.episodeText(title, if (tv) 24f else 21f, TEXT, Typeface.BOLD).apply {
        ViewCompat.setAccessibilityHeading(this, true)
    }
    val tabs = if (seasons.size > 1) seasons.mapIndexed { index, season ->
        EpisodeSeasonTab(themed, tv).apply {
            tag = "player-season-$index"
            text = season.label
        }
    } else emptyList()
    val tabScroll = HorizontalScrollView(themed).apply {
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        overScrollMode = View.OVER_SCROLL_NEVER
        visibility = if (tabs.isEmpty()) View.GONE else View.VISIBLE
        addView(LinearLayout(themed).apply {
            for ((index, tab) in tabs.withIndex()) {
                addView(tab, LinearLayout.LayoutParams(-2, dp(48)).apply {
                    if (index > 0) marginStart = dp(if (tv) 5 else 2)
                })
            }
        })
    }
    val header = if (tv) LinearLayout(themed).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(32), 0, dp(32), 0)
        if (tabs.isNotEmpty()) {
            addView(heading, LinearLayout.LayoutParams(-2, -2))
            addView(tabScroll, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                marginStart = dp(6)
                marginEnd = dp(8)
            })
        } else {
            addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        }
        addView(close, LinearLayout.LayoutParams(dp(48), dp(48)))
    } else FrameLayout(themed).apply {
        addView(heading, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL).apply {
            marginStart = dp(22)
            marginEnd = dp(64)
        })
        addView(close, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply {
            marginEnd = dp(8)
        })
    }
    val panel = LinearLayout(themed).apply {
        id = R.id.playback_menu_sheet
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = false
        defaultFocusHighlightEnabled = false
        background = themed.episodeShape(PANEL, 22).apply {
            if (tv) {
                val top = dp(22).toFloat()
                cornerRadii = floatArrayOf(top, top, top, top, 0f, 0f, 0f, 0f)
            } else {
                setStroke(dp(1), 0x1AFFFFFF)
            }
        }
        setPadding(0, if (tv) dp(10) else 0, 0, dp(if (tv) 18 else 12))
        addView(header, LinearLayout.LayoutParams(-1, dp(if (tv) 48 else 59)))
        if (!tv) {
            addView(View(themed).apply { setBackgroundColor(0x1CFFFFFF) },
                LinearLayout.LayoutParams(-1, dp(1)).apply {
                    marginStart = dp(20)
                    marginEnd = dp(20)
                })
            addView(tabScroll, LinearLayout.LayoutParams(-1, dp(48)).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
                topMargin = dp(8)
            })
        }
    }
    val page = FrameLayout(themed).apply {
        setBackgroundColor(if (tv) 0x61090910 else 0x5705080F)
        isFocusable = false
        setOnClickListener { back() }
        addView(panel, FrameLayout.LayoutParams(
            if (tv) -1 else dp(phoneWidth),
            if (tv) -2 else -1,
            if (tv) Gravity.BOTTOM else Gravity.TOP or Gravity.RIGHT,
        ).apply {
            if (!tv) {
                rightMargin = dp(12)
                topMargin = dp(12)
                bottomMargin = dp(12)
            }
        })
    }

    val grid = GridView(themed).apply {
        id = android.R.id.list
        numColumns = 1
        verticalSpacing = dp(if (tv) 6 else 9)
        stretchMode = GridView.STRETCH_COLUMN_WIDTH
        isVerticalScrollBarEnabled = false
        defaultFocusHighlightEnabled = false
        isFocusableInTouchMode = tv
        overScrollMode = View.OVER_SCROLL_NEVER
        playerSelector(if (tv) themed.episodeShape(Color.TRANSPARENT, 22).apply {
            setStroke(dp(2), TV_LIST_TEXT)
        } else ColorDrawable(Color.TRANSPARENT), tv = tv)
    }
    val gridAdapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = getItem(position).index.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val item = getItem(position)
            return ((convertView as? EpisodeListRow) ?: EpisodeListRow(themed, tv)).apply {
                layoutParams = AbsListView.LayoutParams(-1, listRowHeight)
                bind(item, seasons[seasonIndex].label, imageLoader, phoneWidth)
            }
        }
    }
    grid.adapter = gridAdapter
    grid.setOnItemClickListener { _, _, position, _ ->
        val item = rows[position]
        if (item.current) back() else {
            choose(item.index)
            dialog.dismiss()
        }
    }

    val carousel = HorizontalScrollView(themed).apply {
        id = android.R.id.list
        isHorizontalScrollBarEnabled = false
        isFocusable = false
        defaultFocusHighlightEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    val cards = LinearLayout(themed).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    }
    carousel.addView(cards, FrameLayout.LayoutParams(-2, -1))
    var renderedCards = IntRange.EMPTY
    val cardGap = dp(16)
    val ringInset = dp(5)
    var cardWidth = 1
    var cardHeight = 1

    fun renderVisibleCards() {
        if (cards.childCount == 0) return
        val stride = cardWidth + cardGap
        val width = carousel.width.takeIf { it > 0 } ?: viewportWidth
        val first = (carousel.scrollX / stride - 1).coerceAtLeast(0)
        val last = ((carousel.scrollX + width) / stride + 1).coerceAtMost(cards.childCount - 1)
        val nearby = first..last
        for (index in renderedCards) {
            if (index !in nearby) (cards.getChildAt(index) as? EpisodeCard)?.clearArtwork()
        }
        for (index in nearby) (cards.getChildAt(index) as EpisodeCard).render(imageLoader, cardWidth - 2 * ringInset)
        renderedCards = nearby
    }

    fun resizeCards(width: Int) {
        val columns = when {
            width >= dp(724) -> 4
            width >= dp(484) -> 3
            else -> 2
        }
        cardWidth = ((width - (columns - 1) * cardGap) / columns).coerceAtLeast(dp(64))
        val imageHeight = ((cardWidth - 2 * ringInset) * (157f / 199f)).roundToInt()
        cardHeight = imageHeight + 2 * ringInset
        carousel.updateLayoutParams<LinearLayout.LayoutParams> { height = cardHeight }
        for (index in 0 until cards.childCount) {
            cards.getChildAt(index).updateLayoutParams<LinearLayout.LayoutParams> {
                this.width = cardWidth
                height = cardHeight
            }
        }
        carousel.post { renderVisibleCards() }
    }

    carousel.setOnScrollChangeListener { _, _, _, _, _ -> renderVisibleCards() }
    carousel.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
        val available = right - left
        if (available > 0 && available != viewportWidth && available != oldRight - oldLeft) {
            viewportWidth = available
            resizeCards(available)
        }
        renderVisibleCards()
    }

    fun focusEpisodes() {
        if (useCarousel) {
            cards.getChildAt(episodePosition)?.requestFocus()
        } else if (rows.isNotEmpty()) {
            grid.requestFocus()
            grid.setSelection(episodePosition)
        }
    }
    fun focusHeader() {
        (tabs.getOrNull(seasonIndex) ?: close).requestFocus()
    }

    fun setSeason(index: Int) {
        val changed = index != seasonIndex
        if (changed) {
            seasonIndex = index
            rows = seasons[index].rows
            useCarousel = tv && rows.any { it.artwork != null }
            episodePosition = rows.currentPosition()
        }
        tabs.forEachIndexed { position, tab ->
            tab.isSelected = position == index
            val muted = if (tv && !useCarousel) TV_LIST_MUTED else if (tv) TV_MUTED else PHONE_MUTED
            val accent = if (tv && !useCarousel) TV_LIST_ACCENT else if (tv) TV_ACCENT else PHONE_ACCENT
            tab.setTextColor(if (tab.isSelected) accent else muted)
        }
        if (tv) {
            heading.setTextColor(if (useCarousel) Color.WHITE else TV_LIST_TEXT)
            heading.typeface = if (useCarousel) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        val listMargin = dp(if (tv) 38 else 14)
        if (useCarousel) {
            panel.removeView(grid)
            if (carousel.parent == null) {
                panel.addView(carousel, LinearLayout.LayoutParams(-1, 0).apply {
                    leftMargin = listMargin
                    rightMargin = listMargin
                    topMargin = dp(6)
                })
            }
            for (position in renderedCards) (cards.getChildAt(position) as? EpisodeCard)?.clearArtwork()
            renderedCards = IntRange.EMPTY
            cards.removeAllViews()
            carousel.scrollTo(0, 0)
            rows.forEachIndexed { position, item ->
                val card = EpisodeCard(themed, item).apply {
                    setOnFocusChangeListener { _, focused ->
                        if (focused) episodePosition = position
                    }
                    setOnClickListener {
                        if (item.current) back() else {
                            choose(item.index)
                            dialog.dismiss()
                        }
                    }
                    setOnKeyListener { _, code, event ->
                        when (code) {
                            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                                if (event.action == KeyEvent.ACTION_DOWN) {
                                    val neighbor = position + if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                                    cards.getChildAt(neighbor)?.requestFocus()
                                }
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_UP -> {
                                if (event.action == KeyEvent.ACTION_DOWN) focusHeader()
                                true
                            }
                            KeyEvent.KEYCODE_DPAD_DOWN -> true
                            else -> false
                        }
                    }
                }
                cards.addView(card, LinearLayout.LayoutParams(cardWidth, cardHeight).apply {
                    if (position > 0) leftMargin = cardGap
                })
            }
            resizeCards(viewportWidth)
            renderVisibleCards()
        } else {
            if (carousel.parent != null) {
                for (position in renderedCards) (cards.getChildAt(position) as? EpisodeCard)?.clearArtwork()
                renderedCards = IntRange.EMPTY
                cards.removeAllViews()
                panel.removeView(carousel)
            }
            if (grid.parent == null) {
                panel.addView(grid, LinearLayout.LayoutParams(-1, 0).apply {
                    leftMargin = listMargin
                    rightMargin = listMargin
                    topMargin = dp(if (tv) 6 else 8)
                    if (!tv) weight = 1f
                })
            }
            if (tv) {
                val maxRowsHeight = dp((configuration.screenHeightDp * .48f).roundToInt())
                grid.updateLayoutParams<LinearLayout.LayoutParams> {
                    val spacing = dp(6) * (rows.size - 1).coerceAtLeast(0)
                    height = (rows.size * listRowHeight + spacing).coerceAtMost(maxRowsHeight)
                }
            }
            gridAdapter.notifyDataSetChanged()
            grid.setSelection(episodePosition)
        }
    }

    tabs.forEachIndexed { index, tab ->
        tab.setOnClickListener { if (index != seasonIndex) setSeason(index) }
        if (tv) {
            tab.setOnFocusChangeListener { _, focused ->
                if (focused && index != seasonIndex) setSeason(index)
            }
            tab.setOnKeyListener { _, code, event ->
                when (code) {
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_DOWN -> {
                        if (event.action == KeyEvent.ACTION_DOWN) {
                            when (code) {
                                KeyEvent.KEYCODE_DPAD_LEFT -> tabs.getOrNull(index - 1)?.requestFocus()
                                KeyEvent.KEYCODE_DPAD_RIGHT -> (tabs.getOrNull(index + 1) ?: close).requestFocus()
                                KeyEvent.KEYCODE_DPAD_DOWN -> focusEpisodes()
                            }
                        }
                        true
                    }
                    KeyEvent.KEYCODE_DPAD_UP -> true
                    else -> false
                }
            }
        }
    }
    if (tv) {
        close.setOnKeyListener { _, code, event ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        if (code == KeyEvent.KEYCODE_DPAD_LEFT) tabs.lastOrNull()?.requestFocus() else focusEpisodes()
                    }
                    true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP -> true
                else -> false
            }
        }
        grid.setOnKeyListener { _, code, event ->
            when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                KeyEvent.KEYCODE_DPAD_UP -> if (grid.selectedItemPosition <= 0) {
                    if (event.action == KeyEvent.ACTION_DOWN) focusHeader()
                    true
                } else false
                KeyEvent.KEYCODE_DPAD_DOWN -> grid.selectedItemPosition == rows.lastIndex
                else -> false
            }
        }
        grid.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                if (grid.hasFocus()) episodePosition = position
            }
            override fun onNothingSelected(parent: AdapterView<*>) = Unit
        }
    }

    setSeason(initialSeason)
    dialog.setContentView(page)
    dialog.setCanceledOnTouchOutside(false)
    if (motionEnabled) page.alpha = .9f
    dialog.setOnShowListener {
        if (motionEnabled) page.animate().alpha(1f).setDuration(180).setInterpolator(DecelerateInterpolator()).start()
        if (tv) page.post {
            if (dialog.isShowing) focusEpisodes()
        }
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
        setWindowAnimations(if (motionEnabled) R.style.PlaybackMenuWindowMotion else 0)
        WindowCompat.getInsetsController(this, decorView).hide(WindowInsetsCompat.Type.systemBars())
    }
    ViewCompat.setOnApplyWindowInsetsListener(page) { _, insets ->
        val safe = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
        if (safe != cutout) {
            cutout = safe
            if (tv) {
                panel.setPadding(safe.left, dp(10), safe.right, dp(18) + safe.bottom)
            } else {
                panel.updateLayoutParams<FrameLayout.LayoutParams> {
                    width = dp(phoneWidth).coerceAtMost((dp(configuration.screenWidthDp - 24) - safe.left - safe.right).coerceAtLeast(0))
                    rightMargin = dp(12) + safe.right
                    topMargin = dp(12) + safe.top
                    bottomMargin = dp(12) + safe.bottom
                }
            }
        }
        insets
    }
    if (tv) focusEpisodes()
    return dialog
}

private fun List<PlaybackEpisodeMenuItem>.currentPosition(): Int =
    indexOfFirst { it.current }.coerceAtLeast(0)

private class EpisodeSeasonTab(context: Context, private val tv: Boolean) : TextView(context) {
    private val underline = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        textSize = if (tv) 14f else 16f
        includeFontPadding = false
        typeface = if (tv) Typeface.DEFAULT_BOLD else Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setSingleLine()
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = tv
        defaultFocusHighlightEnabled = false
        minimumWidth = if (tv) 0 else context.episodeDp(108)
        val horizontal = context.episodeDp(if (tv) 15 else 16)
        setPadding(horizontal, 0, horizontal, 0)
        background = context.episodeActionBackground(Color.TRANSPARENT, 10, focus = true)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!isSelected) return
        val left = paddingLeft.toFloat()
        val top = (height - context.episodeDp(if (tv) 6 else 7)).toFloat()
        val thickness = context.episodeDp(3).toFloat()
        val end = left + if (tv) paint.measureText(text.toString()) else maxOf(
            context.episodeDp(63).toFloat(), paint.measureText(text.toString()),
        )
        underline.color = if (tv) 0xFF42E8C7.toInt() else PHONE_ACCENT
        canvas.drawRoundRect(left, top, end, top + thickness, thickness / 2, thickness / 2, underline)
    }
}

private class EpisodeCloseIcon(context: Context, private val tv: Boolean) : Drawable() {
    private val size = context.episodeDp(if (tv) 30 else 24)
    private val arm = context.episodeDp(if (tv) 8 else 6).toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (tv) 0xB3F4F4FA.toInt() else 0xFFF4F4FA.toInt()
        strokeWidth = context.episodeDp(2).toFloat()
        strokeCap = Paint.Cap.ROUND
    }

    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun draw(canvas: Canvas) {
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        canvas.drawLine(x - arm, y - arm, x + arm, y + arm, paint)
        canvas.drawLine(x - arm, y + arm, x + arm, y - arm, paint)
    }
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

private class EpisodeCard(context: Context, private val item: PlaybackEpisodeMenuItem) : FrameLayout(context) {
    private var image: ImageView? = null
    private var imageWidth = 0
    private fun dp(value: Int) = context.episodeDp(value)

    init {
        tag = "player-episode-${item.index}"
        contentDescription = item.description(includeFilename = false)
        isSelected = item.current
        isFocusable = true
        isFocusableInTouchMode = true
        isClickable = true
        defaultFocusHighlightEnabled = false
        background = context.episodeActionBackground(Color.TRANSPARENT, 21, focus = true, border = 3)
        setPadding(dp(5), dp(5), dp(5), dp(5))
    }

    fun render(loader: ImageLoader?, width: Int) {
        if (image != null) {
            if (imageWidth == width) return
            clearArtwork()
        }
        imageWidth = width
        val art = FrameLayout(context).apply {
            background = context.episodeShape(ARTWORK, 16)
            clipToOutline = true
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        addView(art, LayoutParams(-1, -1))
        image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            art.addView(this, LayoutParams(-1, -1))
            loadArtwork(this, item.artwork, loader, width, (width * (157f / 199f)).roundToInt())
        }
        art.addView(View(context).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x000A0D12, 0xDB0A0D12.toInt()))
        }, LayoutParams(-1, (width * (157f / 199f) * .6f).roundToInt(), Gravity.BOTTOM))
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.episodeText(item.title, 16f, Color.WHITE, Typeface.BOLD))
            if (item.current) {
                addView(context.episodeText(appText(R.string.player_currently_playing), 13f, TV_ACCENT),
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                addView(EpisodeProgress(context, false).apply { progress = item.progress },
                    LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(6) })
            }
        }
        art.addView(labels, LayoutParams(-1, -2, Gravity.BOTTOM).apply {
            marginStart = dp(12)
            marginEnd = dp(12)
            bottomMargin = dp(12)
        })
        item.number?.let { number ->
            art.addView(context.episodeText(number.toString().padStart(2, '0'), 14f, Color.WHITE, Typeface.BOLD).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), 0, dp(8), 0)
                background = context.episodeShape(0xCC161B24.toInt(), 30)
            }, LayoutParams(-2, dp(27), Gravity.TOP or Gravity.START).apply {
                marginStart = dp(10)
                topMargin = dp(10)
            })
        }
    }

    fun clearArtwork() {
        image?.dispose()
        image = null
        removeAllViews()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
    }
}

private class EpisodeListRow(context: Context, private val tv: Boolean) : FrameLayout(context) {
    private val art = FrameLayout(context).apply {
        background = context.episodeShape(ARTWORK, 10)
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    private val thumbnail = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val progress = EpisodeProgress(context, true)
    private val number = context.episodeText("", 13f, PHONE_MUTED, medium = true)
    private val title = context.episodeText("", if (tv) 16f else 18f, if (tv) TV_LIST_TEXT else TEXT, Typeface.BOLD)
    private val detail = context.episodeText("", if (tv) 14f else 13f, if (tv) TV_LIST_MUTED else PHONE_MUTED)
    private val current = context.episodeText(
        appText(R.string.player_currently_playing), if (tv) 14f else 13f, if (tv) TV_LIST_ACCENT else PHONE_ACCENT,
        medium = !tv,
    )
    private val labels = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    private var playing = false
    private var loadedUri: String? = null
    private var loadedWidth = 0
    private fun dp(value: Int) = context.episodeDp(value)

    init {
        addView(labels, LayoutParams(-1, -2, if (tv) Gravity.CENTER_VERTICAL else Gravity.TOP).apply {
            marginStart = dp(if (tv) 16 else 12)
            marginEnd = dp(if (tv) 16 else 12)
            if (!tv) topMargin = dp(14)
        })
        if (!tv) {
            addView(art, LayoutParams(dp(128), dp(72), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                marginStart = dp(12)
            })
            art.addView(thumbnail, LayoutParams(-1, -1))
            art.addView(progress, LayoutParams(-1, dp(3), Gravity.BOTTOM).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
                bottomMargin = dp(6)
            })
            labels.addView(number)
        }
        labels.addView(title, LinearLayout.LayoutParams(-1, -2).apply {
            if (!tv) topMargin = dp(5)
        })
        labels.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        labels.addView(current, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(if (tv) 2 else 6) })
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun bind(item: PlaybackEpisodeMenuItem, season: String, loader: ImageLoader?, phoneWidth: Int) {
        tag = "player-episode-${item.index}"
        playing = item.current
        val withImage = !tv && item.artwork != null
        val episodeNumber = item.number?.let { appText(R.string.player_episode, it) }
        title.text = item.title
        number.text = episodeNumber
        number.visibility = if (withImage && episodeNumber != null && episodeNumber != item.title) VISIBLE else GONE
        val subtitle = if (tv && episodeNumber != null) "$season · $episodeNumber" else item.filename
        detail.text = subtitle
        detail.visibility = if (!withImage && !subtitle.isNullOrBlank() && subtitle != item.title) VISIBLE else GONE
        current.visibility = if (item.current) VISIBLE else GONE
        background = if (tv) context.episodeShape(if (item.current) 0xFF232332.toInt() else Color.TRANSPARENT, 22)
        else context.episodeActionBackground(if (item.current) 0xFF24363A.toInt() else Color.TRANSPARENT, 14)
        contentDescription = item.description(includeFilename = !withImage)

        if (!tv) {
            val thumbWidth = dp(((phoneWidth - 52) * .35f).roundToInt().coerceIn(64, 128))
            val thumbHeight = (thumbWidth * 9f / 16).roundToInt()
            art.visibility = if (withImage) VISIBLE else GONE
            art.updateLayoutParams<LayoutParams> {
                width = thumbWidth
                height = thumbHeight
            }
            labels.updateLayoutParams<LayoutParams> {
                gravity = if (withImage) Gravity.TOP else Gravity.CENTER_VERTICAL
                marginStart = if (withImage) thumbWidth + dp(28) else dp(12)
                topMargin = if (withImage) dp(14) else 0
            }
            if (loadedUri != item.artwork || loadedWidth != thumbWidth) {
                loadArtwork(thumbnail, item.artwork, loader, thumbWidth, thumbHeight)
                loadedUri = item.artwork
                loadedWidth = thumbWidth
            }
            progress.visibility = if (item.current) VISIBLE else GONE
            progress.progress = item.progress
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isSelected = playing
    }
}

private class EpisodeProgress(context: Context, private val phone: Boolean) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var progress = 0f
        set(value) {
            field = value.takeIf(Float::isFinite)?.coerceIn(0f, 1f) ?: 0f
            invalidate()
        }

    init {
        tag = "player-episode-progress"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (phone) {
            paint.color = 0x52FFFFFF
            canvas.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, paint)
            paint.color = PHONE_ACCENT
            canvas.drawRoundRect(0f, 0f, w * progress, h, h / 2, h / 2, paint)
        } else {
            paint.color = 0x54FFFFFF
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.color = TV_ACCENT
            canvas.drawRect(0f, 0f, w * progress, h, paint)
        }
    }
}

private fun PlaybackEpisodeMenuItem.description(includeFilename: Boolean): String = listOfNotNull(
    number?.let { appText(R.string.player_episode, it) },
    title,
    filename?.takeIf { includeFilename && it.isNotBlank() },
    appText(R.string.player_currently_playing).takeIf { current },
).distinct().joinToString(". ")

private fun loadArtwork(view: ImageView, artwork: String?, loader: ImageLoader?, width: Int, height: Int) {
    view.dispose()
    view.setImageDrawable(null)
    if (artwork == null) return
    val uri = Uri.parse(artwork)
    if (uri.scheme == "android.resource" && uri.authority == view.context.packageName) {
        view.setImageURI(uri)
        return
    }
    if (loader != null) view.load(artwork, loader) {
        size(width.coerceAtLeast(1), height.coerceAtLeast(1))
    }
}

private fun Context.episodeText(
    label: String,
    size: Float,
    color: Int,
    weight: Int = Typeface.NORMAL,
    medium: Boolean = false,
) = TextView(this).apply {
    text = label
    textSize = size
    setTextColor(color)
    typeface = if (medium) Typeface.create("sans-serif-medium", Typeface.NORMAL) else Typeface.defaultFromStyle(weight)
    includeFontPadding = false
    setSingleLine()
    ellipsize = TextUtils.TruncateAt.END
}

private fun Context.episodeDp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

private fun Context.episodeShape(color: Int, radius: Int) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = episodeDp(radius).toFloat()
}

private fun Context.episodeActionBackground(
    color: Int,
    radius: Int,
    focus: Boolean = false,
    border: Int = 2,
) = StateListDrawable().apply {
    if (focus) {
        addState(intArrayOf(android.R.attr.state_focused), episodeShape(color, radius).apply {
            setStroke(episodeDp(border), Color.WHITE)
        })
    }
    addState(intArrayOf(android.R.attr.state_pressed), episodeShape(0x33FFFFFF, radius))
    addState(intArrayOf(), episodeShape(color, radius))
}

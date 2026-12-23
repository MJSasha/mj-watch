package dev.mjwatch.playback

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.accessibility.CaptioningManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import dev.mjwatch.core.appText
import kotlin.math.roundToInt

internal enum class SubtitleStyle(val label: Int) {
    STANDARD(R.string.player_subtitle_standard),
    EXPRESSIVE(R.string.player_subtitle_expressive),
    CINEMA(R.string.player_subtitle_cinema),
    OUTLINE(R.string.player_subtitle_outline),
    AMBER(R.string.player_subtitle_amber),
    SMOKE(R.string.player_subtitle_smoke),
    PAPER(R.string.player_subtitle_paper),
    CONTRAST(R.string.player_subtitle_contrast),
}

@UnstableApi
internal class SubtitlePresentation(private val player: Player, private val original: SubtitleView) {
    private var expressive: SubtitleView? = null
    private var output: Player.Listener? = null
    private var previewVisible = false

    fun apply(style: SubtitleStyle, size: Float, bottom: Float) {
        if (style == SubtitleStyle.EXPRESSIVE && expressive == null) {
            val parent = original.parent as FrameLayout
            val view = SubtitleView(original.context)
            parent.addView(view, parent.indexOfChild(original) + 1, FrameLayout.LayoutParams(original.layoutParams))
            original.visibility = View.INVISIBLE
            expressive = view
            output = object : Player.Listener {
                override fun onCues(cueGroup: CueGroup) {
                    view.setCues(cueGroup.cues.map(::expressiveCue))
                }
            }.also { listener ->
                player.addListener(listener)
                listener.onCues(player.currentCues)
            }
        } else if (style != SubtitleStyle.EXPRESSIVE) {
            close()
        }

        (expressive ?: original).applyAppearance(style, size, bottom)
        setPreviewVisible(previewVisible)
    }

    fun setPreviewVisible(visible: Boolean) {
        previewVisible = visible
        original.alpha = if (visible) 0f else 1f
        expressive?.alpha = original.alpha
    }

    fun close() {
        val view = expressive ?: return
        output?.let(player::removeListener)
        (view.parent as? FrameLayout)?.removeView(view)
        original.visibility = View.VISIBLE
        output = null
        expressive = null
    }
}

@UnstableApi
private fun SubtitleStyle.captionStyle(): CaptionStyleCompat {
    val transparent = Color.TRANSPARENT
    val outline = CaptionStyleCompat.EDGE_TYPE_OUTLINE
    val noEdge = CaptionStyleCompat.EDGE_TYPE_NONE
    fun style(text: Int, background: Int, edge: Int, typeface: Typeface? = null) =
        CaptionStyleCompat(text, background, transparent, edge, Color.BLACK, typeface)

    return when (this) {
        SubtitleStyle.STANDARD -> CaptionStyleCompat.DEFAULT
        SubtitleStyle.EXPRESSIVE, SubtitleStyle.OUTLINE -> style(Color.WHITE, transparent, outline)
        SubtitleStyle.CINEMA -> style(0xFFFFF0DC.toInt(), transparent, CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW, Typeface.SERIF)
        SubtitleStyle.AMBER -> style(0xFFFFDB77.toInt(), transparent, outline)
        SubtitleStyle.SMOKE -> style(Color.WHITE, 0xC912141B.toInt(), noEdge)
        SubtitleStyle.PAPER -> style(0xFF151826.toInt(), 0xFFFFF5DF.toInt(), noEdge)
        SubtitleStyle.CONTRAST -> style(0xFFFFF280.toInt(), Color.BLACK, noEdge)
    }
}

// Initialized on the first expressive cue. Original wording and timing come from the track.
private object ExpressiveWords {
    val words = Regex("""[\p{L}\p{M}]+""")
    val elongation = Regex("""(?iu)(\p{L})\1{2,}""")
}

@UnstableApi
internal fun expressiveCue(cue: Cue): Cue {
    val text = cue.text ?: return cue
    val accents = mutableSetOf<IntRange>()
    if (text is Spanned) {
        for (span in text.getSpans(0, text.length, StyleSpan::class.java)) {
            if (span.style and Typeface.BOLD != 0) accents += text.getSpanStart(span) until text.getSpanEnd(span)
        }
    }
    val loudLine = text.trim().endsWith('!') && text.count(Char::isUpperCase) >= 4 && text.none(Char::isLowerCase)
    for (word in ExpressiveWords.words.findAll(text)) {
        if (loudLine || ExpressiveWords.elongation.containsMatchIn(word.value)) accents += word.range
    }
    if (accents.isEmpty()) return cue

    val styled = SpannableString(text)
    for (range in accents.filterNot(IntRange::isEmpty).sortedByDescending { it.last - it.first }) {
        val end = range.last + 1
        if (styled.getSpans(range.first, end, RelativeSizeSpan::class.java).isNotEmpty()) continue
        styled.setSpan(RelativeSizeSpan(1.12f), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (styled.getSpans(range.first, end, ForegroundColorSpan::class.java).isEmpty()) {
            styled.setSpan(ForegroundColorSpan(0xFFFFDA85.toInt()), range.first, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    return cue.buildUpon().setText(styled).build()
}


private fun SubtitleView.applyAppearance(style: SubtitleStyle, size: Float, bottom: Float) {
    if (style == SubtitleStyle.STANDARD) setUserDefaultStyle() else setStyle(style.captionStyle())
    if (size == 1f) setUserDefaultTextSize() else {
        val captioning = context.getSystemService(CaptioningManager::class.java)
        val systemScale = if (captioning?.isEnabled == true) captioning.fontScale else 1f
        setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * size * systemScale)
    }
    setBottomPaddingFraction(bottom)
}

internal data class SubtitleAppearancePreview(val style: SubtitleStyle, val size: Float, val bottom: Float) {
    fun createView(context: android.content.Context, tv: Boolean): View {
        val text = appText(R.string.player_subtitle_preview_line)
        val description = appText(R.string.player_subtitle_preview)
        val captioning = context.getSystemService(CaptioningManager::class.java)
        val captioningEnabled = captioning?.isEnabled == true
        val baseSize = if (tv) 28f else 20f
        val bottomFraction = if (tv) bottom else bottom + .017f
        if (style == SubtitleStyle.STANDARD && !captioningEnabled) {
            val density = context.resources.displayMetrics.density
            val caption = TextView(context).apply {
                this.text = text
                textSize = baseSize * size
                setTextColor(if (tv) Color.WHITE else 0xFFF6F7FA.toInt())
                gravity = Gravity.CENTER
                includeFontPadding = false
                val horizontal = (density * 5).roundToInt()
                val vertical = (density * 3).roundToInt()
                setPadding(horizontal, vertical, horizontal, vertical)
                background = GradientDrawable().apply {
                    setColor(if (tv) Color.BLACK else 0xCC000000.toInt())
                    cornerRadius = if (tv) 0f else density * 3
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            return FrameLayout(context).apply {
                contentDescription = description
                addView(caption, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM,
                ))
                addOnLayoutChangeListener { _, _, top, _, end, _, oldTop, _, oldEnd ->
                    val height = end - top
                    if (height != oldEnd - oldTop) {
                        val params = caption.layoutParams as FrameLayout.LayoutParams
                        params.bottomMargin = (height * bottomFraction).roundToInt()
                        caption.layoutParams = params
                    }
                }
            }
        }
        return SubtitleView(context).apply {
            contentDescription = description
            applyAppearance(style, size, bottomFraction)
            val fontScale = if (captioningEnabled) captioning?.fontScale ?: 1f else 1f
            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, baseSize * size * fontScale)
            val sample = if (style == SubtitleStyle.EXPRESSIVE) SpannableString(text).apply {
                setSpan(StyleSpan(Typeface.BOLD), 0, text.indexOf(' ').takeIf { it > 0 } ?: text.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else text
            val cue = Cue.Builder().setText(sample).build()
            setCues(listOf(if (style == SubtitleStyle.EXPRESSIVE) expressiveCue(cue) else cue))
        }
    }
}

package dev.mjwatch.playback

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import androidx.core.graphics.ColorUtils

/** Low-resolution, local-only video colours for the uncovered player area. */
internal class VideoBackdrop(
    context:Context,
    private val brightness:Int=DefaultBackdropBrightness,
    private val transitionMs:Int=DefaultBackdropTransitionMs,
):View(context) {
    private val frame=Bitmap.createBitmap(32,18,Bitmap.Config.ARGB_8888)
    private val pixels=IntArray(32*18)
    private val handler=Handler(Looper.getMainLooper())
    private var pending=false
    private var closed=false
    private var colors=intArrayOf(0xFF000000.toInt(),0xFF000000.toInt())
    private var targetColors=colors
    private val gradient=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,colors)
    private var transition:ValueAnimator?=null
    init {background=gradient}
    fun sample(view:View?) {
        val surface=view as? SurfaceView ?: return
        if(closed||pending||!isShown||!surface.holder.surface.isValid)return
        pending=true
        try {PixelCopy.request(surface,frame,{result->
            pending=false
            if(closed) {frame.recycle();return@request}
            if(result==PixelCopy.SUCCESS) {
                frame.getPixels(pixels,0,32,0,0,32,18)
                animateColors(videoBackdropColors(pixels,32,18,brightness))
            }
        },handler)} catch(_:IllegalArgumentException) {pending=false}
    }
    private fun animateColors(next:IntArray) {
        if(targetColors.contentEquals(next))return
        targetColors=next
        transition?.cancel()
        if(colors.contentEquals(next))return
        val start=colors
        transition=ValueAnimator.ofFloat(0f,1f).apply {
            duration=transitionMs.toLong()
            addUpdateListener { animation ->
                colors=IntArray(start.size) { index ->
                    ColorUtils.blendARGB(start[index],next[index],animation.animatedFraction)
                }
                gradient.colors=colors
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        closed=true
        transition?.cancel()
        if(!pending)frame.recycle()
        super.onDetachedFromWindow()
    }
}

internal fun videoBackdropColors(pixels:IntArray,width:Int,height:Int,brightness:Int=DefaultBackdropBrightness):IntArray {
    val rows=(height/4).coerceAtLeast(1)
    return intArrayOf(0,height-rows).map {start->
        var red=0L;var green=0L;var blue=0L
        for(y in start until start+rows) for(x in 0 until width) {
            val color=pixels[y*width+x]
            red+=color shr 16 and 255;green+=color shr 8 and 255;blue+=color and 255
        }
        val count=width*rows*100L
        0xFF000000.toInt() or ((red*brightness/count).toInt() shl 16) or
            ((green*brightness/count).toInt() shl 8) or (blue*brightness/count).toInt()
    }.toIntArray()
}

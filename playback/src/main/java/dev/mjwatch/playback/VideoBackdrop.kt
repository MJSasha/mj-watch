package dev.mjwatch.playback

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import androidx.core.graphics.ColorUtils

private const val EdgeSamples=8
private const val SampleWidth=32
private const val SampleHeight=18

/** Low-resolution, local-only video colours for the uncovered player area. */
internal class VideoBackdrop(
    context:Context,
    private val brightness:Int=DefaultBackdropBrightness,
    private val transitionMs:Int=DefaultBackdropTransitionMs,
):View(context) {
    private val frame=Bitmap.createBitmap(SampleWidth,SampleHeight,Bitmap.Config.ARGB_8888)
    private val pixels=IntArray(SampleWidth*SampleHeight)
    private val handler=Handler(Looper.getMainLooper())
    private var pending=false
    private var closed=false
    private var colors=Array(4) {IntArray(EdgeSamples) {0xFF000000.toInt()}}
    private var targetColors=colors
    private val bands=Array(4) {edge->
        val axis=if(edge<2) GradientDrawable.Orientation.LEFT_RIGHT else GradientDrawable.Orientation.TOP_BOTTOM
        GradientDrawable(axis,colors[edge])
    }
    private var videoSurface:SurfaceView?=null
    private val videoLocation=IntArray(2)
    private val backdropLocation=IntArray(2)
    private var transition:ValueAnimator?=null
    fun sample(view:View?) {
        val surface=view as? SurfaceView ?: return
        if(closed||pending||!isShown||!surface.holder.surface.isValid)return
        videoSurface=surface
        invalidate()
        if(surface.width>=width&&surface.height>=height)return
        pending=true
        try {PixelCopy.request(surface,frame,{result->
            pending=false
            if(closed) {frame.recycle();return@request}
            if(result==PixelCopy.SUCCESS) {
                frame.getPixels(pixels,0,SampleWidth,0,0,SampleWidth,SampleHeight)
                animateColors(videoBackdropColors(pixels,SampleWidth,SampleHeight,brightness))
            }
        },handler)} catch(_:IllegalArgumentException) {pending=false}
    }

    override fun onDraw(canvas:Canvas) {
        val surface=videoSurface ?: return
        surface.getLocationInWindow(videoLocation)
        getLocationInWindow(backdropLocation)
        val x=videoLocation[0]-backdropLocation[0]
        val y=videoLocation[1]-backdropLocation[1]
        val left=x.coerceIn(0,width)
        val right=(x+surface.width).coerceIn(0,width)
        val top=y.coerceIn(0,height)
        val bottom=(y+surface.height).coerceIn(0,height)
        drawBand(canvas,bands[0],0,0,width,top)
        drawBand(canvas,bands[1],0,bottom,width,height)
        drawBand(canvas,bands[2],0,top,left,bottom)
        drawBand(canvas,bands[3],right,top,width,bottom)
    }

    private fun drawBand(canvas:Canvas,band:GradientDrawable,left:Int,top:Int,right:Int,bottom:Int) {
        if(left>=right||top>=bottom)return
        band.setBounds(left,top,right,bottom)
        band.draw(canvas)
    }

    private fun animateColors(next:Array<IntArray>) {
        if(targetColors.contentDeepEquals(next))return
        targetColors=next
        transition?.cancel()
        if(colors.contentDeepEquals(next))return
        val start=colors
        transition=ValueAnimator.ofFloat(0f,1f).apply {
            duration=transitionMs.toLong()
            addUpdateListener { animation ->
                colors=Array(start.size) { edge ->
                    IntArray(EdgeSamples) { index ->
                        ColorUtils.blendARGB(start[edge][index],next[edge][index],animation.animatedFraction)
                    }.also { bands[edge].colors=it }
                }
                invalidate()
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

/** Full-brightness gradients for the upper and lower bars of a still-image preview. */
fun videoBackdropPreviewColors(frame: Bitmap): Pair<IntArray, IntArray> {
    val sample = Bitmap.createScaledBitmap(frame, SampleWidth, SampleHeight, true)
    val pixels = IntArray(SampleWidth * SampleHeight)
    try {
        sample.getPixels(pixels, 0, SampleWidth, 0, 0, SampleWidth, SampleHeight)
    } finally {
        if (sample !== frame) sample.recycle()
    }
    val edges = videoBackdropColors(pixels, SampleWidth, SampleHeight, brightness = 100)
    return edges[0] to edges[1]
}

internal fun videoBackdropColors(pixels:IntArray,width:Int,height:Int,brightness:Int=DefaultBackdropBrightness):Array<IntArray> {
    // Top, bottom, left, right. Each band samples a narrow strip of its adjacent video edge.
    return Array(4) {edge->
        val horizontal=edge<2
        val length=if(horizontal) width else height
        val thickness=if(horizontal) height else width
        val depth=(thickness/6).coerceAtLeast(1)
        val inset=if(edge%2==0) 0 else thickness-depth
        IntArray(EdgeSamples) {index->
            val start=index*length/EdgeSamples
            val end=((index+1)*length/EdgeSamples).coerceAtLeast(start+1)
            var red=0L;var green=0L;var blue=0L
            for(along in start until end) for(across in inset until inset+depth) {
                val color=pixels[if(horizontal) across*width+along else along*width+across]
                red+=color shr 16 and 255;green+=color shr 8 and 255;blue+=color and 255
            }
            val count=(end-start)*depth*100L
            0xFF000000.toInt() or ((red*brightness/count).toInt() shl 16) or
                ((green*brightness/count).toInt() shl 8) or (blue*brightness/count).toInt()
        }
    }
}

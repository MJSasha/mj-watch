package dev.mjwatch.playback

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.SurfaceView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertArrayEquals
import org.junit.Rule
import org.junit.Test

class VideoBackdropRuntimeTest {
    @get:Rule val compose=createAndroidComposeRule<ComponentActivity>()

    @Test fun drawsTheColorsBesideEachEdgeAndHonorsTheSystemAnimationSetting() {
        lateinit var backdrop:VideoBackdrop
        lateinit var surface:SurfaceView
        val preview=Bitmap.createBitmap(80,80,Bitmap.Config.ARGB_8888)
        fun displayedColors():IntArray {
            preview.eraseColor(Color.BLACK)
            val canvas=Canvas(preview)
            canvas.scale(80f/backdrop.width,80f/backdrop.height)
            backdrop.draw(canvas)
            val quarterHeight=surface.height*80/(4*backdrop.height)
            return intArrayOf(
                preview.getPixel(0,0),preview.getPixel(79,0),
                preview.getPixel(0,79),preview.getPixel(79,79),
                preview.getPixel(0,40-quarterHeight),preview.getPixel(79,40+quarterHeight),
            )
        }

        compose.runOnUiThread {
            val root=FrameLayout(compose.activity)
            backdrop=VideoBackdrop(compose.activity)
            surface=SurfaceView(compose.activity)
            root.addView(backdrop,FrameLayout.LayoutParams(-1,-1))
            root.addView(surface,FrameLayout.LayoutParams(320,180,Gravity.CENTER))
            compose.activity.setContentView(root)
        }
        compose.waitUntil(5000) {surface.holder.surface.isValid&&surface.width>0}
        compose.runOnUiThread {
            assertArrayEquals(IntArray(6) {Color.BLACK},displayedColors())
            val canvas=surface.holder.lockCanvas()
            try {
                val paint=Paint()
                val halfWidth=canvas.width/2f
                val halfHeight=canvas.height/2f
                paint.color=Color.RED
                canvas.drawRect(0f,0f,halfWidth,halfHeight,paint)
                paint.color=Color.GREEN
                canvas.drawRect(halfWidth,0f,canvas.width.toFloat(),halfHeight,paint)
                paint.color=Color.BLUE
                canvas.drawRect(0f,halfHeight,halfWidth,canvas.height.toFloat(),paint)
                paint.color=Color.YELLOW
                canvas.drawRect(halfWidth,halfHeight,canvas.width.toFloat(),canvas.height.toFloat(),paint)
            } finally {surface.holder.unlockCanvasAndPost(canvas)}
        }
        compose.waitUntil(5000) {
            var sampled=false
            compose.runOnUiThread {
                backdrop.sample(surface)
                val colours=displayedColors()
                val max=if(ValueAnimator.areAnimatorsEnabled())228 else 229
                sampled=Color.red(colours[0]) in 1..max&&Color.green(colours[1]) in 1..max
            }
            sampled
        }
        val target=intArrayOf(
            Color.rgb(229,0,0),Color.rgb(0,229,0),Color.rgb(0,0,229),
            Color.rgb(229,229,0),Color.rgb(229,0,0),Color.rgb(229,229,0),
        )
        compose.waitUntil(5000) {
            var settled=false
            compose.runOnUiThread {settled=displayedColors().contentEquals(target)}
            settled
        }
    }
}

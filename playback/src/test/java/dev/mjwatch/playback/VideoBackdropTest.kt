package dev.mjwatch.playback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoBackdropTest {
    @Test fun eachBandFollowsItsOwnEdgeInTheRightDirection() {
        val red=0xFFFF0000.toInt()
        val green=0xFF00FF00.toInt()
        val blue=0xFF0000FF.toInt()
        val yellow=0xFFFFFF00.toInt()
        val pixels=IntArray(32*16) {index->
            if(index/32<8) {
                if(index%32<16) red else green
            } else {
                if(index%32<16) blue else yellow
            }
        }
        val colours=videoBackdropColors(pixels,32,16,100)
        assertArrayEquals(intArrayOf(red,green,blue,yellow,red,blue,green,yellow),
            colours.flatMap {listOf(it.first(),it.last())}.toIntArray())
    }

    @Test fun brightnessScalesEveryBandAndLeavesBlackFramesBlack() {
        val red=IntArray(32*18) {0xFFFF0000.toInt()}
        assertTrue(videoBackdropColors(red,32,18).all {band->band.all {it==0xFFE50000.toInt()}})
        assertTrue(videoBackdropColors(red,32,18,50).all {band->band.all {it==0xFF7F0000.toInt()}})
        assertTrue(videoBackdropColors(IntArray(32*18),32,18).all {band->band.all {it==0xFF000000.toInt()}})
    }
}

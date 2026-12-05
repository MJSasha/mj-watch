package dev.mjwatch.playback

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import org.junit.Assert.*
import org.junit.Test

class DecoderFallbackTest {
    @Test fun onlyDifferentAvailableDecodersAreTriedAndRetriesAreBoundedPerFile() {
        val fallback=DecoderFallback()
        assertFalse(fallback.excludeFailed(null,listOf("software")))
        assertFalse(fallback.excludeFailed("hardware",listOf("hardware")))
        assertTrue(fallback.excludeFailed("hardware",listOf("hardware","software","third")))
        assertFalse(fallback.excludeFailed("hardware",listOf("software","third")))
        assertFalse(fallback.excludeFailed("software",listOf("hardware","software")))
        assertTrue(fallback.excludeFailed("software",listOf("third")))
        assertFalse(fallback.excludeFailed("third",listOf("fourth")))
        fallback.reset()
        assertTrue(fallback.excludeFailed("hardware",listOf("hardware","software")))
    }
    @Test fun oneCompatibilityRestartRequiresDeclaredSupportAndResetsForANewFile() {
        val fallback=DecoderFallback()
        assertFalse(fallback.tryCompatibility(null,true))
        assertFalse(fallback.tryCompatibility("decoder",false))
        assertTrue(fallback.tryCompatibility("decoder",true))
        assertFalse(fallback.tryCompatibility("decoder",true))
        assertFalse(fallback.tryCompatibility("another",true))
        fallback.reset()
        assertTrue(fallback.tryCompatibility("decoder",true))
    }
    @Test fun unknownHevcRangeExtensionsCanRetryTheInitializedDecoderOnce() {
        val fallback = DecoderFallback()
        val format = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265)
            .setCodecs("hvc1.4.10.H120.9C.08").build()
        assertFalse(fallback.tryCompatibility(null,false,format))
        assertFalse(fallback.tryCompatibility("decoder",false,format.buildUpon().setCodecs("hvc1.2.4.L120").build()))
        assertTrue(fallback.tryCompatibility("decoder",false,format))
        assertFalse(fallback.tryCompatibility("decoder",false,format))
    }
    @Test fun alternateDecoderProbeKeepsHevcStreamParametersAndSkipsOnlyTheClearRangeExtensionsProfile() {
        val original = Format.Builder().setSampleMimeType(MimeTypes.VIDEO_H265)
            .setCodecs("hvc1.4.10.H120.9C.08").setWidth(1920).setHeight(1080)
            .setInitializationData(listOf(byteArrayOf(1, 2))).build()
        val probe = original.alternateDecoderCapabilityFormat(secure = false)
        assertEquals(original.buildUpon().setCodecs(null).build(), probe)
        assertEquals("hvc1.4.10.H120.9C.08", original.codecs)
        assertSame(original, original.alternateDecoderCapabilityFormat(secure = true))
        val main10 = original.buildUpon().setCodecs("hvc1.2.4.L120").build()
        assertSame(main10, main10.alternateDecoderCapabilityFormat(secure = false))
    }
}

package com.geeui.voice

import com.geeui.voice.bus.RuxFaceProtocol
import com.geeui.voice.bus.SfxMute
import com.geeui.voice.bus.ShutterFx
import com.geeui.voice.bus.ShutterTiming
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShutterFxTest {
    @Test fun settingDefaultsToOff() {
        assertEquals(ShutterFx.OFF, ShutterFx.parse(null))
        assertEquals(ShutterFx.OFF, ShutterFx.parse(""))
        assertEquals(ShutterFx.OFF, ShutterFx.parse("off"))
        assertEquals(ShutterFx.VIDEO, ShutterFx.parse(" Video "))
        assertEquals(ShutterFx.VIDEO, ShutterFx.parse("on"))
        assertEquals(ShutterFx.IA, ShutterFx.parse("ia"))
        assertEquals("video", ShutterFx.VIDEO.sound)
        assertEquals("ia", ShutterFx.IA.sound)
    }

    @Test fun micMuteConstantsMatchTheMeasuredSounds() {
        assertEquals(355L, ShutterTiming.MIC_MUTE_VIDEO_ARM_MS)
        assertEquals(442L, ShutterTiming.MIC_MUTE_VIDEO_SHOT_MS)
        assertEquals(230L, ShutterTiming.MIC_MUTE_MS)
        assertEquals(ShutterTiming.VIDEO_ARM_MS + ShutterTiming.OUTPUT_LATENCY_MS, ShutterTiming.MIC_MUTE_VIDEO_ARM_MS)
        assertEquals(ShutterTiming.VIDEO_CLICK_MS + ShutterTiming.OUTPUT_LATENCY_MS, ShutterTiming.MIC_MUTE_VIDEO_SHOT_MS)
        assertEquals(800L, ShutterTiming.SHOT_GAP_MS)
        assertTrue(ShutterTiming.SHOT_GAP_MS > ShutterTiming.MIC_MUTE_VIDEO_SHOT_MS)   // the mute of a click ends before the next photo
    }

    @Test fun muteWindowsFollowTheSequence() {
        val m = SfxMute()
        assertFalse(m.muted(1_000))
        m.arm(1_000, ShutterFx.VIDEO)
        assertEquals(1_355L, m.sfxUntil)
        assertTrue(m.muted(1_354)); assertFalse(m.muted(1_355))
        m.shot(4_450, ShutterFx.VIDEO)
        assertEquals(4_892L, m.sfxUntil)
        assertTrue(m.muted(4_891)); assertFalse(m.muted(4_892))
        // a window never shrinks: a short sound inside a longer one keeps the longer end
        m.shot(4_500, ShutterFx.IA)
        assertEquals(4_892L, m.sfxUntil)
        m.clear(); assertFalse(m.muted(4_500))
    }

    @Test fun iaSoundHasNoArmSoundAndOffNeverMutes() {
        val m = SfxMute()
        m.arm(0, ShutterFx.IA); assertEquals(0L, m.sfxUntil)
        m.shot(0, ShutterFx.IA); assertEquals(230L, m.sfxUntil)
        val o = SfxMute(); o.arm(0, ShutterFx.OFF); o.shot(0, ShutterFx.OFF); assertEquals(0L, o.sfxUntil)
    }

    @Test fun shutterActionIsTheRuxFaceOne() {
        assertEquals("com.ogrums.ruxface.SHUTTER", RuxFaceProtocol.ACTION_SHUTTER)
    }
}

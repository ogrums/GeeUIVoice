package com.geeui.voice.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FollowUpListenTest {
    @Test
    fun defaultIsEightSeconds() {
        assertEquals(8_000L, FollowUpListen.parseMs(null))
        assertEquals(8_000L, FollowUpListen.parseMs(""))
        assertEquals(8_000L, FollowUpListen.parseMs("abc"))
    }

    @Test
    fun secondsAndDisable() {
        assertEquals(10_000L, FollowUpListen.parseMs("10"))
        assertEquals(5_500L, FollowUpListen.parseMs("5,5"))
        assertEquals(0L, FollowUpListen.parseMs("0"))
        assertEquals(0L, FollowUpListen.parseMs("off"))
        assertEquals(30_000L, FollowUpListen.parseMs("120"))
    }

    @Test
    fun questionDetection() {
        assertTrue(FollowUpListen.endsWithQuestion("Je peux y aller ?"))
        assertTrue(FollowUpListen.endsWithQuestion("On continue ? »"))
        assertFalse(FollowUpListen.endsWithQuestion("Oui, tu es Olivier."))
    }

    @Test
    fun replyAfterLongTurnTakesTheMicBack() {
        var now = 1_000L
        val p = ListenPolicy(ListenMode.AUTO, idleTimeoutMs = 12_000, clock = { now })
        p.onCallbackAvailable(true)
        p.onWake()
        now += 30_000 // long turn: deadline from the wake is long past
        assertTrue(p.onTick(busy = true).not())
        assertTrue(p.onTick()) // mic given back right after the reply (old behaviour)
        assertFalse(p.holdingMic)
        assertTrue(p.keepAfterReply(8_000))
        assertTrue(p.shouldHoldMic())
        now += 7_999
        assertFalse(p.onTick())
        now += 1
        assertTrue(p.onTick())
        assertFalse(p.shouldHoldMic())
    }

    @Test
    fun replyWhileMicStillHeldExtendsFromNow() {
        var now = 1_000L
        val p = ListenPolicy(ListenMode.AUTO, idleTimeoutMs = 12_000, clock = { now })
        p.onCallbackAvailable(true)
        p.onWake()
        now += 9_000
        assertTrue(p.keepAfterReply(8_000))
        now += 7_999
        assertFalse(p.onTick())
        assertTrue(p.shouldHoldMic())
    }

    @Test
    fun disabledOrContinuousDoesNothing() {
        var now = 1_000L
        val p = ListenPolicy(ListenMode.AUTO, clock = { now })
        p.onCallbackAvailable(true)
        assertFalse(p.keepAfterReply(0))
        val c = ListenPolicy(ListenMode.CONTINUOUS, clock = { now })
        c.onCallbackAvailable(false)
        assertFalse(c.keepAfterReply(8_000))
    }
}

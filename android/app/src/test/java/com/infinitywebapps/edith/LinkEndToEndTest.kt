package com.infinitywebapps.edith

import com.infinitywebapps.edith.device.VirtualDevice
import com.infinitywebapps.edith.oled.Screen
import com.infinitywebapps.edith.protocol.DeliveryResult
import com.infinitywebapps.edith.protocol.ErrorCodes
import com.infinitywebapps.edith.protocol.LinkChannel
import com.infinitywebapps.edith.protocol.MsgType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phone LinkChannel <-> virtual device over the real wire protocol (fragmentation, acks, failures). */
@OptIn(ExperimentalCoroutinesApi::class)
class LinkEndToEndTest {
    private fun setup(scope: kotlinx.coroutines.CoroutineScope): Pair<VirtualDevice, LinkChannel> {
        val dev = VirtualDevice(scope, clock = { 0L })
        val ch = LinkChannel(scope, dev, clock = { 0L })
        dev.toPhone = { ch.onFrame(it) }
        dev.connect()
        return dev to ch
    }

    @Test fun handshakeAndDisplayCommandsAreAcked() = runTest {
        val (dev, ch) = setup(backgroundScope)
        assertEquals(DeliveryResult.Delivered, ch.send(MsgType.HELLO, buildJsonObject { put("proto", 1); put("t", 1764400000) }))
        assertEquals(DeliveryResult.Delivered, ch.send(MsgType.SHOW_SCREEN, buildJsonObject { put("screen", "meeting") }))
        assertEquals(Screen.MEETING, dev.state.visible())
    }

    @Test fun largeTeleprompterChunkIsFragmentedAndReassembled() = runTest {
        val (dev, ch) = setup(backgroundScope)
        ch.send(MsgType.TP_INIT, buildJsonObject { put("id", "s1"); put("total", 16); put("font", "small"); put("interval", 2000) })
        val lines = List(16) { "line number $it of the script" }
        val r = ch.send(MsgType.TP_CHUNK, buildJsonObject { put("id", "s1"); put("start", 0); put("lines", buildJsonArray { lines.forEach { add(JsonPrimitive(it)) } }) })
        assertEquals(DeliveryResult.Delivered, r)
        assertEquals("line number 15 of the script".take(23), dev.state.tp.lineAt(15))
    }

    @Test fun invalidRequestIsRejectedNotFaked() = runTest {
        val (_, ch) = setup(backgroundScope)
        val r = ch.send(MsgType.SHOW_SCREEN, buildJsonObject { put("screen", "nonexistent") })
        assertEquals(DeliveryResult.Rejected(ErrorCodes.E_BAD_PAYLOAD), r)
        val f = ch.send(MsgType.SYSTEM, buildJsonObject { put("action", "factory_reset"); put("confirm", "wrong") })
        assertEquals(DeliveryResult.Rejected(ErrorCodes.E_NOT_ALLOWED), f)
    }

    @Test fun disconnectedLinkReportsNotConnected() = runTest {
        val (dev, ch) = setup(backgroundScope)
        dev.disconnect()
        assertEquals(DeliveryResult.NotConnected, ch.send(MsgType.TEXT, buildJsonObject { put("title", "x") }))
    }

    @Test fun totalLossTimesOutAfterRetries() = runTest {
        val (dev, ch) = setup(backgroundScope)
        dev.dropRate = 1.0
        assertEquals(DeliveryResult.Timeout, ch.send(MsgType.TEXT, buildJsonObject { put("title", "x") }))
    }

    @Test fun lossyLinkStillDeliversThroughRetries() = runTest {
        val (dev, ch) = setup(backgroundScope)
        dev.dropRate = 0.2
        var delivered = 0
        repeat(20) { if (ch.send(MsgType.TEXT, buildJsonObject { put("title", "n$it") }) == DeliveryResult.Delivered) delivered++ }
        assertTrue("delivered $delivered/20", delivered >= 15)
    }
}

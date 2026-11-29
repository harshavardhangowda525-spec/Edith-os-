package com.infinitywebapps.edith

import com.infinitywebapps.edith.Vectors.toHex
import com.infinitywebapps.edith.protocol.Crc16
import com.infinitywebapps.edith.protocol.Frame
import com.infinitywebapps.edith.protocol.FrameCodec
import com.infinitywebapps.edith.protocol.FrameException
import com.infinitywebapps.edith.protocol.MsgIdGen
import com.infinitywebapps.edith.protocol.Reassembler
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProtocolVectorTest {
    private val v = Vectors.load("test-vectors.json")

    @Test fun crcCheckValue() = assertEquals(0x29B1, Crc16.compute("123456789".toByteArray()))

    @Test fun framesEncodeExactly() {
        for (f in v["frames"]!!.jsonArray.map { it.jsonObject }) {
            val payload = f["payload"]!!.jsonPrimitive.content.toByteArray(Charsets.UTF_8)
            val enc = FrameCodec.encode(Frame(f["type"]!!.jsonPrimitive.int, f["flags"]!!.jsonPrimitive.int, f["msgId"]!!.jsonPrimitive.int, 0, 1, payload))
            assertEquals(f["name"].toString(), f["hex"]!!.jsonPrimitive.content, enc.toHex())
            val dec = FrameCodec.decode(enc)
            assertArrayEquals(payload, dec.payload)
        }
    }

    @Test fun invalidFramesRejectedWithReason() {
        for (f in v["invalid"]!!.jsonArray.map { it.jsonObject }) {
            try {
                FrameCodec.decode(Vectors.hex(f["hex"]!!.jsonPrimitive.content))
                fail("accepted ${f["name"]}")
            } catch (e: FrameException) {
                assertEquals(f["name"].toString(), f["reason"]!!.jsonPrimitive.content, e.reason)
            }
        }
    }

    @Test fun fragmentationMatchesAndReassemblesOutOfOrder() {
        for (f in v["fragmentation"]!!.jsonArray.map { it.jsonObject }) {
            val payload = f["payload"]!!.jsonPrimitive.content.toByteArray()
            val frames = FrameCodec.fragment(f["type"]!!.jsonPrimitive.int, f["msgId"]!!.jsonPrimitive.int, payload,
                f["maxFrame"]!!.jsonPrimitive.int, f["ack"]!!.jsonPrimitive.boolean)
            assertEquals(f["frames"]!!.jsonArray.map { it.jsonPrimitive.content }, frames.map { it.toHex() })
            val r = Reassembler { 0 }
            val msg = frames.reversed().mapNotNull { r.push(it) }.single()
            assertArrayEquals(payload, msg.payload)
        }
    }

    @Test fun duplicateIsFlaggedNotRedelivered() {
        val r = Reassembler { 0 }
        val f = FrameCodec.fragment(0x11, 9, "{}".toByteArray(), 244, true)[0]
        assertTrue(!r.push(f)!!.duplicate)
        val d = r.push(f)!!
        assertTrue(d.duplicate && d.ackRequested)
    }

    @Test fun partialMessageTimesOut() {
        var now = 0L
        val r = Reassembler { now }
        val frames = FrameCodec.fragment(0x21, 11, ByteArray(100) { 'x'.code.toByte() }, 20, false)
        frames.dropLast(1).forEach { assertNull(r.push(it)) }
        now = 5000
        assertNull(r.push(frames.last()))
    }

    @Test fun msgIdSkipsZero() {
        val g = MsgIdGen(65534)
        assertEquals(listOf(65534, 65535, 1), listOf(g.next(), g.next(), g.next()))
    }
}

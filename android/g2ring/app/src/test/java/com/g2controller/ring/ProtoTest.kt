package com.g2controller.ring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Vectors generated from tools/g2-introducer/g2_ring_tool.py; the introduce frame is the one the glasses accepted. */
class ProtoTest {
    private val flipper = Proto.parseMac("80:E1:26:22:2F:F6")!!

    @Test fun introduceFrame() = assertEquals(
        "AA21001301018000080610C8012A0A08011206F62F2226E180DFF2",
        Proto.hex(Proto.frames(Proto.introducePayload(flipper), 0, Proto.SID_DEVICE, 0x00).single()))

    @Test fun forgetFrame() = assertEquals(
        "AA21031301018000080610C8012A0A08001206F62F2226E180FC19",
        Proto.hex(Proto.frames(Proto.introducePayload(flipper, connect = false), 3, Proto.SID_DEVICE, 0x00).single()))

    @Test fun shortcutFrame() = assertEquals(
        "AA21051101010920080110C9011A086A061204080210015CC7",
        Proto.hex(Proto.frames(Proto.shortcutPayload(2), 5, Proto.SID_SETTINGS, 0x20).single()))

    @Test fun handshakeFrames() {
        assertEquals("AA21000C010180000804100C1A0408011004C6BC",
            Proto.hex(Proto.frames(Proto.bytes(0x08, 0x04, 0x10, 0x0c, 0x1a, 0x04, 0x08, 0x01, 0x10, 0x04), 0, 0x80, 0x00).single()))
        assertEquals("AA21010A010180200805100E22020802C29E",
            Proto.hex(Proto.frames(Proto.bytes(0x08, 0x05, 0x10, 0x0e, 0x22, 0x02, 0x08, 0x02), 1, 0x80, 0x20).single()))
    }

    @Test fun decodeStatus() {
        val m = Proto.decode(Proto.bytes(0x08, 0x06, 0x10, 0x0c, 0x2a, 0x02, 0x08, 0x01))
        assertEquals(listOf<Any>(6L), m[1])
        assertEquals(1L, Proto.decode(m[5]!![0] as ByteArray)[1]!![0])
    }

    @Test fun touchReport() = assertEquals("0009610009000078563412",
        Proto.hex(Proto.touch(Proto.GESTURE_TAP_HOLD, 0x12345678L)))

    @Test fun replies() {
        assertEquals(listOf("0009850101000000", "00098C000100"),
            Proto.repliesTo(Proto.bytes(0x00, 0x1A, 0x85, 0x01, 0x00, 0xAA, 0xAA, 0xAA)).map(Proto::hex))
        assertEquals(listOf("0009940000000000"),
            Proto.repliesTo(Proto.bytes(0x00, 0x1A, 0x89, 0x01, 0x80, 0, 0, 0)).map(Proto::hex))
        assertEquals(emptyList<String>(), Proto.repliesTo(Proto.bytes(0x00, 0x1A, 0x94, 0x01)).map(Proto::hex))
    }

    @Test fun badMac() = assertNull(Proto.parseMac("80:E1:26"))
}

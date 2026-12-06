package com.g2controller.ring

import java.io.ByteArrayOutputStream

/**
 * The G2 "EUS" protocol pieces we need, ported from tools/g2-introducer/g2_ring_tool.py
 * (itself checked against relay/g2proto.py). ProtoTest pins the bytes.
 */
object Proto {
    const val SID_SETTINGS = 0x09
    const val SID_DEVICE = 0x80
    const val MAGIC_INTRODUCE = 200
    const val MAGIC_SHORTCUT = 201

    fun crc16(data: ByteArray): Int {
        var crc = 0xFFFF
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) ((crc shl 1) xor 0x1021) and 0xFFFF else (crc shl 1) and 0xFFFF
            }
        }
        return crc
    }

    /** aa 21 | seq | piece_len | total | index (1-based) | sid | flag | piece; CRC-16 appended LE. */
    fun frames(payload: ByteArray, seq: Int, sid: Int, flag: Int, chunk: Int = 200): List<ByteArray> {
        val crc = crc16(payload)
        val body = payload + byteArrayOf(crc.toByte(), (crc shr 8).toByte())
        val total = maxOf(1, (body.size + chunk - 1) / chunk)
        return (0 until total).map { i ->
            val piece = body.copyOfRange(i * chunk, minOf(body.size, (i + 1) * chunk))
            byteArrayOf(0xAA.toByte(), 0x21, seq.toByte(), piece.size.toByte(), total.toByte(),
                (i + 1).toByte(), sid.toByte(), flag.toByte()) + piece
        }
    }

    private fun varint(n0: Long, out: ByteArrayOutputStream) {
        var n = n0
        while (true) {
            val b = (n and 0x7F).toInt(); n = n ushr 7
            out.write(if (n != 0L) b or 0x80 else b)
            if (n == 0L) return
        }
    }

    /** {field: Int | Long | ByteArray | Map} -> protobuf, fields in map order. */
    fun pb(fields: Map<Int, Any>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((num, v) in fields) {
            when (v) {
                is Int -> { varint((num shl 3).toLong(), out); varint(v.toLong(), out) }
                is Long -> { varint((num shl 3).toLong(), out); varint(v, out) }
                else -> {
                    @Suppress("UNCHECKED_CAST")
                    val bytes = if (v is Map<*, *>) pb(v as Map<Int, Any>) else v as ByteArray
                    varint(((num shl 3) or 2).toLong(), out); varint(bytes.size.toLong(), out); out.write(bytes)
                }
            }
        }
        return out.toByteArray()
    }

    /** protobuf -> {field: [Long | ByteArray]}. Throws on truncated input. */
    fun decode(buf: ByteArray): Map<Int, List<Any>> {
        val out = LinkedHashMap<Int, MutableList<Any>>()
        var i = 0
        fun rv(): Long {
            var v = 0L; var s = 0
            while (true) {
                val b = buf[i++].toInt() and 0xFF
                v = v or ((b and 0x7F).toLong() shl s); s += 7
                if (b and 0x80 == 0) return v
            }
        }
        while (i < buf.size) {
            val key = rv(); val num = (key shr 3).toInt()
            val v: Any = when ((key and 7).toInt()) {
                0 -> rv()
                2 -> { val n = rv().toInt(); buf.copyOfRange(i, i + n).also { i += n } }
                5 -> buf.copyOfRange(i, i + 4).also { i += 4 }
                1 -> buf.copyOfRange(i, i + 8).also { i += 8 }
                else -> return out
            }
            out.getOrPut(num) { mutableListOf() }.add(v)
        }
        return out
    }

    /** "80:E1:26:AA:BB:CC" (display order) -> 6 bytes, or null. */
    fun parseMac(s: String): ByteArray? {
        val parts = s.trim().split(':', '-')
        if (parts.size != 6) return null
        return try { ByteArray(6) { parts[it].toInt(16).toByte() } } catch (e: NumberFormatException) { null }
    }

    fun macString(b: ByteArray) = b.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

    /** DevCfg{1: 6 RING_CONNECT_INFO, 2: magic, 5: RingInfo{1: connect, 2: MAC reversed}}. Goes to the LEFT arm. */
    fun introducePayload(ringMac: ByteArray, connect: Boolean = true): ByteArray =
        pb(mapOf(1 to 6, 2 to MAGIC_INTRODUCE, 5 to mapOf(1 to (if (connect) 1 else 0), 2 to ringMac.reversedArray())))

    /** G2SettingPackage{1: 1, 2: magic, 3: {13: {2: {1: app, 2: displayOffEnable}}}}. Goes to the RIGHT arm. */
    fun shortcutPayload(app: Int): ByteArray =
        pb(mapOf(1 to 1, 2 to MAGIC_SHORTCUT, 3 to mapOf(13 to mapOf(2 to mapOf(1 to app, 2 to 1)))))

    // ---- ring side (bae80011 notifications) ----
    const val GESTURE_TAP = 0x01
    const val GESTURE_DOUBLE_TAP = 0x02
    const val GESTURE_SCROLL_UP = 0x04
    const val GESTURE_SCROLL_DOWN = 0x05
    const val GESTURE_RELEASE = 0x08
    const val GESTURE_TAP_HOLD = 0x09

    /** 00 09 61 00 TYPE 00 00 TICK_LE32 */
    fun touch(type: Int, tickMs: Long): ByteArray {
        val t = tickMs.toInt()
        return byteArrayOf(0x00, 0x09, 0x61, 0x00, type.toByte(), 0x00, 0x00,
            t.toByte(), (t shr 8).toByte(), (t shr 16).toByte(), (t shr 24).toByte())
    }

    val BATTERY = bytes(0x00, 0x09, 0x8B, 0x00, 0x64, 0x00)
    val TOUCH_OK = bytes(0x00, 0x09, 0x85, 0x01, 0x01, 0x00, 0x00, 0x00)
    val WORN = bytes(0x00, 0x09, 0x8C, 0x00, 0x01, 0x00)
    val HEARTBEAT = bytes(0x00, 0x09, 0x94, 0x00, 0x00, 0x00, 0x00, 0x00)

    /** What the ring answers to a glasses write on bae80010 (the opcode is byte 2). */
    fun repliesTo(write: ByteArray): List<ByteArray> {
        if (write.size < 3) return emptyList()
        return when (write[2].toInt() and 0xFF) {
            0x85 -> listOf(TOUCH_OK, WORN)
            0x89 -> listOf(HEARTBEAT)
            0x88 -> listOf(BATTERY)
            else -> emptyList()
        }
    }

    fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
}

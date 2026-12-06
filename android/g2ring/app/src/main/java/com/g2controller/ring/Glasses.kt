package com.g2controller.ring

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

/**
 * Talks to one G2 arm as a BLE central, alongside the Even app (Android shares the
 * link with a bonded, already-connected device). Sends one EUS message and waits
 * for its ack, then disconnects.
 */
@SuppressLint("MissingPermission")
object Glasses {
    private val UUID_WRITE = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e5401")
    private val UUID_NOTIFY = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e5402")
    private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    /** Bonded arm by name, e.g. "EVEN G2_32_L_E4EC9B". side = 'L' or 'R'. */
    fun findArm(ctx: Context, side: Char): BluetoothDevice? {
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return null
        return adapter.bondedDevices.firstOrNull {
            val n = it.name ?: ""
            n.startsWith("EVEN G2") && n.contains("_${side}_")
        }
    }

    /** Result: ack = the reply payload (null if none); ring = ring status from an introduce, if seen. */
    data class Result(val error: String?, val ack: ByteArray?, val ringConnected: Boolean?)

    private var busy = false

    /** Introduce a ring (display-order MAC) to the LEFT arm. */
    fun introduce(ctx: Context, ringMac: ByteArray, connect: Boolean = true, done: (Result) -> Unit) {
        val arm = findArm(ctx, 'L') ?: return done(Result("left arm not paired with this phone", null, null))
        send(ctx, arm, Proto.SID_DEVICE, 0x00, Proto.introducePayload(ringMac, connect), Proto.MAGIC_INTRODUCE,
            waitForRing = connect, done = done)
    }

    /** Set the ring long-press shortcut on the RIGHT arm (2 = menu). The Even app resets it on every connect. */
    fun setShortcut(ctx: Context, app: Int, done: (Result) -> Unit) {
        val arm = findArm(ctx, 'R') ?: return done(Result("right arm not paired with this phone", null, null))
        send(ctx, arm, Proto.SID_SETTINGS, 0x20, Proto.shortcutPayload(app), Proto.MAGIC_SHORTCUT, false, done)
    }

    private fun send(
        ctx: Context, arm: BluetoothDevice, sid: Int, flag: Int, payload: ByteArray, magic: Int,
        waitForRing: Boolean, done: (Result) -> Unit,
    ) {
        val main = Handler(Looper.getMainLooper())
        if (busy) return done(Result("already sending, try again in a few seconds", null, null))
        busy = true
        val frames = Proto.frames(payload, (System.currentTimeMillis() / 1000 % 200).toInt() + 20, sid, flag)
        val parts = HashMap<Int, HashMap<Int, ByteArray>>()
        var gatt: BluetoothGatt? = null
        var writeChar: BluetoothGattCharacteristic? = null
        var next = 0
        var ack: ByteArray? = null
        var ring: Boolean? = null
        var finished = false

        fun finish(error: String?) {
            if (finished) return
            finished = true
            main.removeCallbacksAndMessages(null)
            gatt?.disconnect(); gatt?.close()
            busy = false
            AppLog.add("${arm.name}: ${error ?: "done"}")
            main.post { done(Result(error, ack, ring)) }
        }
        val connectTimeout = Runnable { finish("timed out connecting") }

        fun writeNext(g: BluetoothGatt) {
            val c = writeChar ?: return
            if (next >= frames.size) {
                // All sent: wait for the ack (and for an introduce, the ring status).
                main.postDelayed({ finish(if (ack == null) "no reply (wrong arm?)" else null) }, if (waitForRing) 15000 else 4000)
                return
            }
            val f = frames[next++]
            val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            AppLog.add("> ${Proto.hex(f)}")
            val rc = g.writeCharacteristic(c, f, type)
            if (rc != BluetoothGatt.GATT_SUCCESS) finish("write refused ($rc)")
        }

        fun onFrame(raw: ByteArray) {
            if (raw.size < 8 || raw[0] != 0xAA.toByte()) return
            val seq = raw[2].toInt() and 0xFF; val len = raw[3].toInt() and 0xFF
            val total = raw[4].toInt() and 0xFF; val index = raw[5].toInt() and 0xFF
            val rsid = raw[6].toInt() and 0xFF
            var piece = raw.copyOfRange(8, minOf(raw.size, 8 + len))
            if (total > 1) {
                val p = parts.getOrPut(seq) { HashMap() }; p[index] = piece
                if (p.size < total) return
                piece = (1..total).fold(ByteArray(0)) { a, i -> a + (p[i] ?: ByteArray(0)) }; parts.remove(seq)
            }
            if (piece.size < 2) return
            val body = piece.copyOfRange(0, piece.size - 2)
            val msg = try { Proto.decode(body) } catch (e: Exception) { return }
            AppLog.add("< sid ${"%02X".format(rsid)} ${Proto.hex(body)}")
            if (rsid == sid && (msg[2]?.firstOrNull() as? Long)?.toInt() == magic) ack = body
            val status = msg[5]?.firstOrNull() as? ByteArray
            if (rsid == Proto.SID_DEVICE && status != null && status.isNotEmpty()) {
                val info = try { Proto.decode(status) } catch (e: Exception) { return }
                ring = info[1] == listOf<Any>(1L) && !info.containsKey(4)
                AppLog.add("ring status: ${if (ring == true) "CONNECTED" else "not connected"}")
                if (ring == true) main.post { finish(null) }
            }
            if (!waitForRing && ack != null) main.post { finish(null) }
        }

        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                main.post {
                    if (newState == BluetoothProfile.STATE_CONNECTED) {
                        main.removeCallbacks(connectTimeout)
                        AppLog.add("${arm.name}: connected, setting MTU")
                        if (!g.requestMtu(247)) g.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        finish(if (ack != null) null else "disconnected (status $status)")
                    }
                }
            }

            override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
                main.post { g.discoverServices() }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                main.post {
                    val w = g.services.firstNotNullOfOrNull { it.getCharacteristic(UUID_WRITE) }
                    val n = g.services.firstNotNullOfOrNull { it.getCharacteristic(UUID_NOTIFY) }
                    if (w == null || n == null) return@post finish("glasses service not found")
                    writeChar = w
                    g.setCharacteristicNotification(n, true)
                    val d = n.getDescriptor(CCCD)
                    if (d == null || g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) != BluetoothGatt.GATT_SUCCESS) {
                        writeNext(g)
                    }
                }
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
                main.post { writeNext(g) }
            }

            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
                main.post {
                    if (status != BluetoothGatt.GATT_SUCCESS) finish("write failed ($status)") else writeNext(g)
                }
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
                val v = value.copyOf()
                main.post { onFrame(v) }
            }
        }

        AppLog.add("${arm.name}: connecting")
        gatt = arm.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        main.postDelayed(connectTimeout, 20000)
    }
}

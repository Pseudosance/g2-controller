package com.g2controller.ring

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.os.SystemClock
import java.util.UUID

/**
 * The phone as an Even R1 ring: the same GATT service and replies as the Flipper app
 * (flipper/apps/g2_ring). EXPERIMENTAL: Android advertises from a changing private
 * address, and we can't choose attribute handles, so the glasses may never connect.
 */
@SuppressLint("MissingPermission")
object Ring {
    private fun r1(short: String) = UUID.fromString("bae8$short-4f05-4503-8e65-3af1f7329d1f")
    private val SERVICE = r1("0001")
    private val PAD = r1("00f0")
    private val WRITE = r1("0010")
    private val NOTIFY = r1("0011")
    private val WRITE_HEALTH = r1("0012")
    private val NOTIFY_HEALTH = r1("0013")
    private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val BATTERY_SVC = ParcelUuid.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private const val MENU_HOLD_MS = 800L
    private const val MIN_GAP_MS = 100L

    private val main = Handler(Looper.getMainLooper())
    private var server: BluetoothGattServer? = null
    private var notifyChar: BluetoothGattCharacteristic? = null
    private var advertising: AdvertisingSet? = null
    private var glasses: BluetoothDevice? = null
    private val queue = ArrayDeque<ByteArray>()
    private var sending = false
    private var lastReport = 0L
    private var pads = 1

    var running = false; private set
    var status = "stopped"; private set
    var onStatus: ((String) -> Unit)? = null

    private fun setStatus(s: String) { status = s; main.post { onStatus?.invoke(s) } }

    /** phoneMac: this phone's Bluetooth address (display order), put in the manufacturer data like a real R1. */
    fun start(ctx: Context, phoneMac: ByteArray?) {
        if (running) return
        val bm = ctx.getSystemService(BluetoothManager::class.java)
        val adapter = bm?.adapter
        if (adapter == null || !adapter.isEnabled) { AppLog.add("ring: Bluetooth is off"); return }
        running = true
        pads = 1
        server = bm.openGattServer(ctx, callback)
        addService()
        val params = AdvertisingSetParameters.Builder()
            .setLegacyMode(true).setConnectable(true).setScannable(true)
            .setInterval(AdvertisingSetParameters.INTERVAL_LOW)
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)
            .build()
        val data = AdvertiseData.Builder().addServiceUuid(BATTERY_SVC).build()
        val scan = AdvertiseData.Builder().apply {
            if (phoneMac != null) addManufacturerData(0x5245, phoneMac)
        }.build()
        adapter.bluetoothLeAdvertiser?.startAdvertisingSet(params, data, scan, null, null, advCallback)
            ?: AppLog.add("ring: this phone can't advertise")
        setStatus("advertising, waiting for the glasses")
    }

    fun stop() {
        if (!running) return
        running = false
        val bm = server
        try {
            (glasses)?.let { bm?.cancelConnection(it) }
        } catch (_: Exception) {}
        android.bluetooth.BluetoothAdapter.getDefaultAdapter()?.bluetoothLeAdvertiser?.stopAdvertisingSet(advCallback)
        server?.close(); server = null
        notifyChar = null; glasses = null; queue.clear(); sending = false
        main.removeCallbacksAndMessages(null)
        setStatus("stopped")
        AppLog.add("ring: stopped")
    }

    private fun addService() {
        val s = BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        val w = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
        val wp = BluetoothGattCharacteristic.PERMISSION_WRITE
        repeat(pads) { i ->
            // Placeholders push bae80010/0011 toward the handles a real R1 uses (value 16 / 18, CCCD 19).
            s.addCharacteristic(BluetoothGattCharacteristic(if (i == 0) PAD else r1("00f" + "%x".format(i)), w, wp))
        }
        s.addCharacteristic(BluetoothGattCharacteristic(WRITE, w, wp))
        val n = BluetoothGattCharacteristic(NOTIFY, BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ)
        n.addDescriptor(BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        s.addCharacteristic(n)
        s.addCharacteristic(BluetoothGattCharacteristic(WRITE_HEALTH, w, wp))
        val nh = BluetoothGattCharacteristic(NOTIFY_HEALTH, BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0)
        nh.addDescriptor(BluetoothGattDescriptor(CCCD, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
        s.addCharacteristic(nh)
        notifyChar = n
        server?.addService(s)
    }

    private val advCallback = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(set: AdvertisingSet?, txPower: Int, status: Int) {
            advertising = set
            AppLog.add(if (status == ADVERTISE_SUCCESS) "ring: advertising (tx $txPower)" else "ring: advertising failed ($status)")
        }
    }

    private val callback = object : BluetoothGattServerCallback() {
        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            val handles = service.characteristics.joinToString(" ") {
                "${it.uuid.toString().substring(4, 8)}=${it.instanceId}"
            }
            AppLog.add("ring: service added (status $status), value handles $handles")
            val write = service.getCharacteristic(WRITE)?.instanceId ?: return
            // A real R1's bae80010 value sits at 16. Each extra placeholder moves it up by 2.
            val gap = 16 - write
            if (gap > 0 && gap % 2 == 0 && pads < 8) {
                pads += gap / 2
                AppLog.add("ring: re-adding with $pads placeholders to line up the handles")
                server?.removeService(service)
                main.post { addService() }
            } else if (gap != 0) {
                AppLog.add("ring: handles can't match a real ring (bae80010 at $write, want 16)")
            }
        }

        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                AppLog.add("ring: ${device.address} connected")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                AppLog.add("ring: ${device.address} disconnected (status $status)")
                if (device == glasses) {
                    glasses = null; queue.clear(); sending = false
                    if (running) setStatus("glasses disconnected, advertising")
                }
            }
        }

        override fun onCharacteristicReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, c: BluetoothGattCharacteristic) {
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, ByteArray(0))
        }

        override fun onDescriptorReadRequest(device: BluetoothDevice, requestId: Int, offset: Int, d: BluetoothGattDescriptor) {
            val on = device == glasses && d.characteristic.uuid == NOTIFY
            server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0,
                if (on) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, d: BluetoothGattDescriptor,
            prepared: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            val v = value ?: ByteArray(0)
            AppLog.add("ring: ${device.address} CCCD ${d.characteristic.uuid.toString().substring(4, 8)} = ${Proto.hex(v)}")
            if (d.characteristic.uuid == NOTIFY && v.isNotEmpty() && v[0].toInt() and 1 != 0) {
                glasses = device
                setStatus("glasses connected")
                send(Proto.BATTERY)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, c: BluetoothGattCharacteristic,
            prepared: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray?,
        ) {
            if (responseNeeded) server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
            val v = value ?: return
            val op = if (v.size >= 3) v[2].toInt() and 0xFF else -1
            if (op != 0x89 && op != 0x94) AppLog.add("ring: < ${c.uuid.toString().substring(4, 8)} ${Proto.hex(v)}")
            if (c.uuid != WRITE) return
            if (glasses == null) { glasses = device; setStatus("glasses connected") }
            Proto.repliesTo(v).forEach { send(it) }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            main.post { sending = false; pump() }
        }
    }

    private fun send(value: ByteArray) {
        main.post { queue.addLast(value); pump() }
    }

    private fun pump() {
        if (sending) return
        val dev = glasses ?: return queue.clear()
        val c = notifyChar ?: return
        val v = queue.removeFirstOrNull() ?: return
        val rc = server?.notifyCharacteristicChanged(dev, c, false, v) ?: return
        if (rc == BluetoothGatt.GATT_SUCCESS) sending = true else { AppLog.add("ring: notify refused ($rc)"); pump() }
    }

    /** Send one gesture report. Returns false if the glasses aren't connected. */
    fun gesture(type: Int): Boolean {
        if (glasses == null) { AppLog.add("ring: not connected to the glasses"); return false }
        val now = SystemClock.uptimeMillis()
        if (now - lastReport < MIN_GAP_MS && type != Proto.GESTURE_RELEASE) return true
        lastReport = now
        send(Proto.touch(type, now))
        return true
    }

    /** Menu = tap-and-hold (0x09), then release (0x08) 0.8 s later. */
    fun menu() {
        if (gesture(Proto.GESTURE_TAP_HOLD)) main.postDelayed({ gesture(Proto.GESTURE_RELEASE) }, MENU_HOLD_MS)
    }
}

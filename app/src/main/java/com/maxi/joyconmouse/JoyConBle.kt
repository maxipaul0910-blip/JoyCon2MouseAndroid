package com.maxi.joyconmouse

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

/**
 * Minimal Joy-Con 2 BLE client: scan (SYNC mode), connect, enable the input
 * stream, and parse the 63-byte report. Protocol constants come from the
 * community reverse-engineering (see README).
 */
@SuppressLint("MissingPermission")
class JoyConBle(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val listener: Listener,
) {
    interface Listener {
        fun onStatus(text: String)
        fun onPacket(p: Packet)
        fun onDisconnected()
    }

    /** Parsed subset of the input report. Stick values are -1..1, +Y is up. */
    class Packet(
        val buttons: Int,
        val stickX: Float,
        val stickY: Float,
        val mouseX: Int,
        val mouseY: Int,
        val distance: Int,
    )

    companion object {
        const val NINTENDO_COMPANY_ID = 0x0553
        const val PID_JOYCON_R = 0x2066
        const val PID_JOYCON_L = 0x2067

        val SERVICE_UUID: UUID = UUID.fromString("ab7de9be-89fe-49ad-828f-118f09df7fd0")
        val NOTIFY_UUID: UUID = UUID.fromString("ab7de9be-89fe-49ad-828f-118f09df7fd2")
        val WRITE_UUID: UUID = UUID.fromString("649d4ac9-8eb7-4e6c-af44-1ea54fe5f005")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        // Feature mask 0xFF turns on everything incl. the optical mouse sensor.
        private val CMD_FEATURES_1 = byteArrayOf(0x0C, 0x91.toByte(), 0x01, 0x02, 0x00, 0x04, 0x00, 0x00, 0xFF.toByte(), 0x00, 0x00, 0x00)
        private val CMD_FEATURES_2 = byteArrayOf(0x0C, 0x91.toByte(), 0x01, 0x04, 0x00, 0x04, 0x00, 0x00, 0xFF.toByte(), 0x00, 0x00, 0x00)
        // Player LED 1 on (also a visible "init worked" cue).
        private val CMD_LED_P1 = byteArrayOf(0x09, 0x91.toByte(), 0x01, 0x07, 0x00, 0x08, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0, 0)

        private const val STICK_CENTER = 2048f
        private const val STICK_RANGE = 1250f
    }

    private val main = Handler(Looper.getMainLooper())
    private var scanning = false
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private var isRight = true

    // ---- Scanning -------------------------------------------------------

    fun startScan() {
        if (scanning) return
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            listener.onStatus("Bluetooth is off")
            return
        }
        val filter = ScanFilter.Builder()
            .setManufacturerData(NINTENDO_COMPANY_ID, byteArrayOf())
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanning = true
        scanner.startScan(listOf(filter), settings, scanCallback)
        listener.onStatus("Scanning… hold the small SYNC button on the Joy-Con until its LEDs sweep")
        // Stop after 30 s so we don't scan forever.
        main.postDelayed({ if (scanning) { stopScan(); listener.onStatus("Scan timed out. Tap Scan and hold SYNC again.") } }, 30_000)
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        try { adapter.bluetoothLeScanner?.stopScan(scanCallback) } catch (_: Exception) {}
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val md = result.scanRecord?.getManufacturerSpecificData(NINTENDO_COMPANY_ID) ?: return
            if (md.size < 16) return
            val pid = (md[5].toInt() and 0xFF) or ((md[6].toInt() and 0xFF) shl 8)
            if (pid != PID_JOYCON_R && pid != PID_JOYCON_L) return // only Joy-Con 2 has the mouse sensor
            // In SYNC mode the bonded-host MAC (bytes 10..15) is zeroed.
            for (i in 10..15) if (md[i].toInt() != 0) return
            isRight = pid == PID_JOYCON_R
            stopScan()
            listener.onStatus("Found Joy-Con 2 (${if (isRight) "R" else "L"}), connecting…")
            connect(result.device)
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            listener.onStatus("Scan failed (error $errorCode)")
        }
    }

    // ---- Connection -----------------------------------------------------

    private fun connect(device: BluetoothDevice) {
        gatt?.close()
        gatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    fun disconnect() {
        stopScan()
        gatt?.let {
            try { it.disconnect() } catch (_: Exception) {}
            try { it.close() } catch (_: Exception) {}
        }
        gatt = null
        writeChar = null
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                // 23-byte default MTU truncates the 63-byte report.
                main.postDelayed({ if (!g.requestMtu(247)) g.discoverServices() }, 300)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                try { g.close() } catch (_: Exception) {}
                if (gatt === g) gatt = null
                writeChar = null
                main.post { listener.onDisconnected() }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val notify = g.getService(SERVICE_UUID)?.getCharacteristic(NOTIFY_UUID)
            var write: BluetoothGattCharacteristic? = null
            for (s in g.services) {
                write = s.getCharacteristic(WRITE_UUID)
                if (write != null) break
            }
            if (notify == null || write == null) {
                main.post { listener.onStatus("Connected, but the expected Joy-Con 2 characteristics weren't found") }
                return
            }
            writeChar = write.also { it.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE }
            g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
            g.setCharacteristicNotification(notify, true)
            val cccd = notify.getDescriptor(CCCD_UUID)
            if (cccd == null) {
                main.post { listener.onStatus("Input characteristic has no CCCD") }
                return
            }
            @Suppress("DEPRECATION")
            run {
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(cccd)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            // Init commands, 500 ms apart (the controller needs the gap).
            main.postDelayed({ send(g, CMD_FEATURES_1) }, 300)
            main.postDelayed({ send(g, CMD_FEATURES_2) }, 800)
            main.postDelayed({ send(g, CMD_LED_P1) }, 1300)
            main.postDelayed({
                listener.onStatus("Connected. Stand the Joy-Con on its rail on a flat surface and slide it.")
            }, 1400)
        }

        // API 33+ delivers the value directly; older versions use the characteristic.
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            parse(value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            c.value?.let { parse(it) }
        }
    }

    @Suppress("DEPRECATION")
    private fun send(g: BluetoothGatt, data: ByteArray) {
        val c = writeChar ?: return
        c.value = data
        g.writeCharacteristic(c)
    }

    // ---- Report parsing -------------------------------------------------

    private fun parse(v: ByteArray) {
        if (v.size < 0x18) return
        fun u8(i: Int) = v[i].toInt() and 0xFF
        fun s16(i: Int) = ((v[i + 1].toInt() shl 8) or u8(i)).toShort().toInt()

        val buttons = u8(3) or (u8(4) shl 8) or (u8(5) shl 16) or (u8(6) shl 24)

        // Own-side stick: right Joy-Con at 0x0D, left at 0x0A (two packed 12-bit values).
        val so = if (isRight) 0x0D else 0x0A
        val rawX = u8(so) or ((u8(so + 1) and 0x0F) shl 8)
        val rawY = (u8(so + 1) shr 4) or (u8(so + 2) shl 4)
        val sx = ((rawX - STICK_CENTER) / STICK_RANGE).coerceIn(-1f, 1f)
        val sy = ((rawY - STICK_CENTER) / STICK_RANGE).coerceIn(-1f, 1f)

        listener.onPacket(Packet(buttons, sx, sy, s16(0x10), s16(0x12), s16(0x16)))
    }
}

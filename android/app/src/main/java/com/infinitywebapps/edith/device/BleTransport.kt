package com.infinitywebapps.edith.device

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import com.infinitywebapps.edith.protocol.FrameTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

data class ScannedDevice(val address: String, val name: String, val rssi: Int)

enum class BleState { IDLE, SCANNING, CONNECTING, DISCOVERING, CONNECTED, DISCONNECTED, ERROR }

/**
 * BLE GATT central for the EDITH glasses (protocol/PROTOCOL.md §1). Pairing is handled by Android: the RX/TX
 * characteristics require an encrypted link, so the first write triggers the system pairing dialog where the
 * user enters the passkey shown on the OLED. All GATT operations are serialized.
 *
 * Callers must hold BLUETOOTH_SCAN / BLUETOOTH_CONNECT (Android 12+) before use; the UI requests them.
 */
@SuppressLint("MissingPermission")
class BleTransport(private val context: Context, private val scope: CoroutineScope) : FrameTransport {
    companion object {
        val SERVICE: UUID = UUID.fromString("e3d10001-6a4b-4f2e-9c1a-0d17e5a10001")
        val RX: UUID = UUID.fromString("e3d10002-6a4b-4f2e-9c1a-0d17e5a10001")
        val TX: UUID = UUID.fromString("e3d10003-6a4b-4f2e-9c1a-0d17e5a10001")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val TAG = "EdithBle"
    }

    private val adapter: BluetoothAdapter? = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private val _state = MutableStateFlow(BleState.IDLE)
    val state: StateFlow<BleState> = _state
    private val _scan = MutableStateFlow<List<ScannedDevice>>(emptyList())
    val scanResults: StateFlow<List<ScannedDevice>> = _scan
    private val _rssi = MutableStateFlow(0)
    val rssi: StateFlow<Int> = _rssi
    var lastError: String? = null; private set

    var onFrame: ((ByteArray) -> Unit)? = null
    var onConnected: (() -> Unit)? = null
    var onDisconnected: (() -> Unit)? = null

    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private var mtu = 23
    private val opLock = Mutex()
    private var pendingWrite: CompletableDeferred<Boolean>? = null
    private var target: String? = null
    private var reconnectJob: Job? = null
    private var userDisconnect = false
    private var backoffMs = 1000L

    val bluetoothAvailable get() = adapter != null
    val bluetoothEnabled get() = adapter?.isEnabled == true

    override val maxFrame: Int get() = (mtu - 3).coerceIn(20, 244)

    // ---------------------------------------------------------------- scanning

    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val d = ScannedDevice(result.device.address, result.scanRecord?.deviceName ?: result.device.name ?: "EDITH", result.rssi)
            _scan.value = (_scan.value.filter { it.address != d.address } + d).sortedByDescending { it.rssi }
        }
        override fun onScanFailed(errorCode: Int) { lastError = "Scan failed ($errorCode)"; _state.value = BleState.ERROR }
    }

    fun startScan() {
        val s = adapter?.bluetoothLeScanner ?: run { lastError = "Bluetooth is off"; _state.value = BleState.ERROR; return }
        _scan.value = emptyList()
        _state.value = BleState.SCANNING
        s.startScan(
            listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build()),
            ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), scanCb,
        )
        scope.launch { delay(15000); stopScan() }
    }

    fun stopScan() {
        runCatching { adapter?.bluetoothLeScanner?.stopScan(scanCb) }
        if (_state.value == BleState.SCANNING) _state.value = BleState.IDLE
    }

    // ---------------------------------------------------------------- connection

    fun connect(address: String) {
        stopScan()
        userDisconnect = false
        target = address
        val dev: BluetoothDevice = adapter?.getRemoteDevice(address) ?: return
        _state.value = BleState.CONNECTING
        gatt?.close()
        gatt = if (Build.VERSION.SDK_INT >= 23) dev.connectGatt(context, false, cb, BluetoothDevice.TRANSPORT_LE)
        else dev.connectGatt(context, false, cb)
    }

    fun disconnect() {
        userDisconnect = true
        reconnectJob?.cancel()
        gatt?.disconnect()
        gatt?.close()
        gatt = null
        rx = null
        _state.value = BleState.DISCONNECTED
    }

    /** Removes the system bond (used by "Forget device"). */
    fun removeBond(address: String) {
        val dev = adapter?.getRemoteDevice(address) ?: return
        runCatching { dev.javaClass.getMethod("removeBond").invoke(dev) }
    }

    fun readRssi() { gatt?.readRemoteRssi() }

    private fun scheduleReconnect() {
        val addr = target ?: return
        if (userDisconnect) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(backoffMs)
            backoffMs = (backoffMs * 2).coerceAtMost(30000)
            connect(addr)
        }
    }

    private val cb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                _state.value = BleState.DISCOVERING
                g.requestMtu(247)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                rx = null
                pendingWrite?.complete(false)
                g.close()
                if (gatt === g) gatt = null
                _state.value = BleState.DISCONNECTED
                onDisconnected?.invoke()
                if (status != BluetoothGatt.GATT_SUCCESS) lastError = "Link lost (status $status)"
                scheduleReconnect()
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, newMtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) mtu = newMtu
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val svc = g.getService(SERVICE)
            if (svc == null) { lastError = "EDITH service not found"; _state.value = BleState.ERROR; g.disconnect(); return }
            rx = svc.getCharacteristic(RX)
            val tx = svc.getCharacteristic(TX)
            g.setCharacteristicNotification(tx, true)
            val desc = tx.getDescriptor(CCCD)
            if (Build.VERSION.SDK_INT >= 33) g.writeDescriptor(desc, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            else @Suppress("DEPRECATION") run { desc.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(desc) }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                backoffMs = 1000
                _state.value = BleState.CONNECTED
                onConnected?.invoke()
            } else {
                // Insufficient authentication: Android starts bonding; we retry once bonded.
                Log.w(TAG, "CCCD write status $status (pairing in progress?)")
                scope.launch { delay(3000); runCatching { onServicesDiscovered(g, BluetoothGatt.GATT_SUCCESS) } }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION") if (c.uuid == TX) onFrame?.invoke(c.value)
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            if (c.uuid == TX) onFrame?.invoke(value)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            pendingWrite?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onReadRemoteRssi(g: BluetoothGatt, rssi: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) _rssi.value = rssi
        }
    }

    override suspend fun write(frame: ByteArray): Boolean = opLock.withLock {
        val g = gatt ?: return false
        val c = rx ?: return false
        if (_state.value != BleState.CONNECTED) return false
        val done = CompletableDeferred<Boolean>()
        pendingWrite = done
        val started = if (Build.VERSION.SDK_INT >= 33) {
            g.writeCharacteristic(c, frame, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothGatt.GATT_SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run { c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT; c.value = frame; g.writeCharacteristic(c) }
        }
        if (!started) return false
        withTimeoutOrNull(2000) { done.await() } ?: false
    }
}

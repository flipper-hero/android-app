package hero.flipper.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.os.Build
import hero.flipper.agent.Pm5Error
import hero.flipper.kit.FlipperTransport
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

object Pm5BleUuids {
    val SERVICE: UUID = UUID.fromString("0000ae86-0000-1000-8000-00805f9b34fb")
    val DATA_CHAR: UUID = UUID.fromString("0000ae88-0000-1000-8000-00805f9b34fb")
    val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

data class FoundPm5(val name: String, val rssi: Int, val device: BluetoothDevice)

/** Scan results matching PM5 BWM GATT service (0xAE86) or Proxmark name. */
class Pm5ScanCallback(private val onFound: (FoundPm5) -> Unit) : ScanCallback() {
    override fun onScanResult(callbackType: Int, result: ScanResult) {
        val name = result.scanRecord?.deviceName
            ?: try { result.device.name } catch (_: SecurityException) { null }
            ?: ""
        val hasService = result.scanRecord?.serviceUuids?.any { it.uuid == Pm5BleUuids.SERVICE } == true
        if (!hasService && !name.contains("proxmark", ignoreCase = true)) return
        onFound(FoundPm5(name.ifBlank { "Proxmark5" }, result.rssi, result.device))
    }
}

/** GATT transport over PM5 BWM BLE service 0xAE86 / characteristic 0xAE88. */
@SuppressLint("MissingPermission")
class Pm5BleTransport(
    context: Context,
    device: BluetoothDevice,
) : FlipperTransport {
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private val writeMutex = Mutex()
    private val ready = CompletableDeferred<Unit>()
    private val disconnectedNotified = AtomicBoolean(false)

    @Volatile private var mtu = 23
    @Volatile private var closed = false
    @Volatile private var dataChar: BluetoothGattCharacteristic? = null
    @Volatile private var useWriteWithoutResponse = false
    @Volatile private var pendingWrite: CompletableDeferred<Unit>? = null
    @Volatile private var gatt: BluetoothGatt? = null

    var onDisconnected: (() -> Unit)? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(Pm5Error.Transport("BLE connection failed ($status)"))
                notifyDisconnected()
            } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (!gatt.requestMtu(247) && !gatt.discoverServices()) {
                    fail(Pm5Error.Transport("BLE service discovery failed to start"))
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                fail(Pm5Error.NotConnected())
                notifyDisconnected()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS && mtu > 3) {
                this@Pm5BleTransport.mtu = mtu
            }
            if (!gatt.discoverServices()) {
                fail(Pm5Error.Transport("BLE service discovery failed to start"))
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(Pm5Error.Transport("BLE service discovery failed ($status)"))
                return
            }
            val service = gatt.getService(Pm5BleUuids.SERVICE)
            val char = service?.getCharacteristic(Pm5BleUuids.DATA_CHAR)
            if (char == null) {
                fail(Pm5Error.Transport("PM5 BWM characteristic 0xAE88 missing"))
                return
            }
            dataChar = char
            useWriteWithoutResponse = (char.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
            enableNotify(gatt, char)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(Pm5Error.Transport("PM5 notification subscription failed ($status)"))
                return
            }
            if (descriptor.characteristic.uuid == Pm5BleUuids.DATA_CHAR && !ready.isCompleted) {
                ready.complete(Unit)
            }
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (characteristic.uuid == Pm5BleUuids.DATA_CHAR && value.isNotEmpty()) {
                incomingChannel.trySend(value.copyOf())
            }
        }

        @Deprecated("legacy callback")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            if (characteristic.uuid == Pm5BleUuids.DATA_CHAR && value.isNotEmpty()) {
                incomingChannel.trySend(value.copyOf())
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (characteristic.uuid != Pm5BleUuids.DATA_CHAR) return
            val pending = pendingWrite
            pendingWrite = null
            if (status == BluetoothGatt.GATT_SUCCESS) {
                pending?.complete(Unit)
            } else {
                pending?.completeExceptionally(Pm5Error.Transport("PM5 BLE write failed ($status)"))
            }
        }
    }

    init {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    suspend fun awaitReady() {
        withTimeout(30_000) { ready.await() }
    }

    override suspend fun send(data: ByteArray) {
        val target = dataChar ?: throw Pm5Error.NotConnected()
        writeMutex.withLock {
            val limit = (mtu - 3).coerceIn(20, 240)
            var offset = 0
            while (offset < data.size) {
                val end = minOf(offset + limit, data.size)
                val chunk = data.copyOfRange(offset, end)
                writeChunk(target, chunk)
                offset = end
                if (useWriteWithoutResponse && data.size > limit && offset < data.size) {
                    delay(8)
                }
            }
        }
    }

    override suspend fun close() {
        closed = true
        if (!ready.isCompleted) ready.completeExceptionally(Pm5Error.NotConnected())
        pendingWrite?.completeExceptionally(Pm5Error.NotConnected())
        pendingWrite = null
        incomingChannel.close()
        runCatching { gatt?.disconnect() }
        gatt?.close()
        gatt = null
    }

    private suspend fun writeChunk(characteristic: BluetoothGattCharacteristic, chunk: ByteArray) {
        val active = gatt ?: throw Pm5Error.NotConnected()
        val chosenType = if (useWriteWithoutResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        if (useWriteWithoutResponse) {
            for (attempt in 0 until 4) {
                if (closed) throw Pm5Error.NotConnected()
                val ok = dispatchWrite(active, characteristic, chunk, chosenType)
                if (ok) return
                delay(20)
            }
            throw Pm5Error.Transport("PM5 BLE write busy")
        }
        val done = CompletableDeferred<Unit>()
        pendingWrite = done
        try {
            if (!dispatchWrite(active, characteristic, chunk, chosenType)) {
                throw Pm5Error.Transport("PM5 BLE write rejected")
            }
            withTimeout(10_000) { done.await() }
        } finally {
            if (pendingWrite === done) pendingWrite = null
        }
    }

    private fun dispatchWrite(
        active: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        chunk: ByteArray,
        writeType: Int,
    ): Boolean = if (Build.VERSION.SDK_INT >= 33) {
        active.writeCharacteristic(characteristic, chunk, writeType) == BluetoothStatusCodes.SUCCESS
    } else {
        @Suppress("DEPRECATION")
        characteristic.writeType = writeType
        @Suppress("DEPRECATION")
        characteristic.value = chunk
        @Suppress("DEPRECATION")
        active.writeCharacteristic(characteristic)
    }

    private fun enableNotify(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            fail(Pm5Error.Transport("PM5 notifications unavailable"))
            return
        }
        val descriptor = characteristic.getDescriptor(Pm5BleUuids.CLIENT_CONFIG)
            ?: run { fail(Pm5Error.Transport("PM5 CCCD descriptor missing")); return }
        val value = if ((characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (gatt.writeDescriptor(descriptor, value) != BluetoothStatusCodes.SUCCESS) {
                fail(Pm5Error.Transport("PM5 notification request failed"))
            }
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            if (!gatt.writeDescriptor(descriptor)) {
                fail(Pm5Error.Transport("PM5 notification request failed"))
            }
        }
    }

    private fun notifyDisconnected() {
        if (disconnectedNotified.compareAndSet(false, true)) {
            onDisconnected?.invoke()
        }
    }

    private fun fail(error: Exception) {
        closed = true
        if (!ready.isCompleted) ready.completeExceptionally(error)
        pendingWrite?.completeExceptionally(error)
        pendingWrite = null
        incomingChannel.close(error)
    }
}

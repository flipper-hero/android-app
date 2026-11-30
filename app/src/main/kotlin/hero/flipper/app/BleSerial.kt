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
import hero.flipper.kit.CreditWindow
import hero.flipper.kit.FlipperLog
import hero.flipper.kit.FlipperSerial
import hero.flipper.kit.FlipperTransport
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

data class FoundFlipper(val name: String, val rssi: Int, val device: BluetoothDevice)

/** Scan results that look like a Flipper, by advertised service or name. */
class FlipperScanCallback(private val onFound: (FoundFlipper) -> Unit) : ScanCallback() {
    override fun onScanResult(callbackType: Int, result: ScanResult) {
        val name = result.scanRecord?.deviceName ?: try { result.device.name } catch (_: SecurityException) { null } ?: ""
        val uuids = result.scanRecord?.serviceUuids?.map { it.uuid.toString() }.orEmpty()
        if (!FlipperSerial.isFlipperAdvertisement(uuids, name)) return
        onFound(FoundFlipper(name.ifBlank { "Flipper Zero" }, result.rssi, result.device))
    }
}

/**
 * Flipper serial-service byte pipe. Writes only the serial write characteristic,
 * in credit-sized chunks, and refuses the RPC status characteristic.
 */
@SuppressLint("MissingPermission")
class BleSerialTransport(
    context: Context,
    device: BluetoothDevice,
) : FlipperTransport {
    private val incomingChannel = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = incomingChannel.receiveAsFlow()
    private val credits = CreditWindow()
    private val writeMutex = Mutex()
    private val ready = CompletableDeferred<Unit>()
    private val creditUpdates = MutableStateFlow(0L)
    private val disconnectedNotified = AtomicBoolean(false)

    @Volatile private var mtu = 20
    @Volatile private var closed = false
    @Volatile private var serialWrite: BluetoothGattCharacteristic? = null
    @Volatile private var pendingWrite: CompletableDeferred<Unit>? = null
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var pendingRead: BluetoothGattCharacteristic? = null
    @Volatile private var readNotificationsEnabled = false
    @Volatile private var flowCreditsSeen = false
    @Volatile private var initialFlowReadPending = false

    var onDisconnected: (() -> Unit)? = null

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            trace("connection status=$status state=$newState")
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(IllegalStateException("connection failed $status"))
                notifyDisconnected()
            } else if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (!gatt.requestMtu(247) && !gatt.discoverServices()) {
                    fail(IllegalStateException("service discovery could not start"))
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                fail(IllegalStateException("disconnected"))
                notifyDisconnected()
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS && mtu > 3) {
                this@BleSerialTransport.mtu = mtu - 3
            }
            if (!gatt.discoverServices()) {
                fail(IllegalStateException("service discovery could not start"))
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            trace("services status=$status")
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(IllegalStateException("service discovery failed $status"))
                return
            }
            val service = gatt.getService(UUID.fromString(FlipperSerial.service))
            val read = service?.getCharacteristic(UUID.fromString(FlipperSerial.serialRead))
            val write = service?.getCharacteristic(UUID.fromString(FlipperSerial.serialWrite))
            val flow = service?.getCharacteristic(UUID.fromString(FlipperSerial.flowControl))
            if (read == null || write == null || flow == null) {
                fail(IllegalStateException("serial service missing"))
                return
            }
            FlipperSerial.refuseStatusWrite(write.uuid.toString())
            serialWrite = write
            pendingRead = read
            initialFlowReadPending = false
            enableNotify(gatt, flow)
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            trace("subscription characteristic=${descriptor.characteristic.uuid} status=$status")
            if (status != BluetoothGatt.GATT_SUCCESS) {
                fail(IllegalStateException("notification setup failed $status"))
                return
            }
            when (descriptor.characteristic.uuid.toString().lowercase()) {
                FlipperSerial.flowControl -> {
                    val read = pendingRead ?: return
                    pendingRead = null
                    enableNotify(gatt, read)
                }
                FlipperSerial.serialRead -> {
                    readNotificationsEnabled = true
                    if (flowCreditsSeen) {
                        if (!ready.isCompleted) ready.complete(Unit)
                        return
                    }
                    if (!initialFlowReadPending) {
                        initialFlowReadPending = true
                        val flow = gatt.getService(UUID.fromString(FlipperSerial.service))
                            ?.getCharacteristic(UUID.fromString(FlipperSerial.flowControl))
                        if (flow == null || !gatt.readCharacteristic(flow)) {
                            initialFlowReadPending = false
                            fail(IllegalStateException("could not read flow control"))
                        }
                    }
                }
            }
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            onValue(characteristic, value)
        }

        @Deprecated("legacy callback")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            onValue(characteristic, characteristic.value ?: return)
        }

        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            initialFlowReadPending = false
            trace("read characteristic=${characteristic.uuid} status=$status bytes=${value.size}")
            if (status == BluetoothGatt.GATT_SUCCESS) onValue(characteristic, value)
            else fail(IllegalStateException("flow control read failed $status"))
        }

        @Deprecated("legacy callback")
        override fun onCharacteristicRead(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            initialFlowReadPending = false
            trace("legacy read characteristic=${characteristic.uuid} status=$status bytes=${characteristic.value?.size ?: 0}")
            if (status == BluetoothGatt.GATT_SUCCESS) onValue(characteristic, characteristic.value ?: return)
            else fail(IllegalStateException("flow control read failed $status"))
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            val pending = pendingWrite
            pendingWrite = null
            if (status == BluetoothGatt.GATT_SUCCESS) pending?.complete(Unit)
            else pending?.completeExceptionally(IllegalStateException("write failed $status"))
        }
    }

    init {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
    }

    suspend fun awaitReady() {
        withTimeout(60_000) { ready.await() }
    }

    override suspend fun send(data: ByteArray) {
        val target = serialWrite ?: throw IllegalStateException("not ready")
        FlipperSerial.refuseStatusWrite(target.uuid.toString())
        if (!target.uuid.toString().equals(FlipperSerial.writeTarget(), ignoreCase = true)) {
            throw IllegalStateException("refusing write to a characteristic other than serial write")
        }
        writeMutex.withLock {
            var offset = 0
            if (data.isEmpty()) {
                writeChunk(target, ByteArray(0))
                return@withLock
            }
            while (offset < data.size) {
                val granted = reserve(data.size - offset)
                writeChunk(target, data.copyOfRange(offset, offset + granted))
                offset += granted
            }
        }
    }

    override suspend fun close() {
        closed = true
        ready.completeExceptionally(IllegalStateException("closed"))
        pendingWrite?.completeExceptionally(IllegalStateException("closed"))
        pendingWrite = null
        creditUpdates.update { it + 1 }
        incomingChannel.close()
        runCatching { gatt?.disconnect() }
        gatt?.close()
        gatt = null
    }

    private fun onValue(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        when (characteristic.uuid.toString().lowercase()) {
            FlipperSerial.serialRead -> if (incomingChannel.trySend(value.copyOf()).isFailure) {
                fail(IllegalStateException("Bluetooth receive buffer overflow"))
                notifyDisconnected()
            }
            FlipperSerial.flowControl -> {
                synchronized(credits) {
                    credits.onNotification(value)
                }
                creditUpdates.update { it + 1 }
                flowCreditsSeen = true
                if (readNotificationsEnabled && !ready.isCompleted) ready.complete(Unit)
                FlipperLog.log { "flow control free space = ${credits.free()}" }
            }
        }
    }

    private suspend fun reserve(want: Int): Int {
        while (true) {
            val observed = creditUpdates.value
            if (closed) throw IllegalStateException("closed")
            val granted = synchronized(credits) { credits.reserve(want, mtu) }
            if (granted > 0) return granted
            // An update between reserve and suspension is observed immediately.
            creditUpdates.first { it != observed || closed }
        }
    }

    private suspend fun writeChunk(characteristic: BluetoothGattCharacteristic, chunk: ByteArray) {
        val active = gatt ?: throw IllegalStateException("closed")
        FlipperSerial.refuseStatusWrite(characteristic.uuid.toString())
        val done = CompletableDeferred<Unit>()
        pendingWrite = done
        try {
            val started = if (Build.VERSION.SDK_INT >= 33) {
                active.writeCharacteristic(characteristic, chunk, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                characteristic.value = chunk
                @Suppress("DEPRECATION")
                active.writeCharacteristic(characteristic)
            }
            if (!started) throw IllegalStateException("write rejected")
            withTimeout(10_000) { done.await() }
        } finally {
            if (pendingWrite === done) pendingWrite = null
        }
    }

    private fun enableNotify(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            fail(IllegalStateException("notifications unavailable"))
            return
        }
        val descriptor = characteristic.getDescriptor(CLIENT_CONFIG)
            ?: run { fail(IllegalStateException("notification descriptor missing")); return }
        val subscription = when {
            characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else -> { fail(IllegalStateException("characteristic does not support subscriptions")); return }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            if (gatt.writeDescriptor(descriptor, subscription) != BluetoothStatusCodes.SUCCESS) {
                fail(IllegalStateException("notification request failed"))
            }
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = subscription
            @Suppress("DEPRECATION")
            if (!gatt.writeDescriptor(descriptor)) fail(IllegalStateException("notification request failed"))
        }
    }

    private fun notifyDisconnected() {
        if (disconnectedNotified.compareAndSet(false, true)) {
            onDisconnected?.invoke()
        }
    }

    private fun trace(message: String) {
        if (BuildConfig.DEBUG) android.util.Log.d("FlipperBLE", message)
    }

    private fun fail(error: Exception) {
        closed = true
        if (!ready.isCompleted) ready.completeExceptionally(error)
        pendingWrite?.completeExceptionally(error)
        pendingWrite = null
        creditUpdates.update { it + 1 }
        incomingChannel.close(error)
    }

    companion object {
        private val CLIENT_CONFIG: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}

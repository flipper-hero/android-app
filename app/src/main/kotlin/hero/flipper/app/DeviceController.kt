package hero.flipper.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.text.format.Formatter
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import hero.flipper.agent.DeviceProfile
import hero.flipper.agent.DeviceProfileStore
import hero.flipper.kit.FlipperError
import hero.flipper.kit.FlipperRpcClient
import hero.flipper.kit.FlipperTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

internal fun formatBytes(context: Context, value: ULong): String {
    val bounded = value.coerceAtMost(Long.MAX_VALUE.toULong()).toLong()
    return runCatching { Formatter.formatShortFileSize(context, bounded) }.getOrElse {
        if (bounded < 1024) "$bounded B"
        else {
            val kb = bounded / 1024.0
            if (kb < 1024) String.format(java.util.Locale.US, "%.1f KB", kb)
            else String.format(java.util.Locale.US, "%.1f MB", kb / 1024.0)
        }
    }
}

internal class DeviceController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val pipe: ActiveFlipper,
    private val profileStore: DeviceProfileStore,
    private val getAutoConnect: () -> Boolean,
    private val onSavePrefs: suspend () -> Unit,
    private val onStartForeground: () -> Unit,
    private val onConnectedRefreshExtras: () -> Unit,
    private val onCheckFirmwareNotice: (client: FlipperRpcClient, info: Map<String, String>, hardwareUID: String) -> Unit,
    private val onProfileUpdated: (DeviceProfile?) -> Unit,
    private val onDropped: (firmwareCompleted: Boolean) -> Unit,
) {
    var connection by mutableStateOf("Not connected")
    var connected by mutableStateOf(false)
    var scanning by mutableStateOf(false)
    var deviceTitle by mutableStateOf("Not connected")
    var firmwareLine by mutableStateOf("unknown")
    var firmwareCommit by mutableStateOf("")
    var profile by mutableStateOf<DeviceProfile?>(null)
    var batterySummary by mutableStateOf("unknown")
    var batteryFraction by mutableStateOf<Float?>(null)
    var batteryCharging by mutableStateOf(false)
    var sdSummary by mutableStateOf("unknown")
    var sdFraction by mutableStateOf<Float?>(null)
    var statusMessage by mutableStateOf<String?>(null)
    var renamePending by mutableStateOf(false)
    val found = mutableStateListOf<FoundFlipper>()
    var renameDraft by mutableStateOf("")

    var requestPermissions: ((Array<String>, () -> Unit) -> Unit)? = null

    @Volatile var rpc: FlipperRpcClient? = null
        private set
    private var transport: FlipperTransport? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: FlipperScanCallback? = null
    private var scanJob: Job? = null

    @Volatile var deviceUID = ""
        private set
    var lastDeviceAddress = ""
    @Volatile private var connecting = false

    @SuppressLint("MissingPermission")
    fun scan() {
        val required = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (required.any { !permission(it) }) {
            statusMessage = if (Build.VERSION.SDK_INT >= 31) "Bluetooth permission is required"
            else context.getString(R.string.bluetooth_location_permission)
            requestPermissions?.invoke(required) { scan() }
            return
        }
        if (Build.VERSION.SDK_INT < 31 && context.getSystemService(LocationManager::class.java)?.isLocationEnabled != true) {
            statusMessage = context.getString(R.string.bluetooth_location_disabled)
            return
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            statusMessage = "Bluetooth is off"
            return
        }
        stopScan()
        found.clear()
        scanning = true
        statusMessage = null
        val callback = FlipperScanCallback { device ->
            scope.launch {
                if (found.none { it.device.address == device.device.address }) found.add(device)
                if (getAutoConnect() && lastDeviceAddress.isNotEmpty() && device.device.address == lastDeviceAddress && !connected && !connecting) {
                    connect(device)
                }
            }
        }
        scanCallback = callback
        scanner = adapter.bluetoothLeScanner
        scanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
        scanJob = scope.launch {
            delay(15_000)
            stopScan()
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: FoundFlipper) {
        if (connecting || connected) return
        connecting = true
        connection = "Connecting to ${device.name}"
        statusMessage = context.getString(R.string.bluetooth_pairing)
        scope.launch {
            var opened: BleSerialTransport? = null
            try {
                stopScan()
                awaitBond(device.device)
                val link = BleSerialTransport(context, device.device)
                opened = link
                link.awaitReady()
                val client = FlipperRpcClient(link)
                client.start()
                rpc = client
                transport = link
                link.onDisconnected = {
                    scope.launch {
                        if (transport === link && connected) {
                            statusMessage = "Connection to the Flipper was lost"
                            drop(reconnect = getAutoConnect())
                        }
                    }
                }
                pipe.inner = wrapDevice(RpcControlling(client), client)
                connected = true
                connecting = false
                connection = device.name
                deviceTitle = device.name
                lastDeviceAddress = device.device.address
                statusMessage = null
                onSavePrefs()
                onStartForeground()
                refreshDevice()
                loadProfile()
                onConnectedRefreshExtras()
            } catch (_: TimeoutCancellationException) {
                failConnect(opened, "Flipper did not answer in time")
            } catch (error: kotlinx.coroutines.CancellationException) {
                opened?.let { runCatching { it.close() } }
                connecting = false
                throw error
            } catch (error: Exception) {
                failConnect(opened, error.message ?: "Connection failed")
            }
        }
    }

    fun disconnect() {
        drop(reconnect = false)
    }

    internal fun connectDebugBridge(host: String = "127.0.0.1", port: Int = 23420) {
        if (!BuildConfig.DEBUG || connecting || connected) return
        connecting = true
        connection = "Connecting to USB Bridge"
        statusMessage = null
        scope.launch {
            var opened: FlipperTransport? = null
            var client: FlipperRpcClient? = null
            try {
                stopScan()
                val link = openDebugBridgeTransport(host, port) { closedLink ->
                    scope.launch {
                        if (transport === closedLink && connected) {
                            statusMessage = "Connection to the Flipper was lost"
                            drop(reconnect = false)
                        }
                    }
                }
                opened = link
                val rpcClient = FlipperRpcClient(link)
                rpcClient.start()
                client = rpcClient
                rpcClient.ping()
                rpc = rpcClient
                transport = link
                pipe.inner = wrapDevice(RpcControlling(rpcClient), rpcClient)
                connected = true
                connecting = false
                connection = "USB Bridge"
                deviceTitle = "USB Bridge"
                statusMessage = null
                refreshDevice()
                loadProfile()
                onConnectedRefreshExtras()
            } catch (_: TimeoutCancellationException) {
                runCatching { client?.stop() }
                failConnect(opened, "Flipper did not answer in time")
            } catch (error: kotlinx.coroutines.CancellationException) {
                runCatching { client?.stop() }
                opened?.let { runCatching { it.close() } }
                connecting = false
                throw error
            } catch (error: Exception) {
                runCatching { client?.stop() }
                failConnect(opened, error.message ?: "Connection failed")
            }
        }
    }

    fun refreshStatus() {
        if (!connected) return
        scope.launch { refreshDevice() }
    }

    fun rescanDevice() {
        val activeClient = rpc ?: return
        if (!connected) return
        scope.launch {
            val fresh = profileStore.build(pipe)
            if (connected && rpc === activeClient && fresh.hardwareUID == deviceUID) {
                profile = fresh
                onProfileUpdated(fresh)
            }
        }
    }

    fun applyRename() {
        val name = renameDraft.trim()
        if (name.isEmpty()) return
        scope.launch {
            try {
                pipe.setDeviceName(name)
                deviceTitle = name
                renamePending = true
                statusMessage = null
            } catch (error: Exception) {
                statusMessage = error.message
            }
        }
    }

    fun beginRestart() {
        scope.launch {
            try {
                rpc?.reboot()
            } catch (_: FlipperError.Timeout) {
            } catch (_: FlipperError.NotConnected) {
            } catch (error: Exception) {
                statusMessage = error.message ?: "Restart failed"
                return@launch
            }
            drop(reconnect = getAutoConnect())
        }
    }

    suspend fun refreshDevice() {
        val activeClient = rpc ?: return
        try {
            val info = pipe.deviceInfo()
            if (rpc !== activeClient || !connected) return
            val uid = info["hardware_uid"].orEmpty()
            deviceUID = uid
            firmwareLine = listOf(info["firmware_origin_fork"], info["firmware_version"])
                .mapNotNull { it }
                .filter { it.isNotEmpty() }
                .joinToString(" ")
                .ifEmpty { "unknown" }
            firmwareCommit = info["firmware_commit"].orEmpty()
            onCheckFirmwareNotice(activeClient, info, uid)
            val custom = runCatching { pipe.customDeviceName() }.getOrNull()
            if (rpc !== activeClient || !connected) return
            deviceTitle = custom ?: info["hardware_name"] ?: connection
            val power = pipe.powerInfo()
            if (rpc !== activeClient || !connected) return
            val level = power["charge_level"] ?: power["charge.level"]
            val charging = (power["charge_state"] ?: power["charge.state"]) == "charging"
            batteryCharging = charging
            batterySummary = when {
                level.isNullOrEmpty() -> "unknown"
                charging -> "$level% charging"
                else -> "$level%"
            }
            batteryFraction = level?.toFloatOrNull()?.div(100f)
            val storage = pipe.storageInfo("/ext")
            if (rpc !== activeClient || !connected) return
            sdSummary = Catalog.text(context, "%@ free", formatBytes(context, storage.freeSpace))
            sdFraction = if (storage.totalSpace == 0uL) null else (storage.totalSpace - storage.freeSpace).toFloat() / storage.totalSpace.toFloat()
        } catch (error: Exception) {
            statusMessage = error.message
        }
    }

    fun drop(reconnect: Boolean, firmwareCompleted: Boolean = false) {
        val closing = rpc
        val link = transport
        rpc = null
        transport = null
        pipe.inner = null
        deviceUID = ""
        profile = null
        onProfileUpdated(null)
        connected = false
        connecting = false
        connection = "Not connected"
        deviceTitle = "Not connected"
        firmwareLine = "unknown"
        firmwareCommit = ""
        batterySummary = "unknown"
        batteryFraction = null
        batteryCharging = false
        sdSummary = "unknown"
        sdFraction = null
        renamePending = false
        onDropped(firmwareCompleted)
        context.stopService(Intent(context, ConnectedDeviceService::class.java))
        scope.launch {
            runCatching { closing?.stop() }
            runCatching { link?.close() }
            if (reconnect && getAutoConnect()) scan()
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        val callback = scanCallback
        if (callback != null) runCatching { scanner?.stopScan(callback) }
        scanCallback = null
        scanning = false
    }

    fun shutdown() {
        stopScan()
        val closing = rpc
        val link = transport
        rpc = null
        transport = null
        scope.launch {
            runCatching { closing?.stop() }
            runCatching { link?.close() }
        }
    }

    private fun loadProfile() {
        val activeClient = rpc ?: return
        val uid = deviceUID
        if (uid.isEmpty()) return
        scope.launch {
            profileStore.cached(uid)?.let { cached ->
                if (connected && rpc === activeClient && deviceUID == uid) {
                    profile = cached
                    onProfileUpdated(cached)
                }
            }
            rescanDevice()
        }
    }

    private fun failConnect(link: FlipperTransport?, message: String) {
        connecting = false
        connected = false
        connection = "Not connected"
        pipe.inner = null
        statusMessage = message
        scope.launch { runCatching { link?.close() } }
    }

    @SuppressLint("MissingPermission")
    private suspend fun awaitBond(device: BluetoothDevice) {
        if (device.bondState == BluetoothDevice.BOND_BONDED) return
        withTimeout(60_000) {
            val bonded = CompletableDeferred<Unit>()
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val changed = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    if (changed != device) return
                    when (intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)) {
                        BluetoothDevice.BOND_BONDED -> bonded.complete(Unit)
                        BluetoothDevice.BOND_NONE -> if (intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE) == BluetoothDevice.BOND_BONDING) {
                            bonded.completeExceptionally(IllegalStateException("Pairing failed. Confirm the PIN shown on the Flipper."))
                        }
                    }
                }
            }
            ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED), ContextCompat.RECEIVER_EXPORTED)
            try {
                when (device.bondState) {
                    BluetoothDevice.BOND_BONDED -> return@withTimeout
                    BluetoothDevice.BOND_NONE -> check(device.createBond()) { "Pairing failed. Confirm the PIN shown on the Flipper." }
                }
                bonded.await()
            } finally {
                context.unregisterReceiver(receiver)
            }
        }
    }

    fun permission(name: String, host: Context = context): Boolean =
        ContextCompat.checkSelfPermission(host, name) == PackageManager.PERMISSION_GRANTED
}

package hero.flipper.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import hero.flipper.agent.Pm5Client
import hero.flipper.agent.Pm5Controlling
import hero.flipper.agent.Pm5Error
import hero.flipper.agent.Pm5FlipperTransport
import hero.flipper.agent.Pm5Info
import hero.flipper.agent.Pm5Operation
import hero.flipper.agent.Pm5TcpTransport
import hero.flipper.kit.FlipperRpcClient
import hero.flipper.kit.FlipperTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class Pm5Controller(
    private val context: Context,
    private val scope: CoroutineScope,
    private val getRequestPermissions: () -> ((Array<String>, () -> Unit) -> Unit)?,
) : Pm5Controlling {
    private val prefs = context.getSharedPreferences("pm5_prefs", Context.MODE_PRIVATE)

    var connected by mutableStateOf(false)
    var scanning by mutableStateOf(false)
    var connecting by mutableStateOf(false)
    var connectionLabel by mutableStateOf("")
    var statusError by mutableStateOf<String?>(null)
    var info by mutableStateOf<Pm5Info?>(null)
    var hostDraft by mutableStateOf(prefs.getString(KEY_LAST_HOST, "") ?: "")
    val found = mutableStateListOf<FoundPm5>()

    @Volatile private var client: Pm5Client? = null
    private var transport: FlipperTransport? = null
    private var viaFlipper = false
    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: Pm5ScanCallback? = null
    private var scanJob: Job? = null

    private fun permission(name: String): Boolean =
        ContextCompat.checkSelfPermission(context, name) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun scan() {
        val required = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (required.any { !permission(it) }) {
            statusError = if (Build.VERSION.SDK_INT >= 31) "Bluetooth permission is required"
            else context.getString(R.string.bluetooth_location_permission)
            getRequestPermissions()?.invoke(required) { scan() }
            return
        }
        if (Build.VERSION.SDK_INT < 31 && context.getSystemService(LocationManager::class.java)?.isLocationEnabled != true) {
            statusError = context.getString(R.string.bluetooth_location_disabled)
            return
        }
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            statusError = "Bluetooth is off"
            return
        }
        stopScan()
        found.clear()
        scanning = true
        statusError = null
        val cb = Pm5ScanCallback { device ->
            scope.launch(Dispatchers.Main) {
                if (found.none { it.device.address == device.device.address }) {
                    found.add(device)
                }
            }
        }
        scanCallback = cb
        scanner = adapter.bluetoothLeScanner
        scanner?.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        scanJob = scope.launch {
            delay(15_000)
            stopScan()
        }
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
        val cb = scanCallback
        if (cb != null) {
            runCatching { scanner?.stopScan(cb) }
        }
        scanCallback = null
        scanning = false
    }

    fun connectBle(device: FoundPm5) {
        if (connecting || connected) return
        stopScan()
        connecting = true
        connectionLabel = device.name
        statusError = null
        scope.launch {
            try {
                val ble = Pm5BleTransport(context, device.device)
                ble.onDisconnected = { scope.launch(Dispatchers.Main) { handleDrop() } }
                ble.awaitReady()
                attach(ble, device.name)
            } catch (error: Exception) {
                statusError = error.message ?: "Connect failed"
                disconnectInternal(keepError = true)
            } finally {
                connecting = false
            }
        }
    }

    fun connectTcp(host: String = hostDraft) {
        val trimmed = host.trim()
        if (trimmed.isEmpty() || connecting || connected) return
        stopScan()
        connecting = true
        connectionLabel = trimmed
        statusError = null
        hostDraft = trimmed
        prefs.edit().putString(KEY_LAST_HOST, trimmed).apply()
        scope.launch {
            try {
                val tcp = Pm5TcpTransport.connect(trimmed)
                attach(tcp, trimmed)
            } catch (error: Exception) {
                statusError = error.message ?: "TCP connect failed"
                disconnectInternal(keepError = true)
            } finally {
                connecting = false
            }
        }
    }

    fun connectViaFlipper(rpc: FlipperRpcClient, flipperName: String) {
        if (connecting || connected) return
        stopScan()
        connecting = true
        val label = "$flipperName (${Catalog.text(context, "Flipper Bridge")})"
        connectionLabel = label
        statusError = null
        scope.launch {
            try {
                val bridge = Pm5FlipperTransport.connect(rpc, scope)
                attach(bridge, label, viaFlipper = true)
            } catch (error: Exception) {
                statusError = error.message ?: "Flipper bridge connect failed"
                disconnectInternal(keepError = true)
            } finally {
                connecting = false
            }
        }
    }

    fun disconnectIfViaFlipper() {
        if (viaFlipper && (connected || connecting)) {
            disconnect()
        }
    }

    private suspend fun attach(pipe: FlipperTransport, label: String, viaFlipper: Boolean = false) {
        val pm5Client = Pm5Client(pipe, scope, onClosed = { scope.launch(Dispatchers.Main) { handleDrop() } })
        pm5Client.start()
        pm5Client.ping("HELO".encodeToByteArray())
        transport = pipe
        client = pm5Client
        this.viaFlipper = viaFlipper
        connected = true
        connectionLabel = label
        refreshStatusSuspend()
    }

    fun refreshStatus() {
        scope.launch { refreshStatusSuspend() }
    }

    private suspend fun refreshStatusSuspend() {
        val active = client ?: return
        statusError = null
        try {
            info = active.info()
        } catch (error: Exception) {
            statusError = error.message ?: "Status failed"
        }
    }

    fun alert() {
        val active = client ?: return
        scope.launch {
            statusError = null
            try {
                active.run(Pm5Operation.Alert)
            } catch (error: Exception) {
                statusError = error.message ?: "Alert failed"
            }
        }
    }

    fun disconnect() {
        scope.launch { disconnectInternal(keepError = false) }
    }

    fun shutdown() {
        stopScan()
        val old = client
        client = null
        transport = null
        viaFlipper = false
        connected = false
        if (old != null) {
            scope.launch { runCatching { old.stop() } }
        }
    }

    private suspend fun disconnectInternal(keepError: Boolean) {
        val oldClient = client
        val oldTransport = transport
        client = null
        transport = null
        viaFlipper = false
        connected = false
        connecting = false
        info = null
        if (!keepError) statusError = null
        runCatching { oldClient?.stop() }
        runCatching { oldTransport?.close() }
    }

    private fun handleDrop() {
        if (!connected) return
        connected = false
        connecting = false
        client = null
        transport = null
        viaFlipper = false
        info = null
        statusError = Catalog.text(context, "Proxmark 5 connection was lost")
    }

    override suspend fun run(operation: Pm5Operation): String {
        val active = client ?: throw Pm5Error.NotConnected()
        return active.run(operation)
    }

    companion object {
        private const val KEY_LAST_HOST = "last_tcp_host"
    }
}

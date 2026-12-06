package hero.flipper.app.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hero.flipper.app.BuildConfig
import hero.flipper.app.EditionPm5BridgeButton
import hero.flipper.app.HeroModel
import hero.flipper.app.HeroShortcut
import hero.flipper.app.R
import hero.flipper.app.nav.ConfirmKind
import hero.flipper.kit.FlipperName
import hero.flipper.kit.FlipperPath
import java.util.Locale

@Composable
fun DeviceScreen(model: HeroModel) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(HeroBackground)) {
        BrandHeader(model)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AmbientGlow()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (model.connected) {
                    ConnectedContent(model)
                } else {
                    if (model.pm5.connected) Pm5Section(model)
                    DisconnectedContent(model)
                    if (!model.pm5.connected) Pm5Section(model)
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun DisconnectedContent(model: HeroModel) {
    val context = LocalContext.current
    HeroCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = when {
                        model.scanning -> t(context, "Searching for Flippers...")
                        model.connection.startsWith("Connecting") -> model.connection
                        else -> t(context, "Not connected")
                    },
                    color = HeroInk,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                model.statusMessage?.let {
                    Text(t(context, it), color = HeroWarning, fontSize = 13.sp)
                }
            }
            if (model.scanning) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    color = HeroAccent,
                    strokeWidth = 2.dp,
                )
            }
        }
        Button(
            onClick = { model.scan() },
            colors = ButtonDefaults.buttonColors(containerColor = HeroAccent, contentColor = Color.Black),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (model.scanning) t(context, "Searching for Flippers...") else context.getString(R.string.scan),
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (BuildConfig.DEBUG) {
            OutlinedButton(
                onClick = { model.connectDebugBridge() },
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Connect USB Bridge (127.0.0.1:23420)", color = HeroInk)
            }
        }
    }

    SectionLabel(t(context, "Nearby"))
    HeroCard {
        if (model.found.isEmpty()) {
            Text(
                t(context, "No Flipper found yet. Turn Bluetooth on at the Flipper (Settings > Bluetooth) and keep it unlocked and close."),
                color = HeroSecondaryInk,
                fontSize = 14.sp,
            )
        } else {
            model.found.forEachIndexed { index, device ->
                if (index > 0) HeroDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { model.connect(device) }
                        .padding(vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(device.name, color = HeroInk, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        val isNew = runCatching { device.device.bondState != BluetoothDevice.BOND_BONDED }.getOrDefault(false)
                        if (isNew) {
                            Text(
                                t(context, "new"),
                                color = HeroAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .background(HeroAccent.copy(alpha = 0.2f), RoundedCornerShape(999.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Text(
                        t(context, "%lld dBm", device.rssi.toLong()),
                        color = HeroSecondaryInk,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConnectedContent(model: HeroModel) {
    val context = LocalContext.current
    DeviceCard(model)
    if (model.pm5.connected) {
        Pm5Section(model)
    }

    model.statusMessage?.let {
        HeroCard {
            Text(t(context, it), color = HeroDanger, fontSize = 13.sp)
        }
    }
    model.shortcutStatus?.let {
        HeroCard {
            Text(t(context, it), color = HeroInk, fontSize = 13.sp)
        }
    }
    if (model.renamePending) {
        HeroCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    t(context, "The new name appears after a restart."),
                    color = HeroInk,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { model.nav.showConfirm(ConfirmKind.Restart) }) {
                    Text(t(context, "Restart now"), color = HeroAccent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    SectionLabel(t(context, "Device"))
    HeroCard {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    model.renameDraft = filterFlipperName(model.deviceTitle)
                    model.nav.showRename()
                }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(t(context, "Name"), color = HeroInk, fontSize = 15.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(model.deviceTitle, color = HeroSecondaryInk, fontSize = 15.sp)
                Icon(Icons.Default.Edit, contentDescription = t(context, "Rename Flipper"), tint = HeroTertiaryInk, modifier = Modifier.size(16.dp))
            }
        }
        HeroDivider()
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(t(context, "Firmware"), color = HeroInk, fontSize = 15.sp)
                Text(model.firmwareLine, color = HeroSecondaryInk, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            model.firmwareNotice?.let { notice ->
                Text(t(context, notice), color = HeroAccent, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { model.nav.showConfirm(ConfirmKind.Firmware) }) {
                    Text(
                        if (model.firmwareNotice?.contains("newest", ignoreCase = true) == true) t(context, "Reinstall")
                        else context.getString(R.string.update),
                        color = HeroAccent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        HeroDivider()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(t(context, "Commit"), color = HeroInk, fontSize = 15.sp)
            Text(
                model.firmwareCommit.ifEmpty { "-" },
                color = HeroSecondaryInk,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
            )
        }
    }

    if (model.firmwareStatus != "idle") {
        SectionLabel(t(context, "Firmware update"))
        HeroCard {
            Text(model.firmwareStatus, color = HeroInk, fontSize = 14.sp)
            if (model.firmwareJobRunning) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    color = HeroAccent,
                    trackColor = Color.White.copy(alpha = 0.08f),
                )
                TextButton(onClick = { model.cancelFirmware() }) {
                    Text(t(context, "Cancel update"), color = HeroDanger, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    model.profile?.let { profile ->
        SectionLabel(t(context, "Known to the agent"))
        HeroCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(t(context, "Installed apps"), color = HeroInk, fontSize = 15.sp)
                Text("${profile.apps.size}", color = HeroSecondaryInk, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
            }
            profile.folders.filter { it.fileCount > 0 }.forEach { folder ->
                HeroDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(FlipperPath.lastComponent(folder.path), color = HeroInk, fontSize = 14.sp)
                    Text("${folder.fileCount}", color = HeroSecondaryInk, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                }
            }
        }
    }

    HeroCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ActionTile(t(context, "Refresh"), Icons.Default.Refresh, HeroAccent, Modifier.weight(1f)) {
                model.refreshStatus()
            }
            ActionTile(t(context, "Rescan"), Icons.Default.Search, HeroAccent, Modifier.weight(1f)) {
                model.rescanDevice()
            }
            ActionTile(t(context, "Restart"), Icons.AutoMirrored.Filled.KeyboardArrowRight, HeroAccent, Modifier.weight(1f)) {
                model.nav.showConfirm(ConfirmKind.Restart)
            }
            ActionTile(t(context, "Disconnect"), Icons.Default.Close, HeroDanger, Modifier.weight(1f)) {
                model.disconnect()
            }
        }
    }

    SectionLabel(context.getString(R.string.shortcuts))
    HeroCard {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ShortcutChip(t(context, "Ask the Agent")) { model.openShortcut(HeroShortcut.Ask) }
            ShortcutChip(t(context, "Battery")) { model.openShortcut(HeroShortcut.Battery) }
            ShortcutChip(t(context, "Emulate Card or Key")) { model.openShortcut(HeroShortcut.Emulate) }
            ShortcutChip(t(context, "Send Signal")) { model.openShortcut(HeroShortcut.Send) }
            ShortcutChip(t(context, "Stop Flipper App")) { model.openShortcut(HeroShortcut.Stop) }
        }
    }
    if (!model.pm5.connected) {
        Pm5Section(model)
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun Pm5Section(model: HeroModel) {
    val pm5 = model.pm5
    val context = LocalContext.current

    if (!pm5.connected) {
        SectionLabel(t(context, "Proxmark 5"))
    }
    pm5.statusError?.let { err ->
        HeroCard {
            Text(t(context, "Could not read PM5 status: %@", err), color = HeroWarning, fontSize = 13.sp)
        }
    }

    if (pm5.connected) {
        HeroCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    pm5.connectionLabel.ifEmpty { t(context, "Proxmark 5") },
                    color = HeroInk,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier
                            .background(HeroOk.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    ) {
                        Box(Modifier.size(7.dp).background(HeroOk, CircleShape))
                        Text(t(context, "Connected"), color = HeroOk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = t(context, "Refresh"),
                        tint = HeroSecondaryInk,
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !pm5.busy) { pm5.refreshStatus() },
                    )
                }
            }
            pm5.info?.version?.os?.takeIf { it.isNotEmpty() }?.let { os ->
                Text(os, color = HeroSecondaryInk, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
            }
            val bat = pm5.info?.battery
            val tune = pm5.lastTune
            val ble = pm5.info?.ble
            val wifi = pm5.info?.wifi
            if (bat != null || tune != null || ble != null || wifi != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (bat != null) {
                        Meter(
                            t(context, "Battery"),
                            bat.socPct / 100f,
                            "${bat.socPct}% · ${String.format(Locale.US, "%.2f V", bat.voltageMv / 1000f)}",
                            Modifier.weight(1f),
                        )
                    }
                    if (tune != null) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(t(context, "Antennas"), color = HeroAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                String.format(Locale.US, "LF %.1f V · HF %.1f V", tune.lf125Mv / 1000f, tune.hfMv / 1000f),
                                color = if (tune.lfOk && tune.hfOk) HeroOk else HeroWarning,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Text(
                                String.format(Locale.US, "%.0f kHz peak", tune.peakKhz),
                                color = HeroSecondaryInk,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                maxLines = 1,
                            )
                        }
                    } else if (ble != null || wifi != null) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            ble?.let {
                                Text(t(context, "Bluetooth"), color = HeroAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${it.state} (${it.name})",
                                    color = HeroSecondaryInk,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            wifi?.let {
                                Text(
                                    "Wi-Fi: ${it.ip ?: it.stateName}",
                                    color = HeroSecondaryInk,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            pm5.lastCard?.let { card ->
                HeroDivider()
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "14A",
                            color = HeroAccent,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .background(HeroAccent.copy(alpha = 0.16f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                        Text(card.uidHex, color = HeroInk, fontFamily = FontFamily.Monospace, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Text(
                        "ATQA ${card.atqaHex} · SAK ${card.sakHex}",
                        color = HeroSecondaryInk,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                }
            } ?: pm5.lastCardNote?.let { note ->
                HeroDivider()
                Text(note, color = HeroSecondaryInk, fontSize = 12.sp)
            }
            if (pm5.busy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                    color = HeroAccent,
                    trackColor = Color.White.copy(alpha = 0.08f),
                )
            }
            HeroDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionTile(t(context, "Tune"), Icons.Default.Build, HeroAccent, Modifier.weight(1f)) {
                    pm5.runTune()
                }
                ActionTile(t(context, "Read 14A"), Icons.Default.Search, HeroAccent, Modifier.weight(1f)) {
                    pm5.readHf14a()
                }
                ActionTile(t(context, "Alert"), Icons.Default.Notifications, HeroAccent, Modifier.weight(1f)) {
                    pm5.alert()
                }
                ActionTile(t(context, "Disconnect"), Icons.Default.Close, HeroDanger, Modifier.weight(1f)) {
                    pm5.disconnect()
                }
            }
        }
    } else {
        HeroCard {
            if (pm5.connecting) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), color = HeroAccent, strokeWidth = 2.dp)
                    Text(t(context, "Connecting to %@...", pm5.connectionLabel), color = HeroInk, fontSize = 14.sp)
                }
            } else {
                EditionPm5BridgeButton(model)
                OutlinedButton(
                    onClick = { if (pm5.scanning) pm5.stopScan() else pm5.scan() },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (pm5.scanning) t(context, "Stop PM5 scan") else t(context, "Scan Proxmark 5 (Bluetooth)"),
                        color = HeroAccent,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                pm5.found.forEach { dev ->
                    HeroDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { pm5.connectBle(dev) }
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(dev.name, color = HeroInk, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(t(context, "%lld dBm", dev.rssi.toLong()), color = HeroSecondaryInk, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = pm5.hostDraft,
                        onValueChange = { pm5.hostDraft = it },
                        label = { Text(t(context, "PM5 Wi-Fi host[:port]")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = { pm5.connectTcp() },
                        enabled = pm5.hostDraft.trim().isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = HeroAccent, contentColor = Color.Black),
                    ) {
                        Text(t(context, "Connect"), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(model: HeroModel) {
    val context = LocalContext.current
    HeroCard {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(model.deviceTitle, color = HeroInk, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .background(HeroOk.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Box(Modifier.size(7.dp).background(HeroOk, CircleShape))
                Text(t(context, "Connected"), color = HeroOk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Text(model.firmwareLine, color = HeroSecondaryInk, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Meter(t(context, "Battery"), model.batteryFraction, model.batterySummary, Modifier.weight(1f))
            Meter(t(context, "SD card"), model.sdFraction, model.sdSummary, Modifier.weight(1f))
        }
    }
}

@Composable
private fun Meter(title: String, fraction: Float?, caption: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, color = HeroAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        LinearProgressIndicator(
            progress = { (fraction ?: 0f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
            color = HeroAccent,
            trackColor = Color.White.copy(alpha = 0.08f),
        )
        Text(caption, color = HeroSecondaryInk, fontFamily = FontFamily.Monospace, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
internal fun ActionTile(
    title: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(20.dp))
        Text(title, color = tint, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ShortcutChip(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, HeroStroke),
    ) {
        Text(label, color = HeroInk, fontSize = 13.sp)
    }
}

@Composable
fun ShortcutPicker(model: HeroModel) {
    val kind = model.shortcutKind ?: return
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { model.closeShortcut() },
        containerColor = HeroCardBg,
        title = { Text(t(context, if (kind == HeroShortcut.Emulate) "Emulate Card or Key" else "Send Signal"), color = HeroInk) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!model.connected) {
                    Text(t(context, "Connect to a Flipper in the Device tab."), color = HeroSecondaryInk)
                } else {
                    if (kind == HeroShortcut.Send) {
                        OutlinedTextField(
                            value = model.shortcutButton,
                            onValueChange = { model.shortcutButton = it },
                            label = { Text(t(context, "Infrared button")) },
                            singleLine = true,
                        )
                    }
                    model.shortcutStatus?.let { Text(it, color = HeroSecondaryInk) }
                    LazyColumn(Modifier.height(300.dp)) {
                        items(model.shortcutFiles.toList()) { path ->
                            Text(
                                path,
                                color = HeroInk,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { model.selectShortcutFile(path) }
                                    .padding(12.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { model.closeShortcut() }) { Text(t(context, "Cancel"), color = HeroAccent) } },
    )
}

@Composable
fun HeroDialogs(model: HeroModel) {
    val nav = model.nav
    val context = LocalContext.current
    when (nav.confirm) {
        ConfirmKind.Restart -> AlertDialog(
            onDismissRequest = { nav.scrimTap() },
            containerColor = HeroCardBg,
            confirmButton = {
                TextButton(onClick = { nav.acceptConfirm(); model.beginRestart() }) {
                    Text(t(context, "Restart"), color = HeroAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { nav.systemBack() }) {
                    Text(t(context, "Cancel"), color = HeroSecondaryInk)
                }
            },
            title = { Text(t(context, "Restart the Flipper?"), color = HeroInk) },
            text = { Text(t(context, "Whatever runs on the Flipper stops. The app reconnects on its own."), color = HeroSecondaryInk) },
        )
        ConfirmKind.Firmware -> AlertDialog(
            onDismissRequest = { nav.scrimTap() },
            containerColor = HeroCardBg,
            confirmButton = {
                TextButton(onClick = { nav.acceptConfirm(); model.beginFirmware() }) {
                    Text(context.getString(R.string.update), color = HeroAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { nav.systemBack() }) {
                    Text(t(context, "Cancel"), color = HeroSecondaryInk)
                }
            },
            title = { Text(context.getString(R.string.update), color = HeroInk) },
            text = {
                Text(
                    t(
                        context,
                        "About 12 MB go over Bluetooth, which takes 15 to 25 minutes. Keep the phone close and the app open; the battery needs 30% or a charger. The Flipper restarts and finishes on its own.",
                    ),
                    color = HeroSecondaryInk,
                )
            },
        )
        null -> Unit
    }
    if (nav.renameVisible) {
        AlertDialog(
            onDismissRequest = { nav.scrimTap() },
            containerColor = HeroCardBg,
            confirmButton = {
                TextButton(
                    enabled = model.renameDraft.isNotBlank(),
                    onClick = {
                        nav.systemBack()
                        model.applyRename()
                    },
                ) { Text(t(context, "Save"), color = HeroAccent) }
            },
            dismissButton = {
                TextButton(onClick = { nav.systemBack() }) {
                    Text(t(context, "Cancel"), color = HeroSecondaryInk)
                }
            },
            title = { Text(t(context, "Rename Flipper"), color = HeroInk) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        t(context, "At most %lld characters: letters, digits, hyphen, underscore. It takes effect after the Flipper restarts.", FlipperName.maxLength.toLong()),
                        color = HeroSecondaryInk,
                        fontSize = 13.sp,
                    )
                    OutlinedTextField(
                        value = model.renameDraft,
                        onValueChange = { model.renameDraft = filterFlipperName(it) },
                        label = { Text(t(context, "Name")) },
                        singleLine = true,
                    )
                }
            },
        )
    }
}

internal fun filterFlipperName(raw: String): String =
    raw.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }
        .take(FlipperName.maxLength)

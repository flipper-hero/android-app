package hero.flipper.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hero.flipper.agent.AgentEdition
import hero.flipper.agent.EngagementProfile
import hero.flipper.agent.EngagementReport
import hero.flipper.agent.EngagementState
import hero.flipper.agent.FlipperControlling
import hero.flipper.agent.FullEdition
import hero.flipper.agent.GpioBridge
import hero.flipper.agent.MarauderBridge
import hero.flipper.agent.RawCommands
import hero.flipper.app.theme.ThemeColors
import hero.flipper.app.ui.ActionTile
import hero.flipper.app.ui.HeroAccent
import hero.flipper.app.ui.HeroCard
import hero.flipper.app.ui.HeroDanger
import hero.flipper.app.ui.HeroDivider
import hero.flipper.app.ui.HeroInk
import hero.flipper.app.ui.HeroOk
import hero.flipper.app.ui.HeroSecondaryInk
import hero.flipper.app.ui.HeroWarning
import hero.flipper.app.ui.HoldButton
import hero.flipper.app.ui.SectionLabel
import hero.flipper.app.ui.t
import hero.flipper.kit.FlipperRpcClient
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

fun edition(): AgentEdition = FullEdition

internal class FullEditionRuntime(internal val pm5: Pm5Controller) : EditionRuntime {
    override val hasCompanionDevice: Boolean get() = pm5.connected
    override fun edition(): AgentEdition = FullEdition.withPm5(pm5)
    override fun onDeviceDisconnected() = pm5.disconnectIfViaFlipper()
    override fun shutdown() = pm5.shutdown()
}

fun createEditionRuntime(
    context: Context,
    scope: CoroutineScope,
    getRequestPermissions: () -> ((Array<String>, () -> Unit) -> Unit)?,
): EditionRuntime = FullEditionRuntime(Pm5Controller(context, scope, getRequestPermissions))

fun companionConnectNotice(context: Context): String =
    Catalog.text(context, "Connect to a Flipper or Proxmark 5 first (Device tab)")

@SuppressLint("MissingPermission")
@Composable
fun EditionDeviceSection(model: HeroModel) {
    val runtime = model.editionRuntime as? FullEditionRuntime ?: return
    val pm5 = runtime.pm5
    val context = LocalContext.current

    SectionLabel(t(context, "Proxmark 5"))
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
                Text(pm5.connectionLabel.ifEmpty { "Proxmark 5" }, color = HeroInk, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text(t(context, "Connected"), color = HeroOk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            pm5.info?.let { s ->
                s.version.os?.takeIf { it.isNotEmpty() }?.let { os ->
                    Text(os, color = HeroSecondaryInk, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                }
                s.battery?.let { bat ->
                    HeroDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(t(context, "Battery"), color = HeroInk, fontSize = 14.sp)
                        Text("${bat.socPct}% (${bat.voltageMv} mV)", color = HeroSecondaryInk, fontSize = 14.sp)
                    }
                }
                s.ble?.let { ble ->
                    HeroDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(t(context, "Bluetooth"), color = HeroInk, fontSize = 14.sp)
                        Text("${ble.state} (${ble.name})", color = HeroSecondaryInk, fontSize = 14.sp)
                    }
                }
                s.wifi?.let { wifi ->
                    HeroDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(t(context, "Wi-Fi"), color = HeroInk, fontSize = 14.sp)
                        Text(wifi.ip ?: wifi.stateName, color = HeroSecondaryInk, fontSize = 14.sp)
                    }
                }
            }
            HeroDivider()
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionTile(t(context, "Refresh"), Icons.Default.Refresh, HeroAccent, Modifier.weight(1f)) {
                    pm5.refreshStatus()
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
                val activeRpc = model.activeRpc
                if (model.connected && activeRpc != null) {
                    Button(
                        onClick = { pm5.connectViaFlipper(activeRpc, model.deviceTitle.ifEmpty { "Flipper" }) },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = HeroAccent, contentColor = Color.Black),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(t(context, "Connect via Flipper Bridge"), fontWeight = FontWeight.SemiBold)
                    }
                }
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

/** Full edition sends raw command JSON, Marauder and GPIO calls through the connected RPC client. */
class RawDevice(
    private val inner: FlipperControlling,
    private val rpc: FlipperRpcClient,
) : FlipperControlling by inner {
    private val gpio = GpioBridge(rpc)

    override suspend fun headerSetMode(pin: String, output: Boolean, pullUp: Boolean?) =
        gpio.setMode(pin, output, pullUp)

    override suspend fun headerRead(pin: String): Boolean = gpio.read(pin)

    override suspend fun headerWrite(pin: String, level: Boolean) = gpio.write(pin, level)

    override suspend fun sendRaw(request: String): String = RawCommands.exchange(rpc, request)
    override suspend fun marauder(action: String, mode: String, seconds: Int, index: Int?): String =
        MarauderBridge(rpc).run(action, mode, seconds, index)
}

fun wrapDevice(inner: FlipperControlling, rpc: FlipperRpcClient): FlipperControlling = RawDevice(inner, rpc)

fun auditEngagementChange(model: HeroModel, enabled: Boolean, note: String) {
    model.recordEngagementChange(
        "set_engagement_mode",
        if (enabled) "Arm engagement mode" else "End engagement mode",
        high = enabled,
        note = note,
    )
}

fun editionNotificationText(context: Context, model: HeroModel): String? {
    if (!model.engagement.active) return null
    val detail = model.engagement.profile.note.ifEmpty { model.engagement.profile.summary }
    return "${Catalog.text(context, "ENGAGED")}: $detail"
}

fun editionNotificationActionLabel(context: Context, model: HeroModel): String? =
    if (model.engagement.active) Catalog.text(context, "Disarm") else null

fun handleEditionNotificationAction(model: HeroModel) {
    model.disarm()
}

@Composable
fun EditionBanner(model: HeroModel) {
    if (!model.engagement.active) return
    val context = LocalContext.current
    val danger = Color(ThemeColors.danger or 0xFF000000.toInt())
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .background(danger, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                Catalog.text(context, "ENGAGED"),
                color = Color.White,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 12.sp,
            )
            val detail = model.engagement.profile.note.ifEmpty { edition().engagementSummary(model.engagement.profile) }
            Text(
                detail,
                color = Color.White.copy(alpha = 0.9f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Button(
            onClick = { model.disarm() },
            colors = ButtonDefaults.buttonColors(containerColor = Color.Black.copy(alpha = 0.25f), contentColor = Color.White),
        ) {
            Text(Catalog.text(context, "Disarm"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun EditionSettings(model: HeroModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showArm by remember { mutableStateOf(false) }
    var autoApprovals by remember { mutableStateOf(true) }
    var rawRpc by remember { mutableStateOf(false) }
    var autoBadKb by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val cardBg = Color(ThemeColors.card or 0xFF000000.toInt())
    val stroke = Color.White.copy(alpha = 0.09f)
    val accent = Color(ThemeColors.accent or 0xFF000000.toInt())

    Column(
        Modifier
            .fillMaxWidth()
            .background(cardBg, RoundedCornerShape(16.dp))
            .border(1.dp, stroke, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(Catalog.text(context, "Engagement mode"), color = accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        if (model.engagement.active) {
            Text(Catalog.text(context, "Armed (%@)", edition().engagementSummary(model.engagement.profile)))
            if (model.engagement.profile.note.isNotEmpty()) {
                Text("${Catalog.text(context, "Scope")}: ${model.engagement.profile.note}")
            }
            Button(onClick = { model.disarm() }) { Text(Catalog.text(context, "Disarm")) }
        } else {
            Text(Catalog.text(context, "Off"))
            Button(onClick = { showArm = true }, enabled = model.connected) {
                Text(Catalog.text(context, "Arm engagement mode..."))
            }
        }
        TextButton(onClick = {
            scope.launch {
                val report = EngagementReport.markdown(model.auditRecords(400), model.engagement)
                val share = Intent(Intent.ACTION_SEND)
                    .setType("text/markdown")
                    .putExtra(Intent.EXTRA_TEXT, report)
                context.startActivity(Intent.createChooser(share, Catalog.text(context, "Export report")))
            }
        }) { Text(Catalog.text(context, "Export report")) }
    }
    if (showArm) AlertDialog(
        onDismissRequest = { showArm = false },
        title = { Text(Catalog.text(context, "Arm engagement mode...")) },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    Catalog.text(
                        context,
                        "For authorized engagements: pre-approves actions for this session so the agent can work without a prompt per step. Blocked paths stay blocked, everything is audited, and it disarms on disconnect or app restart. The agent can request arming in chat, but only you can confirm it.",
                    ),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(Catalog.text(context, "Run actions without prompts"), Modifier.weight(1f))
                    Switch(checked = autoApprovals, onCheckedChange = { autoApprovals = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(Catalog.text(context, "Raw device commands (rpc_raw)"), Modifier.weight(1f))
                    Switch(checked = rawRpc, onCheckedChange = { rawRpc = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(Catalog.text(context, "Start Bad KB scripts (badusb_execute)"), Modifier.weight(1f))
                    Switch(checked = autoBadKb, onCheckedChange = { autoBadKb = it })
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text(Catalog.text(context, "Scope note, e.g. client name or location")) },
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
        },
        confirmButton = {
            HoldButton(Catalog.text(context, "Hold to arm")) {
                val profile = EngagementProfile.cleaned(autoApprovals, rawRpc, autoBadKb, note)
                model.arm(EngagementState(true, profile, Instant.now()))
                showArm = false
            }
        },
        dismissButton = { TextButton(onClick = { showArm = false }) { Text(Catalog.text(context, "Cancel")) } },
    )
}

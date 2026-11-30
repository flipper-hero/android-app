package hero.flipper.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hero.flipper.agent.AIProvider
import hero.flipper.agent.AuditRecord
import hero.flipper.app.EditionSettings
import hero.flipper.app.HeroModel
import hero.flipper.app.R
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(model: HeroModel) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var showAudit by remember { mutableStateOf(false) }
    var auditRecords by remember { mutableStateOf<List<AuditRecord>>(emptyList()) }
    var showProviders by remember { mutableStateOf(false) }
    var showModels by remember { mutableStateOf(false) }
    var modelSearch by remember { mutableStateOf("") }
    val editing = !model.keySaving && !model.busy
    val selected = AIProvider.from(model.provider) ?: AIProvider.OpenRouter

    Column(Modifier.fillMaxSize().background(HeroBackground)) {
        BrandHeader(model)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AmbientGlow()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .imePadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SectionLabel(t(context, "AI connection"))
                HeroCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = editing) { showProviders = true }
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            t(context, "Provider") + ": " + selected.displayName,
                            color = if (editing) HeroInk else HeroTertiaryInk,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = HeroTertiaryInk, modifier = Modifier.size(18.dp))
                    }
                    OutlinedTextField(
                        value = model.keyDraft,
                        onValueChange = { model.keyDraft = it; model.keyStatus = null },
                        modifier = Modifier.fillMaxWidth(),
                        label = {
                            Text(t(context, if (model.keyStored) "Key stored (enter a new one to replace)" else "API key"))
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        singleLine = true,
                        enabled = editing,
                    )
                    TextButton(
                        onClick = { modelSearch = ""; showModels = true; model.refreshModels() },
                        enabled = editing && (model.keyStored || model.keyDraft.isNotBlank()),
                    ) {
                        Text(t(context, "Choose model"))
                    }
                    OutlinedTextField(
                        value = model.modelId,
                        onValueChange = { model.chooseModel(it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(t(context, "Model ID")) },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        singleLine = true,
                        enabled = editing,
                    )
                    OutlinedTextField(
                        value = model.apiBaseURL,
                        onValueChange = { model.chooseBaseURL(it) },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(t(context, "API base URL")) },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        singleLine = true,
                        enabled = editing,
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { model.saveKey() },
                            enabled = editing && model.modelId.isNotBlank() && (model.keyStored || model.keyDraft.isNotBlank()),
                            colors = ButtonDefaults.buttonColors(containerColor = HeroAccent, contentColor = Color.Black),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                t(context, if (model.keySaving) "Testing connection…" else "Test and save"),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        if (model.keyStored) {
                            TextButton(onClick = { model.removeKey() }, enabled = editing) {
                                Text(t(context, "Remove key"), color = HeroDanger)
                            }
                        }
                    }
                    model.keyStatus?.let {
                        Text(t(context, it), color = HeroInk, fontSize = 13.sp)
                    }
                    TextButton(onClick = { links.openUri(selected.documentationURL) }) {
                        Text(t(context, "Provider documentation"), color = HeroAccent, fontSize = 13.sp)
                    }
                    HeroDivider()
                    Text(context.getString(R.string.ai_data_disclosure), color = HeroSecondaryInk, fontSize = 12.sp)
                    Text(
                        t(context, "Saving sends a short test message. Provider charges may apply. Each provider keeps its own key and model."),
                        color = HeroSecondaryInk,
                        fontSize = 12.sp,
                    )
                    Text(
                        t(context, "Choose a model with tool calling. Images require vision support."),
                        color = HeroSecondaryInk,
                        fontSize = 12.sp,
                    )
                }

                SectionLabel(t(context, "Approvals"))
                HeroCard {
                    ToggleRow(t(context, "Skip prompts for medium-risk actions"), model.autoApproveMedium) {
                        model.requestSettingChange("set_auto_approve_medium", it)
                    }
                    Text(
                        t(context, "High-risk actions (deleting, transmitting, emulating, anything that can run code) always ask unless YOLO mode is on. After the agent has read content from the Flipper, every change asks again, even with this switch on."),
                        color = HeroSecondaryInk,
                        fontSize = 12.sp,
                    )
                }

                SectionLabel(t(context, "Connection"))
                HeroCard {
                    ToggleRow(t(context, "Connect to the last Flipper on launch"), model.autoConnect) {
                        model.setAutoConnectEnabled(it)
                    }
                    HeroDivider()
                    ToggleRow(t(context, "Read replies aloud"), model.readAloud) {
                        model.setReadAloudEnabled(it)
                    }
                }

                SectionLabel(t(context, "YOLO"))
                HeroCard {
                    ToggleRow(t(context, "YOLO mode"), model.yolo) {
                        model.requestSettingChange("set_yolo_mode", it)
                    }
                    if (model.yolo) {
                        HeroDivider()
                        ToggleRow(t(context, "Still ask after reading Flipper content"), model.yoloAsksAfterReading) {
                            model.requestSettingChange("set_yolo_asks_after_reading", it)
                        }
                    }
                    Text(
                        t(context, "The agent changes, deletes, transmits and emulates without asking. Blocked paths (internal storage, key files, top-level recursive deletes) stay blocked. Resets when the app restarts. With the second switch on, the agent still asks after it read files from your Flipper, which is when a planted instruction could trick it."),
                        color = HeroSecondaryInk,
                        fontSize = 12.sp,
                    )
                }

                EditionSettings(model)

                HeroCard {
                    SettingsNavRow(t(context, "Audit log")) {
                        scope.launch {
                            auditRecords = model.auditRecords(400).asReversed()
                            showAudit = true
                        }
                    }
                    HeroDivider()
                    SettingsNavRow(t(context, "Privacy Policy")) {
                        links.openUri("https://github.com/flipper-hero/android-app/blob/main/PRIVACY.md")
                    }
                    HeroDivider()
                    SettingsNavRow(t(context, "Support on GitHub")) {
                        links.openUri("https://github.com/flipper-hero/android-app/issues")
                    }
                }

                SectionLabel(context.getString(R.string.usage_analytics))
                HeroCard {
                    ToggleRow(context.getString(R.string.share_usage), model.usageAnalyticsEnabled) {
                        model.changeUsageAnalyticsEnabled(it)
                    }
                    Text(context.getString(R.string.usage_disclosure), color = HeroSecondaryInk, fontSize = 12.sp)
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showAudit) ModalBottomSheet(onDismissRequest = { showAudit = false }, containerColor = HeroCardBg) {
        val dateFormat = java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.SHORT)
            .withZone(java.time.ZoneId.systemDefault())
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 600.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { Text(t(context, "Audit log"), color = HeroInk, fontSize = 20.sp, fontWeight = FontWeight.Bold) }
            if (auditRecords.isEmpty()) item { Text(t(context, "No actions yet"), color = HeroSecondaryInk) }
            items(auditRecords, key = { it.id }) { record ->
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(dateFormat.format(record.date), fontSize = 12.sp, color = HeroSecondaryInk)
                        Text(record.summary, color = HeroInk, fontSize = 15.sp)
                        Text(
                            "${record.tool} · ${record.decision.name} · ${if (record.succeeded) "ok" else "failed"}",
                            color = HeroAccent,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                        if (record.detail.isNotBlank()) Text(record.detail, color = HeroSecondaryInk, fontSize = 13.sp)
                        HeroDivider()
                    }
                }
            }
        }
    }

    if (showProviders) ModalBottomSheet(onDismissRequest = { showProviders = false }, containerColor = HeroCardBg) {
        LazyColumn(Modifier.fillMaxWidth().padding(16.dp)) {
            items(AIProvider.entries) { providerItem ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { model.chooseProvider(providerItem.wire); showProviders = false }
                        .padding(vertical = 12.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        providerItem.displayName,
                        color = if (providerItem == selected) HeroAccent else HeroInk,
                        fontSize = 16.sp,
                        fontWeight = if (providerItem == selected) FontWeight.Bold else FontWeight.Normal,
                    )
                }
                HeroDivider()
            }
        }
    }

    if (showModels) ModalBottomSheet(onDismissRequest = { showModels = false }, containerColor = HeroCardBg) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(t(context, "Choose model"), color = HeroInk, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = modelSearch,
                onValueChange = { modelSearch = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(context.getString(R.string.search_models)) },
                singleLine = true,
            )
            model.modelListStatus?.let { Text(t(context, it), color = HeroSecondaryInk, fontSize = 12.sp) }
            val shown = model.availableModels.filter {
                modelSearch.isBlank() || it.id.contains(modelSearch, ignoreCase = true) || it.name.contains(modelSearch, ignoreCase = true)
            }
            LazyColumn(Modifier.height(400.dp)) {
                items(shown) { item ->
                    Text(
                        item.name + if (item.name != item.id) " (${item.id})" else "",
                        color = if (item.id == model.modelId) HeroAccent else HeroInk,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { model.chooseModel(item.id); showModels = false }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                    )
                    HeroDivider()
                }
            }
        }
    }
}

@Composable
private fun SettingsNavRow(title: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = HeroInk, fontSize = 15.sp)
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = HeroTertiaryInk, modifier = Modifier.size(18.dp))
    }
}

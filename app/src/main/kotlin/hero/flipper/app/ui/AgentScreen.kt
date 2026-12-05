package hero.flipper.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hero.flipper.app.EditionBanner
import hero.flipper.app.HeroModel
import hero.flipper.app.R
import hero.flipper.app.ReportReplySheet
import hero.flipper.app.ReportedReply
import hero.flipper.app.Transcript
import hero.flipper.app.companionConnectNotice

@Composable
fun AgentScreen(model: HeroModel) {
    val context = LocalContext.current
    var reportedReply by remember { mutableStateOf<ReportedReply?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val ready = model.canChat && model.keyStored
    val canSend = ready && !model.busy && (model.draft.isNotBlank() || model.photoAttached)

    LaunchedEffect(model.transcript.size, model.busy) {
        if (model.transcript.isNotEmpty()) {
            listState.animateScrollToItem(model.transcript.lastIndex)
        }
    }

    Column(Modifier.fillMaxSize().background(HeroBackground).imePadding()) {
        BrandHeader(model) {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = t(context, "Agent"), tint = HeroInk)
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    containerColor = HeroCardBg,
                ) {
                    DropdownMenuItem(
                        text = { Text(t(context, "New chat"), color = HeroInk) },
                        enabled = !model.busy,
                        onClick = { menuOpen = false; model.newChat() },
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                t(context, if (model.readAloud) "Stop reading replies aloud" else "Read replies aloud"),
                                color = HeroInk,
                            )
                        },
                        onClick = { menuOpen = false; model.setReadAloudEnabled(!model.readAloud) },
                    )
                    if (model.speakerActive) {
                        DropdownMenuItem(
                            text = { Text(t(context, "Stop speaking"), color = HeroAccent) },
                            onClick = { menuOpen = false; model.stopSpeaking() },
                        )
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            AmbientGlow()
            Column(Modifier.fillMaxSize()) {
                if (!ready) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 8.dp, start = 12.dp, end = 12.dp)
                            .background(HeroAccent.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (!model.canChat) companionConnectNotice(context)
                            else t(context, "Add your API key in Settings"),
                            color = HeroAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                EditionBanner(model)

                if (model.transcript.isEmpty() && !model.busy) {
                    EmptyAgentState(ready = ready, onPick = { model.draft = it; model.sendDraft() }, modifier = Modifier.weight(1f))
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        state = listState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(model.transcript.size) { index ->
                            Bubble(model.transcript[index]) { entry ->
                                reportedReply = ReportedReply(entry.text, entry.provider, entry.model)
                            }
                        }
                        if (model.busy) {
                            item { ThinkingBubble() }
                        }
                    }
                }

                ComposerBar(model = model, ready = ready, canSend = canSend)
            }
        }
    }

    reportedReply?.let { reply -> ReportReplySheet(model, reply) { reportedReply = null } }
}

@Composable
private fun EmptyAgentState(
    ready: Boolean,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val suggestions = listOf(
        "How full are the battery and the SD card?",
        "Which firmware is my Flipper running?",
        "Show me what is in /ext",
        "Which NFC cards have I saved?",
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Spacer(Modifier.height(12.dp))
        Image(
            painter = painterResource(R.drawable.flipperhero_logo),
            contentDescription = null,
            modifier = Modifier
                .size(96.dp)
                .shadow(24.dp, RoundedCornerShape(22.dp), ambientColor = HeroAccent.copy(alpha = 0.35f), spotColor = HeroAccent.copy(alpha = 0.35f))
                .clip(RoundedCornerShape(22.dp)),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(t(context, "Ask FlipperHero"), color = HeroInk, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                t(context, "Read files, check the device, make changes you approve."),
                color = HeroSecondaryInk,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            suggestions.forEach { key ->
                val text = t(context, key)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .alpha(if (ready) 1f else 0.55f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(HeroCardBg)
                        .border(1.dp, HeroStroke, RoundedCornerShape(14.dp))
                        .clickable(enabled = ready) { onPick(text) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(text, color = HeroInk, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = HeroTertiaryInk, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun ComposerBar(model: HeroModel, ready: Boolean, canSend: Boolean) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (model.photoAttached) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(t(context, "Photo attached"), color = HeroSecondaryInk, fontSize = 12.sp)
                TextButton(onClick = { model.clearPhoto() }) {
                    Text(context.getString(R.string.remove), color = HeroAccent, fontSize = 12.sp)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(
                onClick = { model.capturePhoto() },
                enabled = ready && !model.busy,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(HeroCardBg)
                    .border(1.dp, HeroStroke, CircleShape),
            ) {
                Icon(Icons.Default.Add, contentDescription = context.getString(R.string.camera), tint = HeroAccent)
            }
            OutlinedTextField(
                value = model.draft,
                onValueChange = { model.draft = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(t(context, "Ask about your Flipper..."), color = HeroSecondaryInk, fontSize = 14.sp) },
                maxLines = 5,
                shape = RoundedCornerShape(22.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = HeroCardBg,
                    unfocusedContainerColor = HeroCardBg,
                    focusedBorderColor = HeroAccent.copy(alpha = 0.6f),
                    unfocusedBorderColor = HeroStroke,
                    focusedTextColor = HeroInk,
                    unfocusedTextColor = HeroInk,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { if (canSend) model.sendDraft() }),
            )
            TextButton(
                onClick = { model.listen() },
                enabled = ready && !model.busy,
                modifier = Modifier.height(40.dp),
                contentPadding = PaddingValues(horizontal = 8.dp),
            ) {
                Text(context.getString(R.string.microphone), color = if (ready && !model.busy) HeroAccent else HeroTertiaryInk, fontSize = 12.sp)
            }
            if (model.busy) {
                Button(
                    onClick = { model.cancelChat() },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = HeroDanger, contentColor = Color.White),
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.size(42.dp),
                ) {
                    Icon(Icons.Default.Close, contentDescription = t(context, "Cancel"), modifier = Modifier.size(18.dp))
                }
            } else {
                Button(
                    onClick = { model.sendDraft() },
                    enabled = canSend,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HeroAccent,
                        contentColor = Color.Black,
                        disabledContainerColor = HeroCardBg,
                        disabledContentColor = HeroTertiaryInk,
                    ),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Text(context.getString(R.string.send), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun Bubble(entry: Transcript, onReport: (Transcript) -> Unit) {
    val context = LocalContext.current
    when (entry.kind) {
        "user" -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(
                Modifier
                    .widthIn(max = 280.dp)
                    .background(HeroAccent, RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                SelectionContainer {
                    Text(entry.text, color = Color.Black, fontSize = 15.sp)
                }
                if (entry.photo) {
                    Text(t(context, "Photo attached"), color = Color.Black.copy(alpha = 0.7f), fontSize = 11.sp)
                }
            }
        }
        "tool" -> ToolCard(entry)
        "error" -> HeroCard(
            Modifier
                .background(HeroDanger.copy(alpha = 0.12f), RoundedCornerShape(12.dp)),
        ) {
            Text(entry.text, color = HeroDanger, fontSize = 13.sp)
        }
        else -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
            Box(
                modifier = Modifier.size(26.dp).background(HeroAccent, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("⚡", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f, fill = false)) {
                Column(
                    Modifier
                        .widthIn(max = 320.dp)
                        .background(HeroCardBg, RoundedCornerShape(18.dp))
                        .border(1.dp, HeroStroke, RoundedCornerShape(18.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    MarkdownText(entry.text, color = HeroInk)
                }
                if (entry.provider.isNotBlank()) {
                    TextButton(onClick = { onReport(entry) }) {
                        Text(context.getString(R.string.report_reply), color = HeroSecondaryInk, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(entry: Transcript) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val tint = when (entry.status) {
        "ok" -> HeroOk
        "running" -> HeroAccent
        "denied" -> HeroWarning
        else -> HeroDanger
    }
    val statusText = when (entry.status) {
        "running" -> t(context, "running")
        "ok" -> t(context, "done")
        "denied" -> t(context, "denied")
        "blocked" -> t(context, "blocked")
        else -> t(context, "failed")
    }
    val output = entry.output.ifEmpty {
        entry.text.substringAfter('\n', "").takeIf { entry.text.contains('\n') }.orEmpty()
    }
    val headline = entry.text.substringBefore('\n')

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(start = 36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HeroCardBg)
            .border(1.dp, HeroStroke, RoundedCornerShape(12.dp)),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(tint))
        Column(Modifier.weight(1f)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = output.isNotEmpty()) { expanded = !expanded }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        entry.tool,
                        color = tint,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        headline,
                        color = HeroInk,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (entry.status == "running") {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), color = HeroAccent, strokeWidth = 2.dp)
                } else {
                    Text(
                        statusText,
                        color = tint,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (output.isNotEmpty()) {
                        Icon(
                            Icons.Default.KeyboardArrowDown,
                            contentDescription = null,
                            tint = HeroTertiaryInk,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            AnimatedVisibility(visible = expanded && output.isNotEmpty()) {
                Column {
                    HeroDivider()
                    SelectionContainer {
                        Text(
                            output,
                            color = HeroSecondaryInk,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThinkingBubble() {
    val transition = rememberInfiniteTransition(label = "thinking")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier = Modifier.size(26.dp).background(HeroAccent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("⚡", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Row(
            modifier = Modifier
                .background(HeroCardBg, RoundedCornerShape(18.dp))
                .border(1.dp, HeroStroke, RoundedCornerShape(18.dp))
                .padding(horizontal = 14.dp, vertical = 13.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            repeat(3) { idx ->
                val alpha by transition.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 1.0f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 550, delayMillis = idx * 140),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "dot$idx",
                )
                Box(Modifier.size(7.dp).alpha(alpha).background(HeroAccent, CircleShape))
            }
        }
    }
}

package hero.flipper.app.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hero.flipper.app.Catalog
import hero.flipper.app.HeroModel
import hero.flipper.app.R
import kotlinx.coroutines.withTimeoutOrNull

internal fun t(context: Context, english: String, vararg args: Any): String =
    Catalog.text(context, english, *args)

@Composable
internal fun BrandHeader(
    model: HeroModel,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val context = LocalContext.current
    val dotColor = when {
        model.connected || model.pm5.connected -> HeroOk
        model.scanning || model.connection.startsWith("Connecting") || model.pm5.scanning || model.pm5.connecting -> HeroAccent
        else -> Color.Gray
    }
    val statusLine = when {
        model.connected -> {
            val battery = model.batterySummary.takeIf { it.isNotBlank() && it != "unknown" }
            val flipperPart = if (battery != null) "${model.deviceTitle} · $battery" else model.deviceTitle
            if (model.pm5.connected) "$flipperPart · PM5" else flipperPart
        }
        model.pm5.connected -> model.pm5.connectionLabel.ifEmpty { "Proxmark 5" }
        model.connection.startsWith("Connecting to ") -> {
            val target = model.connection.removePrefix("Connecting to ")
            t(context, "connecting to %@", target)
        }
        model.pm5.connecting && model.pm5.connectionLabel.isNotBlank() ->
            t(context, "connecting to %@", model.pm5.connectionLabel)
        model.scanning || model.pm5.scanning -> t(context, "searching")
        else -> t(context, "not connected")
    }
    Column(Modifier.fillMaxWidth().background(HeroBackground)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Image(
                painter = painterResource(R.drawable.flipperhero_logo),
                contentDescription = null,
                modifier = Modifier
                    .size(28.dp)
                    .shadow(6.dp, RoundedCornerShape(7.dp), ambientColor = HeroAccent.copy(alpha = 0.4f), spotColor = HeroAccent.copy(alpha = 0.4f))
                    .clip(RoundedCornerShape(7.dp)),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "FlipperHero",
                        color = HeroInk,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    if (model.yolo) {
                        Text(
                            t(context, "YOLO"),
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .background(HeroDanger, RoundedCornerShape(999.dp))
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(6.dp).background(dotColor, CircleShape))
                    Text(
                        statusLine,
                        color = HeroSecondaryInk,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            actions()
        }
        HorizontalDivider(color = HeroStroke, thickness = 0.5.dp)
    }
}

@Composable
internal fun HeroCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(HeroCardBg, RoundedCornerShape(16.dp))
            .border(1.dp, HeroStroke, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

@Composable
internal fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        color = HeroSecondaryInk,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        modifier = modifier.padding(horizontal = 4.dp),
    )
}

@Composable
internal fun HeroDivider() {
    HorizontalDivider(color = HeroStroke, thickness = 0.5.dp)
}

@Composable
internal fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = HeroInk, fontSize = 15.sp, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = HeroAccent,
                uncheckedThumbColor = HeroSecondaryInk,
                uncheckedTrackColor = HeroCardElevated,
                uncheckedBorderColor = HeroStroke,
            ),
        )
    }
}

@Composable
internal fun MarkdownText(
    text: String,
    color: Color = HeroInk,
    modifier: Modifier = Modifier,
) {
    val styled = remember(text) { parseInlineMarkdown(text) }
    SelectionContainer(modifier) {
        Text(
            text = styled,
            color = color,
            fontSize = 15.sp,
            lineHeight = 21.sp,
        )
    }
}

private fun parseInlineMarkdown(raw: String): AnnotatedString {
    val lines = raw.split('\n').map { line ->
        when {
            line.startsWith("- ") -> "• " + line.removePrefix("- ")
            line.startsWith("* ") -> "• " + line.removePrefix("* ")
            else -> line
        }
    }
    return buildAnnotatedString {
        lines.forEachIndexed { lineIndex, original ->
            var line = original
            var isHeading = false
            val headingMatch = Regex("^#{1,6}\\s+(.*)$").matchEntire(line)
            if (headingMatch != null) {
                line = headingMatch.groupValues[1]
                isHeading = true
            }
            val startOfLine = length
            var i = 0
            while (i < line.length) {
                when {
                    line.startsWith("**", i) -> {
                        val end = line.indexOf("**", i + 2)
                        if (end > i + 2) {
                            pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                            append(line.substring(i + 2, end))
                            pop()
                            i = end + 2
                            continue
                        }
                    }
                    line.startsWith("`", i) -> {
                        val end = line.indexOf('`', i + 1)
                        if (end > i + 1) {
                            pushStyle(
                                SpanStyle(
                                    fontFamily = FontFamily.Monospace,
                                    background = Color.White.copy(alpha = 0.08f),
                                ),
                            )
                            append(line.substring(i + 1, end))
                            pop()
                            i = end + 1
                            continue
                        }
                    }
                    line.startsWith("*", i) && !line.startsWith("**", i) -> {
                        val end = line.indexOf('*', i + 1)
                        if (end > i + 1) {
                            pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                            append(line.substring(i + 1, end))
                            pop()
                            i = end + 1
                            continue
                        }
                    }
                }
                append(line[i])
                i++
            }
            if (isHeading && length > startOfLine) {
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), startOfLine, length)
            }
            if (lineIndex < lines.lastIndex) append('\n')
        }
    }
}

@Composable
fun HoldButton(
    label: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    onHeld: () -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var holding by remember { mutableStateOf(false) }
    val fill = remember { Animatable(0f) }
    val confirm by rememberUpdatedState(onHeld)

    LaunchedEffect(holding) {
        if (holding) {
            fill.animateTo(1f, animationSpec = tween(durationMillis = 1200, easing = LinearEasing))
        } else {
            fill.animateTo(0f, animationSpec = tween(durationMillis = 180))
        }
    }

    Box(
        modifier = modifier
            .height(50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HeroDanger.copy(alpha = 0.18f))
            .border(1.dp, HeroDanger.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .semantics {
                role = Role.Button
                contentDescription = label
                onLongClick(label) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    confirm()
                    true
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    holding = true
                    var stillPressedInside = true
                    val confirmed = withTimeoutOrNull(1200) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                stillPressedInside = false
                                break
                            }
                            if (change.position.x !in 0f..size.width.toFloat() ||
                                change.position.y !in 0f..size.height.toFloat()
                            ) {
                                stillPressedInside = false
                                break
                            }
                        }
                        true
                    } == null && stillPressedInside
                    holding = false
                    if (confirmed) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        confirm()
                        waitForUpOrCancellation()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxWidth(fill.value.coerceIn(0f, 1f))
                .height(50.dp)
                .align(Alignment.CenterStart)
                .background(HeroDanger.copy(alpha = 0.65f)),
        )
        Text(
            text = if (holding) t(context, "Keep holding...") else label,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
    }
}

package hero.flipper.app.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hero.flipper.app.HeroModel
import hero.flipper.app.R
import hero.flipper.kit.FlipperKey
import kotlinx.coroutines.withTimeoutOrNull

@Composable
fun RemoteScreen(model: HeroModel) {
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().background(HeroBackground)) {
        BrandHeader(model)
        if (!model.connected) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                HeroCard {
                    Text(t(context, "Not connected"), color = HeroInk, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(t(context, "Connect to a Flipper in the Device tab."), color = HeroSecondaryInk, fontSize = 14.sp)
                }
            }
            return
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AmbientGlow()
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ScreenBezel(model)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .background(if (model.screenLive) HeroDanger else Color.Gray, CircleShape),
                    )
                    Text(
                        t(context, if (model.screenLive) "LIVE" else "WAITING FOR SCREEN"),
                        color = HeroSecondaryInk,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                    )
                }
                model.remoteError?.let {
                    Text(t(context, it), color = HeroDanger, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
                Spacer(Modifier.height(4.dp))
                ControlPad { key, long -> model.pressPad(key, long) }
                Text(
                    t(context, "Tap for a short press, hold for a long press. Hold Back to leave an app."),
                    color = HeroSecondaryInk,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun ScreenBezel(model: HeroModel) {
    val context = LocalContext.current
    val bitmap = model.screenBitmap
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(2.12f)
            .shadow(
                elevation = 20.dp,
                shape = RoundedCornerShape(18.dp),
                ambientColor = HeroAccent.copy(alpha = 0.25f),
                spotColor = HeroAccent.copy(alpha = 0.25f),
            )
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF141414))
            .border(1.dp, HeroStroke, RoundedCornerShape(18.dp))
            .padding(14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(6.dp))
                .background(HeroAccent.copy(alpha = 0.85f)),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = context.getString(R.string.flipper_screen),
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.FillBounds,
                    filterQuality = FilterQuality.None,
                )
            } else {
                CircularProgressIndicator(color = Color.Black, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
            }
        }
    }
}

@Composable
private fun ControlPad(onPress: (FlipperKey, Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Box(
            modifier = Modifier
                .size(236.dp)
                .clip(CircleShape)
                .background(HeroCardBg)
                .border(1.dp, HeroStroke, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            PadCircleButton(Icons.Default.KeyboardArrowUp, null, "up", 68.dp, filled = false, Modifier.offset(y = (-76).dp)) {
                onPress(FlipperKey.Up, it)
            }
            PadCircleButton(Icons.Default.KeyboardArrowDown, null, "down", 68.dp, filled = false, Modifier.offset(y = 76.dp)) {
                onPress(FlipperKey.Down, it)
            }
            PadCircleButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, null, "left", 68.dp, filled = false, Modifier.offset(x = (-76).dp)) {
                onPress(FlipperKey.Left, it)
            }
            PadCircleButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, "right", 68.dp, filled = false, Modifier.offset(x = 76.dp)) {
                onPress(FlipperKey.Right, it)
            }
            PadCircleButton(null, "OK", "ok", 84.dp, filled = true, Modifier) {
                onPress(FlipperKey.Ok, it)
            }
        }
        PadCircleButton(Icons.AutoMirrored.Filled.ArrowBack, null, "back", 68.dp, filled = false, Modifier.padding(bottom = 4.dp)) {
            onPress(FlipperKey.Back, it)
        }
    }
}

@Composable
private fun PadCircleButton(
    icon: ImageVector?,
    label: String?,
    a11yLabel: String,
    sizeDp: Dp,
    filled: Boolean,
    modifier: Modifier,
    onAction: (Boolean) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(if (filled) HeroAccent else Color(0xFF292929))
            .semantics {
                role = Role.Button
                contentDescription = a11yLabel
                onClick { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); onAction(false); true }
                onLongClick { haptic.performHapticFeedback(HapticFeedbackType.LongPress); onAction(true); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var releasedEarly = false
                    var leftBounds = false
                    val longWait = withTimeoutOrNull(450) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                            if (change == null || !change.pressed) {
                                releasedEarly = true
                                break
                            }
                            if (change.position.x !in 0f..size.width.toFloat() ||
                                change.position.y !in 0f..size.height.toFloat()
                            ) {
                                leftBounds = true
                                break
                            }
                        }
                        true
                    }
                    if (longWait == null && !leftBounds) {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onAction(true)
                        // Drain release so it doesn't fire again.
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.changes.none { it.pressed }) break
                        }
                    } else if (releasedEarly && !leftBounds) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onAction(false)
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (filled) Color.Black else HeroAccent,
                modifier = Modifier.size(28.dp),
            )
        } else if (label != null) {
            Text(
                label,
                color = Color.Black,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
            )
        }
    }
}

package hero.flipper.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import hero.flipper.app.HeroModel
import hero.flipper.app.R
import hero.flipper.app.formatBytes
import hero.flipper.app.nav.FilesRoute
import hero.flipper.app.nav.HeroNav
import hero.flipper.kit.FlipperPath

@Composable
fun FilesScreen(model: HeroModel, nav: HeroNav) {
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
        if (nav.filesRoute() == FilesRoute.Preview) {
            Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { nav.systemBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = HeroAccent)
                        Text(" " + context.getString(R.string.back), color = HeroAccent)
                    }
                    Text(
                        model.previewTitle,
                        color = HeroInk,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HeroCard(Modifier.weight(1f)) {
                    SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        Text(
                            model.previewText,
                            color = HeroInk,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                        )
                    }
                }
            }
            return
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                val folders = model.fileEntries.count { it.isDirectory }
                val files = model.fileEntries.size - folders
                val isRoot = model.filePath == "/ext"
                HeroCard {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (isRoot) t(context, "SD card") else FlipperPath.lastComponent(model.filePath),
                                color = HeroInk,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                model.filePath,
                                color = HeroSecondaryInk,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!model.fileLoading) {
                            Text(
                                "$folders/${files}",
                                color = HeroSecondaryInk,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                            )
                        }
                    }
                    if (isRoot && model.fileSpace.isNotEmpty()) {
                        model.fileStorageFraction?.let { used ->
                            LinearProgressIndicator(
                                progress = { used.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)),
                                color = HeroAccent,
                                trackColor = Color.White.copy(alpha = 0.08f),
                            )
                        }
                        Text(model.fileSpace, color = HeroSecondaryInk, fontSize = 12.sp)
                    }
                    if (!isRoot) {
                        TextButton(onClick = { model.popDirectory() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = context.getString(R.string.back), tint = HeroAccent, modifier = Modifier.size(16.dp))
                            Text(" " + FlipperPath.parent(model.filePath), color = HeroAccent, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        }
                    }
                }
            }

            model.fileError?.let { error ->
                item {
                    HeroCard {
                        Text(t(context, error), color = HeroDanger, fontSize = 13.sp)
                    }
                }
            }

            if (model.fileLoading && model.fileEntries.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = HeroAccent, strokeWidth = 2.dp)
                    }
                }
            } else {
                item {
                    HeroCard {
                        if (model.fileEntries.isEmpty()) {
                            Text(t(context, "Empty"), color = HeroSecondaryInk, fontSize = 14.sp)
                        } else {
                            model.fileEntries.forEachIndexed { index, entry ->
                                if (index > 0) HeroDivider()
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { model.openEntry(entry) }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = if (entry.isDirectory) "▸" else "·",
                                        color = if (entry.isDirectory) HeroAccent else HeroSecondaryInk,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                    )
                                    Text(
                                        entry.name,
                                        color = HeroInk,
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (entry.isDirectory) {
                                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = HeroTertiaryInk, modifier = Modifier.size(18.dp))
                                    } else {
                                        Text(
                                            formatBytes(context, entry.size.toULong()),
                                            color = HeroSecondaryInk,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

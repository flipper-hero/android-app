package hero.flipper.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hero.flipper.app.nav.FilesRoute
import hero.flipper.app.nav.HeroSection
import hero.flipper.app.ui.AgentScreen
import hero.flipper.app.ui.ApprovalSheet
import hero.flipper.app.ui.DeviceScreen
import hero.flipper.app.ui.FilesScreen
import hero.flipper.app.ui.HeroAccent
import hero.flipper.app.ui.HeroBackground
import hero.flipper.app.ui.HeroDialogs
import hero.flipper.app.ui.HeroSecondaryInk
import hero.flipper.app.ui.HeroStroke
import hero.flipper.app.ui.RemoteScreen
import hero.flipper.app.ui.SettingsScreen
import hero.flipper.app.ui.ShortcutPicker

@Composable
fun HeroScaffold(model: HeroModel) {
    val nav = model.nav
    val context = LocalContext.current
    val view = LocalView.current
    val section = nav.section
    val canPop = nav.approvalVisible || nav.confirm != null || nav.renameVisible ||
        (section == HeroSection.Files && (nav.filesRoute() == FilesRoute.Preview || model.filePath != "/ext"))
    DisposableEffect(model.firmwareJobRunning, view) {
        view.keepScreenOn = model.firmwareJobRunning
        onDispose { view.keepScreenOn = false }
    }
    BackHandler(enabled = canPop) {
        if (nav.approvalVisible) {
            nav.systemBack()
            return@BackHandler
        }
        if (section == HeroSection.Files && nav.filesRoute() == FilesRoute.List && model.filePath != "/ext") {
            model.popDirectory()
            return@BackHandler
        }
        nav.systemBack()
    }
    LaunchedEffect(section, model.connected) {
        if (section == HeroSection.Files && model.connected) model.refreshFiles()
        model.watchScreen(section == HeroSection.Remote && model.connected)
    }
    LaunchedEffect(section, model.usageAnalyticsEnabled) { model.trackScreen(section) }
    val navItemColors = NavigationBarItemDefaults.colors(
        selectedIconColor = HeroAccent,
        selectedTextColor = HeroAccent,
        indicatorColor = HeroAccent.copy(alpha = 0.14f),
        unselectedIconColor = HeroSecondaryInk,
        unselectedTextColor = HeroSecondaryInk,
    )
    val railItemColors = NavigationRailItemDefaults.colors(
        selectedIconColor = HeroAccent,
        selectedTextColor = HeroAccent,
        indicatorColor = HeroAccent.copy(alpha = 0.14f),
        unselectedIconColor = HeroSecondaryInk,
        unselectedTextColor = HeroSecondaryInk,
    )
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val expanded = maxWidth >= 600.dp
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!expanded) Column {
                    HorizontalDivider(color = HeroStroke, thickness = 0.5.dp)
                    NavigationBar(containerColor = HeroBackground, contentColor = HeroAccent) {
                        HeroSection.entries.forEach { item ->
                            NavigationBarItem(
                                selected = item == section,
                                onClick = { nav.select(item) },
                                colors = navItemColors,
                                icon = { Icon(sectionIcon(item), contentDescription = null) },
                                label = { Text(Catalog.text(context, item.title), fontSize = 11.sp, maxLines = 1) },
                            )
                        }
                    }
                }
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                if (expanded) NavigationRail(
                    modifier = Modifier.fillMaxHeight(),
                    containerColor = HeroBackground,
                    contentColor = HeroAccent,
                ) {
                    HeroSection.entries.forEach { item ->
                        NavigationRailItem(
                            selected = item == section,
                            onClick = { nav.select(item) },
                            colors = railItemColors,
                            icon = { Icon(sectionIcon(item), contentDescription = null) },
                            label = { Text(Catalog.text(context, item.title), fontSize = 11.sp, maxLines = 1) },
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (section) {
                        HeroSection.Device -> DeviceScreen(model)
                        HeroSection.Remote -> {
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                RemoteScreen(model)
                            }
                        }
                        HeroSection.Files -> FilesScreen(model, nav)
                        HeroSection.Agent -> AgentScreen(model)
                        HeroSection.Settings -> SettingsScreen(model)
                    }
                    HeroDialogs(model)
                    ApprovalSheet(model)
                    ShortcutPicker(model)
                }
            }
        }
    }
}

private fun sectionIcon(section: HeroSection) = when (section) {
    HeroSection.Device -> Icons.Default.Home
    HeroSection.Remote -> Icons.Default.PlayArrow
    HeroSection.Files -> Icons.AutoMirrored.Filled.List
    HeroSection.Agent -> Icons.Default.Email
    HeroSection.Settings -> Icons.Default.Settings
}

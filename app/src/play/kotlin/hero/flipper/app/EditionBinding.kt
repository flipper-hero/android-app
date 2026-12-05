package hero.flipper.app

import android.content.Context
import androidx.compose.runtime.Composable
import hero.flipper.agent.AgentEdition
import hero.flipper.agent.FlipperControlling
import hero.flipper.agent.StoreEdition
import hero.flipper.kit.FlipperRpcClient
import kotlinx.coroutines.CoroutineScope

fun edition(): AgentEdition = StoreEdition

@Suppress("UNUSED_PARAMETER")
fun createEditionRuntime(
    context: Context,
    scope: CoroutineScope,
    getRequestPermissions: () -> ((Array<String>, () -> Unit) -> Unit)?,
): EditionRuntime = object : EditionRuntime {
    override fun edition(): AgentEdition = StoreEdition
}

fun companionConnectNotice(context: Context): String =
    Catalog.text(context, "Connect to a Flipper first (Device tab)")

@Suppress("UNUSED_PARAMETER")
@Composable
fun EditionDeviceSection(model: HeroModel) = Unit

@Suppress("UNUSED_PARAMETER")
fun wrapDevice(inner: FlipperControlling, rpc: FlipperRpcClient): FlipperControlling = inner

@Suppress("UNUSED_PARAMETER")
fun auditEngagementChange(model: HeroModel, enabled: Boolean, note: String) = Unit

@Suppress("UNUSED_PARAMETER")
fun editionNotificationText(context: Context, model: HeroModel): String? = null

@Suppress("UNUSED_PARAMETER")
fun editionNotificationActionLabel(context: Context, model: HeroModel): String? = null

@Suppress("UNUSED_PARAMETER")
fun handleEditionNotificationAction(model: HeroModel) = Unit

@Suppress("UNUSED_PARAMETER")
@Composable
fun EditionBanner(model: HeroModel) = Unit

@Suppress("UNUSED_PARAMETER")
@Composable
fun EditionSettings(model: HeroModel) = Unit

package hero.flipper.app

import hero.flipper.kit.FlipperTransport

internal suspend fun openDebugBridgeTransport(
    host: String,
    port: Int,
    onDisconnected: (FlipperTransport) -> Unit,
): FlipperTransport {
    throw UnsupportedOperationException("Debug bridge is disabled in release builds")
}

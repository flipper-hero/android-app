package hero.flipper.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import hero.flipper.agent.ApprovalRequest
import hero.flipper.agent.DeviceProfile
import hero.flipper.agent.Pm5AntennaTuning
import hero.flipper.agent.Pm5Battery
import hero.flipper.agent.Pm5BleStatus
import hero.flipper.agent.Pm5Capabilities
import hero.flipper.agent.Pm5Info
import hero.flipper.agent.Pm5Iso14aCard
import hero.flipper.agent.Pm5Version
import hero.flipper.agent.Pm5WifiStatus
import hero.flipper.agent.RiskLevel
import hero.flipper.app.nav.HeroSection
import hero.flipper.kit.FlipperDirEntry
import java.io.File
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** Captures 1080x1920 Google Play phone screenshots with connected Play-edition hardware state. */
class PlayScreenshotsTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun appModel(): HeroModel = (compose.activity.application as HeroApp).model

    @After fun cleanup() {
        compose.runOnIdle {
            val m = appModel()
            m.connected = false
            m.scanning = false
            m.connection = "disconnected"
            m.deviceTitle = ""
            m.firmwareLine = ""
            m.firmwareCommit = ""
            m.firmwareNotice = null
            m.firmwareStatus = "idle"
            m.batterySummary = "unknown"
            m.batteryFraction = null
            m.batteryCharging = false
            m.sdSummary = "unknown"
            m.sdFraction = null
            m.statusMessage = null
            m.renamePending = false
            m.profile = null

            m.pm5.connected = false
            m.pm5.connecting = false
            m.pm5.scanning = false
            m.pm5.busy = false
            m.pm5.connectionLabel = ""
            m.pm5.statusError = null
            m.pm5.info = null
            m.pm5.lastTune = null
            m.pm5.lastCard = null
            m.pm5.lastCardNote = null

            m.provider = "openrouter"
            m.modelId = "anthropic/claude-sonnet-4.5"
            m.apiBaseURL = "https://openrouter.ai/api/v1"
            m.keyDraft = ""
            m.keyStored = false
            m.keyStatus = null
            m.autoApproveMedium = false
            m.yolo = false
            m.autoConnect = true
            m.readAloud = false
            m.changeUsageAnalyticsEnabled(false)

            m.busy = false
            m.draft = ""
            m.transcript.clear()
            m.pending = null
            m.nav.denyApproval()
            m.screenBitmap = null
            m.screenLive = false
            m.remoteError = null
            m.filePath = "/ext"
            m.fileEntries.clear()
            m.fileSpace = ""
            m.fileError = null
            m.fileLoading = false
            m.fileStorageFraction = null
            m.nav.clearFilesPreview()
            m.nav.select(HeroSection.Device)
        }
        compose.waitForIdle()
    }

    @Test fun captureAllPlayScreenshots() {
        seedDeviceScreenshot()
        saveShot("phone-device.png")

        seedAgentScreenshot()
        saveShot("phone-agent.png")

        seedRemoteScreenshot()
        saveShot("phone-remote.png")

        seedFilesScreenshot()
        saveShot("phone-files.png")

        seedApprovalScreenshot()
        saveShot("phone-approval.png")

        seedSettingsScreenshot()
        saveShot("phone-settings.png")
    }

    private fun seedHardwareConnected(m: HeroModel) {
        m.connected = true
        m.scanning = false
        m.connection = "connected"
        m.deviceTitle = "Laisear"
        m.firmwareLine = "Momentum mntm-012"
        m.firmwareCommit = "a4f9c21"
        m.firmwareNotice = "You are on the newest version"
        m.batterySummary = "87%"
        m.batteryFraction = 0.87f
        m.batteryCharging = false
        m.sdSummary = "24.6 GB free"
        m.sdFraction = 0.23f
        m.statusMessage = null
        m.profile = DeviceProfile(
            deviceName = "Laisear",
            firmware = "Momentum mntm-012",
            firmwareCommit = "a4f9c21",
            apiVersion = "87.1",
            freeSpaceBytes = 26_414_047_232uL,
            totalSpaceBytes = 34_252_362_752uL,
            apps = MutableList(18) { "app_$it" },
            folders = mutableListOf(
                DeviceProfile.Folder("/ext/nfc", 6, listOf("Office_Badge.nfc", "Transit_Card.nfc")),
                DeviceProfile.Folder("/ext/subghz", 4, listOf("Garage_Gate.sub")),
                DeviceProfile.Folder("/ext/infrared", 3, listOf("Desk_Lamp.ir", "Studio_TV.ir")),
                DeviceProfile.Folder("/ext/lfrfid", 2, listOf("Lab_Fob.rfid")),
            ),
        )

        m.pm5.connected = true
        m.pm5.connecting = false
        m.pm5.scanning = false
        m.pm5.busy = false
        m.pm5.connectionLabel = "Proxmark 5"
        m.pm5.statusError = null
        m.pm5.info = Pm5Info(
            version = Pm5Version(
                chipId = 0x289B0960L,
                sectionSize = 512L,
                flashSize = 1_048_576L,
                armText = "OS......... v4.21611-pm5",
                bootrom = "v4.21611",
                os = "v4.21611-pm5 · BLE",
                fpgaUsercode = "0x0000FF8F",
            ),
            capabilities = Pm5Capabilities(
                version = 13,
                baudrate = 115200L,
                bigbufSize = 389_724L,
                viaFpc = false,
                viaUsb = true,
                hwAvailableFpgaFlash = true,
                hwAvailableI2cEeprom = true,
                isPm5 = true,
                isPm5StdAnt = true,
                maxCmdDataSize = 4064,
                emSize = 0,
                emAllocated = false,
                compiledWithBwm = true,
                compiledWithCep = true,
            ),
            battery = Pm5Battery(
                bwmPresent = true,
                gaugeOk = true,
                socPct = 99,
                voltageMv = 4190,
                currentMa = -45,
                remainingMah = 495,
                fullChargeMah = 500,
                designCapMah = 500,
                tempC = 26.5f,
                chargerFault = 0,
                chargeStatus = "done",
                healthPct = 98,
            ),
            cep = null,
            ble = Pm5BleStatus(
                enabled = true,
                state = "connected",
                bonding = false,
                passkey = null,
                txpAdvDbm = 9,
                txpConnDbm = 9,
                address = "F0:16:1D:E8:D1:16",
                name = "Proxmark5",
                bondedCount = 1,
            ),
            wifi = Pm5WifiStatus(connected = false, state = 0xFF, stateName = "off", ip = null),
        )
        m.pm5.lastTune = Pm5AntennaTuning(
            lf134Mv = 21_920L,
            lf125Mv = 22_620L,
            lfConfiguredMv = 22_620L,
            hfMv = 40_820L,
            peakMv = 23_600L,
            peakDivisor = 95L,
            peakKhz = 125.0f,
            configuredDivisor = 95,
            lfOk = true,
            hfOk = true,
            sweep = ByteArray(256),
        )
        m.pm5.lastCard = Pm5Iso14aCard(
            uidBytes = byteArrayOf(0x04, 0x11, 0x22, 0x33, 0x44, 0x55, 0x66),
            uidHex = "04 11 22 33 44 55 66",
            atqaWire = byteArrayOf(0x44, 0x00),
            atqaHex = "00 44",
            sak = 0x08,
            sakHex = "08",
            atsHex = null,
            selectStatus = 1,
        )
        m.pm5.lastCardNote = null
    }

    private fun seedDeviceScreenshot() {
        compose.runOnIdle {
            val m = appModel()
            seedHardwareConnected(m)
            m.nav.select(HeroSection.Device)
        }
        compose.waitForIdle()
    }

    private fun seedAgentScreenshot() {
        compose.runOnIdle {
            val m = appModel()
            seedHardwareConnected(m)
            m.keyStored = true
            m.busy = false
            m.draft = ""
            m.transcript.clear()
            m.transcript.addAll(
                listOf(
                    Transcript(
                        kind = "user",
                        text = "Read badge on PM5.",
                    ),
                    Transcript(
                        kind = "tool",
                        tool = "proxmark5",
                        text = "Run Proxmark 5 operation hf14a_read",
                        status = "ok",
                        output = "UID: 04 11 22 33 44 55 66\nATQA: 00 44  SAK: 08",
                    ),
                    Transcript(
                        kind = "tool",
                        tool = "write_file",
                        text = "Write 154 bytes to /ext/nfc/Badge.nfc",
                        status = "ok",
                        output = "Wrote 154 bytes to /ext/nfc/Badge.nfc",
                    ),
                    Transcript(
                        kind = "assistant",
                        text = "Read `04 11 22 33 44 55 66` and saved `/ext/nfc/Badge.nfc`.",
                        provider = "openrouter",
                        model = "anthropic/claude-sonnet-4.5",
                    ),
                ),
            )
            m.nav.select(HeroSection.Agent)
        }
        compose.waitForIdle()
    }

    private fun seedRemoteScreenshot() {
        compose.runOnIdle {
            val m = appModel()
            seedHardwareConnected(m)
            m.nav.select(HeroSection.Remote)
        }
        compose.waitForIdle()
        // LaunchedEffect(section, connected) clears screenLive when no RPC is bound; re-apply bitmap after settle.
        compose.runOnIdle {
            val m = appModel()
            m.remoteError = null
            m.screenLive = true
            m.screenBitmap = buildFlipperDesktopBitmap()
        }
        compose.waitForIdle()
    }

    private fun seedFilesScreenshot() {
        compose.runOnIdle {
            val m = appModel()
            seedHardwareConnected(m)
            m.nav.clearFilesPreview()
            m.filePath = "/ext"
            m.nav.select(HeroSection.Files)
        }
        compose.waitForIdle()
        compose.runOnIdle {
            val m = appModel()
            m.fileLoading = false
            m.fileError = null
            m.fileSpace = "24.6 GB free of 31.9 GB"
            m.fileStorageFraction = 0.23f
            m.fileEntries.clear()
            m.fileEntries.addAll(
                listOf(
                    FlipperDirEntry("infrared", isDirectory = true, size = 0L),
                    FlipperDirEntry("nfc", isDirectory = true, size = 0L),
                    FlipperDirEntry("subghz", isDirectory = true, size = 0L),
                    FlipperDirEntry("Desk_Lamp.ir", isDirectory = false, size = 612L),
                    FlipperDirEntry("Office_Badge.nfc", isDirectory = false, size = 154L),
                ),
            )
        }
        compose.waitForIdle()
    }

    private fun seedApprovalScreenshot() {
        seedAgentScreenshot()
        compose.runOnIdle {
            val m = appModel()
            m.pending = ApprovalRequest(
                tool = "emulate_nfc",
                summary = "Emulate the NFC card /ext/nfc/Office_Badge.nfc",
                risk = RiskLevel.High,
                reasons = listOf("emulates this card to any nearby reader"),
                diff = "Filetype: Flipper NFC device\nVersion: 4\nDevice type: ISO14443-3A\nUID: 04 11 22 33 44 55 66\nATQA: 00 44\nSAK: 08",
                afterUntrustedContent = false,
                isPermissionChange = false,
            )
            m.nav.showApproval()
        }
        compose.waitForIdle()
    }

    private fun seedSettingsScreenshot() {
        compose.runOnIdle {
            val m = appModel()
            seedHardwareConnected(m)
            m.pending = null
            m.nav.denyApproval()
            m.provider = "openrouter"
            m.modelId = "anthropic/claude-sonnet-4.5"
            m.apiBaseURL = "https://openrouter.ai/api/v1"
            m.keyDraft = ""
            m.keyStored = true
            m.keyStatus = "Connection verified"
            m.autoApproveMedium = false
            m.yolo = false
            m.autoConnect = true
            m.readAloud = false
            m.nav.select(HeroSection.Settings)
        }
        compose.waitForIdle()
    }

    private fun saveShot(filename: String) {
        compose.waitForIdle()
        Thread.sleep(450)
        compose.waitForIdle()
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val internalFile = File(compose.activity.filesDir, filename)
        internalFile.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        compose.activity.getExternalFilesDir(null)?.let { extDir ->
            runCatching {
                File(extDir, filename).outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
        }
        bitmap.recycle()
    }

    private fun buildFlipperDesktopBitmap(): Bitmap {
        val raw = Bitmap.createBitmap(128, 64, Bitmap.Config.ARGB_8888)
        val ink = 0xFF160E06.toInt()
        val backlight = 0xFFFF8200.toInt()
        raw.eraseColor(backlight)

        val c = Canvas(raw)
        val p = Paint().apply {
            color = ink
            isAntiAlias = false
            strokeWidth = 1f
        }

        // Top status bar divider & crisp BT rune
        c.drawLine(0f, 11f, 128f, 11f, p)
        c.drawRect(3f, 2f, 4f, 9f, p)
        c.drawPoint(5f, 3f, p); c.drawPoint(6f, 4f, p); c.drawPoint(5f, 5f, p)
        c.drawPoint(5f, 6f, p); c.drawPoint(6f, 7f, p); c.drawPoint(5f, 8f, p)
        c.drawPoint(2f, 4f, p); c.drawPoint(2f, 7f, p)

        drawPixelText(raw, "LAISEAR", 11, 3, ink)
        drawPixelText(raw, "87%", 94, 3, ink)

        // Battery outline at top-right
        p.style = Paint.Style.STROKE
        c.drawRect(111f, 2f, 124f, 8f, p)
        p.style = Paint.Style.FILL
        c.drawRect(125f, 4f, 126f, 7f, p)
        c.drawRect(113f, 4f, 121f, 7f, p)

        // Card on left
        p.style = Paint.Style.STROKE
        c.drawRect(4f, 15f, 76f, 48f, p)
        drawPixelText(raw, "LV 4", 9, 20, ink)
        drawPixelText(raw, "FLIPPER ZERO", 9, 29, ink)
        p.style = Paint.Style.FILL
        c.drawRect(9f, 39f, 69f, 43f, p)

        // Iconic dolphin silhouette on right
        c.drawCircle(100f, 31f, 11f, p)
        c.drawRect(106f, 31f, 121f, 35f, p)
        c.drawRect(93f, 17f, 97f, 23f, p)
        p.color = backlight
        c.drawRect(94f, 31f, 110f, 41f, p)
        p.color = ink
        c.drawRect(105f, 27f, 107f, 29f, p)

        // Bottom hint bar
        c.drawLine(0f, 52f, 128f, 52f, p)
        drawPixelText(raw, "LOCK   ARCHIVE   APPS", 12, 56, ink)

        val scaled = Bitmap.createScaledBitmap(raw, 512, 256, false)
        raw.recycle()
        return scaled
    }

    private fun drawPixelText(bitmap: Bitmap, text: String, startX: Int, startY: Int, color: Int) {
        val glyphs = mapOf(
            'A' to listOf("010", "101", "111", "101", "101"),
            'C' to listOf("011", "100", "100", "100", "011"),
            'E' to listOf("111", "100", "110", "100", "111"),
            'F' to listOf("111", "100", "110", "100", "100"),
            'H' to listOf("101", "101", "111", "101", "101"),
            'I' to listOf("111", "010", "010", "010", "111"),
            'K' to listOf("101", "110", "100", "110", "101"),
            'L' to listOf("100", "100", "100", "100", "111"),
            'O' to listOf("111", "101", "101", "101", "111"),
            'P' to listOf("110", "101", "110", "100", "100"),
            'R' to listOf("110", "101", "110", "101", "101"),
            'S' to listOf("011", "100", "111", "001", "110"),
            'V' to listOf("101", "101", "101", "101", "010"),
            'Z' to listOf("111", "001", "010", "100", "111"),
            '4' to listOf("101", "101", "111", "001", "001"),
            '7' to listOf("111", "001", "010", "010", "010"),
            '8' to listOf("111", "101", "111", "101", "111"),
            '%' to listOf("101", "001", "010", "100", "101"),
            ' ' to listOf("000", "000", "000", "000", "000"),
        )
        var x = startX
        for (ch in text.uppercase()) {
            val rows = glyphs[ch] ?: glyphs.getValue(' ')
            for (r in rows.indices) {
                val line = rows[r]
                for (col in line.indices) {
                    if (line[col] == '1') {
                        val px = x + col
                        val py = startY + r
                        if (px in 0 until bitmap.width && py in 0 until bitmap.height) {
                            bitmap.setPixel(px, py, color)
                        }
                    }
                }
            }
            x += 4
        }
    }
}

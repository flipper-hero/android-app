# FlipperHero for Android

FlipperHero connects to a Flipper Zero over Bluetooth LE and directly to a Proxmark 5 (PM5) over Bluetooth LE (BWM) or Wi-Fi TCP. Its agent can inspect the device, manage files and apps, use saved signals and keys, operate the remote screen, tune Proxmark 5 antennas, read ISO 14443-A tags with Flipper `.nfc` export, and update Flipper firmware. Device actions pass through the app's risk checks, approval flow, and audit log.

This is the Android counterpart to [FlipperHero for iOS](https://github.com/flipper-hero/ios-app).
The iOS app is the functional reference. A Flipper connected to a development computer by USB
is not available to this app; the Android transport uses Bluetooth LE.

The RPC protobuf schema is included in `flipper-proto/src/main/proto`, so the
build does not depend on a sibling checkout of the FlipperHero CLI.

## Editions

- **Full** adds engagement mode, raw RPC, GPIO, Bad KB auto-run, the
  bounded Marauder bridge (`/ext/apps/GPIO/marauder_bridge.fap`), and the
  Flipper-to-PM5 CEP bridge (`/ext/apps/Tools/pm5_bridge.fap`).
- **Play** compiles those red-team and bridge capabilities out of the APK and
  app bundle, while keeping safe direct Proxmark 5 control over Bluetooth LE
  and Wi-Fi TCP.

Both editions include direct Proxmark 5 telemetry, antenna tuning, passive ISO 14443-A reading,
provider and model selection, chat, file browsing, remote control, firmware updates,
launcher shortcuts, and a connected-device notification. Provider keys are stored in Android's encrypted preferences.

Long conversations are compacted locally while preserving the latest request,
tool-call batches, and the original transcript. Permission changes that loosen
the approval policy require held confirmation and are recorded in the audit log.
The interface supports 15 languages, right-to-left layouts, and tablet navigation.
See the [privacy policy](PRIVACY.md) for provider data sharing and local storage.
Replies can be reported from inside the app through the dedicated FlipperHero reporting service.
Rybbit usage statistics are optional and off by default; they exclude chat, photos,
device identifiers, file contents and provider keys.

## Build and test

Requires Android 11 or later. Android 11 requires location permission and Android's
Location setting for Bluetooth discovery; FlipperHero does not read your location.
Android 12 and later use Nearby devices permission instead.
Use JDK 21 with Android SDK platform 36 and build tools 35.0.0. On Nix systems,
`nix-shell` provides those dependencies. Then run:

```sh
./gradlew :flipper-kit:test :agent-kit-full:test testFullDebugUnitTest testPlayDebugUnitTest assembleFullDebug assemblePlayDebug lintPlayRelease bundlePlayRelease
bash scripts/verify-play.sh app/build/outputs/bundle/playRelease/app-play-release.aab
```

Debug APKs are written to `app/build/outputs/apk/full/debug/` and
`app/build/outputs/apk/play/debug/`. They are development builds, not signed
release artifacts.

For emulator UI checks, `nix-shell --arg withEmulator true` also supplies an
Android 16 Google APIs image and the emulator. Create and start an AVD using that
image, then run `./gradlew connectedPlayDebugAndroidTest`. These checks cover
setup, approvals, and disconnected chat. They do not verify Bluetooth pairing,
file transfers, remote control, or firmware updates on a physical Flipper.

The committed translations can be refreshed from an iOS checkout with
`python3 scripts/sync-localizations.py --ios /path/to/flipper-agent-ios`.

Pushing a `vMAJOR.MINOR.PATCH` tag runs the same checks, signs both release
variants with the stable project key, and publishes a GitHub prerelease with
the two APKs, the Play app bundle, and SHA-256 checksums. Release signing material lives in GitHub
Actions secrets, never in this repository.

## License

MIT. See [LICENSE](LICENSE).

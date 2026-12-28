<p align="center">
  <img src="docs/brevio.svg" width="96" height="96" alt="Brevio app icon">
</p>

# Brevio – PDF Reader

Brevio is a free PDF reader for **Android 16 phones and tablets with ARM64 processors**. You can read, search, annotate, fill forms, and add handwritten signatures offline. The app has no ads, subscriptions, mandatory accounts, or behavioral tracking.

**Version 1.0.0** · API 36 · `arm64-v8a` · [Build from source](#build-from-source) · [Run the checks](#run-the-checks)

## Reading and editing

- **Read on a phone or tablet.** Choose single pages, continuous scrolling, horizontal paging, or a two-page spread. On wide screens, a collapsible thumbnail strip and a side toolbar keep the document in view.
- **Find your place.** Search text, follow links, use bookmarks, and resume from the last page. Reflow and text-to-speech work with documents that contain extractable text.
- **Mark up a document.** Highlight, underline, strike out, draw, and add notes. Save a copy or confirm an overwrite when the file provider allows it.
- **Complete forms.** Fill AcroForm fields and place handwritten signatures. Ink signatures do not provide certificate-based authentication. XFA forms are unsupported.
- **Organize files.** Browse recent documents, mark favorites, and search folders you grant access to. Android's system file picker handles access to installed cloud providers.

The interface is available in English, Simplified Chinese, Traditional Chinese, Japanese, and Malay.

## Nearby updates

Brevio can exchange its own APK with another device on a trusted local network. Discovery is off by default. Reading a PDF does not require it.

1. On the receiving device, open **Settings → Nearby updates** and enable **Find newer versions while Brevio is open**. Notifications are optional.
2. On the device with the newer version, choose **Share my APK for 5 minutes** and keep the sharing screen open.
3. Select the matching offer on the receiving device, enter the six-digit code, then choose **Download and verify**. If discovery is unavailable, enter the displayed IPv4 address and port manually.
4. Review the version and confirm installation in Android. You can also send the APK through the Android share sheet and import the received file in Brevio.

Local transfers are unencrypted. The code helps prevent accidental connections. Use a trusted network. Brevio checks the package ID, signing certificate, version, and platform compatibility before handing the update to Android. Only the APK is shared. Your PDFs and reading history stay on your device.

## Build from source

The following commands use Windows and PowerShell 7. Install JDK 17, Rust with the MSVC toolchain, Visual Studio C++ build tools, and the Android SDK command-line tools. Adjust the SDK path to match your machine.

```powershell
git clone https://github.com/0xSamuel713/Brevio.git
Set-Location Brevio
$env:ANDROID_HOME = 'C:\Android\Sdk'
$env:Path = "$HOME\.cargo\bin;$env:Path"

& "$env:ANDROID_HOME\cmdline-tools\latest\bin\sdkmanager.bat" `
  "platforms;android-36" "build-tools;36.0.0" "build-tools;35.0.0" `
  "platform-tools" "ndk;30.0.16248370"
rustup target add aarch64-linux-android
.\gradlew.bat assembleDebug
```

Gradle invokes Cargo, builds the Rust library, and packages it with [PDFium 8230](vendor/pdfium/README.md). The first build needs network access for dependencies. The Android build uses Gradle 8.13, Android Gradle Plugin 8.13.2, and Kotlin 2.2.21.

To install the debug build on a connected test device, run the following command.

```powershell
& "$env:ANDROID_HOME\platform-tools\adb.exe" install -r app/build/outputs/apk/debug/app-debug.apk
```

| Build | Application ID | Gradle command |
| --- | --- | --- |
| Development | `app.local.pdf` | `assembleDebug` |
| Optimized test build | `app.local.pdf` | `assembleRelease` |
| Production | `app.brevio.reader` | `-PbrevioProduction=true assembleRelease` |

Release builds are unsigned by default. The official private signing key is kept outside this repository. Production and development installations have separate storage, permissions, and update channels. Keep the older app installed if you need its history. To move reading positions and bookmarks, export them from the older app and import them against the same PDF.

## Run the checks

```powershell
rustup component add rustfmt clippy
.\tools\check-coverage.ps1
.\tools\check-project.ps1 -Sdk $env:ANDROID_HOME -Sparse
```

The first script checks the feature inventory and translation keys. The second runs the Rust tests, formatting checks, Clippy, Android builds, lint, and native library checks. The optional `-Sparse` switch exercises large file offsets on NTFS.

Use a dedicated test device for `connectedDebugAndroidTest`. Some tests change settings or interact with the clipboard, local signatures, and test files. Folder and speech tests require a granted test directory and an offline voice. See the [regression setup](docs/REGRESSION.md) for details.

### Validation scope

The 1.0.0 test run passed 56 Android instrumentation tests and two Rust host tests. Android testing used an API 36 emulator with ARM64 translation. The release APK passed 16 KiB alignment checks. Testing on a physical 16 KiB device, high-refresh displays, foldables, and authenticated cloud providers remains open.

## Project layout

| Directory | Contents |
| --- | --- |
| [app](app) | Kotlin, Jetpack Compose, Android integrations, and instrumentation tests |
| [core](core) | Rust, JNI bindings, PDF processing, and synthetic test fixtures |
| [vendor/pdfium](vendor/pdfium) | Pinned Android and Windows PDFium binaries, headers, and license notices |
| [tools](tools) | Build checks, packaging helpers, and fixture generators |
| [docs](docs) | Design notes, feature inventory, and regression reports, primarily in Chinese |

The [PDFium notices](vendor/pdfium/android-arm64/licenses) and [Rust dependency notices](app/src/main/assets/notices/rust-third-party.txt) describe the third-party components included in the app.


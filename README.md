<p align="center">
  <img src="docs/brevio.svg" width="88" height="88" alt="Brevio app icon">
</p>

<h1 align="center">Brevio – PDF Reader</h1>

<p align="center">
  <strong>Read, annotate, and sign PDFs offline on Android 16.</strong><br>
  Free to use. No ads, subscriptions, or behavioral tracking. No account required.
</p>

<!-- Update the versioned APK link, version, and size together when publishing a new stable release. -->
<p align="center">
  <a href="https://github.com/0xSamuel713/Brevio/releases/download/v1.0/Brevio-1.0.0-arm64.apk"><img src="docs/download-apk.svg" width="272" alt="Download the latest stable Brevio APK for Android 16 ARM64"></a>
  <br>
  <strong>v1.0.0</strong> &nbsp;·&nbsp; 10.54 MiB &nbsp;·&nbsp; Android 16 (API 36) &nbsp;·&nbsp; ARM64 only
  <br>
  <a href="https://github.com/0xSamuel713/Brevio/releases/latest">Release notes and SHA-256</a> &nbsp;·&nbsp; <a href="#installation">Installation</a> &nbsp;·&nbsp; <a href="#build-from-source">Build from source</a> &nbsp;·&nbsp; <a href="#run-the-checks">Run the checks</a>
</p>

## Phone and tablet

<p align="center">
  <a href="docs/screenshots/phone-reader.png"><img src="docs/screenshots/phone-reader.png" width="23%" alt="Phone reader showing After Dusk with page controls and annotation tools along the bottom"></a> <a href="docs/screenshots/tablet-reader.png"><img src="docs/screenshots/tablet-reader.png" width="74%" alt="Tablet reader showing Alpine Lake and Last Light side by side, with page thumbnails on the left and a toolbar on the right"></a>
</p>

**On a phone**, turn pages, highlight text, or add a note from the bottom toolbar. **On a tablet**, read two pages side by side, jump to a thumbnail, or collapse the thumbnail strip for more room.

<details>
<summary><strong>View the document library on both screens</strong></summary>

<p align="center">
  <a href="docs/screenshots/phone-library.png"><img src="docs/screenshots/phone-library.png" width="25%" alt="Phone library with a searchable list of recent PDFs, page numbers, and favorite controls"></a> <a href="docs/screenshots/tablet-library.png"><img src="docs/screenshots/tablet-library.png" width="71%" alt="Tablet library with a navigation sidebar and six illustrated PDF covers in a three-column grid"></a>
</p>

The phone list shows where you left off in each file. The tablet grid lets you browse by cover and keeps favorites, folders, and cloud files in the sidebar.

</details>

<sub>Captured in Brevio 1.0.0 on an Android 16 emulator using English sample documents. Select a screenshot to see it at full size.</sub>

## Installation

1. [Download the signed APK](https://github.com/0xSamuel713/Brevio/releases/download/v1.0/Brevio-1.0.0-arm64.apk) on an Android 16 phone or tablet with an ARM64 processor (`arm64-v8a`).
2. Open the downloaded file and follow the Android installation prompts.
3. Launch **Brevio**, tap **Open PDF**, and choose a document.

**Coming from a 0.x test build?** The official app installs separately. Keep the test app installed to retain its history. To move reading positions and bookmarks, export them from the test app and import them into Brevio for the same PDF.

## Reading and editing

| Task | What you can do |
| --- | --- |
| Read | Choose single pages, continuous scrolling, horizontal paging, or a two-page spread. Use reflow and text-to-speech with extractable text. |
| Navigate | Search text, follow links, bookmark pages, and resume from the last page. |
| Annotate | Highlight, underline, strike out, draw, and add notes. Save a copy or confirm an overwrite when the file provider allows it. |
| Fill and sign | Complete AcroForm fields and add handwritten signatures. Ink signatures do not provide certificate-based authentication. XFA forms are unsupported. |
| Organize | Browse recent files, mark favorites, and search folders you grant access to. Android's file picker connects to installed cloud providers. |

**Interface languages** &nbsp; English · Simplified Chinese · Traditional Chinese · Japanese · Malay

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

Release builds are unsigned by default. The official private signing key is kept outside this repository. Production and development installations have separate storage, permissions, and update channels.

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


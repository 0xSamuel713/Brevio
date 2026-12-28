# PDFium 8230

Brevio uses prebuilt libraries from [bblanchon/pdfium-binaries, chromium/8230](https://github.com/bblanchon/pdfium-binaries/releases/tag/chromium%2F8230). The upstream PDFium revision is `2be387ab2df44893ceeafda0a692c20c48bad941`. The extracted files are committed here so builds do not need to fetch PDFium.

| Upstream archive | SHA-256 |
| --- | --- |
| `pdfium-android-arm64.tgz` | `ed3c3ea004f2ebba30b1f9f3866a6fdf16895cf2be135a7d276441e10d07cae8` |
| `pdfium-win-x64.tgz` | `87e9e231c61305fb571cd18e2fa19f9d95a2f3604bd2214a82153da9bfaebdfa` |

The Android library targets ARM64 and was built with `default_min_sdk_version=23`, V8 disabled, and XFA disabled. Brevio and its Rust library require Android API 36. The Windows DLL and import library are used only by host integration tests.

Each platform directory includes build arguments, revision information, version metadata, and upstream license notices. Before upgrading, review the release for security fixes, C ABI compatibility, exported symbols, ELF alignment, functionality, licenses, and binary size. Update the extracted binary hashes in [app/build.gradle.kts](../../app/build.gradle.kts) and [tools/test-core.ps1](../../tools/test-core.ps1).

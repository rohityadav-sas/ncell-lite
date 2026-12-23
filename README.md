<div align="center">

![ncell-lite](assets/banner.svg)

<br/>

[![Pure Kotlin](https://img.shields.io/badge/Pure_Kotlin-0_Dependencies-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#why-292-kb)
[![Android](https://img.shields.io/badge/Android-7.0%2B_(API_24)-1F9D55?style=for-the-badge&logo=android&logoColor=white)](#download--install)
[![License](https://img.shields.io/badge/License-MIT-3B126B?style=for-the-badge)](LICENSE)

**An ultra-lightweight, ad-free, open-source Android client for Ncell — built in 100% pure Kotlin with zero third-party dependencies.**

</div>

---

> [!IMPORTANT]
> **Unofficial Client Disclaimer:** `ncell-lite` is an independent, community-built open-source client and is **not affiliated with Ncell Axiata Limited**.

<div align="center">

![Architecture & Metrics Comparison](assets/comparison.svg)

</div>

---

## Privacy, Security & Permissions

Because `ncell-lite` is open-source and has **zero third-party libraries**, you can audit every single line of code yourself:

- **Direct HTTPS only:** Talks strictly to official Ncell endpoints (`sca.ncell.com.np`, etc.) with `usesCleartextTraffic="false"` and zero third-party analytics, crash reporters, or ad networks.
- **Hardware-encrypted local sessions:** Access & refresh tokens are encrypted at rest with **AES-256-GCM** using a key generated inside `AndroidKeyStore` ([Crypto.kt](app/src/main/java/com/ncell/mod/core/Crypto.kt)), with `android:allowBackup="false"`.
- **Minimal permissions:**

| Permission | Required? | Purpose |
| --- | --- | --- |
| `INTERNET` | Yes | Direct HTTPS communication with official Ncell APIs. |
| `RECEIVE_SMS` | Optional | Auto-fills incoming Ncell login OTPs if granted; never prompts on startup and never reads your SMS inbox. |
| `CAMERA` | Optional | Only requested if you tap the scratch-card PIN scanner inside Recharge. |

---

## Why ~292 KB?

Most modern apps ship tens of megabytes of JavaScript runtimes, cross-platform bridges, analytics SDKs, ad frameworks, and bundled fonts. `ncell-lite` takes the opposite approach:

- **Zero third-party dependencies** — built purely on Kotlin + native Android framework Views (`HttpURLConnection`, `org.json`, Canvas vector drawables, `ValueAnimator`).
- **Frame-1 cached rendering** — renders your last known balance and active packs immediately on launch while refreshing quietly in the background.
- **High-refresh-rate smooth** — native display refresh rate support (up to 165Hz) with custom cubic-bezier curves and zero layout shifts.
- **R8 full minification + resource shrinking** — compiles down to a single **~292 KB** signed APK.

---

## Build from Source

No Android Studio required — build from the command line on **Linux** or **Windows (PowerShell)**:

### 1. Set up JDK & Android SDK (first time only)
```bash
# Linux
./scripts/setup-environment.sh

# Windows (PowerShell)
.\scripts\setup-environment.ps1
```

### 2. Build a Debug APK
```bash
# Linux
./scripts/apk.sh

# Windows (PowerShell)
.\scripts\apk.ps1
```

### 3. Build a Signed Release APK
```bash
# Generate your own local keystore once (git-ignored)
./scripts/setup-keys.sh        # or .\scripts\setup-keys.ps1

# Build signed release APK (~292 KB)
./scripts/apk.sh --release     # or .\scripts\apk.ps1 -Release
```

The signed APK is output to `app/build/outputs/apk/release/app-release.apk`.

---

## Related Project

Prefer the terminal or want automated daily 100MB + Play & Win runs? Check out [**ncell-cli**](https://github.com/rohityadav-sas/ncell-cli) — the companion Rust CLI for Linux & Windows.

---

## License

Released under the [MIT License](LICENSE).

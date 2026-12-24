<div align="center">

![ncell-lite](assets/banner.svg)

<br/>

[![Pure Kotlin](https://img.shields.io/badge/Pure_Kotlin-0_Dependencies-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](#privacy-security--permissions)
[![Android](https://img.shields.io/badge/Android-7.0%2B_(API_24)-1F9D55?style=for-the-badge&logo=android&logoColor=white)](#build-from-source)
[![License](https://img.shields.io/badge/License-MIT-3B126B?style=for-the-badge)](LICENSE)

**An ultra-lightweight, ad-free, open-source Android client for Ncell — built in 100% pure Kotlin with zero third-party dependencies.**

</div>

---

> [!IMPORTANT]
> **Unofficial Client Disclaimer:** `ncell-lite` is an independent, community-built open-source client and is **not affiliated with Ncell Axiata Limited**.

---

## Privacy, Security & Permissions

Because `ncell-lite` is open-source and has **zero third-party libraries**, you can audit every single line of code yourself:

- **Direct HTTPS only:** Talks strictly to official Ncell endpoints (`sca.ncell.com.np`, etc.) and zero third-party analytics, or ads.
- **Hardware-encrypted local sessions:** Access & refresh tokens are encrypted at rest with **AES-256-GCM** using a key generated inside `AndroidKeyStore` ([Crypto.kt](app/src/main/java/com/ncell/mod/core/Crypto.kt)), with `android:allowBackup="false"`. The instant-startup account cache (profile, balance, history, linked numbers) is encrypted with the same key; only the active-number hint used for first-frame startup stays plain.
- **Minimal permissions:**

| Permission | Required? | Purpose |
| --- | --- | --- |
| `INTERNET` | Yes | Direct HTTPS communication with official Ncell APIs. |
| `CAMERA` | Optional | Only requested if you tap the scratch-card PIN scanner inside Recharge. |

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

# Build signed release APK
./scripts/apk.sh --release     # or .\scripts\apk.ps1 -Release
```

The signed APK is output to `app/build/outputs/apk/release/app-release.apk`.

---

## License

Released under the [MIT License](LICENSE).

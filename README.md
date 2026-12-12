<p align="center">
  <img src="assets/oxied-logo.svg" alt="Oxied Logo" width="220" />
</p>

<h1 align="center">Oxied</h1>

<p align="center">
  <strong>Zero-Ad, Zero-Telemetry Android Security, Cleaner, Game Sidebar &amp; Root Kernel Suite</strong><br/>
  Built with <strong>Rust</strong> + <strong>Kotlin (Jetpack Compose)</strong> — engineered for <strong>Xiaomi Poco M3</strong> (Snapdragon 662 / MIUI 14 / <code>arm64-v8a</code>).
</p>

<p align="center">
  <img src="https://img.shields.io/badge/version-v4.4.0-FF5722?style=flat-square" alt="Version v4.4.0" />
  <img src="https://img.shields.io/badge/core-Rust%20JNI-000000?style=flat-square&logo=rust" alt="Rust JNI" />
  <img src="https://img.shields.io/badge/ui-Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/arch-arm64--v8a-3DDC97?style=flat-square" alt="arm64-v8a" />
  <img src="https://img.shields.io/badge/mode-Non--Root%20%E2%80%A2%20Shizuku%20%E2%80%A2%20Root-FFB74D?style=flat-square" alt="Adaptive 3-Tier" />
</p>

---

## Overview

**Oxied** (`com.oxied.app`) is a lightweight, ad-free replacement for bloated OEM security utilities. It pairs a high-speed **Rust native core** (`liboxied_core.so`) with a modern cyber-obsidian **Jetpack Compose** interface, adapting automatically across three privilege tiers:

| Tier | Privilege | Capabilities Unlocked |
| :--- | :--- | :--- |
| **Non-Root** | Standard App | Local DNS-only VPN ad-blocker, storage & duplicate cleaner, social media cleaner, internal media previewer, permission auditor, non-root Game Mode & floating overlay |
| **Shizuku** | `uid=2000` (ADB Shell) | System cache trim (`pm trim-caches`), background app force-stop booster, Fixed Performance Mode, safe MIUI bloatware freezer (`pm disable-user`) |
| **Root** | `uid=0` (Magisk / KernelSU) | Systemless `/etc/hosts` ad-blocker, deep `/data/data/*/cache` cleaner, Kernel Tweaker HUD, Smart Charge Limiter 80% & Bypass Charging, zRAM/VM/UFS/TCP tuning, per-app `iptables` firewall, MIUI 14 PowerKeeper Tamer, live FPS & screen OCR |

---

## Screenshots

<p align="center">
<table>
  <tr>
    <td align="center"><strong>Shield (DNS &amp; Hosts)</strong></td>
    <td align="center"><strong>Cleaner (Rust I/O &amp; SHA-256)</strong></td>
    <td align="center"><strong>App Manager &amp; Firewall</strong></td>
  </tr>
  <tr>
    <td><img src="assets/screenshots/01-shield.png" width="220" alt="Shield Tab" /></td>
    <td><img src="assets/screenshots/02-cleaner.png" width="220" alt="Cleaner Tab" /></td>
    <td><img src="assets/screenshots/03-apps.png" width="220" alt="App Manager Tab" /></td>
  </tr>
  <tr>
    <td align="center"><strong>Game Booster</strong></td>
    <td align="center"><strong>Kernel HUD &amp; MIUI 14</strong></td>
    <td align="center"><strong>Floating Game Sidebar</strong></td>
  </tr>
  <tr>
    <td><img src="assets/screenshots/04-game.png" width="220" alt="Game Booster Tab" /></td>
    <td><img src="assets/screenshots/05-kernel.png" width="220" alt="Kernel Tweaker Tab" /></td>
    <td><img src="assets/screenshots/06-game-sidebar.png" width="220" alt="Floating Game Sidebar" /></td>
  </tr>
</table>
</p>

---

## Core Modules

### 1. Shield (Ad-Blocker & Privacy)
- **DNS-Only Local VPN (`OxiedDnsVpnService`):** Intercepts DNS queries locally (`10.0.0.1`) against 100+ MIUI telemetry and ad-network domains in Rust with custom whitelist/blocklist rules, Quick Settings Tile, and in-memory blocked log.
- **Systemless Hosts (Root):** Generates `/etc/hosts` via Rust and bind-mounts a Magisk module (`/data/adb/modules/oxied_hosts`) without consuming the Android VPN slot.

### 2. Cleaner (`Bersih`)
- **Storage & Duplicate Scanner:** Rust `walkdir` + partial/full SHA-256 duplicate detection, APK/temp/thumbnail/empty-folder cleanup, and WhatsApp/Telegram media cleaner.
- **Internal Preview & Safety Guard:** Built-in image/audio/video preview player, Select/Deselect All controls, and extra confirmation before deleting files >100 MB.
- **Deep System Clean:** `pm trim-caches` (Shizuku/Root) and direct `/data/data/*/cache` cleanup (Root).

### 3. App Manager & Kernel Firewall (`App`)
- **App Inventory & Usage Stats:** View installed apps, sizes, rare-usage detection, and **Permission Auditor** for sensitive permissions.
- **Safe MIUI Debloater:** Freeze/restore non-critical MIUI bloatware protected by `CRITICAL_MIUI_PACKAGES` anti-bootloop guard in Rust.
- **Per-App Kernel Firewall (Root):** `iptables` / `ip6tables` (`OXIED_FW` chain) Wi-Fi & Cellular blocking per UID (`>= 10000`) plus 1-tap ART `speed-profile` compilation (`cmd package compile`).

### 4. Game Booster, Floating Sidebar & MLBB Item Advisor (`Game`)
- **Turbo Game Booster:** RAM cleanup, Fixed Performance Mode, Auto DND, Brightness Lock, and Root Bypass Charging.
- **Floating Edge Swipe Sidebar (`OxiedGameOverlayService`):** Minimalist edge handle over any game with draggable **Floating FPS Pill** (DRM `measured_fps` / `SurfaceFlinger` + CPU temp + RAM).
- **Hybrid MLBB Item Advisor:**
  - *On-Demand Screen OCR:* Captures Draft/Loading screens via Root `screencap` + offline **ML Kit Text Recognition** (never touches game memory).
  - *Quick Hero Picker & Counter:* Offline database of 126 MLBB heroes (`assets/mlbb_heroes.json`) with alphabet filters (`A-E`, `F-K`, `L-R`, `S-Z`) and role-aware counter recommendations.
  - *Pinned Mini Item Overlay:* Pins top counter items as a translucent draggable pill over the game.

### 5. Kernel Tweaker & MIUI 14 Optimizer (`Kernel`, Root Only)
- **CPU & Thermals:** 4-zone live thermal monitoring (`CPU`, `GPU`, `Battery`, `PMIC/Skin`), 1-tap profiles (`Hemat`, `Seimbang`, `Performa`), and dynamic Little/Big CPU & Adreno 610 GPU governors.
- **Battery & Doze (`OxiedPowerGuardService`):** Smart Charge Limiter 80%, manual Bypass Charging, and Aggressive Deep Doze.
- **Memory & UFS:** zRAM resizer (`1–4 GB`, `lz4`/`zstd`), `swappiness`, `vfs_cache_pressure`, `dirty_ratio`, `drop_caches`, I/O scheduler + `read_ahead_kb`, `fstrim /data`, `bg-dexopt-job`, and Android 12 Phantom Process Unlocker.
- **TCP Network:** Congestion control (`bbr`, `cubic`, etc.) and `tcp_fastopen`.
- **MIUI 14 & 6 GB RAM Sweet-Spot:** Selective `com.miui.powerkeeper` component tamer (base package preserved), UI animation & SurfaceFlinger smoothness controls, `iostats`/`printk` noise reducer, and tuned 6 GB RAM VM profile.

---

## Project Structure

```text
oxied/
├── rust-core/                 # Rust JNI core (oxied_core -> liboxied_core.so)
│   ├── Cargo.toml
│   └── src/lib.rs             # Storage scanner, SHA-256 dedup, DNS rules, kernel/shizuku validators, MLBB analyzer
├── android-app/               # Kotlin + Jetpack Compose Android project
│   └── app/
│       ├── build.gradle.kts
│       └── src/main/
│           ├── assets/mlbb_heroes.json
│           ├── aidl/          # Shizuku IOxiedShellService.aidl
│           ├── jniLibs/arm64-v8a/liboxied_core.so
│           └── java/com/oxied/app/
│               ├── nativebridge/  # OxiedNative JNI bindings
│               ├── overlay/       # OxiedGameOverlayService & MlbbAdvisor
│               ├── root/          # RootBridge & OxiedPowerGuardService
│               ├── shizuku/       # ShizukuBridge & OxiedShellService
│               ├── ui/            # OxiedDesignSystem & feature screens
│               └── vpn/           # OxiedDnsVpnService, RulesStore & TileService
├── assets/                    # VectorCraft source & SVG/PNG brand exports
└── PRD.md                     # Batch-by-batch Product Requirements Document (Batches 1–16)
```

---

## Building from Source

### Prerequisites
- **Rust** (`rustup target add aarch64-linux-android`) + [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk)
- **Android SDK** (API 34) & **Android NDK** (`26.3.11579264` or compatible)
- **JDK 17** & **Gradle 8.7**

### 1. Test & Compile Rust Core (`arm64-v8a`)
```powershell
cd rust-core
cargo test
$env:ANDROID_NDK_HOME = "$env:LOCALAPPDATA\Android\Sdk\ndk\26.3.11579264"
cargo ndk -t arm64-v8a -o "..\android-app\app\src\main\jniLibs" build --release
```

### 2. Build Android APK
```powershell
cd ..\android-app
gradle assembleRelease
```
> Release signing expects `android-app/oxied-release.jks` (excluded from Git via `.gitignore`). For local testing without a release keystore, use `gradle assembleDebug`.

---

## Safety Architecture

- **Anti-Bootloop Guard:** Critical MIUI & Android packages (`com.miui.securitycenter`, `com.miui.powerkeeper`, `com.android.systemui`, etc.) are hard-blocked from whole-package disable/force-stop in Rust (`CRITICAL_MIUI_PACKAGES`).
- **Ephemeral Kernel Tweaks:** CPU/GPU governors, zRAM, VM sysctls, I/O schedulers, and TCP settings are applied in-memory and automatically reset on reboot.
- **No Game Memory Tampering:** In-game features never read or patch game process memory.

---

See [PRD.md](PRD.md) for the complete batch-by-batch engineering history (Batches 1–16).

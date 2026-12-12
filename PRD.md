# PRD — Oxied (Rust Security & Cleaner untuk Poco M3)

## 1. Ringkasan Produk
- **Nama Aplikasi:** Oxied
- **Package ID:** `com.oxied.app`
- **Target Perangkat Utama:** Xiaomi Poco M3 (Snapdragon 662, `arm64-v8a`, Android 12 / MIUI 14, **Adaptive 3-Tier: Non-Root • Shizuku • Root `uid=0` / Kernel**)
- **Latar Belakang Masalah:** Aplikasi *Security* bawaan MIUI menampilkan banyak iklan, rekomendasi yang mengganggu, dan proses latar belakang yang berat.
- **Solusi:** Utilitas keamanan, pembersih, dan *kernel tweaker* ringan berbasis **Rust + Kotlin (Jetpack Compose)** dengan prinsip **Zero Ads**, **Zero Telemetry**, dan berjalan adaptif di mode **Non-Root**, **Shizuku**, maupun **Root (`uid=0`)**.

---

## 2. Arsitektur Teknis
- **`rust-core/` (`oxied_core` → `liboxied_core.so`):**
  - *Storage scanner* (`walkdir`), penghapusan file aman, pembaca metrik `/proc/meminfo`, dan pencocokan domain iklan/pelacak.
  - Dikompilasi ke `arm64-v8a` menggunakan `cargo-ndk` dengan optimasi ukuran (`opt-level = "z"`, `lto = true`, `strip = true`).
- **`android-app/` (Kotlin + Jetpack Compose Material 3):**
  - UI gelap modern (`#09090D` *carbon dark* + `#FF5722` *ember orange*) serasi dengan ikon dan logo **Oxied**.
  - Jembatan JNI (`OxiedNative`) dan layanan VPN DNS lokal (`OxiedDnsVpnService`).
- **`assets/`:**
  - Sumber vektor dan ekspor ikon/logo (`oxied-brand.vectorcraft`, `oxied-icon.*`, `oxied-logo.*`).

---

## 3. Pembagian Kerja Per Batch

### Batch 1 — Fondasi, Branding & MVP Core *(Sedang Dikerjakan)*
**Tujuan:** Menghasilkan APK debug yang bisa langsung dipasang dan diuji di Poco M3.
- [x] Desain ikon & logo modern **Oxied** di VectorCraft (`assets/`).
- [x] Struktur proyek `rust-core/` dan `android-app/` + JNI bridge (`OxiedNative`).
- [x] **System Monitor:** RAM (`/proc/meminfo` via Rust), penyimpanan internal (`StatFs`), persentase & suhu baterai.
- [x] **Storage Cleaner v1:** Pindai dan hapus APK bekas, file sementara/thumbnail, folder kosong, dan file besar (>50 MB).
- [x] **Local DNS Ad-Blocker v1:** `VpnService` DNS-only (`10.0.0.1`) dengan *blocklist* domain iklan MIUI & *ad networks* di Rust.
- [x] Kompilasi `liboxied_core.so` (`arm64-v8a`) dan *build* APK debug.

### Batch 2 — Penguatan Ad-Blocker & Integrasi MIUI
**Tujuan:** Membuat pemblokir iklan stabil untuk pemakaian harian di MIUI tanpa mengganggu aplikasi lain.
- [x] **Whitelist / Custom Rules:** Pengguna dapat mengecualikan domain tertentu atau menambah domain blokir sendiri.
- [x] **Quick Settings Tile:** Tombol cepat di panel notifikasi MIUI untuk mengaktifkan/mematikan *Oxied Shield*.
- [x] **Log Aktivitas Lokal (In-Memory):** Melihat 50 domain terakhir yang diblokir agar mudah melakukan *troubleshooting* jika ada aplikasi yang butuh *whitelist*.
- [x] **Panduan Anti-Kill MIUI:** Deteksi dan *shortcut* pengaturan *Autostart* + *No restrictions* baterai agar `OxiedDnsVpnService` tidak dimatikan sistem MIUI.

### Batch 3 — Cleaner Lanjutan & App Manager
**Tujuan:** Menggantikan fungsi pembersihan dan pengelolaan aplikasi harian dari Security bawaan.
- [x] **Deteksi File Duplikat (Rust):** Pencarian file duplikat cepat menggunakan perbandingan ukuran + *partial/full hash*.
- [x] **App Manager:** Daftar aplikasi terpasang, ukuran aplikasi, deteksi aplikasi jarang dibuka (`UsageStatsManager`), dan *shortcut* ke Info Aplikasi / *Uninstall*.
- [x] **Safety Guard:** Konfirmasi tambahan sebelum menghapus file >100 MB atau file dokumen/media penting.

### Batch 4 — Audit Izin, Optimasi & Rilis
**Tujuan:** Menambah fitur keamanan privasi dan memastikan aplikasi super ringan.
- [x] **Permission Auditor:** Memindai aplikasi terpasang yang meminta izin sensitif tidak wajar (mis. kamera, mikrofon, SMS, lokasi latar belakang).
- [x] **Optimasi Ukuran & Baterai:** *Minify* R8/ProGuard, penyusutan *binary* Rust, dan pengujian konsumsi baterai `VpnService` selama 24 jam di Poco M3.
- [x] **Rilis APK Signed (v1.0.0):** Build rilis siap pakai harian.

### Rilis Tambahan v1.1.0 & v1.2.0 — Pembersih Sosial, Cek Keamanan & Game Mode Non-Root *(Selesai)*
- [x] **WhatsApp/Telegram Cleaner (v1.1.0):** Pemindaian dan pembersihan media sosial (`scanSocialMedia` di Rust) untuk file terkirim, status, video, gambar, audio, dan dokumen WhatsApp/Telegram.
- [x] **Security Checkup (v1.1.0):** Pemeriksaan keamanan perangkat dan audit izin sensitif terintegrasi.
- [x] **Non-Root Game Mode (v1.2.0):** Tab `Game` (`GameModeTab`) dengan monitor RAM/suhu baterai, *Auto DND*, *Auto Oxied Shield*, kunci kecerahan manual, daftar game terpasang, serta peluncuran game 1-ketuk.

### Batch 5 — Fondasi Shizuku Bridge & Deep System Cleaner *(Selesai — v1.3.0)*
- [x] Integrasi Shizuku SDK (`ShizukuBridge`, `IOxiedShellService` AIDL `UserService`, & `ShizukuProvider`) dengan *graceful fallback* Non-Root.
- [x] Validasi perintah & *Anti-Bootloop MIUI Blacklist* di Rust (`validateShizukuCommand`).
- [x] Kartu Status & Panduan Shizuku Tanpa PC (MIUI 14 *Wireless Debugging*) di tab `Shield`.
- [x] Sapu Cache Sistem (`pm trim-caches`) di tab `Pembersih` dengan perhitungan ruang bebas `StatFs`.

### Batch 6 — Shizuku Game Booster & Pembeku Iklan MIUI (*Safe Debloater*) *(Selesai — v2.0.0)*
- [x] *Real RAM Booster* (`am force-stop` aplikasi latar belakang non-whitelist) & *Fixed Performance Mode* di tab `Game`.
- [x] Pembeku *Daemon* Iklan & *Bloatware* MIUI (`pm disable-user --user 0` untuk `msa`, `analytics`, `mipicks`, dll. + `pm enable` 1-ketuk) di tab `Aplikasi`.

### Batch 7 — Total UI/UX Redesign (Modern Aesthetic Overhaul) *(Selesai — v2.0.0)*
- [x] Perombakan desain visual menyeluruh (sistem tipografi, *hero gauge/ring* status perangkat, tata letak kartu modern yang tidak kaku, navigasi & *micro-interactions* lebih rapi dan premium).

### Batch 8 — Root Privilege Engine (uid=0) & Systemless Hosts Ad-Blocker *(Selesai — v3.0.0)*
- [x] Mesin Hak Akses 3-Tier (`NON_ROOT`, `SHIZUKU`, `ROOT`) lewat `RootBridge` dengan *probe* `su` non-intrusif (`probeRoot`) dan validasi perintah kernel aman di Rust (`buildKernelCommand`).
- [x] Delegasi otomatis `ShizukuBridge` (`runValidatedAction` & `boostForGame`) ke eksekusi Root (`uid=0`) tanpa perlu daemon Shizuku saat perangkat sudah di-root.
- [x] *Systemless Hosts Ad-Blocker* (`/data/adb/modules/oxied_hosts` + *bind-mount*) berbasis generator `/etc/hosts` Rust (`generateHostsBlocklist`) tanpa slot VPN di tab `Shield`.
- [x] *Deep Root Cache Cleaner* (`deepCleanAppCaches` + `trimSystemCaches`) di tab `Bersih`, serta dukungan penuh akses Root (`uid=0`) pada *MIUI Bloatware Freezer* (`App`) dan *Turbo Game Booster* (`Game`).

### Batch 9 — Kernel Tweaker HUD (Snapdragon 662 / Poco M3) *(Selesai — v3.0.0)*
- [x] Navigasi 5-tab (`Shield`, `Bersih`, `App`, `Game`, `Kernel`) dan lencana status 3-Tier (`ROOT` / `SHIZUKU` / `NON-ROOT`) di `OxiedTopBar`.
- [x] Tab `Kernel` (`KernelTweakerTab`) dengan *graceful lock screen* untuk Non-Root/Shizuku serta *telemetry bento* CPU Little (`cpu0-3`), Big (`cpu4-7`), dan Adreno 610 GPU untuk perangkat Root.
- [x] Profil performa 1-ketuk (`Hemat`, `Seimbang`, `Performa`), pemilih *governor* CPU/GPU dinamis, pengatur `vm.swappiness` & *Drop Kernel Caches* (`echo 3`), serta *I/O Scheduler* & `read_ahead_kb` yang *ephemeral* (aman reset saat *reboot*).
- [x] Rilis APK Signed **v3.0.0** (`versionCode = 6`).

### Batch 10 — Baterai, Smart Charging & Termal Multi-Zona (Root) *(Selesai — v4.0.0)*
- [x] **Smart Charge Limiter & Bypass Charging:** Kontrol node pengisian baterai kernel (`/sys/class/power_supply/battery/input_suspend` / `charging_enabled`) untuk batas otomatis 80% serta mode *Bypass Charging* saat bermain game.
- [x] **Monitor Sensor Termal Multi-Zona:** Pembacaan suhu *real-time* dari `/sys/class/thermal/thermal_zone*` (CPU Snapdragon 662, GPU Adreno 610, Baterai, dan *PMIC/Skin*).
- [x] **Aggressive Deep Doze:** Otomasi `dumpsys deviceidle force-idle` saat layar terkunci untuk menekan konsumsi baterai *standby*.

### Batch 11 — Performa Penyimpanan, zRAM Lanjutan & Optimasi ART (Root) *(Selesai — v4.0.0)*
- [x] **zRAM Custom Size & Algoritma Kompresi:** Pengaturan ulang ukuran zRAM (2 GB / 3 GB / 4 GB) dan algoritma kompresi (`/sys/block/zram0/comp_algorithm` seperti `lz4` / `zstd`), serta tuning `vm.vfs_cache_pressure` & `vm.dirty_ratio`.
- [x] **ART App Compiler (`dex2oat`) & UFS `fstrim`:** Kompilasi *bytecode* aplikasi/game pilihan (`cmd package compile -m speed-profile` / `speed`) serta pemeliharaan penyimpanan UFS (`fstrim -v /data`).
- [x] **Android 12 Phantom Process Unlocker:** Melepas batas ketat 32 proses latar Android 12 (`max_phantom_processes`) agar game dan aplikasi tidak ditutup paksa oleh sistem.

### Batch 12 — Kernel Firewall (`iptables`) & Optimasi Jaringan TCP (Root) *(Selesai — v4.0.0)*
- [x] **Kernel Firewall Per-Aplikasi (`iptables` / `ip6tables`):** Pemutusan akses Wi-Fi dan/atau Data Seluler per UID aplikasi (`-m owner --uid-owner`) langsung di kernel tanpa memakai slot VPN.
- [x] **TCP Congestion Control & Fast Open:** Pemilihan algoritma TCP dari `/proc/sys/net/ipv4/tcp_available_congestion_control` (`bbr`, `westwood`, `cubic`, dll.) serta `tcp_fastopen` untuk latensi lebih stabil.
- [x] Rilis APK Signed **v4.0.0** (`versionCode = 7`).

### Batch 13 — Optimasi Mendalam MIUI 14, Render UI & Profil RAM 6 GB (Root) *(Selesai — v4.1.0)*
- [x] **Penjinak MIUI PowerKeeper (`PowerKeeperTamer`):** Menonaktifkan secara selektif 4 komponen latar belakang/throttling (`PowerKeeperBackgroundService`, `WakelockManagerService`, `CloudUpdateReceiver`, `ThermalConfigReceiver`) tanpa mematikan paket dasar `com.miui.powerkeeper` (*zero bootloop*).
- [x] **Akselerasi UI & SurfaceFlinger:** Penyetelan skala animasi sistem (`0.0x`, `0.5x`, `0.7x`, `1.0x`) serta mode cepat MIUI Home & SurfaceFlinger untuk responsivitas antarmuka lebih gesit.
- [x] **Sweet-Spot Memori Poco M3 (Profil 6 GB RAM):** Penyetelan instan parameter VM (`vm.swappiness=35`, `vm.vfs_cache_pressure=80`, `vm.dirty_ratio=20`) beserta opsi penyetelan ulang zRAM 2 GB LZ4.
- [x] **Peredam Overhead I/O & Log Kernel:** Penonaktifan `queue/iostats`, `add_random`, peredaman `kernel.printk`, dan pembersihan buffer `logcat -c` untuk menekan beban tulis & I/O latar belakang.
- [x] Rilis APK Signed **v4.1.0** (`versionCode = 8`).

### Batch 14 — Game Sidebar & Floating FPS HUD (Overlay di Atas Game) *(Selesai — v4.2.0)*
- [x] **Bilah Geser Minimalis (*Edge Swipe Handle*):** Garis *handle* semi-transparan di tepi layar yang dapat digeser (*swipe*) untuk membuka panel **Oxied Game Sidebar** melayang di atas game tanpa keluar aplikasi.
- [x] **Floating FPS & Telemetry Pill:** Kapsul melayang minimalis yang dapat digeser posisinya, menampilkan **FPS *real-time*** (DRM `measured_fps` / `SurfaceFlinger` via Root), suhu CPU/baterai, dan penggunaan RAM.
- [x] **Kontrol Cepat 1-Ketuk di Atas Game:** Ganti profil kernel (`Hemat` / `Seimbang` / `Performa`), *Bypass Charging* (Root), *Boost RAM* (`force-stop` + `drop_caches`), *DND*, *Oxied Shield*, dan tombol tutup *overlay*.
- [x] Rilis APK Signed **v4.2.0** (`versionCode = 9`).

### Batch 15 — Hybrid MLBB Item Advisor (On-Demand Screen OCR + Quick Counter) *(Selesai — v4.3.0)*
- [x] **Scan Layar *On-Demand* (Root `screencap` + ML Kit OCR *Offline*):** Menyembunyikan *sidebar* sesaat, mengambil 1 tangkapan layar saat *Draft Pick / Loading*, membaca nama hero musuh secara lokal tanpa menyentuh memori game, lalu memunculkan rekomendasi *counter item*.
- [x] **Quick Counter & Role Build Guide:** Pilihan kondisi ancaman (*Regen/Heal*, *Burst Magic*, *DPS Magic*, *Crit/ASPD*, *Skill Fisik*, *CC Berat*, *Tank Tebal*) + filter *Role* (`Tank`, `Marksman`, `Mage`, `Fighter`, `Assassin`) di dalam **Oxied Game Sidebar**.
- [x] **Pinned Mini Item Overlay (*Pin Item ke Layar*):** Kapsul transparan yang dapat digeser bebas di atas game untuk menampilkan target item pembelian (*counter*) secara *live* selama bermain tanpa perlu membuka *sidebar* ulang.
- [x] Rilis APK Signed **v4.3.1** (`versionCode = 11`).

### Batch 16 — MLBB Hero Picker & Aset Database Hero Lokal *(Selesai — v4.4.0)*
- [x] **Aset Lokal Hero MLBB (`assets/mlbb_heroes.json`):** Penyimpanan aset database 100+ hero MLBB beserta *role* dan *tag* ancaman secara *offline* di dalam APK dan sinkron dengan *analyzer* Rust.
- [x] **Quick Hero Picker di Game Sidebar:** Pemilih cepat hingga 5 hero musuh dengan filter grup abjad (`A-E`, `F-K`, `L-R`, `S-Z`) tanpa memerlukan keyboard agar dapat digunakan langsung saat *gameplay* dan langsung terhubung ke **Pin Item ke Layar**.
- [x] Rilis APK Signed **v4.4.0** (`versionCode = 12`).

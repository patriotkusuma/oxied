package com.oxied.app.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.oxied.app.root.KernelSnapshot
import com.oxied.app.root.OxiedPowerGuardService
import com.oxied.app.root.RootBridge
import com.oxied.app.root.RootStatus
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val KERNEL_SUB_TABS = listOf("CPU", "Baterai", "Memori", "Jaringan", "MIUI 14")
private val ANIM_SCALE_OPTIONS = listOf(
    "0.0" to "0x Mati",
    "0.5" to "0.5x Cepat",
    "0.7" to "0.7x Halus",
    "1.0" to "1.0x Bawaan"
)
private val READ_AHEAD_OPTIONS_KB = listOf(128, 256, 512, 1024)
private val ZRAM_SIZE_OPTIONS_MB = listOf(1024, 2048, 3072, 4096)
private val PROFILE_OPTIONS = listOf("Hemat", "Seimbang", "Performa")
private val FASTOPEN_OPTIONS = listOf(0, 1, 3)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KernelTweakerTab() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    val rootStatus by RootBridge.status.collectAsState()
    var selectedSubTab by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<KernelSnapshot?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var isApplyingZram by remember { mutableStateOf(false) }
    var actionFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var lastDroppedMb by remember { mutableStateOf<Long?>(null) }
    var lastFstrimOutput by remember { mutableStateOf<String?>(null) }

    var selectedProfileIdx by remember { mutableIntStateOf(1) }
    var swappinessSlider by remember { mutableFloatStateOf(60f) }
    var vfsPressureSlider by remember { mutableFloatStateOf(100f) }
    var dirtyRatioSlider by remember { mutableFloatStateOf(20f) }
    var selectedReadAheadKb by remember { mutableIntStateOf(256) }
    var selectedZramSizeMb by remember { mutableIntStateOf(2048) }
    var selectedZramComp by remember { mutableStateOf("lz4") }
    var selectedAnimScale by remember { mutableStateOf("0.5") }
    var fastMiuiHomeEnabled by remember { mutableStateOf(true) }

    var chargeLimit80Enabled by remember {
        mutableStateOf(OxiedPowerGuardService.isChargeLimit80Enabled(context))
    }
    var aggressiveDozeEnabled by remember {
        mutableStateOf(OxiedPowerGuardService.isAggressiveDozeEnabled(context))
    }

    suspend fun refreshSnapshot() {
        isLoading = true
        chargeLimit80Enabled = OxiedPowerGuardService.isChargeLimit80Enabled(context)
        aggressiveDozeEnabled = OxiedPowerGuardService.isAggressiveDozeEnabled(context)
        val snap = RootBridge.readKernelSnapshot()
        snapshot = snap
        if (snap.swappiness in 10..160) {
            swappinessSlider = snap.swappiness.toFloat()
        }
        if (snap.vfsCachePressure in 20..200) {
            vfsPressureSlider = snap.vfsCachePressure.toFloat()
        }
        if (snap.dirtyRatio in 5..50) {
            dirtyRatioSlider = snap.dirtyRatio.toFloat()
        }
        if (snap.ioReadAheadKb in READ_AHEAD_OPTIONS_KB) {
            selectedReadAheadKb = snap.ioReadAheadKb
        }
        if (snap.zramMb > 0L) {
            selectedZramSizeMb = ZRAM_SIZE_OPTIONS_MB.minByOrNull { abs(it - snap.zramMb.toInt()) } ?: 2048
        }
        if (snap.zramCompActive.isNotBlank()) {
            selectedZramComp = snap.zramCompActive
        } else if (snap.zramCompAvail.isNotEmpty() && selectedZramComp !in snap.zramCompAvail) {
            selectedZramComp = snap.zramCompAvail.first()
        }
        selectedProfileIdx = inferProfileIndex(snap)
        if (rootStatus == RootStatus.GRANTED) {
            if (ANIM_SCALE_OPTIONS.any { it.first == snap.animScale }) {
                selectedAnimScale = snap.animScale
            }
            fastMiuiHomeEnabled = snap.miuiFastAnim
        }
        isLoading = false
    }

    LaunchedEffect(rootStatus) {
        refreshSnapshot()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { refreshSnapshot() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun runRootAction(
        successMessage: (String) -> String,
        onAfterSuccess: ((String) -> Unit)? = null,
        block: suspend () -> Result<String>
    ) {
        if (isBusy) return
        scope.launch {
            isBusy = true
            val res = block()
            res.fold(
                onSuccess = { out ->
                    onAfterSuccess?.invoke(out)
                    val msg = successMessage(out)
                    actionFeedback = msg to true
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    refreshSnapshot()
                },
                onFailure = { err ->
                    val msg = err.message ?: "Gagal menjalankan aksi kernel"
                    actionFeedback = msg to false
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            )
            isBusy = false
        }
    }

    if (rootStatus != RootStatus.GRANTED) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)
        ) {
            item {
                LockedKernelHeroCard(
                    rootStatus = rootStatus,
                    kernelVersion = snapshot?.kernelVersion.orEmpty(),
                    isBusy = isBusy || isLoading,
                    onProbeRoot = {
                        if (isBusy) return@LockedKernelHeroCard
                        scope.launch {
                            isBusy = true
                            val status = RootBridge.probeRoot(forcePrompt = true)
                            val msg = when (status) {
                                RootStatus.GRANTED -> "Akses Root (uid=0) aktif!"
                                RootStatus.DENIED_OR_PENDING -> "Akses Root ditolak atau menunggu konfirmasi Magisk/KernelSU"
                                RootStatus.NOT_AVAILABLE -> "Binary su tidak ditemukan di perangkat ini"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            isBusy = false
                        }
                    }
                )
            }

            item {
                DimmedPreviewCard(
                    icon = Icons.Rounded.Speed,
                    title = "CPU & Termal",
                    subtitle = "Thermal Multi-Zona • Little/Big CPU • Adreno 610 GPU",
                    description = "Pantau suhu CPU, GPU, Baterai, PMIC/Skin serta atur profil Hemat / Seimbang / Performa & governor aktif."
                )
            }

            item {
                DimmedPreviewCard(
                    icon = Icons.Rounded.BatteryChargingFull,
                    title = "Baterai & Doze",
                    subtitle = "Smart Charge Limiter 80% • Bypass Charging • Deep Doze",
                    description = "Batasi pengisian otomatis di 80%, aktifkan bypass charging saat bermain, dan paksa Deep Doze saat layar mati."
                )
            }

            item {
                DimmedPreviewCard(
                    icon = Icons.Rounded.Tune,
                    title = "Memori & UFS",
                    subtitle = "zRAM 1–4 GB • VM Tuning • fstrim • bg-dexopt • Phantom",
                    description = "Ubah ukuran & kompresi zRAM, swappiness, drop cache, I/O scheduler, trim UFS, dan unlock proses Android 12+."
                )
            }

            item {
                DimmedPreviewCard(
                    icon = Icons.Rounded.NetworkCheck,
                    title = "Jaringan TCP",
                    subtitle = "TCP Congestion Control • tcp_fastopen (0 / 1 / 3)",
                    description = "Pilih algoritma kongesti TCP (seperti BBR/Cubic) dan aktifkan TCP Fast Open untuk latensi jaringan lebih rendah."
                )
            }

            item {
                DimmedPreviewCard(
                    icon = Icons.Rounded.Bolt,
                    title = "Optimasi MIUI 14 & 6GB",
                    subtitle = "PowerKeeper Tamer • UI 0.5x • Profil 6GB • I/O Quiet",
                    description = "Jinakkan komponen background PowerKeeper tanpa bootloop, percepat animasi MIUI Home & SurfaceFlinger, serta terapkan profil RAM 6 GB & I/O senyap."
                )
            }

            item {
                EphemeralSafetyFooter()
            }
        }
        return
    }

    val snap = snapshot

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))
        OxiedSegmentedTabs(
            options = KERNEL_SUB_TABS,
            selectedIndex = selectedSubTab,
            onSelect = { selectedSubTab = it }
        )

        if (actionFeedback != null) {
            Spacer(modifier = Modifier.height(10.dp))
            val (msg, isOk) = actionFeedback!!
            ActionFeedbackBanner(message = msg, isSuccess = isOk)
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp)
        ) {
            when (selectedSubTab) {
                0 -> {
                    // Sub-Tab 0: CPU & Termal
                    item {
                        MultiZoneThermalBentoCard(
                            snapshot = snap,
                            isLoading = isLoading,
                            onRefresh = {
                                if (!isLoading) {
                                    scope.launch { refreshSnapshot() }
                                }
                            }
                        )
                    }

                    item {
                        TelemetryBentoCard(
                            snapshot = snap,
                            isLoading = isLoading,
                            onRefresh = {
                                if (!isLoading) {
                                    scope.launch { refreshSnapshot() }
                                }
                            }
                        )
                    }

                    item {
                        CpuGpuProfileCard(
                            snapshot = snap,
                            selectedProfileIdx = selectedProfileIdx,
                            isBusy = isBusy,
                            onSelectProfile = { idx ->
                                val label = PROFILE_OPTIONS[idx]
                                selectedProfileIdx = idx
                                runRootAction(
                                    successMessage = { "Profil $label diterapkan ke kernel" }
                                ) {
                                    RootBridge.applyProfile(label)
                                }
                            },
                            onSelectCpuGov = { cluster, gov ->
                                runRootAction(
                                    successMessage = {
                                        val name = if (cluster == "0") "cpu0-3" else "cpu4-7"
                                        "Governor $name -> $gov"
                                    }
                                ) {
                                    RootBridge.setCpuGovernor(cluster, gov)
                                }
                            },
                            onSelectGpuGov = { gov ->
                                runRootAction(
                                    successMessage = { "Governor GPU -> $gov" }
                                ) {
                                    RootBridge.setGpuGovernor(gov)
                                }
                            }
                        )
                    }
                }

                1 -> {
                    // Sub-Tab 1: Baterai & Doze (Batch 10)
                    item {
                        ChargingControlCard(
                            snapshot = snap,
                            chargeLimit80Enabled = chargeLimit80Enabled,
                            isBusy = isBusy,
                            onToggleChargeLimit80 = { enabled ->
                                chargeLimit80Enabled = enabled
                                OxiedPowerGuardService.setChargeLimit80Enabled(context, enabled)
                                val msg = if (enabled) {
                                    "Smart Charge Limiter 80% diaktifkan"
                                } else {
                                    "Smart Charge Limiter 80% dinonaktifkan"
                                }
                                actionFeedback = msg to true
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                scope.launch { refreshSnapshot() }
                            },
                            onToggleBypassCharging = { suspended ->
                                runRootAction(
                                    successMessage = {
                                        if (!suspended) {
                                            "Bypass charging aktif (pengisian dijeda)"
                                        } else {
                                            "Charging normal dipulihkan"
                                        }
                                    }
                                ) {
                                    RootBridge.setChargingEnabled(suspended)
                                }
                            },
                            onRestoreNormalCharging = {
                                runRootAction(
                                    successMessage = { "Charging normal berhasil dipulihkan" }
                                ) {
                                    RootBridge.setChargingEnabled(true)
                                }
                            }
                        )
                    }

                    item {
                        AggressiveDozeCard(
                            aggressiveDozeEnabled = aggressiveDozeEnabled,
                            isBusy = isBusy,
                            onToggleAggressiveDoze = { enabled ->
                                aggressiveDozeEnabled = enabled
                                OxiedPowerGuardService.setAggressiveDozeEnabled(context, enabled)
                                val msg = if (enabled) {
                                    "Aggressive Deep Doze diaktifkan (45s setelah layar mati)"
                                } else {
                                    "Aggressive Deep Doze dinonaktifkan"
                                }
                                actionFeedback = msg to true
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            },
                            onTestForceIdle = {
                                runRootAction(
                                    successMessage = { "Deep Doze dipaksa aktif (force-idle)" }
                                ) {
                                    RootBridge.setDeepDoze(true)
                                }
                            },
                            onUnforceIdle = {
                                runRootAction(
                                    successMessage = { "Deep Doze dikembalikan (unforce)" }
                                ) {
                                    RootBridge.setDeepDoze(false)
                                }
                            }
                        )
                    }
                }

                2 -> {
                    // Sub-Tab 2: Memori & UFS (Batch 11)
                    item {
                        ZramResizerCard(
                            snapshot = snap,
                            selectedSizeMb = selectedZramSizeMb,
                            selectedComp = selectedZramComp,
                            isBusy = isBusy,
                            isApplyingZram = isApplyingZram,
                            onSelectSize = { selectedZramSizeMb = it },
                            onSelectComp = { selectedZramComp = it },
                            onApplyZram = {
                                if (isBusy) return@ZramResizerCard
                                val targetAlg = selectedZramComp.ifBlank {
                                    snap?.zramCompActive?.ifBlank { "lz4" } ?: "lz4"
                                }
                                scope.launch {
                                    isBusy = true
                                    isApplyingZram = true
                                    val res = RootBridge.applyZramConfig(selectedZramSizeMb, targetAlg)
                                    res.fold(
                                        onSuccess = {
                                            val gb = selectedZramSizeMb / 1024
                                            val msg = "zRAM diatur ke ${gb} GB ($targetAlg)"
                                            actionFeedback = msg to true
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            refreshSnapshot()
                                        },
                                        onFailure = { err ->
                                            val msg = err.message ?: "Gagal menerapkan konfigurasi zRAM"
                                            actionFeedback = msg to false
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                    isApplyingZram = false
                                    isBusy = false
                                }
                            }
                        )
                    }

                    item {
                        VmAndCacheCard(
                            snapshot = snap,
                            swappinessSlider = swappinessSlider,
                            vfsPressureSlider = vfsPressureSlider,
                            dirtyRatioSlider = dirtyRatioSlider,
                            lastDroppedMb = lastDroppedMb,
                            isBusy = isBusy,
                            onSwappinessChange = { swappinessSlider = it },
                            onVfsPressureChange = { vfsPressureSlider = it },
                            onDirtyRatioChange = { dirtyRatioSlider = it },
                            onApplySwappiness = { value ->
                                runRootAction(
                                    successMessage = { "vm.swappiness diatur ke $value" }
                                ) {
                                    RootBridge.setSwappiness(value)
                                }
                            },
                            onApplyVmExtra = { vfsPressure, dirtyRatio ->
                                runRootAction(
                                    successMessage = {
                                        "VM Extra -> vfs_cache_pressure=$vfsPressure, dirty_ratio=$dirtyRatio"
                                    }
                                ) {
                                    RootBridge.setVmExtra(vfsPressure, dirtyRatio)
                                }
                            },
                            onDropCaches = {
                                if (isBusy) return@VmAndCacheCard
                                scope.launch {
                                    isBusy = true
                                    val res = RootBridge.dropCaches("3")
                                    res.fold(
                                        onSuccess = { freedMb ->
                                            lastDroppedMb = freedMb
                                            val msg = "Drop caches selesai — $freedMb MB RAM dibebaskan"
                                            actionFeedback = msg to true
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            refreshSnapshot()
                                        },
                                        onFailure = { err ->
                                            val msg = err.message ?: "Gagal drop kernel caches"
                                            actionFeedback = msg to false
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                    isBusy = false
                                }
                            }
                        )
                    }

                    item {
                        IoSchedulerCard(
                            snapshot = snap,
                            selectedReadAheadKb = selectedReadAheadKb,
                            isBusy = isBusy,
                            onSelectScheduler = { sched ->
                                runRootAction(
                                    successMessage = {
                                        "I/O Scheduler -> $sched (${selectedReadAheadKb} KB)"
                                    }
                                ) {
                                    RootBridge.setIoScheduler(sched, selectedReadAheadKb)
                                }
                            },
                            onSelectReadAhead = { kb ->
                                selectedReadAheadKb = kb
                                val targetSched = snap?.ioSchedulerActive.orEmpty().ifBlank {
                                    snap?.ioAvailSchedulers?.firstOrNull().orEmpty()
                                }
                                if (targetSched.isBlank()) {
                                    Toast.makeText(
                                        context,
                                        "Scheduler aktif tidak ditemukan",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    runRootAction(
                                        successMessage = {
                                            "read_ahead_kb -> $kb KB ($targetSched)"
                                        }
                                    ) {
                                        RootBridge.setIoScheduler(targetSched, kb)
                                    }
                                }
                            }
                        )
                    }

                    item {
                        StorageUfsAndProcessCard(
                            snapshot = snap,
                            lastFstrimOutput = lastFstrimOutput,
                            isBusy = isBusy,
                            onRunFstrim = {
                                runRootAction(
                                    successMessage = { out ->
                                        val clean = out.trim().ifBlank { "UFS fstrim /data selesai" }
                                        "fstrim selesai: $clean"
                                    },
                                    onAfterSuccess = { out ->
                                        lastFstrimOutput = out.trim().ifBlank { "/data: trim selesai" }
                                    }
                                ) {
                                    RootBridge.runFstrim()
                                }
                            },
                            onRunBgDexopt = {
                                runRootAction(
                                    successMessage = { "Optimasi ART semua app (bg-dexopt) selesai" }
                                ) {
                                    RootBridge.compileApp("all", "speed-profile")
                                }
                            },
                            onTogglePhantomUnlock = { unlock ->
                                runRootAction(
                                    successMessage = {
                                        if (unlock) {
                                            "Phantom Process Unlocker: Unlocked (tanpa batas 32)"
                                        } else {
                                            "Phantom Process dikembalikan ke Default 32"
                                        }
                                    }
                                ) {
                                    RootBridge.setPhantomProcessUnlock(unlock)
                                }
                            }
                        )
                    }
                }

                3 -> {
                    // Sub-Tab 3: Jaringan TCP (Batch 12)
                    item {
                        TcpCongestionCard(
                            snapshot = snap,
                            isBusy = isBusy,
                            onSelectAlgorithm = { algo, fastOpen ->
                                runRootAction(
                                    successMessage = {
                                        "TCP Congestion -> $algo (fastopen=$fastOpen)"
                                    }
                                ) {
                                    RootBridge.setTcpCongestion(algo, fastOpen)
                                }
                            },
                            onSelectFastOpen = { algo, fastOpen ->
                                if (algo.isBlank()) {
                                    Toast.makeText(
                                        context,
                                        "Algoritma TCP aktif tidak terdeteksi",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                } else {
                                    runRootAction(
                                        successMessage = {
                                            "tcp_fastopen -> $fastOpen ($algo)"
                                        }
                                    ) {
                                        RootBridge.setTcpCongestion(algo, fastOpen)
                                    }
                                }
                            }
                        )
                    }
                }

                else -> {
                    // Sub-Tab 4: Optimasi MIUI 14 & 6GB (Batch 13)
                    item {
                        PowerKeeperTamerCard(
                            snapshot = snap,
                            isBusy = isBusy,
                            onSetTamed = { tamed ->
                                runRootAction(
                                    successMessage = {
                                        if (tamed) {
                                            "PowerKeeper dijinakkan (4 komponen throttling dinonaktifkan)"
                                        } else {
                                            "PowerKeeper dipulihkan ke default MIUI"
                                        }
                                    }
                                ) {
                                    RootBridge.setPowerKeeperTamed(tamed)
                                }
                            }
                        )
                    }

                    item {
                        MiuiSmoothnessCard(
                            snapshot = snap,
                            selectedAnimScale = selectedAnimScale,
                            fastMiuiHomeEnabled = fastMiuiHomeEnabled,
                            isBusy = isBusy,
                            onSelectAnimScale = { selectedAnimScale = it },
                            onToggleFastMiuiHome = { fastMiuiHomeEnabled = it },
                            onApplySmoothness = {
                                runRootAction(
                                    successMessage = {
                                        val mode = if (fastMiuiHomeEnabled) "Launcher Cepat ON" else "Normal"
                                        "Kelancaran UI -> ${selectedAnimScale}x ($mode)"
                                    }
                                ) {
                                    RootBridge.setUiSmoothness(selectedAnimScale, fastMiuiHomeEnabled)
                                }
                            }
                        )
                    }

                    item {
                        SixGbRamProfileCard(
                            snapshot = snap,
                            isBusy = isBusy,
                            onApplyProfile = { withZramReset ->
                                runRootAction(
                                    successMessage = {
                                        if (withZramReset) {
                                            "Profil RAM 6 GB + zRAM 2 GB LZ4 diterapkan"
                                        } else {
                                            "Profil RAM 6 GB (35 / 80 / 20) diterapkan instan"
                                        }
                                    }
                                ) {
                                    RootBridge.apply6GbRamProfile(withZramReset)
                                }
                            }
                        )
                    }

                    item {
                        IoLogQuietCard(
                            snapshot = snap,
                            isBusy = isBusy,
                            onSetQuiet = { quiet ->
                                runRootAction(
                                    successMessage = {
                                        if (quiet) {
                                            "Overhead I/O & log kernel diredam (iostats off)"
                                        } else {
                                            "Overhead I/O & log kernel dipulihkan ke default"
                                        }
                                    }
                                ) {
                                    RootBridge.setIoLogQuiet(quiet)
                                }
                            }
                        )
                    }
                }
            }

            item {
                EphemeralSafetyFooter()
            }
        }
    }
}

private fun inferProfileIndex(snapshot: KernelSnapshot): Int {
    val c0 = snapshot.cpu0Gov.lowercase()
    val c4 = snapshot.cpu4Gov.lowercase()
    return when {
        c0 == "powersave" && c4 == "powersave" -> 0
        c0 == "performance" && c4 == "performance" -> 2
        else -> 1
    }
}

private fun thermalColor(tempC: Float, isBatteryOrSkin: Boolean): Color {
    if (tempC <= 0f) return OxiedColors.TextLow
    return if (isBatteryOrSkin) {
        when {
            tempC < 37f -> OxiedColors.EmeraldOk
            tempC < 42f -> OxiedColors.AmberWarn
            else -> OxiedColors.EmberCore
        }
    } else {
        when {
            tempC < 50f -> OxiedColors.EmeraldOk
            tempC < 65f -> OxiedColors.AmberWarn
            else -> OxiedColors.EmberCore
        }
    }
}

private fun formatThermalC(tempC: Float): String {
    return if (tempC > 0f) String.format(Locale.US, "%.1f°C", tempC) else "--°C"
}

@Composable
private fun oxiedSwitchColors(accent: Color = OxiedColors.EmeraldOk) = SwitchDefaults.colors(
    checkedThumbColor = OxiedColors.TextHigh,
    checkedTrackColor = accent.copy(alpha = 0.7f),
    checkedBorderColor = accent,
    uncheckedThumbColor = OxiedColors.TextMid,
    uncheckedTrackColor = OxiedColors.Surface2,
    uncheckedBorderColor = OxiedColors.BorderHairline
)

@Composable
private fun ActionFeedbackBanner(
    message: String,
    isSuccess: Boolean
) {
    val accent = if (isSuccess) OxiedColors.EmeraldOk else OxiedColors.DangerRed
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(accent.copy(alpha = 0.12f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Bolt,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = message,
            color = OxiedColors.TextHigh,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MultiZoneThermalBentoCard(
    snapshot: KernelSnapshot?,
    isLoading: Boolean,
    onRefresh: () -> Unit
) {
    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = OxiedColors.BorderGlow,
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Thermostat,
                        contentDescription = null,
                        tint = OxiedColors.EmberGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Sensor Termal Multi-Zona",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(28.dp)
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = OxiedColors.EmberGlow
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Segarkan sensor termal",
                            tint = OxiedColors.TextMid,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ThermalZoneTile(
                    label = "CPU",
                    tempC = snapshot?.cpuTempC ?: 0f,
                    isBatteryOrSkin = false,
                    modifier = Modifier.weight(1f)
                )
                ThermalZoneTile(
                    label = "GPU",
                    tempC = snapshot?.gpuTempC ?: 0f,
                    isBatteryOrSkin = false,
                    modifier = Modifier.weight(1f)
                )
                ThermalZoneTile(
                    label = "Baterai",
                    tempC = snapshot?.batTempC ?: 0f,
                    isBatteryOrSkin = true,
                    modifier = Modifier.weight(1f)
                )
                ThermalZoneTile(
                    label = "PMIC/Skin",
                    tempC = snapshot?.skinTempC ?: 0f,
                    isBatteryOrSkin = true,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ThermalZoneTile(
    label: String,
    tempC: Float,
    isBatteryOrSkin: Boolean,
    modifier: Modifier = Modifier
) {
    val accent = thermalColor(tempC, isBatteryOrSkin)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.10f))
            .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            color = OxiedColors.TextMid,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = formatThermalC(tempC),
            color = accent,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun CpuGpuProfileCard(
    snapshot: KernelSnapshot?,
    selectedProfileIdx: Int,
    isBusy: Boolean,
    onSelectProfile: (Int) -> Unit,
    onSelectCpuGov: (String, String) -> Unit,
    onSelectGpuGov: (String) -> Unit
) {
    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = OxiedColors.GoldRoot.copy(alpha = 0.35f),
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = OxiedColors.GoldRoot,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Profil Performa 1-Ketuk",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = OxiedColors.GoldRoot
                    )
                } else {
                    OxiedPillBadge(
                        text = PROFILE_OPTIONS[selectedProfileIdx].uppercase(),
                        color = OxiedColors.GoldRoot
                    )
                }
            }

            OxiedSegmentedTabs(
                options = PROFILE_OPTIONS,
                selectedIndex = selectedProfileIdx,
                onSelect = onSelectProfile
            )

            HorizontalDivider(color = OxiedColors.BorderHairline, thickness = 1.dp)

            GovernorSelectorGroup(
                label = "Little Cluster (cpu0-3)",
                activeGov = snapshot?.cpu0Gov.orEmpty(),
                availableGovs = snapshot?.cpu0AvailGovs.orEmpty(),
                enabled = !isBusy,
                onSelect = { gov -> onSelectCpuGov("0", gov) }
            )

            GovernorSelectorGroup(
                label = "Big Cluster (cpu4-7)",
                activeGov = snapshot?.cpu4Gov.orEmpty(),
                availableGovs = snapshot?.cpu4AvailGovs.orEmpty(),
                enabled = !isBusy,
                onSelect = { gov -> onSelectCpuGov("4", gov) }
            )

            GovernorSelectorGroup(
                label = "Adreno 610 GPU",
                activeGov = snapshot?.gpuGov.orEmpty(),
                availableGovs = snapshot?.gpuAvailGovs.orEmpty(),
                enabled = !isBusy,
                onSelect = onSelectGpuGov
            )
        }
    }
}

@Composable
private fun ChargingControlCard(
    snapshot: KernelSnapshot?,
    chargeLimit80Enabled: Boolean,
    isBusy: Boolean,
    onToggleChargeLimit80: (Boolean) -> Unit,
    onToggleBypassCharging: (Boolean) -> Unit,
    onRestoreNormalCharging: () -> Unit
) {
    val nodeSupported = snapshot?.chargingNodeSupported == true
    val suspended = snapshot?.chargingSuspended == true

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = OxiedColors.EmeraldOk.copy(alpha = 0.35f),
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BatteryChargingFull,
                        contentDescription = null,
                        tint = OxiedColors.EmeraldOk,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Kontrol Daya & Bypass Charging",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OxiedPillBadge(
                    text = when {
                        snapshot != null && !nodeSupported -> "NODE TIDAK ADA"
                        suspended -> "BYPASS AKTIF"
                        else -> "CAS NORMAL"
                    },
                    color = when {
                        snapshot != null && !nodeSupported -> OxiedColors.AmberWarn
                        suspended -> OxiedColors.CyanPulse
                        else -> OxiedColors.EmeraldOk
                    }
                )
            }

            if (snapshot != null && !nodeSupported) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(OxiedColors.AmberWarn.copy(alpha = 0.12f))
                        .border(1.dp, OxiedColors.AmberWarn.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WarningAmber,
                        contentDescription = null,
                        tint = OxiedColors.AmberWarn,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Node kernel pengontrol pengisian daya (input_suspend / battery_charging_enabled) tidak ditemukan pada perangkat atau kernel ini.",
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            // Smart Charge Limiter 80%
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Smart Charge Limiter 80%",
                        color = OxiedColors.TextHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Jeda pengisian otomatis saat baterai >= 80% dan lanjut di <= 75% via Power Guard Service.",
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Switch(
                    checked = chargeLimit80Enabled,
                    onCheckedChange = onToggleChargeLimit80,
                    enabled = !isBusy && (nodeSupported || chargeLimit80Enabled),
                    colors = oxiedSwitchColors(OxiedColors.EmeraldOk)
                )
            }

            // Bypass Charging Manual
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Bypass Charging Manual",
                        color = OxiedColors.TextHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Hentikan arus masuk baterai secara manual saat perangkat terhubung charger untuk mengurangi panas.",
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Switch(
                    checked = suspended,
                    onCheckedChange = { _ -> onToggleBypassCharging(suspended) },
                    enabled = !isBusy && nodeSupported,
                    colors = oxiedSwitchColors(OxiedColors.CyanPulse)
                )
            }

            OutlinedButton(
                onClick = onRestoreNormalCharging,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, OxiedColors.EmeraldOk.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = OxiedColors.EmeraldOk
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Pulihkan Charging Normal",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun AggressiveDozeCard(
    aggressiveDozeEnabled: Boolean,
    isBusy: Boolean,
    onToggleAggressiveDoze: (Boolean) -> Unit,
    onTestForceIdle: () -> Unit,
    onUnforceIdle: () -> Unit
) {
    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bedtime,
                        contentDescription = null,
                        tint = OxiedColors.CyanPulse,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Aggressive Deep Doze",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OxiedPillBadge(
                    text = if (aggressiveDozeEnabled) "AKTIF" else "NONAKTIF",
                    color = if (aggressiveDozeEnabled) OxiedColors.CyanPulse else OxiedColors.TextLow
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Auto Deep Doze Saat Layar Mati",
                        color = OxiedColors.TextHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Memaksa deviceidle ke mode idle dalam 45 detik setelah layar mati dan otomatis pulih saat layar menyala.",
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Switch(
                    checked = aggressiveDozeEnabled,
                    onCheckedChange = onToggleAggressiveDoze,
                    enabled = !isBusy,
                    colors = oxiedSwitchColors(OxiedColors.CyanPulse)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onTestForceIdle,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OxiedColors.CyanPulse.copy(alpha = 0.22f),
                        contentColor = OxiedColors.CyanPulse
                    )
                ) {
                    Text(
                        text = "Tes Force-Idle Sekarang",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onUnforceIdle,
                    enabled = !isBusy,
                    modifier = Modifier.weight(0.6f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, OxiedColors.BorderHairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = OxiedColors.TextHigh
                    )
                ) {
                    Text(
                        text = "Unforce",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZramResizerCard(
    snapshot: KernelSnapshot?,
    selectedSizeMb: Int,
    selectedComp: String,
    isBusy: Boolean,
    isApplyingZram: Boolean,
    onSelectSize: (Int) -> Unit,
    onSelectComp: (String) -> Unit,
    onApplyZram: () -> Unit
) {
    val activeMb = snapshot?.zramMb ?: 0L
    val activeComp = snapshot?.zramCompActive.orEmpty()
    val availComps = snapshot?.zramCompAvail.orEmpty()

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = OxiedColors.BorderCyan,
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = OxiedColors.CyanPulse,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "zRAM Custom Resizer",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                val badgeText = buildString {
                    append(if (activeMb > 0L) "$activeMb MB" else "0 MB")
                    if (activeComp.isNotBlank()) append(" • $activeComp")
                }
                OxiedPillBadge(
                    text = badgeText,
                    color = if (activeMb > 0L) OxiedColors.CyanPulse else OxiedColors.TextLow
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Ukuran Disk zRAM",
                    color = OxiedColors.TextMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ZRAM_SIZE_OPTIONS_MB.forEach { sizeMb ->
                        val gb = sizeMb / 1024
                        Box(modifier = Modifier.weight(1f)) {
                            SelectableChipPill(
                                text = "$gb GB",
                                selected = sizeMb == selectedSizeMb,
                                accentColor = OxiedColors.CyanPulse,
                                enabled = !isBusy,
                                fillWidth = true,
                                onClick = { onSelectSize(sizeMb) }
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Algoritma Kompresi",
                    color = OxiedColors.TextMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (availComps.isEmpty()) {
                    Text(
                        text = "Daftar algoritma kompresi zRAM tidak terdeteksi (default: $selectedComp)",
                        color = OxiedColors.TextLow,
                        fontSize = 11.sp
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availComps.forEach { alg ->
                            SelectableChipPill(
                                text = alg,
                                selected = alg == selectedComp,
                                accentColor = OxiedColors.GoldRoot,
                                enabled = !isBusy,
                                onClick = { onSelectComp(alg) }
                            )
                        }
                    }
                }
            }

            Button(
                onClick = onApplyZram,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OxiedColors.CyanPulse,
                    contentColor = OxiedColors.CanvasBg
                )
            ) {
                if (isApplyingZram) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = OxiedColors.CanvasBg
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = if (isApplyingZram) "Menerapkan zRAM..." else "Terapkan zRAM",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun VmAndCacheCard(
    snapshot: KernelSnapshot?,
    swappinessSlider: Float,
    vfsPressureSlider: Float,
    dirtyRatioSlider: Float,
    lastDroppedMb: Long?,
    isBusy: Boolean,
    onSwappinessChange: (Float) -> Unit,
    onVfsPressureChange: (Float) -> Unit,
    onDirtyRatioChange: (Float) -> Unit,
    onApplySwappiness: (Int) -> Unit,
    onApplyVmExtra: (Int, Int) -> Unit,
    onDropCaches: () -> Unit
) {
    val activeSwap = snapshot?.swappiness ?: 0
    val sliderInt = swappinessSlider.roundToInt().coerceIn(10, 160)
    val vfsInt = vfsPressureSlider.roundToInt().coerceIn(20, 200)
    val dirtyInt = dirtyRatioSlider.roundToInt().coerceIn(5, 50)

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = null,
                        tint = OxiedColors.EmberGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "VM Tuning & Drop Caches",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OxiedPillBadge(
                    text = if (activeSwap > 0) "Swap $activeSwap" else "VM",
                    color = OxiedColors.EmberGlow
                )
            }

            // vm.swappiness
            VmSliderRow(
                label = "vm.swappiness",
                activeText = if (activeSwap > 0) "Aktif: $activeSwap" else null,
                valueText = "$sliderInt",
                value = swappinessSlider,
                valueRange = 10f..160f,
                minHint = "10 (Hemat Swap)",
                maxHint = "160 (Agresif zRAM)",
                accent = OxiedColors.EmberGlow,
                enabled = !isBusy,
                onValueChange = onSwappinessChange
            )

            Button(
                onClick = { onApplySwappiness(sliderInt) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OxiedColors.EmberCore,
                    contentColor = OxiedColors.TextHigh
                )
            ) {
                Text(
                    text = "Terapkan Swappiness ($sliderInt)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            HorizontalDivider(color = OxiedColors.BorderHairline, thickness = 1.dp)

            // vfs_cache_pressure
            VmSliderRow(
                label = "vm.vfs_cache_pressure",
                activeText = snapshot?.let { "Aktif: ${it.vfsCachePressure}" },
                valueText = "$vfsInt",
                value = vfsPressureSlider,
                valueRange = 20f..200f,
                minHint = "20 (Simpan Cache)",
                maxHint = "200 (Reclaim Cepat)",
                accent = OxiedColors.GoldRoot,
                enabled = !isBusy,
                onValueChange = onVfsPressureChange
            )

            // dirty_ratio
            VmSliderRow(
                label = "vm.dirty_ratio",
                activeText = snapshot?.let { "Aktif: ${it.dirtyRatio}%" },
                valueText = "$dirtyInt%",
                value = dirtyRatioSlider,
                valueRange = 5f..50f,
                minHint = "5% (Flush Cepat)",
                maxHint = "50% (Buffer Besar)",
                accent = OxiedColors.GoldRoot,
                enabled = !isBusy,
                onValueChange = onDirtyRatioChange
            )

            Button(
                onClick = { onApplyVmExtra(vfsInt, dirtyInt) },
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OxiedColors.GoldRoot,
                    contentColor = OxiedColors.CanvasBg
                )
            ) {
                Text(
                    text = "Terapkan VM Extra (VFS $vfsInt • Dirty $dirtyInt%)",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            HorizontalDivider(color = OxiedColors.BorderHairline, thickness = 1.dp)

            OutlinedButton(
                onClick = onDropCaches,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, OxiedColors.BorderCyan),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = OxiedColors.CyanPulse
                )
            ) {
                Icon(
                    imageVector = Icons.Rounded.CleaningServices,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Drop Kernel Caches (echo 3)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (lastDroppedMb != null) {
                Text(
                    text = "Terakhir dibebaskan: $lastDroppedMb MB RAM tersedia",
                    color = OxiedColors.EmeraldOk,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

@Composable
private fun VmSliderRow(
    label: String,
    activeText: String?,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    minHint: String,
    maxHint: String,
    accent: Color,
    enabled: Boolean,
    onValueChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = OxiedColors.TextMid,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!activeText.isNullOrBlank()) {
                    Text(
                        text = activeText,
                        color = OxiedColors.TextLow,
                        fontSize = 11.sp
                    )
                }
                OxiedPillBadge(
                    text = valueText,
                    color = accent
                )
            }
        }

        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent,
                inactiveTrackColor = OxiedColors.SurfaceElevated
            )
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = minHint, color = OxiedColors.TextLow, fontSize = 10.sp)
            Text(text = maxHint, color = OxiedColors.TextLow, fontSize = 10.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IoSchedulerCard(
    snapshot: KernelSnapshot?,
    selectedReadAheadKb: Int,
    isBusy: Boolean,
    onSelectScheduler: (String) -> Unit,
    onSelectReadAhead: (Int) -> Unit
) {
    val activeSched = snapshot?.ioSchedulerActive.orEmpty()
    val availScheds = snapshot?.ioAvailSchedulers.orEmpty()
    val activeRa = snapshot?.ioReadAheadKb ?: selectedReadAheadKb

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Storage,
                        contentDescription = null,
                        tint = OxiedColors.EmeraldOk,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Storage I/O Scheduler",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OxiedPillBadge(
                    text = if (activeSched.isNotBlank()) "$activeSched • ${activeRa}KB" else "${activeRa}KB",
                    color = OxiedColors.EmeraldOk
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Algoritma Scheduler",
                    color = OxiedColors.TextMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (availScheds.isEmpty()) {
                    Text(
                        text = "Scheduler storage tidak tersedia",
                        color = OxiedColors.TextLow,
                        fontSize = 11.sp
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availScheds.forEach { sched ->
                            SelectableChipPill(
                                text = sched,
                                selected = sched == activeSched,
                                accentColor = OxiedColors.EmeraldOk,
                                enabled = !isBusy,
                                onClick = { onSelectScheduler(sched) }
                            )
                        }
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Read-Ahead Buffer (read_ahead_kb)",
                    color = OxiedColors.TextMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    READ_AHEAD_OPTIONS_KB.forEach { kb ->
                        Box(modifier = Modifier.weight(1f)) {
                            SelectableChipPill(
                                text = "$kb KB",
                                selected = kb == activeRa,
                                accentColor = OxiedColors.GoldRoot,
                                enabled = !isBusy,
                                fillWidth = true,
                                onClick = { onSelectReadAhead(kb) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StorageUfsAndProcessCard(
    snapshot: KernelSnapshot?,
    lastFstrimOutput: String?,
    isBusy: Boolean,
    onRunFstrim: () -> Unit,
    onRunBgDexopt: () -> Unit,
    onTogglePhantomUnlock: (Boolean) -> Unit
) {
    val phantomUnlocked = snapshot?.phantomProcessesUnlocked == true

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = OxiedColors.GoldRoot,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Storage UFS & Proses Android 12+",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Button(
                onClick = onRunFstrim,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OxiedColors.EmeraldOk,
                    contentColor = OxiedColors.CanvasBg
                )
            ) {
                Text(
                    text = "Jalankan UFS fstrim /data",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (!lastFstrimOutput.isNullOrBlank()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(OxiedColors.Surface2)
                        .border(1.dp, OxiedColors.EmeraldOk.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "HASIL FSTRIM",
                        color = OxiedColors.EmeraldOk,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = lastFstrimOutput,
                        color = OxiedColors.Titanium,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            OutlinedButton(
                onClick = onRunBgDexopt,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, OxiedColors.GoldRoot.copy(alpha = 0.5f)),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = OxiedColors.GoldRoot
                )
            ) {
                Text(
                    text = "Optimasi Semua App (bg-dexopt)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            HorizontalDivider(color = OxiedColors.BorderHairline, thickness = 1.dp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Phantom Process Unlocker",
                            color = OxiedColors.TextHigh,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        OxiedPillBadge(
                            text = if (phantomUnlocked) "Unlocked" else "Default 32",
                            color = if (phantomUnlocked) OxiedColors.EmeraldOk else OxiedColors.AmberWarn
                        )
                    }
                    Text(
                        text = "Hilangkan batas 32 proses latar belakang Android 12+ agar Termux, emulator, & multitasking tidak terbunuh sistem.",
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Switch(
                    checked = phantomUnlocked,
                    onCheckedChange = onTogglePhantomUnlock,
                    enabled = !isBusy,
                    colors = oxiedSwitchColors(OxiedColors.EmeraldOk)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TcpCongestionCard(
    snapshot: KernelSnapshot?,
    isBusy: Boolean,
    onSelectAlgorithm: (String, Int) -> Unit,
    onSelectFastOpen: (String, Int) -> Unit
) {
    val activeAlgo = snapshot?.tcpCongestionActive.orEmpty()
    val availAlgos = snapshot?.tcpCongestionAvail.orEmpty()
    val activeFastOpen = snapshot?.tcpFastOpen ?: 1

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = OxiedColors.BorderCyan,
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NetworkCheck,
                        contentDescription = null,
                        tint = OxiedColors.CyanPulse,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "TCP Congestion Control",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                OxiedPillBadge(
                    text = if (activeAlgo.isNotBlank()) "$activeAlgo • TFO=$activeFastOpen" else "TFO=$activeFastOpen",
                    color = OxiedColors.CyanPulse
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Algoritma Kongesti TCP",
                    color = OxiedColors.TextMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (availAlgos.isEmpty()) {
                    Text(
                        text = "Algoritma TCP kernel tidak terdeteksi",
                        color = OxiedColors.TextLow,
                        fontSize = 11.sp
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availAlgos.forEach { algo ->
                            SelectableChipPill(
                                text = algo,
                                selected = algo == activeAlgo,
                                accentColor = OxiedColors.CyanPulse,
                                enabled = !isBusy,
                                onClick = { onSelectAlgorithm(algo, activeFastOpen) }
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = OxiedColors.BorderHairline, thickness = 1.dp)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "TCP Fast Open (net.ipv4.tcp_fastopen)",
                    color = OxiedColors.TextMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val targetAlgo = activeAlgo.ifBlank { availAlgos.firstOrNull().orEmpty() }
                    FASTOPEN_OPTIONS.forEach { tfo ->
                        val label = when (tfo) {
                            0 -> "0 (Off)"
                            1 -> "1 (Client)"
                            else -> "3 (Penuh)"
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            SelectableChipPill(
                                text = label,
                                selected = tfo == activeFastOpen,
                                accentColor = OxiedColors.GoldRoot,
                                enabled = !isBusy,
                                fillWidth = true,
                                onClick = { onSelectFastOpen(targetAlgo, tfo) }
                            )
                        }
                    }
                }
                Text(
                    text = "Tips: BBR + tcp_fastopen=3 umumnya memberikan throughput lebih stabil dan handshake ulang lebih cepat pada jaringan seluler/Wi-Fi.",
                    color = OxiedColors.TextLow,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
private fun PowerKeeperTamerCard(
    snapshot: KernelSnapshot?,
    isBusy: Boolean,
    onSetTamed: (Boolean) -> Unit
) {
    val isTamed = snapshot?.powerKeeperTamed == true

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = if (isTamed) {
            OxiedColors.EmeraldOk.copy(alpha = 0.45f)
        } else {
            OxiedColors.BorderGlow
        },
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Security,
                        contentDescription = null,
                        tint = if (isTamed) OxiedColors.EmeraldOk else OxiedColors.GoldRoot,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Penjinak MIUI PowerKeeper",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                OxiedPillBadge(
                    text = if (isTamed) "DIJINAKKAN" else "DEFAULT MIUI",
                    color = if (isTamed) OxiedColors.EmeraldOk else OxiedColors.AmberWarn
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(12.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "ANTI-BOOTLOOP • SELEKTIF 4 KOMPONEN",
                    color = OxiedColors.CyanPulse,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = "Hanya menonaktifkan 4 komponen latar belakang & throttling (PowerKeeperBackgroundService, WakelockManagerService, CloudUpdateReceiver, ThermalConfigReceiver) sementara paket dasar com.miui.powerkeeper tetap utuh (zero bootloop).",
                    color = OxiedColors.TextMid,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onSetTamed(true) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OxiedColors.EmeraldOk,
                        contentColor = OxiedColors.CanvasBg
                    )
                ) {
                    Text(
                        text = "Jinakkan PowerKeeper",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = { onSetTamed(false) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, OxiedColors.BorderHairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = OxiedColors.TextHigh
                    )
                ) {
                    Text(
                        text = "Pulihkan Default",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun MiuiSmoothnessCard(
    snapshot: KernelSnapshot?,
    selectedAnimScale: String,
    fastMiuiHomeEnabled: Boolean,
    isBusy: Boolean,
    onSelectAnimScale: (String) -> Unit,
    onToggleFastMiuiHome: (Boolean) -> Unit,
    onApplySmoothness: () -> Unit
) {
    val liveScale = snapshot?.animScale ?: "1.0"
    val liveFast = snapshot?.miuiFastAnim == true
    val badgeText = "${liveScale}x • ${if (liveFast) "LAUNCHER CEPAT" else "NORMAL"}"

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = OxiedColors.BorderCyan,
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        tint = OxiedColors.CyanPulse,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Akselerasi UI & SurfaceFlinger",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                OxiedPillBadge(
                    text = badgeText,
                    color = if (liveFast || liveScale != "1.0") OxiedColors.CyanPulse else OxiedColors.TextMid
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Skala Animasi Sistem (Window / Transition / Animator)",
                    color = OxiedColors.TextMid,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ANIM_SCALE_OPTIONS.forEach { (value, label) ->
                        Box(modifier = Modifier.weight(1f)) {
                            SelectableChipPill(
                                text = label,
                                selected = value == selectedAnimScale,
                                accentColor = OxiedColors.CyanPulse,
                                enabled = !isBusy,
                                fillWidth = true,
                                onClick = { onSelectAnimScale(value) }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "Mode Cepat MIUI Home & SurfaceFlinger",
                        color = OxiedColors.TextHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Mengurangi durasi transisi launcher MIUI dan mengoptimalkan responsivitas compositing SurfaceFlinger.",
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
                Switch(
                    checked = fastMiuiHomeEnabled,
                    onCheckedChange = onToggleFastMiuiHome,
                    enabled = !isBusy,
                    colors = oxiedSwitchColors(OxiedColors.CyanPulse)
                )
            }

            Button(
                onClick = onApplySmoothness,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OxiedColors.CyanPulse,
                    contentColor = OxiedColors.CanvasBg
                )
            ) {
                Text(
                    text = "Terapkan Kelancaran UI",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun SixGbRamProfileCard(
    snapshot: KernelSnapshot?,
    isBusy: Boolean,
    onApplyProfile: (Boolean) -> Unit
) {
    val swappiness = snapshot?.swappiness ?: 0
    val vfsPressure = snapshot?.vfsCachePressure ?: 100
    val dirtyRatio = snapshot?.dirtyRatio ?: 20
    val zramMb = snapshot?.zramMb ?: 0L
    val zramComp = snapshot?.zramCompActive?.ifBlank { "-" } ?: "-"
    val isActiveSweetSpot = snapshot != null && snapshot.swappiness == 35 && snapshot.vfsCachePressure == 80

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = isActiveSweetSpot,
        highlightBorder = OxiedColors.GoldRoot.copy(alpha = 0.45f),
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = OxiedColors.GoldRoot,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Sweet-Spot Memori Poco M3 (6 GB RAM)",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                OxiedPillBadge(
                    text = if (isActiveSweetSpot) {
                        "AKTIF (35 / 80 / 20)"
                    } else {
                        "$swappiness / $vfsPressure / $dirtyRatio"
                    },
                    color = if (isActiveSweetSpot) OxiedColors.EmeraldOk else OxiedColors.AmberWarn
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                RamMetricTile(
                    label = "swappiness",
                    value = "$swappiness",
                    modifier = Modifier.weight(1f)
                )
                RamMetricTile(
                    label = "vfs_pressure",
                    value = "$vfsPressure",
                    modifier = Modifier.weight(1f)
                )
                RamMetricTile(
                    label = "dirty_ratio",
                    value = "$dirtyRatio%",
                    modifier = Modifier.weight(1f)
                )
                RamMetricTile(
                    label = "zRAM",
                    value = if (zramMb > 0L) "${zramMb}MB $zramComp" else "- MB",
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "Menyetel sweet-spot VM untuk varian 6 GB RAM (swappiness=35, vfs_cache_pressure=80, dirty_ratio=20) agar multitasking lebih awet dan tidak agresif me-reload aplikasi.",
                color = OxiedColors.TextMid,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onApplyProfile(false) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OxiedColors.GoldRoot,
                        contentColor = OxiedColors.CanvasBg
                    )
                ) {
                    Text(
                        text = "Terapkan Profil 6 GB (Instan)",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = { onApplyProfile(true) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, OxiedColors.GoldRoot.copy(alpha = 0.5f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = OxiedColors.GoldRoot
                    )
                ) {
                    Text(
                        text = "Terapkan + Setel zRAM 2 GB LZ4",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun RamMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(OxiedColors.Surface2)
            .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            color = OxiedColors.TextLow,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            color = OxiedColors.TextHigh,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun IoLogQuietCard(
    snapshot: KernelSnapshot?,
    isBusy: Boolean,
    onSetQuiet: (Boolean) -> Unit
) {
    val isQuiet = snapshot?.ioStatsOff == true

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = isQuiet,
        highlightBorder = OxiedColors.EmeraldOk.copy(alpha = 0.4f),
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Storage,
                        contentDescription = null,
                        tint = if (isQuiet) OxiedColors.EmeraldOk else OxiedColors.EmberGlow,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Peredam Overhead I/O & Log Kernel",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                OxiedPillBadge(
                    text = if (isQuiet) "SENYAP (IOSTATS OFF)" else "AKTIF (DEFAULT)",
                    color = if (isQuiet) OxiedColors.EmeraldOk else OxiedColors.AmberWarn
                )
            }

            Text(
                text = "Menonaktifkan queue/iostats dan add_random pada block storage UFS, meredam verbosity kernel.printk, serta membersihkan buffer logcat -c untuk mengurangi overhead I/O latar belakang.",
                color = OxiedColors.TextMid,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { onSetQuiet(true) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = OxiedColors.EmberGlow,
                        contentColor = OxiedColors.CanvasBg
                    )
                ) {
                    Text(
                        text = "Redam Overhead I/O & Log",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = { onSetQuiet(false) },
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, OxiedColors.BorderHairline),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = OxiedColors.TextHigh
                    )
                ) {
                    Text(
                        text = "Pulihkan Default",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun LockedKernelHeroCard(
    rootStatus: RootStatus,
    kernelVersion: String,
    isBusy: Boolean,
    onProbeRoot: () -> Unit
) {
    val badgeText = when (rootStatus) {
        RootStatus.DENIED_OR_PENDING -> "ROOT DITOLAK"
        RootStatus.NOT_AVAILABLE -> "NON-ROOT"
        RootStatus.GRANTED -> "ROOT AKTIF"
    }
    val badgeColor = when (rootStatus) {
        RootStatus.DENIED_OR_PENDING -> OxiedColors.DangerRed
        RootStatus.NOT_AVAILABLE -> OxiedColors.AmberWarn
        RootStatus.GRANTED -> OxiedColors.GoldRoot
    }

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = OxiedColors.GoldRoot.copy(alpha = 0.4f),
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(OxiedColors.GoldRoot.copy(alpha = 0.14f))
                            .border(
                                1.dp,
                                OxiedColors.GoldRoot.copy(alpha = 0.35f),
                                RoundedCornerShape(10.dp)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = OxiedColors.GoldRoot,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Mode Kernel Terkunci",
                            color = OxiedColors.TextHigh,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Butuh Root uid=0",
                            color = OxiedColors.GoldRoot,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                OxiedPillBadge(text = badgeText, color = badgeColor)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "KERNEL TERDETEKSI (READ-ONLY)",
                    color = OxiedColors.TextLow,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = kernelVersion.ifBlank { "Membaca informasi kernel..." },
                    color = OxiedColors.Titanium,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = "Berikan izin root via Magisk atau KernelSU untuk membuka kontrol CPU & Termal, Smart Charge Limiter 80% & Deep Doze, zRAM/UFS/VM Tuning, serta Jaringan TCP.",
                color = OxiedColors.TextMid,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )

            Button(
                onClick = onProbeRoot,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = OxiedColors.GoldRoot,
                    contentColor = OxiedColors.CanvasBg
                )
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = OxiedColors.CanvasBg
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = "Cek / Izinkan Akses Root (su)",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun DimmedPreviewCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    description: String
) {
    OxiedCard(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(0.55f),
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = OxiedColors.TextMid,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        color = OxiedColors.TextHigh,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = "Terkunci",
                        tint = OxiedColors.TextLow,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = subtitle,
                    color = OxiedColors.CyanPulse,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = description,
                    color = OxiedColors.TextMid,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
        }
    }
}

@Composable
private fun TelemetryBentoCard(
    snapshot: KernelSnapshot?,
    isLoading: Boolean,
    onRefresh: () -> Unit
) {
    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = true,
        highlightBorder = OxiedColors.BorderCyan,
        contentPadding = PaddingValues(16.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Memory,
                        contentDescription = null,
                        tint = OxiedColors.GoldRoot,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Telemetri Kernel & SoC",
                        color = OxiedColors.TextHigh,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OxiedPillBadge(
                        text = snapshot?.kernelVersion?.take(24)?.ifBlank { "Linux" } ?: "Memuat...",
                        color = OxiedColors.CyanPulse
                    )
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.size(30.dp)
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = OxiedColors.CyanPulse
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Segarkan telemetri",
                                tint = OxiedColors.TextMid,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ClusterTelemetryTile(
                    title = "Little (cpu0-3)",
                    freqText = formatFreqPair(snapshot?.cpu0CurMhz ?: 0, snapshot?.cpu0MaxMhz ?: 0),
                    govText = snapshot?.cpu0Gov?.ifBlank { "-" } ?: "-",
                    accentColor = OxiedColors.CyanPulse,
                    modifier = Modifier.weight(1f)
                )
                ClusterTelemetryTile(
                    title = "Big (cpu4-7)",
                    freqText = formatFreqPair(snapshot?.cpu4CurMhz ?: 0, snapshot?.cpu4MaxMhz ?: 0),
                    govText = snapshot?.cpu4Gov?.ifBlank { "-" } ?: "-",
                    accentColor = OxiedColors.EmberGlow,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(OxiedColors.Surface2)
                    .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Adreno 610 GPU",
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if ((snapshot?.gpuCurMhz ?: 0) > 0) "${snapshot?.gpuCurMhz} MHz" else "- MHz",
                        color = OxiedColors.TextHigh,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
                OxiedPillBadge(
                    text = snapshot?.gpuGov?.ifBlank { "-" } ?: "-",
                    color = OxiedColors.GoldRoot
                )
            }
        }
    }
}

private fun formatFreqPair(curMhz: Int, maxMhz: Int): String {
    return when {
        curMhz > 0 && maxMhz > 0 -> "$curMhz / $maxMhz MHz"
        curMhz > 0 -> "$curMhz MHz"
        maxMhz > 0 -> "Max $maxMhz MHz"
        else -> "- MHz"
    }
}

@Composable
private fun ClusterTelemetryTile(
    title: String,
    freqText: String,
    govText: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(OxiedColors.Surface2)
            .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = title,
            color = OxiedColors.TextMid,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = freqText,
            color = OxiedColors.TextHigh,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            style = TextStyle(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        OxiedPillBadge(
            text = govText,
            color = accentColor
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GovernorSelectorGroup(
    label: String,
    activeGov: String,
    availableGovs: List<String>,
    enabled: Boolean,
    onSelect: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = OxiedColors.TextMid,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            if (activeGov.isNotBlank()) {
                Text(
                    text = activeGov,
                    color = OxiedColors.GoldRoot,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                )
            }
        }

        if (availableGovs.isEmpty()) {
            Text(
                text = "Governor tidak terdeteksi",
                color = OxiedColors.TextLow,
                fontSize = 11.sp
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                availableGovs.forEach { gov ->
                    SelectableChipPill(
                        text = gov,
                        selected = gov == activeGov,
                        accentColor = OxiedColors.GoldRoot,
                        enabled = enabled,
                        onClick = { onSelect(gov) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectableChipPill(
    text: String,
    selected: Boolean,
    accentColor: Color,
    enabled: Boolean,
    fillWidth: Boolean = false,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    val bgColor = if (selected) accentColor.copy(alpha = 0.18f) else OxiedColors.Surface2
    val borderColor = if (selected) accentColor.copy(alpha = 0.65f) else OxiedColors.BorderHairline
    val textColor = if (selected) accentColor else OxiedColors.TextMid

    Box(
        modifier = (if (fillWidth) Modifier.fillMaxWidth() else Modifier)
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EphemeralSafetyFooter() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(OxiedColors.Surface1)
            .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Security,
            contentDescription = null,
            tint = OxiedColors.EmeraldOk,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = "Keamanan Ephemeral: perubahan governor, VM/zRAM, I/O scheduler, dan parameter TCP bersifat sementara (kembali ke bawaan pabrik saat reboot). Layanan Power Guard otomatis memulihkan charging normal saat dihentikan.",
            color = OxiedColors.TextLow,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
    }
}

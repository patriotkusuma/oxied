package com.oxied.app.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.oxied.app.nativebridge.OxiedNative
import com.oxied.app.overlay.OxiedGameOverlayService
import com.oxied.app.root.RootBridge
import com.oxied.app.root.RootStatus
import com.oxied.app.shizuku.ShizukuBridge
import com.oxied.app.shizuku.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale

private const val PREFS_NAME = "oxied_game_mode_prefs"
private const val KEY_AUTO_DND = "auto_dnd"
private const val KEY_AUTO_SHIELD = "auto_shield"
private const val KEY_LOCK_BRIGHTNESS = "lock_brightness"
private const val KEY_MANUAL_PACKAGES = "manual_game_packages"
private const val KEY_SHIZUKU_FORCE_STOP = "shizuku_force_stop_bg"
private const val KEY_SHIZUKU_FIXED_PERF = "shizuku_fixed_perf"
private const val KEY_ROOT_BYPASS_CHARGING = "root_bypass_charging"

private data class GameMetricsUi(
    val memUsedMb: Long = 0L,
    val memTotalMb: Long = 0L,
    val batteryPct: Int = 0,
    val batteryTempC: Float = 0f
)

private data class GameAppUi(
    val packageName: String,
    val label: String,
    val isDetectedGame: Boolean,
    val isManual: Boolean,
    val icon: ImageBitmap?
)

@Composable
fun GameModeTab(
    vpnRunning: Boolean,
    onEnsureVpnActive: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    val notificationManager = remember {
        context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    }

    val shizukuStatus by ShizukuBridge.status.collectAsState()
    val rootStatus by RootBridge.status.collectAsState()
    val rootGranted = rootStatus == RootStatus.GRANTED
    val shizukuReady = shizukuStatus == ShizukuStatus.READY
    val turboReady = rootGranted || shizukuReady

    var metrics by remember { mutableStateOf(readGameMetrics(context)) }
    var hasDndAccess by remember {
        mutableStateOf(notificationManager?.isNotificationPolicyAccessGranted == true)
    }
    var canWriteSettings by remember {
        mutableStateOf(Settings.System.canWrite(context))
    }
    var canDrawOverlays by remember {
        mutableStateOf(OxiedGameOverlayService.canDrawOverlays(context))
    }
    val overlayRunning by OxiedGameOverlayService.isRunning.collectAsState()
    var autoOverlay by remember {
        mutableStateOf(OxiedGameOverlayService.isAutoOverlayEnabled(context))
    }
    var showFpsPill by remember {
        mutableStateOf(OxiedGameOverlayService.isFpsPillEnabled(context))
    }

    var forceStopBg by remember { mutableStateOf(prefs.getBoolean(KEY_SHIZUKU_FORCE_STOP, true)) }
    var fixedPerfMode by remember { mutableStateOf(prefs.getBoolean(KEY_SHIZUKU_FIXED_PERF, false)) }
    var bypassChargingOnPlay by remember {
        mutableStateOf(prefs.getBoolean(KEY_ROOT_BYPASS_CHARGING, false))
    }
    var autoDnd by remember { mutableStateOf(prefs.getBoolean(KEY_AUTO_DND, false)) }
    var autoShield by remember { mutableStateOf(prefs.getBoolean(KEY_AUTO_SHIELD, true)) }
    var lockBrightness by remember { mutableStateOf(prefs.getBoolean(KEY_LOCK_BRIGHTNESS, false)) }
    var manualPackages by remember {
        mutableStateOf(prefs.getStringSet(KEY_MANUAL_PACKAGES, emptySet())?.toSet() ?: emptySet())
    }

    var detectedGames by remember { mutableStateOf<List<GameAppUi>>(emptyList()) }
    var allUserApps by remember { mutableStateOf<List<GameAppUi>>(emptyList()) }
    var isLoadingApps by remember { mutableStateOf(true) }
    var showAddDialog by remember { mutableStateOf(false) }

    var isBoosting by remember { mutableStateOf(false) }
    var launchingPkg by remember { mutableStateOf<String?>(null) }
    var boostFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasDndAccess = notificationManager?.isNotificationPolicyAccessGranted == true
                canWriteSettings = Settings.System.canWrite(context)
                canDrawOverlays = OxiedGameOverlayService.canDrawOverlays(context)
                ShizukuBridge.refreshStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            metrics = withContext(Dispatchers.IO) { readGameMetrics(context) }
            delay(2000L)
        }
    }

    LaunchedEffect(manualPackages) {
        isLoadingApps = true
        val loaded = withContext(Dispatchers.IO) {
            loadAppsForGameMode(context, manualPackages)
        }
        detectedGames = loaded.first
        allUserApps = loaded.second
        isLoadingApps = false
    }

    val memFraction = if (metrics.memTotalMb > 0L) {
        (metrics.memUsedMb.toFloat() / metrics.memTotalMb.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val memAccent = when {
        memFraction >= 0.85f -> OxiedColors.DangerRed
        memFraction >= 0.72f -> OxiedColors.AmberWarn
        else -> OxiedColors.EmberGlow
    }

    val tempAccent = when {
        metrics.batteryTempC >= 42f -> OxiedColors.DangerRed
        metrics.batteryTempC >= 37f -> OxiedColors.AmberWarn
        else -> OxiedColors.EmeraldOk
    }
    val thermalStatus = when {
        metrics.batteryTempC >= 42f -> "Suhu Tinggi"
        metrics.batteryTempC >= 37f -> "Hangat"
        else -> "Suhu Stabil"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 20.dp)
    ) {
        // 1. Top 2-Column Bento Gauges
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OxiedRadialGaugeTile(
                    title = "RAM Terpakai",
                    valueText = "${metrics.memUsedMb} / ${metrics.memTotalMb} MB",
                    subText = "Tersedia ${(metrics.memTotalMb - metrics.memUsedMb).coerceAtLeast(0L)} MB",
                    fraction = memFraction,
                    accentColor = memAccent,
                    modifier = Modifier.weight(1f)
                )
                OxiedRadialGaugeTile(
                    title = "Termal & Baterai",
                    valueText = String.format(
                        Locale.getDefault(),
                        "%.1f°C • %d%%",
                        metrics.batteryTempC,
                        metrics.batteryPct
                    ),
                    subText = thermalStatus,
                    fraction = (metrics.batteryPct / 100f).coerceIn(0f, 1f),
                    accentColor = tempAccent,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 2. Root / Shizuku Turbo Boost Card
        item {
            val (turboBadgeText, turboBadgeColor) = when {
                rootGranted -> "ROOT AKTIF (uid=0)" to OxiedColors.GoldRoot
                shizukuReady -> "SHIZUKU AKTIF (uid=2000)" to OxiedColors.CyanPulse
                else -> "TURBO TERKUNCI" to OxiedColors.TextLow
            }
            val turboAccent = if (rootGranted) OxiedColors.GoldRoot else OxiedColors.CyanPulse
            OxiedCard(
                modifier = Modifier.fillMaxWidth(),
                highlighted = turboReady,
                highlightBorder = if (rootGranted) OxiedColors.GoldRoot.copy(alpha = 0.55f) else OxiedColors.BorderCyan,
                contentPadding = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Turbo Game Booster",
                                color = OxiedColors.TextHigh,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = when {
                                    rootGranted -> "Eksekusi langsung akses Root (uid=0)"
                                    shizukuReady -> "Eksekusi shell Shizuku (uid=2000) tanpa root"
                                    else -> "Butuh Root (uid=0) atau Shizuku (uid=2000)"
                                },
                                color = OxiedColors.TextMid,
                                fontSize = 11.sp
                            )
                        }
                        OxiedPillBadge(
                            text = turboBadgeText,
                            color = turboBadgeColor
                        )
                    }

                    HorizontalDivider(color = OxiedColors.BorderHairline)

                    ProtectionToggleRow(
                        icon = Icons.Rounded.CleaningServices,
                        title = "Sapu App Latar (am force-stop)",
                        subtitle = "Hentikan aplikasi latar non-esensial sebelum game diluncurkan",
                        checked = forceStopBg,
                        accentColor = OxiedColors.CyanPulse,
                        onToggle = { target ->
                            forceStopBg = target
                            prefs.edit().putBoolean(KEY_SHIZUKU_FORCE_STOP, target).apply()
                        }
                    )

                    ProtectionToggleRow(
                        icon = Icons.Rounded.Speed,
                        title = "Fixed Performance Mode",
                        subtitle = "Kunci governor performa sistem saat bermain (cmd power)",
                        checked = fixedPerfMode,
                        accentColor = OxiedColors.EmberGlow,
                        onToggle = { target ->
                            fixedPerfMode = target
                            prefs.edit().putBoolean(KEY_SHIZUKU_FIXED_PERF, target).apply()
                        }
                    )

                    ProtectionToggleRow(
                        icon = Icons.Rounded.BatteryChargingFull,
                        title = "Bypass Charging Saat Main (Root)",
                        subtitle = if (rootGranted) {
                            "Hentikan pengisian daya saat game diluncurkan agar suhu baterai stabil"
                        } else {
                            "Membutuhkan akses Root (uid=0)"
                        },
                        checked = bypassChargingOnPlay && rootGranted,
                        enabled = rootGranted,
                        accentColor = OxiedColors.GoldRoot,
                        onToggle = { target ->
                            if (rootGranted) {
                                bypassChargingOnPlay = target
                                prefs.edit().putBoolean(KEY_ROOT_BYPASS_CHARGING, target).apply()
                            }
                        }
                    )

                    Button(
                        onClick = {
                            scope.launch {
                                isBoosting = true
                                boostFeedback = null
                                val result = ShizukuBridge.boostForGame(
                                    context = context,
                                    targetGamePkg = "",
                                    enablePerfMode = false
                                )
                                result.onSuccess { report ->
                                    val msg = "Selesai: ${report.stoppedCount} app latar dihentikan (+${report.freedRamMb} MB RAM)"
                                    boostFeedback = msg to false
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    metrics = withContext(Dispatchers.IO) { readGameMetrics(context) }
                                }.onFailure { err ->
                                    val msg = err.message ?: "Boost gagal dijalankan"
                                    boostFeedback = msg to true
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                                isBoosting = false
                            }
                        },
                        enabled = turboReady && !isBoosting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = turboAccent,
                            contentColor = Color(0xFF07080C),
                            disabledContainerColor = OxiedColors.Surface2,
                            disabledContentColor = OxiedColors.TextLow
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isBoosting) {
                            CircularProgressIndicator(
                                color = Color(0xFF07080C),
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Membersihkan RAM...",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Boost RAM Sekarang",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    if (!turboReady) {
                        Text(
                            text = "Aktifkan akses Root (su) atau Shizuku di tab Shield untuk fitur Turbo Boost.",
                            color = OxiedColors.AmberWarn,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    boostFeedback?.let { (msg, isError) ->
                        val color = if (isError) OxiedColors.DangerRed else OxiedColors.EmeraldOk
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(color.copy(alpha = 0.14f))
                                .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = msg,
                                color = color,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }

        // 2b. Game Sidebar & Floating FPS HUD Card (Batch 14)
        item {
            OxiedCard(
                modifier = Modifier.fillMaxWidth(),
                highlighted = overlayRunning,
                highlightBorder = OxiedColors.BorderGlow,
                contentPadding = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Game Sidebar & FPS HUD",
                                color = OxiedColors.TextHigh,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = "Bilah geser minimalis & FPS counter di atas game",
                                color = OxiedColors.TextMid,
                                fontSize = 11.sp
                            )
                        }
                        OxiedPillBadge(
                            text = when {
                                overlayRunning -> "HUD AKTIF"
                                canDrawOverlays -> "SIAP"
                                else -> "BUTUH IZIN"
                            },
                            color = when {
                                overlayRunning -> OxiedColors.EmeraldOk
                                canDrawOverlays -> OxiedColors.CyanPulse
                                else -> OxiedColors.AmberWarn
                            }
                        )
                    }

                    HorizontalDivider(color = OxiedColors.BorderHairline)

                    ProtectionToggleRow(
                        icon = Icons.Rounded.Layers,
                        title = "Buka Sidebar Otomatis Saat Main",
                        subtitle = if (canDrawOverlays) {
                            "Munculkan bilah geser tepi kiri & FPS saat game diluncurkan"
                        } else {
                            "Memerlukan izin 'Tampilkan di atas aplikasi lain'"
                        },
                        checked = autoOverlay && canDrawOverlays,
                        accentColor = OxiedColors.EmberGlow,
                        onToggle = { target ->
                            if (!canDrawOverlays) {
                                openOverlaySettings(context)
                            } else {
                                autoOverlay = target
                                OxiedGameOverlayService.setAutoOverlayEnabled(context, target)
                            }
                        }
                    )

                    ProtectionToggleRow(
                        icon = Icons.Rounded.Speed,
                        title = "Floating FPS & Telemetry Pill",
                        subtitle = if (rootGranted) {
                            "Tampilkan kapsul FPS (DRM/SurfaceFlinger), suhu & RAM yang bisa digeser"
                        } else {
                            "Tampilkan kapsul suhu & RAM di atas game (FPS akurat butuh Root)"
                        },
                        checked = showFpsPill,
                        accentColor = OxiedColors.EmeraldOk,
                        onToggle = { target ->
                            showFpsPill = target
                            OxiedGameOverlayService.setFpsPillEnabled(context, target)
                            if (overlayRunning) {
                                OxiedGameOverlayService.startOverlay(context)
                            }
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (!canDrawOverlays) {
                                    openOverlaySettings(context)
                                } else {
                                    OxiedGameOverlayService.startOverlay(context, openSidebarNow = true)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = OxiedColors.EmberCore,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = if (canDrawOverlays) "Buka Sidebar" else "Izinkan Overlay",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (overlayRunning) {
                            OutlinedButton(
                                onClick = { OxiedGameOverlayService.stopOverlay(context) },
                                border = BorderStroke(1.dp, OxiedColors.BorderHairline),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    text = "Matikan",
                                    color = OxiedColors.TextMid,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Proteksi Non-Root Card
        item {
            OxiedCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(16.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Proteksi Non-Root",
                                color = OxiedColors.TextHigh,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                            Text(
                                text = "Diterapkan otomatis saat tekan Mainkan",
                                color = OxiedColors.TextMid,
                                fontSize = 11.sp
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.SportsEsports,
                            contentDescription = null,
                            tint = OxiedColors.EmberGlow
                        )
                    }

                    HorizontalDivider(color = OxiedColors.BorderHairline)

                    ProtectionToggleRow(
                        icon = Icons.Rounded.DoNotDisturbOn,
                        title = "Auto DND",
                        subtitle = if (hasDndAccess) {
                            "Senyapkan notifikasi & panggilan saat bermain"
                        } else {
                            "Perlu izin Jangan Ganggu — ketuk untuk buka Pengaturan"
                        },
                        checked = autoDnd && hasDndAccess,
                        accentColor = OxiedColors.EmberCore,
                        onToggle = { target ->
                            if (!hasDndAccess) {
                                openDndAccessSettings(context)
                            } else {
                                autoDnd = target
                                prefs.edit().putBoolean(KEY_AUTO_DND, target).apply()
                            }
                        }
                    )

                    ProtectionToggleRow(
                        icon = Icons.Rounded.Shield,
                        title = "Auto Oxied Shield",
                        subtitle = if (vpnRunning) {
                            "DNS Ad-Blocker aktif — iklan & pelacak diblokir"
                        } else {
                            "Aktifkan DNS Ad-Blocker otomatis sebelum game berjalan"
                        },
                        checked = autoShield,
                        accentColor = OxiedColors.EmeraldOk,
                        onToggle = { target ->
                            autoShield = target
                            prefs.edit().putBoolean(KEY_AUTO_SHIELD, target).apply()
                        }
                    )

                    ProtectionToggleRow(
                        icon = Icons.Rounded.BrightnessHigh,
                        title = "Kunci Kecerahan",
                        subtitle = if (canWriteSettings) {
                            "Matikan kecerahan otomatis agar layar tidak redup mendadak"
                        } else {
                            "Perlu izin Ubah Pengaturan Sistem — ketuk untuk buka Pengaturan"
                        },
                        checked = lockBrightness && canWriteSettings,
                        accentColor = OxiedColors.AmberWarn,
                        onToggle = { target ->
                            if (!canWriteSettings) {
                                openWriteSettings(context)
                            } else {
                                lockBrightness = target
                                prefs.edit().putBoolean(KEY_LOCK_BRIGHTNESS, target).apply()
                            }
                        }
                    )

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val perfReset = if (turboReady) {
                                    ShizukuBridge.setFixedPerformanceMode(context, false).getOrDefault(false)
                                } else {
                                    false
                                }
                                val chargingRestored = if (rootGranted) {
                                    RootBridge.setChargingEnabled(true).isSuccess
                                } else {
                                    false
                                }
                                if (overlayRunning) {
                                    OxiedGameOverlayService.stopOverlay(context)
                                }
                                restoreNormalMode(context, notificationManager, perfReset, chargingRestored)
                            }
                        },
                        border = BorderStroke(1.dp, OxiedColors.BorderHairline),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = null,
                            tint = OxiedColors.TextHigh,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Pulihkan Mode Normal",
                            color = OxiedColors.TextHigh,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 4. Game Library Header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Daftar Game (${detectedGames.size})",
                        color = OxiedColors.TextHigh,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                    Text(
                        text = "Deteksi otomatis + aplikasi pilihan Anda",
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(OxiedColors.EmberCore.copy(alpha = 0.16f))
                        .border(1.dp, OxiedColors.BorderGlow, RoundedCornerShape(12.dp))
                        .clickable { showAddDialog = true }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = OxiedColors.EmberGlow,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Tambah App",
                        color = OxiedColors.EmberGlow,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // 5. Game Library Cards
        if (isLoadingApps) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = OxiedColors.EmberCore,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        } else if (detectedGames.isEmpty()) {
            item {
                OxiedCard(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(22.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SportsEsports,
                            contentDescription = null,
                            tint = OxiedColors.TextLow,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = "Belum ada game terdeteksi",
                            color = OxiedColors.TextHigh,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Ketuk \"Tambah App\" untuk menambahkan game atau aplikasi secara manual.",
                            color = OxiedColors.TextMid,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        } else {
            items(detectedGames, key = { it.packageName }) { game ->
                GameLibraryCard(
                    game = game,
                    isLaunching = launchingPkg == game.packageName,
                    anyLaunching = launchingPkg != null,
                    onPlay = {
                        scope.launch {
                            launchingPkg = game.packageName
                            if (turboReady) {
                                if (forceStopBg) {
                                    ShizukuBridge.boostForGame(
                                        context = context,
                                        targetGamePkg = game.packageName,
                                        enablePerfMode = fixedPerfMode
                                    ).onSuccess { report ->
                                        boostFeedback = "Turbo aktif: ${report.stoppedCount} app dihentikan (+${report.freedRamMb} MB)" to false
                                    }
                                } else if (fixedPerfMode) {
                                    ShizukuBridge.setFixedPerformanceMode(context, true)
                                }
                            }
                            if (rootGranted && bypassChargingOnPlay) {
                                RootBridge.setChargingEnabled(false)
                            }
                            if (autoOverlay && canDrawOverlays) {
                                OxiedGameOverlayService.startOverlay(context)
                            }
                            launchGameWithProtections(
                                context = context,
                                packageName = game.packageName,
                                applyDnd = autoDnd && hasDndAccess,
                                applyShield = autoShield,
                                applyBrightnessLock = lockBrightness && canWriteSettings,
                                vpnRunning = vpnRunning,
                                notificationManager = notificationManager,
                                onEnsureVpnActive = onEnsureVpnActive
                            )
                            launchingPkg = null
                        }
                    },
                    onRemoveManual = if (game.isManual && !game.isDetectedGame) {
                        {
                            val updated = manualPackages.toMutableSet().apply { remove(game.packageName) }
                            manualPackages = updated
                            prefs.edit().putStringSet(KEY_MANUAL_PACKAGES, updated).apply()
                        }
                    } else null
                )
            }
        }
    }

    if (showAddDialog) {
        AddManualAppDialog(
            allUserApps = allUserApps,
            manualPackages = manualPackages,
            onTogglePackage = { pkgName ->
                val updated = manualPackages.toMutableSet()
                if (updated.contains(pkgName)) {
                    updated.remove(pkgName)
                } else {
                    updated.add(pkgName)
                }
                manualPackages = updated
                prefs.edit().putStringSet(KEY_MANUAL_PACKAGES, updated).apply()
            },
            onDismiss = { showAddDialog = false }
        )
    }
}

@Composable
private fun ProtectionToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    accentColor: Color,
    enabled: Boolean = true,
    onToggle: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled) { onToggle(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    if (checked && enabled) accentColor.copy(alpha = 0.16f) else OxiedColors.Surface2
                )
                .border(
                    1.dp,
                    if (checked && enabled) accentColor.copy(alpha = 0.35f) else OxiedColors.BorderHairline,
                    RoundedCornerShape(10.dp)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (checked && enabled) accentColor else OxiedColors.TextMid,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = if (enabled) OxiedColors.TextHigh else OxiedColors.TextMid,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp
            )
            Text(
                text = subtitle,
                color = if (enabled) OxiedColors.TextMid else OxiedColors.TextLow,
                fontSize = 11.sp,
                lineHeight = 14.sp
            )
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = OxiedColors.TextHigh,
                checkedTrackColor = accentColor,
                uncheckedThumbColor = OxiedColors.TextMid,
                uncheckedTrackColor = OxiedColors.Surface2,
                uncheckedBorderColor = OxiedColors.BorderHairline
            )
        )
    }
}

@Composable
private fun GameLibraryCard(
    game: GameAppUi,
    isLaunching: Boolean,
    anyLaunching: Boolean,
    onPlay: () -> Unit,
    onRemoveManual: (() -> Unit)?
) {
    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val iconShape = RoundedCornerShape(12.dp)
            if (game.icon != null) {
                Image(
                    bitmap = game.icon,
                    contentDescription = game.label,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(iconShape)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(iconShape)
                        .background(OxiedColors.Surface2)
                        .border(1.dp, OxiedColors.BorderHairline, iconShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SportsEsports,
                        contentDescription = null,
                        tint = OxiedColors.TextLow,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = game.label,
                    color = OxiedColors.TextHigh,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OxiedPillBadge(
                        text = if (game.isDetectedGame) "GAME" else "MANUAL",
                        color = if (game.isDetectedGame) OxiedColors.EmberGlow else OxiedColors.CyanPulse
                    )
                    Text(
                        text = game.packageName,
                        color = OxiedColors.TextLow,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (onRemoveManual != null) {
                IconButton(
                    onClick = onRemoveManual,
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Hapus",
                        tint = OxiedColors.TextMid,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            val pillShape = RoundedCornerShape(50)
            Row(
                modifier = Modifier
                    .clip(pillShape)
                    .background(
                        brush = Brush.horizontalGradient(
                            colors = listOf(OxiedColors.EmberCore, OxiedColors.EmberGlow)
                        ),
                        shape = pillShape
                    )
                    .clickable(enabled = !anyLaunching, onClick = onPlay)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isLaunching) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(15.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = if (isLaunching) "Siap..." else "Mainkan",
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun AddManualAppDialog(
    allUserApps: List<GameAppUi>,
    manualPackages: Set<String>,
    onTogglePackage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(allUserApps, query) {
        if (query.isBlank()) allUserApps
        else {
            val q = query.trim().lowercase()
            allUserApps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = OxiedColors.Surface1,
        title = {
            Text(
                text = "Tambah Game / Aplikasi",
                color = OxiedColors.TextHigh,
                fontWeight = FontWeight.Bold,
                fontSize = 16.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OxiedSearchBar(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = "Cari aplikasi..."
                )
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(filtered, key = { it.packageName }) { app ->
                        val isAdded = app.isDetectedGame || manualPackages.contains(app.packageName)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !app.isDetectedGame) {
                                    onTogglePackage(app.packageName)
                                }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (app.icon != null) {
                                Image(
                                    bitmap = app.icon,
                                    contentDescription = app.label,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = app.label,
                                    color = OxiedColors.TextHigh,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (app.isDetectedGame) "Terdeteksi otomatis" else app.packageName,
                                    color = OxiedColors.TextLow,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Checkbox(
                                checked = isAdded,
                                enabled = !app.isDetectedGame,
                                onCheckedChange = {
                                    if (!app.isDetectedGame) onTogglePackage(app.packageName)
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = OxiedColors.EmberCore,
                                    uncheckedColor = OxiedColors.BorderHairline,
                                    checkmarkColor = Color.White
                                )
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Selesai", color = OxiedColors.EmberGlow, fontWeight = FontWeight.Bold)
            }
        }
    )
}

private fun readGameMetrics(context: Context): GameMetricsUi {
    val memJson = try {
        JSONObject(OxiedNative.getSystemMetrics())
    } catch (_: Exception) {
        JSONObject()
    }
    val memTotalMb = memJson.optLong("mem_total_kb", 0L) / 1024L
    val memUsedMb = memJson.optLong("mem_used_kb", 0L) / 1024L

    val batIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: 0
    val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val pct = if (scale > 0 && level >= 0) ((level * 100f) / scale).toInt() else 0
    val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0

    return GameMetricsUi(
        memUsedMb = memUsedMb,
        memTotalMb = memTotalMb,
        batteryPct = pct,
        batteryTempC = tempTenths / 10f
    )
}

@Suppress("DEPRECATION")
private fun loadAppsForGameMode(
    context: Context,
    manualPackages: Set<String>
): Pair<List<GameAppUi>, List<GameAppUi>> {
    val pm = context.packageManager
    val packages = pm.getInstalledApplications(PackageManager.GET_META_DATA)
    val games = mutableListOf<GameAppUi>()
    val allUser = mutableListOf<GameAppUi>()

    for (info in packages) {
        if (info.packageName == context.packageName) continue
        if (pm.getLaunchIntentForPackage(info.packageName) == null) continue

        val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val isGame = info.category == ApplicationInfo.CATEGORY_GAME
        val isManual = manualPackages.contains(info.packageName)

        if (isSystem && !isGame && !isManual) continue

        val label = try {
            info.loadLabel(pm).toString()
        } catch (_: Exception) {
            info.packageName
        }
        val icon = try {
            info.loadIcon(pm).toBitmap(96, 96).asImageBitmap()
        } catch (_: Exception) {
            null
        }

        val item = GameAppUi(
            packageName = info.packageName,
            label = label,
            isDetectedGame = isGame,
            isManual = isManual,
            icon = icon
        )
        if (isGame || isManual) {
            games.add(item)
        }
        if (!isSystem) {
            allUser.add(item)
        }
    }

    games.sortBy { it.label.lowercase() }
    allUser.sortBy { it.label.lowercase() }
    return games to allUser
}

private fun openDndAccessSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "Tidak dapat membuka pengaturan Jangan Ganggu", Toast.LENGTH_SHORT).show()
    }
}

private fun openWriteSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "Tidak dapat membuka pengaturan Ubah Sistem", Toast.LENGTH_SHORT).show()
    }
}

private fun openOverlaySettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "Tidak dapat membuka izin Tampilkan di atas aplikasi lain", Toast.LENGTH_SHORT).show()
    }
}

private fun launchGameWithProtections(
    context: Context,
    packageName: String,
    applyDnd: Boolean,
    applyShield: Boolean,
    applyBrightnessLock: Boolean,
    vpnRunning: Boolean,
    notificationManager: NotificationManager?,
    onEnsureVpnActive: () -> Unit
) {
    if (applyDnd && notificationManager?.isNotificationPolicyAccessGranted == true) {
        try {
            notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        } catch (_: Exception) {
        }
    }

    if (applyBrightnessLock && Settings.System.canWrite(context)) {
        try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
        } catch (_: Exception) {
        }
    }

    if (applyShield && !vpnRunning) {
        onEnsureVpnActive()
    }

    val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
    if (launchIntent != null) {
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
    } else {
        Toast.makeText(context, "Gagal membuka aplikasi $packageName", Toast.LENGTH_SHORT).show()
    }
}

private fun restoreNormalMode(
    context: Context,
    notificationManager: NotificationManager?,
    perfModeReset: Boolean,
    chargingRestored: Boolean = false
) {
    var restoredAny = perfModeReset || chargingRestored
    if (notificationManager?.isNotificationPolicyAccessGranted == true) {
        try {
            notificationManager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            restoredAny = true
        } catch (_: Exception) {
        }
    }
    if (Settings.System.canWrite(context)) {
        try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            )
            restoredAny = true
        } catch (_: Exception) {
        }
    }
    val msg = when {
        chargingRestored && perfModeReset -> "Mode Normal dipulihkan (charging, performa, DND, & kecerahan)"
        chargingRestored -> "Mode Normal dipulihkan (charging normal, DND, & kecerahan)"
        perfModeReset -> "Mode Normal dipulihkan (DND, kecerahan, & performa)"
        restoredAny -> "Mode Normal dipulihkan (DND & kecerahan otomatis)"
        else -> "Mode Game dinonaktifkan"
    }
    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

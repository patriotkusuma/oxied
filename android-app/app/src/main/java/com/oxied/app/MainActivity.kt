package com.oxied.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.net.VpnService
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import android.util.LruCache
import android.webkit.MimeTypeMap
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.oxied.app.nativebridge.OxiedNative
import com.oxied.app.root.OxiedPowerGuardService
import com.oxied.app.root.PrivilegeTier
import com.oxied.app.root.RootBridge
import com.oxied.app.root.RootStatus
import com.oxied.app.shizuku.ShizukuBridge
import com.oxied.app.shizuku.ShizukuStatus
import com.oxied.app.ui.AppManagerTab
import com.oxied.app.ui.GameModeTab
import com.oxied.app.ui.KernelTweakerTab
import com.oxied.app.ui.OxiedCard
import com.oxied.app.ui.OxiedColors
import com.oxied.app.ui.OxiedFloatingNavBar
import com.oxied.app.ui.OxiedHeroOrb
import com.oxied.app.ui.OxiedPillBadge
import com.oxied.app.ui.OxiedRadialGaugeTile
import com.oxied.app.ui.OxiedSegmentedTabs
import com.oxied.app.ui.OxiedTopBar
import com.oxied.app.vpn.BlockedLogEntry
import com.oxied.app.vpn.OxiedDnsVpnService
import com.oxied.app.vpn.OxiedRulesStore
import com.oxied.app.vpn.OxiedVpnState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ScanItemUi(
    val path: String,
    val name: String,
    val sizeBytes: Long,
    val category: String,
    val selected: Boolean = false
)

data class MetricsUi(
    val memUsedMb: Long = 0,
    val memTotalMb: Long = 0,
    val storageUsedGb: Float = 0f,
    val storageTotalGb: Float = 0f,
    val batteryPct: Int = 0,
    val batteryTempC: Float = 0f
)

class MainActivity : ComponentActivity() {

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startVpnService()
        }
    }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OxiedRulesStore.syncToNative(this)
        OxiedVpnState.initBlockedCount(this)
        ShizukuBridge.registerListeners(this)

        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = OxiedColors.CanvasBg,
                    surface = OxiedColors.Surface1,
                    primary = OxiedColors.EmberCore,
                    onPrimary = OxiedColors.TextHigh,
                    onBackground = OxiedColors.TextHigh,
                    onSurface = OxiedColors.TextHigh
                )
            ) {
                OxiedScreen(
                    onToggleVpn = { currentlyRunning ->
                        if (currentlyRunning) {
                            val stopIntent = Intent(this, OxiedDnsVpnService::class.java).apply {
                                action = OxiedDnsVpnService.ACTION_STOP
                            }
                            startService(stopIntent)
                        } else {
                            val prep = VpnService.prepare(this)
                            if (prep != null) {
                                vpnPermissionLauncher.launch(prep)
                            } else {
                                startVpnService()
                            }
                        }
                    },
                    onEnsureStoragePermission = { ensureStoragePermission() },
                    readDeviceMetrics = { readMetrics() }
                )
            }
        }
    }

    override fun onDestroy() {
        ShizukuBridge.unregisterListeners()
        super.onDestroy()
    }

    private fun startVpnService() {
        val intent = Intent(this, OxiedDnsVpnService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun ensureStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                true
            } else {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
                false
            }
        } else {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                storagePermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                )
            }
            granted
        }
    }

    private fun readMetrics(): MetricsUi {
        val memJson = try {
            JSONObject(OxiedNative.getSystemMetrics())
        } catch (_: Exception) {
            JSONObject()
        }
        val memTotalMb = memJson.optLong("mem_total_kb", 0L) / 1024L
        val memUsedMb = memJson.optLong("mem_used_kb", 0L) / 1024L

        val stat = StatFs(Environment.getExternalStorageDirectory().path)
        val totalBytes = stat.totalBytes.toFloat()
        val availBytes = stat.availableBytes.toFloat()
        val gb = 1024f * 1024f * 1024f

        val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: 0
        val scale = batIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val tempTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0

        return MetricsUi(
            memUsedMb = memUsedMb,
            memTotalMb = memTotalMb,
            storageUsedGb = (totalBytes - availBytes) / gb,
            storageTotalGb = totalBytes / gb,
            batteryPct = if (scale > 0) (level * 100 / scale) else 0,
            batteryTempC = tempTenths / 10f
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OxiedScreen(
    onToggleVpn: (Boolean) -> Unit,
    onEnsureStoragePermission: () -> Boolean,
    readDeviceMetrics: () -> MetricsUi
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val vpnRunning by OxiedVpnState.isRunning.collectAsState()
    val blockedCount by OxiedVpnState.blockedCount.collectAsState()
    val blockedLogs by OxiedVpnState.blockedLogs.collectAsState()
    val shizukuStatus by ShizukuBridge.status.collectAsState()
    val shizukuUid by ShizukuBridge.uid.collectAsState()
    val rootStatus by RootBridge.status.collectAsState()
    val privilegeTier = RootBridge.currentTier(rootStatus, shizukuStatus)

    var metrics by remember { mutableStateOf(MetricsUi()) }
    var isScanning by remember { mutableStateOf(false) }
    var isTrimmingCaches by remember { mutableStateOf(false) }
    var isTestingShizuku by remember { mutableStateOf(false) }
    var isProbingRoot by remember { mutableStateOf(false) }
    var shizukuTestResult by remember { mutableStateOf<String?>(null) }
    var rootTestResult by remember { mutableStateOf<String?>(null) }
    var hostsEnabled by remember { mutableStateOf(false) }
    var isTogglingHosts by remember { mutableStateOf(false) }
    var hostsFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var showShizukuGuide by remember { mutableStateOf(false) }
    var scanItems by remember { mutableStateOf<List<ScanItemUi>>(emptyList()) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var previewItem by remember { mutableStateOf<ScanItemUi?>(null) }
    var showRulesDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var activeFilter by remember { mutableStateOf("all") }
    var batteryUnrestricted by remember { mutableStateOf(isIgnoringBatteryOpt(context)) }
    val adbEnabled = remember { isAdbEnabled(context) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                ShizukuBridge.refreshStatus(context)
                batteryUnrestricted = isIgnoringBatteryOpt(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(Unit) {
        launch {
            val r = RootBridge.probeRoot(forcePrompt = false)
            if (r == RootStatus.GRANTED) {
                RootBridge.syncSavedFirewall(context)
                OxiedPowerGuardService.syncServiceState(context)
            }
        }
        metrics = withContext(Dispatchers.IO) { readDeviceMetrics() }
    }

    LaunchedEffect(rootStatus) {
        if (rootStatus == RootStatus.GRANTED) {
            hostsEnabled = RootBridge.readKernelSnapshot().hostsModuleActive
        } else {
            hostsEnabled = false
        }
    }

    Scaffold(
        containerColor = OxiedColors.CanvasBg,
        topBar = {
            OxiedTopBar(
                vpnRunning = vpnRunning,
                shizukuReady = shizukuStatus == ShizukuStatus.READY,
                rootGranted = rootStatus == RootStatus.GRANTED
            )
        },
        bottomBar = {
            OxiedFloatingNavBar(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it }
            )
        }
    ) { innerPadding ->
        when (selectedTab) {
            2 -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    AppManagerTab()
                }
            }

            3 -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    GameModeTab(
                        vpnRunning = vpnRunning,
                        onEnsureVpnActive = { if (!vpnRunning) onToggleVpn(false) }
                    )
                }
            }

            4 -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    KernelTweakerTab()
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(top = 14.dp, bottom = 18.dp)
                ) {
                    if (selectedTab == 0) {
                        val checksOk = listOf(
                            vpnRunning,
                            batteryUnrestricted,
                            !adbEnabled
                        ).count { it }

                        // 1. Hero Orb Centerpiece + Quick Action Row
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                OxiedHeroOrb(
                                    vpnRunning = vpnRunning,
                                    blockedCount = blockedCount,
                                    healthLabel = "$checksOk/3 Optimal",
                                    onToggle = { onToggleVpn(vpnRunning) }
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    QuickActionTile(
                                        title = "Atur Domain",
                                        subtitle = "Whitelist & Blokir",
                                        icon = Icons.Rounded.Tune,
                                        accent = OxiedColors.Titanium,
                                        onClick = { showRulesDialog = true },
                                        modifier = Modifier.weight(1f)
                                    )
                                    QuickActionTile(
                                        title = "Log Blokir (${blockedLogs.size})",
                                        subtitle = "Riwayat DNS lokal",
                                        icon = Icons.Rounded.History,
                                        accent = OxiedColors.EmberGlow,
                                        onClick = { showLogsDialog = true },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }

                        // 2. 2-Column Bento Telemetry Row + Compact Baterai & Suhu Tile
                        item {
                            val ramFraction = if (metrics.memTotalMb > 0L) {
                                metrics.memUsedMb.toFloat() / metrics.memTotalMb.toFloat()
                            } else 0f
                            val storageFraction = if (metrics.storageTotalGb > 0f) {
                                metrics.storageUsedGb / metrics.storageTotalGb
                            } else 0f

                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    OxiedRadialGaugeTile(
                                        title = "Memori RAM",
                                        valueText = "${metrics.memUsedMb} MB",
                                        subText = "dari ${metrics.memTotalMb} MB",
                                        fraction = ramFraction,
                                        accentColor = OxiedColors.EmberCore,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OxiedRadialGaugeTile(
                                        title = "Penyimpanan",
                                        valueText = "${String.format("%.1f", metrics.storageUsedGb)} GB",
                                        subText = "dari ${String.format("%.1f", metrics.storageTotalGb)} GB",
                                        fraction = storageFraction,
                                        accentColor = OxiedColors.CyanPulse,
                                        modifier = Modifier.weight(1f)
                                    )
                                }

                                // Compact Baterai & Suhu Tile
                                val tempColor = when {
                                    metrics.batteryTempC >= 44f -> OxiedColors.DangerRed
                                    metrics.batteryTempC >= 40f -> OxiedColors.AmberWarn
                                    else -> OxiedColors.EmeraldOk
                                }
                                val tempLabel = when {
                                    metrics.batteryTempC >= 44f -> "Panas"
                                    metrics.batteryTempC >= 40f -> "Hangat"
                                    else -> "Stabil"
                                }

                                OxiedCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(OxiedColors.Surface2)
                                                    .border(
                                                        1.dp,
                                                        OxiedColors.BorderHairline,
                                                        RoundedCornerShape(10.dp)
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.BatteryChargingFull,
                                                    contentDescription = null,
                                                    tint = OxiedColors.EmeraldOk,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            Column {
                                                Text(
                                                    text = "Baterai & Termal",
                                                    color = OxiedColors.TextHigh,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Text(
                                                    text = "Daya ${metrics.batteryPct}% • Suhu ${String.format("%.1f", metrics.batteryTempC)}°C",
                                                    color = OxiedColors.TextMid,
                                                    fontSize = 12.sp,
                                                    style = TextStyle(fontFeatureSettings = "tnum")
                                                )
                                            }
                                        }
                                        OxiedPillBadge(
                                            text = "${String.format("%.1f", metrics.batteryTempC)}°C • $tempLabel",
                                            color = tempColor
                                        )
                                    }
                                }
                            }
                        }

                        // 3. Mesin Hak Akses (3-Tier: Non-Root • Shizuku • Root) Card
                        item {
                            val rootGranted = rootStatus == RootStatus.GRANTED
                            val shizukuReady = shizukuStatus == ShizukuStatus.READY
                            val effectiveUid = if (shizukuUid >= 0) shizukuUid else 2000
                            val (tierBadgeLabel, tierBadgeColor) = when (privilegeTier) {
                                PrivilegeTier.ROOT -> "ROOT AKTIF (uid=0)" to OxiedColors.GoldRoot
                                PrivilegeTier.SHIZUKU -> "SHIZUKU (uid=$effectiveUid)" to OxiedColors.CyanPulse
                                PrivilegeTier.NON_ROOT -> "NON-ROOT" to OxiedColors.TextMid
                            }
                            val rootStatusText = when (rootStatus) {
                                RootStatus.GRANTED -> "Aktif (uid=0)"
                                RootStatus.DENIED_OR_PENDING -> "Menunggu / Ditolak"
                                RootStatus.NOT_AVAILABLE -> "Tidak Terdeteksi"
                            }
                            val rootStatusColor = when (rootStatus) {
                                RootStatus.GRANTED -> OxiedColors.GoldRoot
                                RootStatus.DENIED_OR_PENDING -> OxiedColors.AmberWarn
                                RootStatus.NOT_AVAILABLE -> OxiedColors.TextLow
                            }
                            val shizukuLabel = when (shizukuStatus) {
                                ShizukuStatus.NOT_INSTALLED -> "Belum Terpasang"
                                ShizukuStatus.NOT_RUNNING -> "Belum Aktif"
                                ShizukuStatus.PERMISSION_REQUIRED -> "Butuh Izin"
                                ShizukuStatus.READY -> "Aktif (uid=$effectiveUid)"
                            }
                            val shizukuLabelColor = when (shizukuStatus) {
                                ShizukuStatus.NOT_INSTALLED -> OxiedColors.TextLow
                                ShizukuStatus.NOT_RUNNING -> OxiedColors.AmberWarn
                                ShizukuStatus.PERMISSION_REQUIRED -> OxiedColors.EmberCore
                                ShizukuStatus.READY -> OxiedColors.CyanPulse
                            }
                            val actionLabel = when (shizukuStatus) {
                                ShizukuStatus.NOT_INSTALLED -> "Unduh Shizuku"
                                ShizukuStatus.NOT_RUNNING -> "Buka Shizuku"
                                ShizukuStatus.PERMISSION_REQUIRED -> "Izinkan Shizuku"
                                ShizukuStatus.READY -> if (isTestingShizuku) "Menguji..." else "Tes Shell"
                            }

                            OxiedCard(
                                modifier = Modifier.fillMaxWidth(),
                                highlighted = rootGranted || shizukuReady,
                                highlightBorder = if (rootGranted) {
                                    OxiedColors.GoldRoot.copy(alpha = 0.55f)
                                } else {
                                    OxiedColors.BorderCyan
                                }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            val iconAccent = when (privilegeTier) {
                                                PrivilegeTier.ROOT -> OxiedColors.GoldRoot
                                                PrivilegeTier.SHIZUKU -> OxiedColors.CyanPulse
                                                PrivilegeTier.NON_ROOT -> OxiedColors.TextMid
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(RoundedCornerShape(11.dp))
                                                    .background(
                                                        if (privilegeTier != PrivilegeTier.NON_ROOT) {
                                                            iconAccent.copy(alpha = 0.14f)
                                                        } else {
                                                            OxiedColors.Surface2
                                                        }
                                                    )
                                                    .border(
                                                        1.dp,
                                                        if (privilegeTier != PrivilegeTier.NON_ROOT) {
                                                            iconAccent.copy(alpha = 0.45f)
                                                        } else {
                                                            OxiedColors.BorderHairline
                                                        },
                                                        RoundedCornerShape(11.dp)
                                                    ),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Terminal,
                                                    contentDescription = null,
                                                    tint = iconAccent,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                            Column {
                                                Text(
                                                    text = "Mesin Hak Akses",
                                                    color = OxiedColors.TextHigh,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 15.sp
                                                )
                                                Text(
                                                    text = "3-Tier: Non-Root • Shizuku • Root",
                                                    color = OxiedColors.TextLow,
                                                    fontSize = 11.sp
                                                )
                                            }
                                        }
                                        OxiedPillBadge(text = tierBadgeLabel, color = tierBadgeColor)
                                    }

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(OxiedColors.Surface2)
                                            .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(12.dp))
                                            .padding(horizontal = 12.dp, vertical = 9.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("Akses Root (su / uid=0)", color = OxiedColors.TextMid, fontSize = 11.sp)
                                            Text(
                                                text = rootStatusText,
                                                color = rootStatusColor,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        HorizontalDivider(color = OxiedColors.BorderHairline, thickness = 1.dp)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text("Shizuku (ADB / uid=2000)", color = OxiedColors.TextMid, fontSize = 11.sp)
                                            Text(
                                                text = shizukuLabel,
                                                color = shizukuLabelColor,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }

                                    Text(
                                        text = "Membuka sapu cache sistem, Turbo Game Booster, pembeku bloatware MIUI (Shizuku/Root), serta Kernel Tweaker & Systemless Hosts (Root).",
                                        color = OxiedColors.TextMid,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = {
                                                when (shizukuStatus) {
                                                    ShizukuStatus.NOT_INSTALLED,
                                                    ShizukuStatus.NOT_RUNNING -> {
                                                        ShizukuBridge.openShizukuAppOrWebsite(context)
                                                    }
                                                    ShizukuStatus.PERMISSION_REQUIRED -> {
                                                        ShizukuBridge.requestPermission()
                                                    }
                                                    ShizukuStatus.READY -> {
                                                        isTestingShizuku = true
                                                        scope.launch {
                                                            val result = ShizukuBridge.runValidatedAction(context, "ping_id")
                                                            result.onSuccess { rawJson ->
                                                                val obj = try {
                                                                    JSONObject(rawJson)
                                                                } catch (_: Exception) {
                                                                    null
                                                                }
                                                                val stdout = obj?.optString("stdout", "")?.trim().orEmpty()
                                                                val stderr = obj?.optString("stderr", "")?.trim().orEmpty()
                                                                val msg = when {
                                                                    stdout.isNotEmpty() -> stdout
                                                                    stderr.isNotEmpty() -> stderr
                                                                    else -> rawJson
                                                                }
                                                                shizukuTestResult = msg
                                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                            }.onFailure { err ->
                                                                val msg = "Gagal tes shell: ${err.message ?: "Error"}"
                                                                shizukuTestResult = msg
                                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                            }
                                                            isTestingShizuku = false
                                                        }
                                                    }
                                                }
                                            },
                                            enabled = !isTestingShizuku && !isProbingRoot,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = if (shizukuReady) OxiedColors.CyanPulse else OxiedColors.EmberCore
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = actionLabel,
                                                color = if (shizukuReady) OxiedColors.CanvasBg else OxiedColors.TextHigh,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        OutlinedButton(
                                            onClick = {
                                                isProbingRoot = true
                                                scope.launch {
                                                    val next = RootBridge.probeRoot(forcePrompt = true)
                                                    val msg = when (next) {
                                                        RootStatus.GRANTED -> "Root aktif (uid=0) — Semua fitur Root terbuka"
                                                        RootStatus.DENIED_OR_PENDING -> "Izin su ditolak atau belum diberikan di Magisk/KernelSU"
                                                        RootStatus.NOT_AVAILABLE -> "Binary su tidak ditemukan pada perangkat ini"
                                                    }
                                                    rootTestResult = msg
                                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    isProbingRoot = false
                                                }
                                            },
                                            enabled = !isProbingRoot && !isTestingShizuku,
                                            border = BorderStroke(
                                                1.dp,
                                                if (rootGranted) OxiedColors.GoldRoot else OxiedColors.GoldRoot.copy(alpha = 0.55f)
                                            ),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = if (isProbingRoot) "Mengecek..." else "Cek Root (su)",
                                                color = OxiedColors.GoldRoot,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    if (shizukuTestResult != null || rootTestResult != null) {
                                        val combinedResult = listOfNotNull(rootTestResult, shizukuTestResult)
                                            .joinToString("\n")
                                        val resultColor = if (rootGranted) OxiedColors.GoldRoot else OxiedColors.CyanPulse
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(OxiedColors.Surface2)
                                                .border(1.dp, resultColor.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                                                .padding(10.dp)
                                        ) {
                                            Text(
                                                text = combinedResult,
                                                color = resultColor,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { showShizukuGuide = !showShizukuGuide }
                                            .padding(vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Panduan Tanpa PC (MIUI 14 Wireless Debugging)",
                                            color = OxiedColors.EmberGlow,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Icon(
                                            imageVector = if (showShizukuGuide) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                            contentDescription = null,
                                            tint = OxiedColors.EmberGlow,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }

                                    AnimatedVisibility(visible = showShizukuGuide) {
                                        val steps = listOf(
                                            "Aktifkan Opsi Pengembang (Developer Options) di Setelan Tentang Ponsel.",
                                            "Nyalakan Proses debug USB (Setelan keamanan) / USB debugging (Security settings).",
                                            "Sambungkan Wi-Fi, buka Proses debug nirkabel (Wireless debugging) → Pair device with pairing code.",
                                            "Masukkan 6 digit kode di notifikasi Shizuku, lalu tekan Start."
                                        )
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(OxiedColors.Surface2)
                                                .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
                                                .padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            steps.forEachIndexed { idx, stepText ->
                                                ShizukuTimelineStep(
                                                    stepNumber = idx + 1,
                                                    text = stepText,
                                                    isLast = idx == steps.lastIndex
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (rootStatus == RootStatus.GRANTED) {
                            item {
                                OxiedCard(
                                    modifier = Modifier.fillMaxWidth(),
                                    highlighted = hostsEnabled,
                                    highlightBorder = OxiedColors.GoldRoot.copy(alpha = 0.55f)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(38.dp)
                                                        .clip(RoundedCornerShape(11.dp))
                                                        .background(OxiedColors.GoldRoot.copy(alpha = 0.14f))
                                                        .border(
                                                            1.dp,
                                                            OxiedColors.GoldRoot.copy(alpha = 0.45f),
                                                            RoundedCornerShape(11.dp)
                                                        ),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Dns,
                                                        contentDescription = null,
                                                        tint = OxiedColors.GoldRoot,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                                Column {
                                                    Text(
                                                        text = "Systemless Hosts Ad-Blocker",
                                                        color = OxiedColors.TextHigh,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 14.sp
                                                    )
                                                    Text(
                                                        text = "Root — Tanpa VPN • Blokir iklan tingkat sistem",
                                                        color = OxiedColors.TextLow,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }

                                            Switch(
                                                checked = hostsEnabled,
                                                enabled = !isTogglingHosts,
                                                onCheckedChange = { target ->
                                                    scope.launch {
                                                        isTogglingHosts = true
                                                        hostsFeedback = null
                                                        val res = RootBridge.setSystemlessHosts(target)
                                                        res.onSuccess { active ->
                                                            hostsEnabled = active
                                                            val msg = if (active) {
                                                                "Systemless Hosts aktif di /data/adb/modules/oxied_hosts"
                                                            } else {
                                                                "Modul Systemless Hosts dinonaktifkan & dihapus"
                                                            }
                                                            hostsFeedback = msg to false
                                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                        }.onFailure { err ->
                                                            val msg = err.message ?: "Gagal memperbarui Systemless Hosts"
                                                            hostsFeedback = msg to true
                                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                        }
                                                        isTogglingHosts = false
                                                    }
                                                },
                                                colors = SwitchDefaults.colors(
                                                    checkedThumbColor = OxiedColors.CanvasBg,
                                                    checkedTrackColor = OxiedColors.GoldRoot,
                                                    uncheckedThumbColor = OxiedColors.TextMid,
                                                    uncheckedTrackColor = OxiedColors.Surface2,
                                                    uncheckedBorderColor = OxiedColors.BorderHairline
                                                )
                                            )
                                        }

                                        Text(
                                            text = "Memasang blocklist iklan Rust ke modul systemless Magisk/KernelSU tanpa menggunakan slot VPN Android.",
                                            color = OxiedColors.TextMid,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp
                                        )

                                        hostsFeedback?.let { (msg, isError) ->
                                            val fbColor = if (isError) OxiedColors.DangerRed else OxiedColors.EmeraldOk
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(fbColor.copy(alpha = 0.14f))
                                                    .border(1.dp, fbColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                                            ) {
                                                Text(
                                                    text = msg,
                                                    color = fbColor,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 4. Kesehatan Sistem & MIUI Anti-Kill Card
                        item {
                            OxiedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(
                                                text = "Kesehatan Sistem & Anti-Kill",
                                                color = OxiedColors.TextHigh,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.sp
                                            )
                                            Text(
                                                text = "Kesiapan proteksi latar belakang MIUI",
                                                color = OxiedColors.TextLow,
                                                fontSize = 11.sp
                                            )
                                        }
                                        OxiedPillBadge(
                                            text = "$checksOk/3 Optimal",
                                            color = if (checksOk == 3) OxiedColors.EmeraldOk else OxiedColors.AmberWarn
                                        )
                                    }

                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(OxiedColors.Surface2)
                                            .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(14.dp))
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        SecurityCheckRow("Oxied Ad-Block Shield", vpnRunning, "Aktif", "Belum aktif")
                                        HorizontalDivider(color = OxiedColors.BorderHairline, thickness = 1.dp)
                                        SecurityCheckRow("Proteksi Baterai MIUI", batteryUnrestricted, "Tanpa batas", "Perlu atur")
                                        HorizontalDivider(color = OxiedColors.BorderHairline, thickness = 1.dp)
                                        SecurityCheckRow("USB Debugging (ADB)", !adbEnabled, "Nonaktif", "Aktif")
                                    }

                                    Text(
                                        text = "Agar Oxied Shield tidak dimatikan MIUI saat layar mati, izinkan tanpa pembatasan baterai & aktifkan Autostart.",
                                        color = OxiedColors.TextMid,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                requestIgnoreBatteryOpt(context)
                                                batteryUnrestricted = isIgnoringBatteryOpt(context)
                                            },
                                            border = BorderStroke(1.dp, OxiedColors.BorderHairline),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Bebaskan Baterai", color = OxiedColors.TextHigh, fontSize = 12.sp)
                                        }
                                        OutlinedButton(
                                            onClick = { openMiuiAutostart(context) },
                                            border = BorderStroke(1.dp, OxiedColors.BorderGlow),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("Autostart MIUI", color = OxiedColors.EmberGlow, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (selectedTab == 1) {
                        val rootGranted = rootStatus == RootStatus.GRANTED
                        val shizukuReady = shizukuStatus == ShizukuStatus.READY

                        // 1. 2x2 Tactical Scan Grid
                        item {
                            OxiedCard(modifier = Modifier.fillMaxWidth()) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(
                                                text = "Pembersih Cerdas",
                                                color = OxiedColors.TextHigh,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 16.sp
                                            )
                                            Text(
                                                text = "Scanner I/O Rust + Deep Cache Root/Shizuku",
                                                color = OxiedColors.TextLow,
                                                fontSize = 11.sp
                                            )
                                        }
                                        if (isScanning || isTrimmingCaches) {
                                            CircularProgressIndicator(
                                                color = OxiedColors.EmberCore,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        TacticalScanTile(
                                            title = "Pindai Sampah",
                                            subtitle = "APK, Temp, >50 MB",
                                            icon = Icons.Rounded.DeleteSweep,
                                            accent = OxiedColors.EmberCore,
                                            enabled = !isScanning && !isTrimmingCaches,
                                            onClick = {
                                                if (!onEnsureStoragePermission()) {
                                                    statusBanner = "Izinkan akses penyimpanan terlebih dahulu."
                                                    return@TacticalScanTile
                                                }
                                                isScanning = true
                                                statusBanner = null
                                                activeFilter = "all"
                                                scope.launch {
                                                    val root = Environment.getExternalStorageDirectory().absolutePath
                                                    val raw = withContext(Dispatchers.IO) {
                                                        OxiedNative.scanStorage(root, 50L)
                                                    }
                                                    val obj = JSONObject(raw)
                                                    val arr = obj.optJSONArray("items") ?: JSONArray()
                                                    val list = buildList {
                                                        for (i in 0 until arr.length()) {
                                                            val it = arr.getJSONObject(i)
                                                            add(
                                                                ScanItemUi(
                                                                    path = it.getString("path"),
                                                                    name = it.getString("name"),
                                                                    sizeBytes = it.getLong("size_bytes"),
                                                                    category = it.getString("category")
                                                                )
                                                            )
                                                        }
                                                    }
                                                    scanItems = list
                                                    val totalFiles = obj.optLong("total_scanned_files", 0L)
                                                    statusBanner = "Selesai memindai $totalFiles file (${list.size} temuan)."
                                                    isScanning = false
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )

                                        TacticalScanTile(
                                            title = "Cari Duplikat",
                                            subtitle = "Hash SHA-256",
                                            icon = Icons.Rounded.FileCopy,
                                            accent = OxiedColors.EmberGlow,
                                            enabled = !isScanning && !isTrimmingCaches,
                                            onClick = {
                                                if (!onEnsureStoragePermission()) {
                                                    statusBanner = "Izinkan akses penyimpanan terlebih dahulu."
                                                    return@TacticalScanTile
                                                }
                                                isScanning = true
                                                statusBanner = null
                                                activeFilter = "all"
                                                scope.launch {
                                                    val root = Environment.getExternalStorageDirectory().absolutePath
                                                    val raw = withContext(Dispatchers.IO) {
                                                        OxiedNative.findDuplicates(root, 100L)
                                                    }
                                                    val obj = JSONObject(raw)
                                                    val groups = obj.optJSONArray("groups") ?: JSONArray()
                                                    val list = buildList {
                                                        for (g in 0 until groups.length()) {
                                                            val grp = groups.getJSONObject(g)
                                                            val sz = grp.optLong("size_bytes", 0L)
                                                            val files = grp.optJSONArray("files") ?: JSONArray()
                                                            for (f in 0 until files.length()) {
                                                                val fi = files.getJSONObject(f)
                                                                add(
                                                                    ScanItemUi(
                                                                        path = fi.getString("path"),
                                                                        name = fi.getString("name"),
                                                                        sizeBytes = sz,
                                                                        category = if (f == 0) "dup_keep" else "duplicate"
                                                                    )
                                                                )
                                                            }
                                                        }
                                                    }
                                                    scanItems = list
                                                    val totalGroups = obj.optInt("total_groups", 0)
                                                    val wastedMb = obj.optLong("total_wasted_bytes", 0L) / (1024f * 1024f)
                                                    statusBanner = if (totalGroups == 0) {
                                                        "Tidak ditemukan file duplikat (>=100 KB)."
                                                    } else {
                                                        "Ditemukan $totalGroups grup duplikat (${String.format("%.1f", wastedMb)} MB boros)."
                                                    }
                                                    isScanning = false
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        TacticalScanTile(
                                            title = "Media Sosial",
                                            subtitle = "WA & Telegram",
                                            icon = Icons.Rounded.PermMedia,
                                            accent = OxiedColors.EmeraldOk,
                                            enabled = !isScanning && !isTrimmingCaches,
                                            onClick = {
                                                if (!onEnsureStoragePermission()) {
                                                    statusBanner = "Izinkan akses penyimpanan terlebih dahulu."
                                                    return@TacticalScanTile
                                                }
                                                isScanning = true
                                                statusBanner = null
                                                activeFilter = "all"
                                                scope.launch {
                                                    val root = Environment.getExternalStorageDirectory().absolutePath
                                                    val raw = withContext(Dispatchers.IO) {
                                                        OxiedNative.scanSocialMedia(root)
                                                    }
                                                    val obj = JSONObject(raw)
                                                    val arr = obj.optJSONArray("items") ?: JSONArray()
                                                    val list = buildList {
                                                        for (i in 0 until arr.length()) {
                                                            val it = arr.getJSONObject(i)
                                                            add(
                                                                ScanItemUi(
                                                                    path = it.getString("path"),
                                                                    name = it.getString("name"),
                                                                    sizeBytes = it.getLong("size_bytes"),
                                                                    category = it.getString("category")
                                                                )
                                                            )
                                                        }
                                                    }
                                                    scanItems = list
                                                    val totalMb = obj.optLong("total_reclaimable_bytes", 0L) / (1024f * 1024f)
                                                    statusBanner = if (list.isEmpty()) {
                                                        "Tidak ada media WhatsApp / Telegram ditemukan."
                                                    } else {
                                                        "Ditemukan ${list.size} media WhatsApp/Telegram (${String.format("%.1f", totalMb)} MB)."
                                                    }
                                                    isScanning = false
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )

                                        val cacheSubtitle = when {
                                            rootGranted -> "Deep Cache + trim"
                                            shizukuReady -> "pm trim-caches"
                                            else -> "Aktifkan di Shield"
                                        }
                                        val cacheAccent = if (rootGranted) OxiedColors.GoldRoot else OxiedColors.CyanPulse
                                        val cacheBadge = if (rootGranted) "ROOT" else "SHIZUKU"

                                        TacticalScanTile(
                                            title = "Cache Sistem",
                                            subtitle = cacheSubtitle,
                                            icon = Icons.Rounded.AutoFixHigh,
                                            accent = cacheAccent,
                                            badgeText = cacheBadge,
                                            enabled = !isScanning && !isTrimmingCaches,
                                            onClick = {
                                                if (!rootGranted && !shizukuReady) {
                                                    statusBanner = "Butuh akses Root (su) atau Shizuku. Aktifkan di tab Shield untuk membersihkan cache sistem."
                                                    Toast.makeText(
                                                        context,
                                                        "Aktifkan Root atau Shizuku di tab Shield terlebih dahulu",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                    return@TacticalScanTile
                                                }
                                                isTrimmingCaches = true
                                                statusBanner = if (rootGranted) {
                                                    "Membersihkan deep cache aplikasi & sistem via Root (uid=0)..."
                                                } else {
                                                    "Membersihkan cache sistem via Shizuku..."
                                                }
                                                scope.launch {
                                                    if (rootGranted) {
                                                        val deepRes = RootBridge.deepCleanAppCaches()
                                                        val trimRes = ShizukuBridge.trimSystemCaches(context)
                                                        val totalFreed = (
                                                            deepRes.getOrDefault(0L) +
                                                                trimRes.getOrDefault(0L)
                                                            ).coerceAtLeast(0L)
                                                        if (deepRes.isSuccess || trimRes.isSuccess) {
                                                            statusBanner = "Sapu cache Root selesai (${formatSize(totalFreed)} dibebaskan)."
                                                            metrics = withContext(Dispatchers.IO) { readDeviceMetrics() }
                                                        } else {
                                                            val err = deepRes.exceptionOrNull() ?: trimRes.exceptionOrNull()
                                                            statusBanner = "Gagal sapu cache Root: ${err?.message ?: "Error"}"
                                                        }
                                                    } else {
                                                        val res = ShizukuBridge.trimSystemCaches(context)
                                                        res.onSuccess { freedBytes ->
                                                            statusBanner = "Sapu cache sistem selesai (${formatSize(freedBytes)} dibebaskan)."
                                                            metrics = withContext(Dispatchers.IO) { readDeviceMetrics() }
                                                        }.onFailure { err ->
                                                            statusBanner = "Gagal sapu cache sistem: ${err.message ?: "Error"}"
                                                        }
                                                    }
                                                    isTrimmingCaches = false
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    if (statusBanner != null) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(OxiedColors.Surface2)
                                                .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(12.dp))
                                                .padding(horizontal = 12.dp, vertical = 9.dp)
                                        ) {
                                            Text(
                                                text = statusBanner!!,
                                                color = OxiedColors.EmberGlow,
                                                fontSize = 12.sp
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        val visibleItems = when (activeFilter) {
                            "cache_apk" -> scanItems.filter { it.category == "apk" || it.category == "thumb_cache" }
                            "large" -> scanItems.filter { it.category == "large" }
                            "dup" -> scanItems.filter { it.category == "duplicate" || it.category == "dup_keep" }
                            "wa" -> scanItems.filter { it.category.startsWith("wa_") }
                            "empty" -> scanItems.filter { it.category == "empty_dir" }
                            else -> scanItems
                        }

                        if (scanItems.isNotEmpty()) {
                            // 2. Custom Themed Category Filter Pills
                            item {
                                val filters = listOf(
                                    "all" to "Semua (${scanItems.size})",
                                    "cache_apk" to "Cache/APK",
                                    "large" to "File Besar",
                                    "wa" to "WA/TG",
                                    "dup" to "Duplikat",
                                    "empty" to "Kosong"
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    filters.forEach { (key, label) ->
                                        CleanerFilterPill(
                                            label = label,
                                            selected = activeFilter == key,
                                            onClick = { activeFilter = key }
                                        )
                                    }
                                }
                            }

                            // 3. Sticky Selection Bar + Prominent Danger Action
                            stickyHeader {
                                val selectedCount = scanItems.count { it.selected }
                                val selectedBytes = scanItems.filter { it.selected }.sumOf { it.sizeBytes }
                                val visiblePaths = visibleItems.map { it.path }.toSet()

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(OxiedColors.CanvasBg)
                                        .padding(vertical = 4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(OxiedColors.Surface1)
                                            .border(
                                                1.dp,
                                                if (selectedCount > 0) OxiedColors.BorderGlow else OxiedColors.BorderHairline,
                                                RoundedCornerShape(16.dp)
                                            )
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "$selectedCount/${scanItems.size} dipilih • ${formatSize(selectedBytes)}",
                                                    color = OxiedColors.TextMid,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    style = TextStyle(fontFeatureSettings = "tnum")
                                                )
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(OxiedColors.Surface2)
                                                            .clickable {
                                                                scanItems = scanItems.map {
                                                                    if (it.path in visiblePaths) it.copy(selected = true) else it
                                                                }
                                                            }
                                                            .padding(horizontal = 9.dp, vertical = 5.dp)
                                                    ) {
                                                        Text(
                                                            text = "Pilih Semua",
                                                            color = OxiedColors.EmberGlow,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    }
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .background(OxiedColors.Surface2)
                                                            .clickable {
                                                                scanItems = scanItems.map {
                                                                    if (it.path in visiblePaths) it.copy(selected = false) else it
                                                                }
                                                            }
                                                            .padding(horizontal = 9.dp, vertical = 5.dp)
                                                    ) {
                                                        Text(
                                                            text = "Batal Semua",
                                                            color = OxiedColors.TextMid,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.SemiBold
                                                        )
                                                    }
                                                }
                                            }

                                            if (selectedCount > 0) {
                                                Button(
                                                    onClick = { showDeleteConfirm = true },
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = OxiedColors.DangerRed
                                                    ),
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.DeleteForever,
                                                        contentDescription = null,
                                                        tint = OxiedColors.TextHigh,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = "Hapus $selectedCount Item (${formatSize(selectedBytes)})",
                                                        color = OxiedColors.TextHigh,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 13.sp
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 4. Redesigned Media Result Cards
                        items(visibleItems, key = { it.path }) { item ->
                            ScanItemRow(
                                item = item,
                                onToggleSelect = { checked ->
                                    scanItems = scanItems.map {
                                        if (it.path == item.path) it.copy(selected = checked) else it
                                    }
                                },
                                onPreview = { previewItem = item }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        val selectedList = scanItems.filter { it.selected }
        val totalBytes = selectedList.sumOf { it.sizeBytes }
        val hasHugeFile = selectedList.any { it.sizeBytes >= 100L * 1024L * 1024L }
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = OxiedColors.Surface1,
            title = {
                Text(
                    text = if (hasHugeFile) "Peringatan File Besar" else "Konfirmasi Hapus",
                    color = OxiedColors.TextHigh,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Anda akan menghapus ${selectedList.size} item (${formatSize(totalBytes)}) secara permanen. Tindakan ini tidak dapat dibatalkan.",
                    color = OxiedColors.TextMid
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        val chosen = selectedList.map { it.path }
                        scope.launch {
                            val payload = JSONObject().put("paths", JSONArray(chosen)).toString()
                            val res = withContext(Dispatchers.IO) {
                                OxiedNative.deleteFiles(payload)
                            }
                            val resObj = JSONObject(res)
                            val deleted = resObj.optLong("deleted_count", 0L)
                            val freedMb = resObj.optLong("freed_bytes", 0L) / (1024f * 1024f)
                            scanItems = scanItems.filterNot { it.selected }
                            statusBanner = "Dihapus $deleted item (${String.format("%.1f", freedMb)} MB dibebaskan)."
                            metrics = withContext(Dispatchers.IO) { readDeviceMetrics() }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = OxiedColors.DangerRed)
                ) {
                    Text("Hapus Permanen", color = OxiedColors.TextHigh, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Batal", color = OxiedColors.TextMid)
                }
            }
        )
    }

    if (previewItem != null) {
        val current = scanItems.find { it.path == previewItem!!.path } ?: previewItem!!
        InternalPreviewDialog(
            item = current,
            onDismiss = { previewItem = null },
            onToggleSelect = {
                scanItems = scanItems.map {
                    if (it.path == current.path) it.copy(selected = !it.selected) else it
                }
            }
        )
    }

    if (showRulesDialog) {
        RulesDialog(onDismiss = { showRulesDialog = false })
    }

    if (showLogsDialog) {
        BlockedLogsDialog(
            logs = blockedLogs,
            onWhitelist = { domain ->
                OxiedRulesStore.addWhitelist(context, domain)
                Toast.makeText(context, "$domain masuk Whitelist", Toast.LENGTH_SHORT).show()
            },
            onClear = { OxiedVpnState.clearLogs() },
            onDismiss = { showLogsDialog = false }
        )
    }
}

@Composable
private fun QuickActionTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(OxiedColors.Surface1)
            .border(1.dp, OxiedColors.BorderHairline, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(accent.copy(alpha = 0.14f))
                .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = accent,
                modifier = Modifier.size(18.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = OxiedColors.TextHigh,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = OxiedColors.TextLow,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ShizukuTimelineStep(
    stepNumber: Int,
    text: String,
    isLast: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(OxiedColors.CyanPulse.copy(alpha = 0.16f))
                    .border(1.dp, OxiedColors.BorderCyan, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "$stepNumber",
                    color = OxiedColors.CyanPulse,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (!isLast) {
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(14.dp)
                        .background(OxiedColors.BorderHairline)
                )
            }
        }
        Text(
            text = text,
            color = OxiedColors.TextMid,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier
                .weight(1f)
                .padding(top = 2.dp)
        )
    }
}

@Composable
private fun TacticalScanTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .background(OxiedColors.Surface2)
            .border(
                1.dp,
                if (badgeText != null) accent.copy(alpha = 0.42f) else OxiedColors.BorderHairline,
                shape
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accent.copy(alpha = 0.15f))
                    .border(1.dp, accent.copy(alpha = 0.3f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (badgeText != null) {
                OxiedPillBadge(text = badgeText, color = accent)
            }
        }
        Column {
            Text(
                text = title,
                color = OxiedColors.TextHigh,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = OxiedColors.TextLow,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CleanerFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(50)
    val bgColor by animateColorAsState(
        targetValue = if (selected) OxiedColors.EmberCore.copy(alpha = 0.2f) else OxiedColors.Surface2,
        animationSpec = tween(180),
        label = "filter_pill_bg"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) OxiedColors.TextHigh else OxiedColors.TextMid,
        animationSpec = tween(180),
        label = "filter_pill_text"
    )

    Box(
        modifier = Modifier
            .clip(shape)
            .background(bgColor)
            .border(
                1.dp,
                if (selected) OxiedColors.BorderGlow else OxiedColors.BorderHairline,
                shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

private object ThumbnailCache {
    private val cache = LruCache<String, ImageBitmap>(120)

    fun get(path: String): ImageBitmap? = cache.get(path)
    fun put(path: String, bmp: ImageBitmap) {
        cache.put(path, bmp)
    }
}

@Composable
private fun ScanItemRow(
    item: ScanItemUi,
    onToggleSelect: (Boolean) -> Unit,
    onPreview: () -> Unit
) {
    val context = LocalContext.current
    var thumbnail by remember(item.path) { mutableStateOf(ThumbnailCache.get(item.path)) }

    LaunchedEffect(item.path) {
        if (thumbnail == null && item.category != "empty_dir") {
            val loaded = withContext(Dispatchers.IO) {
                loadFileThumbnail(context, item.path)
            }
            if (loaded != null) {
                ThumbnailCache.put(item.path, loaded)
                thumbnail = loaded
            }
        }
    }

    val isVideo = isVideoFile(item.name)
    val isAudio = isAudioFile(item.name)
    val isPlayable = isVideo || isAudio
    val parentHint = remember(item.path) { shortParentPath(item.path) }
    val shape = RoundedCornerShape(16.dp)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(OxiedColors.Surface1)
            .border(
                1.dp,
                if (item.selected) OxiedColors.BorderGlow else OxiedColors.BorderHairline,
                shape
            )
            .clickable { onToggleSelect(!item.selected) }
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Checkbox(
            checked = item.selected,
            onCheckedChange = onToggleSelect,
            colors = CheckboxDefaults.colors(
                checkedColor = OxiedColors.EmberCore,
                uncheckedColor = OxiedColors.TextLow,
                checkmarkColor = OxiedColors.TextHigh
            )
        )

        Box(
            modifier = Modifier
                .size(50.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(OxiedColors.Surface2)
                .border(1.dp, OxiedColors.BorderHairline, RoundedCornerShape(12.dp))
                .clickable(enabled = item.category != "empty_dir") {
                    onPreview()
                },
            contentAlignment = Alignment.Center
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail!!,
                    contentDescription = item.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (isVideo) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.65f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Putar",
                            tint = OxiedColors.TextHigh,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            } else {
                Icon(
                    imageVector = when {
                        item.category == "empty_dir" -> Icons.Rounded.FolderOff
                        item.category == "apk" -> Icons.Rounded.Android
                        isVideo -> Icons.Rounded.Movie
                        isAudio -> Icons.Rounded.MusicNote
                        isImageFile(item.name) -> Icons.Rounded.Image
                        else -> Icons.AutoMirrored.Rounded.InsertDriveFile
                    },
                    contentDescription = null,
                    tint = if (item.category == "apk") OxiedColors.EmberGlow else OxiedColors.TextMid,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = item.name,
                color = OxiedColors.TextHigh,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${categoryLabel(item.category)} • ${formatSize(item.sizeBytes)}",
                color = OxiedColors.EmberGlow,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            if (parentHint.isNotEmpty()) {
                Text(
                    text = parentHint,
                    color = OxiedColors.TextLow,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (item.category != "empty_dir") {
            IconButton(
                onClick = onPreview,
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(OxiedColors.Surface2)
            ) {
                Icon(
                    imageVector = if (isPlayable) Icons.Rounded.PlayCircle else Icons.AutoMirrored.Rounded.OpenInNew,
                    contentDescription = if (isPlayable) "Putar" else "Buka",
                    tint = if (isPlayable) OxiedColors.EmberCore else OxiedColors.TextMid,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun InternalPreviewDialog(
    item: ScanItemUi,
    onDismiss: () -> Unit,
    onToggleSelect: () -> Unit
) {
    val context = LocalContext.current
    val isVideo = isVideoFile(item.name)
    val isAudio = isAudioFile(item.name)
    val isImage = isImageFile(item.name)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = OxiedColors.Surface1,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, OxiedColors.BorderHairline),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.name,
                            color = OxiedColors.TextHigh,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${formatSize(item.sizeBytes)} • ${shortParentPath(item.path)}",
                            color = OxiedColors.TextMid,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Tutup",
                            tint = OxiedColors.TextMid
                        )
                    }
                }

                when {
                    isVideo -> {
                        InternalVideoPlayer(path = item.path)
                    }
                    isAudio -> {
                        InternalAudioPlayer(path = item.path)
                    }
                    isImage -> {
                        var fullImage by remember(item.path) { mutableStateOf<ImageBitmap?>(null) }
                        LaunchedEffect(item.path) {
                            fullImage = withContext(Dispatchers.IO) {
                                loadLargePreviewBitmap(item.path)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 200.dp, max = 380.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.Black),
                            contentAlignment = Alignment.Center
                        ) {
                            if (fullImage != null) {
                                Image(
                                    bitmap = fullImage!!,
                                    contentDescription = item.name,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                CircularProgressIndicator(color = OxiedColors.EmberCore)
                            }
                        }
                    }
                    else -> {
                        Surface(
                            color = OxiedColors.Surface2,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, OxiedColors.BorderHairline),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Path lengkap:",
                                    color = OxiedColors.TextMid,
                                    fontSize = 12.sp
                                )
                                Text(
                                    text = item.path,
                                    color = OxiedColors.TextHigh,
                                    fontSize = 12.sp
                                )
                                OutlinedButton(
                                    onClick = { openFilePreview(context, item.path) },
                                    border = BorderStroke(1.dp, OxiedColors.BorderHairline),
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Buka di Aplikasi Lain", color = OxiedColors.EmberGlow)
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onToggleSelect,
                        border = BorderStroke(
                            1.dp,
                            if (item.selected) OxiedColors.EmberCore else OxiedColors.BorderHairline
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = if (item.selected) "Batal Tandai Hapus" else "Tandai Hapus",
                            color = if (item.selected) OxiedColors.EmberGlow else OxiedColors.TextHigh
                        )
                    }
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = OxiedColors.EmberCore),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Tutup", color = OxiedColors.TextHigh)
                    }
                }
            }
        }
    }
}

@Composable
private fun InternalVideoPlayer(path: String) {
    var videoView by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPlaying by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(false) }
    var durationMs by remember { mutableIntStateOf(1) }
    var positionMs by remember { mutableIntStateOf(0) }

    DisposableEffect(path) {
        onDispose {
            try {
                videoView?.stopPlayback()
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            positionMs = try {
                videoView?.currentPosition ?: 0
            } catch (_: Exception) {
                0
            }
            delay(250L)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
                .clickable {
                    val vv = videoView ?: return@clickable
                    if (isPlaying) {
                        vv.pause()
                        isPlaying = false
                    } else {
                        vv.start()
                        isPlaying = true
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            AndroidView(
                factory = { ctx ->
                    VideoView(ctx).apply {
                        videoView = this
                        setVideoURI(Uri.fromFile(File(path)))
                        setOnPreparedListener { mp ->
                            mediaPlayer = mp
                            mp.isLooping = false
                            durationMs = mp.duration.coerceAtLeast(1)
                            start()
                            isPlaying = true
                        }
                        setOnCompletionListener {
                            isPlaying = false
                            positionMs = 0
                        }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        Surface(
            color = OxiedColors.Surface2,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, OxiedColors.BorderHairline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Slider(
                    value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                    onValueChange = { pos ->
                        val target = pos.toInt()
                        positionMs = target
                        videoView?.seekTo(target)
                    },
                    valueRange = 0f..durationMs.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = OxiedColors.EmberCore,
                        activeTrackColor = OxiedColors.EmberCore,
                        inactiveTrackColor = OxiedColors.SurfaceElevated
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatTime(positionMs), color = OxiedColors.TextMid, fontSize = 11.sp)
                    Text(formatTime(durationMs), color = OxiedColors.TextMid, fontSize = 11.sp)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        val nextMuted = !isMuted
                        isMuted = nextMuted
                        val vol = if (nextMuted) 0f else 1f
                        try {
                            mediaPlayer?.setVolume(vol, vol)
                        } catch (_: Exception) {
                        }
                    }) {
                        Icon(
                            imageVector = if (isMuted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = if (isMuted) "Suara Aktif" else "Bisukan",
                            tint = if (isMuted) OxiedColors.EmberGlow else OxiedColors.TextMid
                        )
                    }

                    IconButton(onClick = {
                        val target = (positionMs - 10_000).coerceAtLeast(0)
                        positionMs = target
                        videoView?.seekTo(target)
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Replay10,
                            contentDescription = "Mundur 10 detik",
                            tint = OxiedColors.TextHigh
                        )
                    }

                    IconButton(
                        onClick = {
                            val vv = videoView ?: return@IconButton
                            if (isPlaying) {
                                vv.pause()
                                isPlaying = false
                            } else {
                                vv.start()
                                isPlaying = true
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(OxiedColors.EmberCore)
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = if (isPlaying) "Jeda" else "Putar",
                            tint = OxiedColors.TextHigh,
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    IconButton(onClick = {
                        val target = (positionMs + 10_000).coerceAtMost(durationMs)
                        positionMs = target
                        videoView?.seekTo(target)
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Forward10,
                            contentDescription = "Maju 10 detik",
                            tint = OxiedColors.TextHigh
                        )
                    }

                    IconButton(onClick = {
                        positionMs = 0
                        videoView?.seekTo(0)
                        videoView?.start()
                        isPlaying = true
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Replay,
                            contentDescription = "Ulangi",
                            tint = OxiedColors.TextMid
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InternalAudioPlayer(path: String) {
    var isPlaying by remember { mutableStateOf(false) }
    var durationMs by remember { mutableIntStateOf(1) }
    var positionMs by remember { mutableIntStateOf(0) }

    val player = remember(path) {
        MediaPlayer().apply {
            try {
                setDataSource(path)
                prepare()
                durationMs = duration.coerceAtLeast(1)
                start()
                isPlaying = true
            } catch (_: Exception) {
            }
        }
    }

    DisposableEffect(player) {
        player.setOnCompletionListener {
            isPlaying = false
            positionMs = 0
        }
        onDispose {
            try {
                if (player.isPlaying) player.stop()
                player.release()
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            positionMs = try {
                player.currentPosition
            } catch (_: Exception) {
                0
            }
            delay(300L)
        }
    }

    Surface(
        color = OxiedColors.Surface2,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, OxiedColors.BorderHairline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                IconButton(
                    onClick = {
                        if (isPlaying) {
                            player.pause()
                            isPlaying = false
                        } else {
                            player.start()
                            isPlaying = true
                        }
                    },
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(OxiedColors.EmberCore)
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "Jeda" else "Putar",
                        tint = OxiedColors.TextHigh
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Slider(
                        value = positionMs.toFloat(),
                        onValueChange = { pos ->
                            positionMs = pos.toInt()
                            player.seekTo(positionMs)
                        },
                        valueRange = 0f..durationMs.toFloat(),
                        colors = SliderDefaults.colors(
                            thumbColor = OxiedColors.EmberCore,
                            activeTrackColor = OxiedColors.EmberCore,
                            inactiveTrackColor = OxiedColors.SurfaceElevated
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(formatTime(positionMs), color = OxiedColors.TextMid, fontSize = 11.sp)
                        Text(formatTime(durationMs), color = OxiedColors.TextMid, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

private fun formatTime(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val min = totalSec / 60
    val sec = totalSec % 60
    return String.format("%02d:%02d", min, sec)
}

private fun loadLargePreviewBitmap(path: String): ImageBitmap? {
    return try {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val maxDim = 1080
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
            sample *= 2
        }
        BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )?.asImageBitmap()
    } catch (_: Exception) {
        null
    }
}

private fun isVideoFile(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in setOf("mp4", "mkv", "webm", "3gp", "mov", "avi", "m4v")
}

private fun isAudioFile(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in setOf("mp3", "m4a", "aac", "ogg", "wav", "opus", "flac")
}

private fun isImageFile(name: String): Boolean {
    val ext = name.substringAfterLast('.', "").lowercase()
    return ext in setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
}

private fun loadFileThumbnail(context: Context, path: String): ImageBitmap? {
    val file = File(path)
    if (!file.exists() || !file.isFile) return null
    val name = file.name

    return try {
        when {
            isImageFile(name) -> {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, opts)
                val target = 128
                var sample = 1
                while (opts.outWidth / sample > target * 2 && opts.outHeight / sample > target * 2) {
                    sample *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeFile(path, decodeOpts)?.asImageBitmap()
            }
            isVideoFile(name) -> {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(path)
                    val frame: Bitmap? = retriever.getFrameAtTime(
                        1_000_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    ) ?: retriever.frameAtTime
                    frame?.let {
                        val scaled = Bitmap.createScaledBitmap(it, 128, 128, true)
                        if (scaled != it) it.recycle()
                        scaled.asImageBitmap()
                    }
                } finally {
                    retriever.release()
                }
            }
            name.lowercase().endsWith(".apk") -> {
                val pm = context.packageManager
                val pkgInfo = pm.getPackageArchiveInfo(path, 0)
                val appInfo = pkgInfo?.applicationInfo
                if (appInfo != null) {
                    appInfo.sourceDir = path
                    appInfo.publicSourceDir = path
                    appInfo.loadIcon(pm).toBitmap(96, 96).asImageBitmap()
                } else null
            }
            else -> null
        }
    } catch (_: Exception) {
        null
    }
}

private fun openFilePreview(context: Context, path: String) {
    try {
        val file = File(path)
        if (!file.exists()) {
            Toast.makeText(context, "File tidak ditemukan", Toast.LENGTH_SHORT).show()
            return
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val ext = file.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(Intent.createChooser(intent, "Buka dengan"))
    } catch (_: Exception) {
        Toast.makeText(context, "Tidak ada aplikasi untuk membuka file ini", Toast.LENGTH_SHORT).show()
    }
}

private fun shortParentPath(path: String): String {
    val root = Environment.getExternalStorageDirectory().absolutePath
    val parent = File(path).parent ?: return ""
    return parent.removePrefix(root).trimStart('/')
}

private fun categoryLabel(cat: String): String = when (cat) {
    "apk" -> "APK Bekas"
    "thumb_cache" -> "Cache / Temp"
    "empty_dir" -> "Folder Kosong"
    "large" -> "File Besar"
    "duplicate" -> "Duplikat"
    "dup_keep" -> "Asli / Grup Duplikat"
    "wa_video" -> "WA/TG Video"
    "wa_image" -> "WA/TG Gambar"
    "wa_audio" -> "WA/TG Audio"
    "wa_sent" -> "WA Terkirim / Status"
    "wa_doc" -> "WA/TG Dokumen"
    else -> cat
}

@Composable
private fun SecurityCheckRow(label: String, isOk: Boolean, okText: String, warnText: String) {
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
                imageVector = if (isOk) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = if (isOk) OxiedColors.EmeraldOk else OxiedColors.AmberWarn,
                modifier = Modifier.size(16.dp)
            )
            Text(text = label, color = OxiedColors.TextMid, fontSize = 12.sp)
        }
        Text(
            text = if (isOk) okText else warnText,
            color = if (isOk) OxiedColors.EmeraldOk else OxiedColors.AmberWarn,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private fun isAdbEnabled(context: Context): Boolean {
    return try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.ADB_ENABLED, 0) == 1
    } catch (_: Exception) {
        false
    }
}

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    val mb = kb / 1024.0
    val gb = mb / 1024.0
    return when {
        gb >= 1.0 -> String.format("%.2f GB", gb)
        mb >= 1.0 -> String.format("%.1f MB", mb)
        else -> String.format("%.0f KB", kb)
    }
}

@Composable
private fun RulesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var tabIndex by remember { mutableIntStateOf(0) }
    var inputDomain by remember { mutableStateOf("") }
    var whitelist by remember { mutableStateOf(OxiedRulesStore.getWhitelist(context)) }
    var blocklist by remember { mutableStateOf(OxiedRulesStore.getCustomBlocklist(context)) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = OxiedColors.Surface1,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, OxiedColors.BorderHairline),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Atur Domain (Rules)",
                        color = OxiedColors.TextHigh,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = OxiedColors.TextMid)
                    }
                }

                OxiedSegmentedTabs(
                    options = listOf("Whitelist (${whitelist.size})", "Blokir (${blocklist.size})"),
                    selectedIndex = tabIndex,
                    onSelect = { tabIndex = it }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = inputDomain,
                        onValueChange = { inputDomain = it },
                        placeholder = {
                            Text("contoh: ads.example.com", fontSize = 13.sp, color = OxiedColors.TextLow)
                        },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = OxiedColors.EmberCore,
                            unfocusedBorderColor = OxiedColors.BorderHairline,
                            focusedTextColor = OxiedColors.TextHigh,
                            unfocusedTextColor = OxiedColors.TextHigh,
                            cursorColor = OxiedColors.EmberCore
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            if (tabIndex == 0) {
                                OxiedRulesStore.addWhitelist(context, inputDomain)
                                whitelist = OxiedRulesStore.getWhitelist(context)
                            } else {
                                OxiedRulesStore.addCustomBlock(context, inputDomain)
                                blocklist = OxiedRulesStore.getCustomBlocklist(context)
                            }
                            inputDomain = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = OxiedColors.EmberCore),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("Tambah", color = OxiedColors.TextHigh, fontWeight = FontWeight.SemiBold)
                    }
                }

                val activeList = if (tabIndex == 0) whitelist else blocklist
                if (activeList.isEmpty()) {
                    Text(
                        text = if (tabIndex == 0) {
                            "Belum ada domain di Whitelist."
                        } else {
                            "Belum ada domain blokir tambahan."
                        },
                        color = OxiedColors.TextLow,
                        fontSize = 12.sp
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 240.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(activeList, key = { it }) { domain ->
                            Surface(
                                color = OxiedColors.Surface2,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, OxiedColors.BorderHairline)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = domain,
                                        color = OxiedColors.TextHigh,
                                        fontSize = 13.sp,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    IconButton(
                                        onClick = {
                                            if (tabIndex == 0) {
                                                OxiedRulesStore.removeWhitelist(context, domain)
                                                whitelist = OxiedRulesStore.getWhitelist(context)
                                            } else {
                                                OxiedRulesStore.removeCustomBlock(context, domain)
                                                blocklist = OxiedRulesStore.getCustomBlocklist(context)
                                            }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.DeleteOutline,
                                            contentDescription = "Hapus",
                                            tint = OxiedColors.TextMid,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockedLogsDialog(
    logs: List<BlockedLogEntry>,
    onWhitelist: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = OxiedColors.Surface1,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, OxiedColors.BorderHairline),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Log Blokir Terbaru",
                        color = OxiedColors.TextHigh,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (logs.isNotEmpty()) {
                            TextButton(onClick = onClear) {
                                Text("Bersihkan", color = OxiedColors.EmberGlow, fontSize = 12.sp)
                            }
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Tutup", tint = OxiedColors.TextMid)
                        }
                    }
                }

                if (logs.isEmpty()) {
                    Text(
                        text = "Belum ada domain yang diblokir pada sesi ini. Aktifkan Oxied Shield lalu gunakan aplikasi seperti biasa.",
                        color = OxiedColors.TextMid,
                        fontSize = 13.sp
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(logs) { entry ->
                            Surface(
                                color = OxiedColors.Surface2,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, OxiedColors.BorderHairline)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.domain,
                                            color = OxiedColors.TextHigh,
                                            fontSize = 13.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = entry.timeLabel,
                                            color = OxiedColors.TextLow,
                                            fontSize = 11.sp
                                        )
                                    }
                                    TextButton(onClick = { onWhitelist(entry.domain) }) {
                                        Text("Izinkan", color = OxiedColors.EmberGlow, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun isIgnoringBatteryOpt(context: Context): Boolean {
    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}

private fun requestIgnoreBatteryOpt(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        context.startActivity(fallback)
    }
}

private fun openMiuiAutostart(context: Context) {
    val miuiIntent = Intent().apply {
        setClassName(
            "com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity"
        )
    }
    try {
        context.startActivity(miuiIntent)
    } catch (_: Exception) {
        val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        context.startActivity(fallback)
    }
}

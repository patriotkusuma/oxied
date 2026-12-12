package com.oxied.app.ui

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AcUnit
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import com.oxied.app.root.RootBridge
import com.oxied.app.root.RootStatus
import com.oxied.app.shizuku.BloatwareSpec
import com.oxied.app.shizuku.ShizukuBridge
import com.oxied.app.shizuku.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class InstalledAppUi(
    val packageName: String,
    val uid: Int,
    val label: String,
    val apkSizeBytes: Long,
    val isSystem: Boolean,
    val isEnabled: Boolean,
    val lastTimeUsedMs: Long,
    val icon: ImageBitmap?,
    val grantedSensitivePerms: List<String> = emptyList()
)

private data class MatchedBloatwareUi(
    val spec: BloatwareSpec,
    val app: InstalledAppUi
)

@Composable
fun AppManagerTab() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val shizukuStatus by ShizukuBridge.status.collectAsState()
    val rootStatus by RootBridge.status.collectAsState()
    val rootGranted = rootStatus == RootStatus.GRANTED
    val shizukuReady = shizukuStatus == ShizukuStatus.READY
    val shellReady = rootGranted || shizukuReady

    var selectedMode by remember { mutableIntStateOf(0) }
    var showSystem by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<InstalledAppUi>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var hasUsagePerm by remember { mutableStateOf(hasUsageStatsPermission(context)) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var busyPackage by remember { mutableStateOf<String?>(null) }
    var compilingPackage by remember { mutableStateOf<String?>(null) }
    var firewallRules by remember { mutableStateOf(RootBridge.getFirewallRules(context)) }
    var busyFirewallUid by remember { mutableStateOf<Int?>(null) }
    var isResettingFirewall by remember { mutableStateOf(false) }
    var actionFeedback by remember { mutableStateOf<Pair<String, Boolean>?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasUsagePerm = hasUsageStatsPermission(context)
                ShizukuBridge.refreshStatus(context)
                firewallRules = RootBridge.getFirewallRules(context)
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(refreshTick) {
        if (apps.isEmpty()) isLoading = true
        hasUsagePerm = hasUsageStatsPermission(context)
        firewallRules = RootBridge.getFirewallRules(context)
        apps = withContext(Dispatchers.IO) {
            loadAllInstalledApps(context, hasUsagePerm = hasUsagePerm)
        }
        isLoading = false
    }

    val filteredApps = remember(apps, selectedMode, showSystem, searchQuery) {
        if (selectedMode == 2) {
            emptyList()
        } else {
            val baseApps = if (selectedMode == 3) {
                apps.filter { it.uid >= 10000 }
            } else {
                apps.filter { showSystem || !it.isSystem }
            }
            val modeFiltered = when (selectedMode) {
                1 -> baseApps
                    .filter { it.grantedSensitivePerms.isNotEmpty() }
                    .sortedByDescending { it.grantedSensitivePerms.size }
                3 -> baseApps.sortedBy { it.label.lowercase() }
                else -> baseApps
            }
            if (searchQuery.isBlank()) {
                modeFiltered
            } else {
                val q = searchQuery.trim().lowercase()
                modeFiltered.filter {
                    it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
                }
            }
        }
    }

    val matchedBloatware = remember(apps, searchQuery) {
        val byPkg = apps.associateBy { it.packageName }
        val matched = ShizukuBridge.SAFE_MIUI_BLOATWARE.mapNotNull { spec ->
            byPkg[spec.packageName]?.let { app -> MatchedBloatwareUi(spec, app) }
        }
        if (searchQuery.isBlank()) {
            matched
        } else {
            val q = searchQuery.trim().lowercase()
            matched.filter {
                it.spec.title.lowercase().contains(q) ||
                    it.spec.description.lowercase().contains(q) ||
                    it.spec.packageName.lowercase().contains(q) ||
                    it.app.label.lowercase().contains(q)
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 12.dp, bottom = 20.dp)
    ) {
        item {
            OxiedCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(14.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OxiedSegmentedTabs(
                        options = listOf("Aplikasi", "Audit", "Bloatware", "Firewall"),
                        selectedIndex = selectedMode,
                        onSelect = {
                            selectedMode = it
                            actionFeedback = null
                            if (it == 3) {
                                firewallRules = RootBridge.getFirewallRules(context)
                            }
                        }
                    )

                    OxiedSearchBar(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = when (selectedMode) {
                            2 -> "Cari bloatware MIUI atau package..."
                            3 -> "Cari aplikasi atau package untuk Firewall..."
                            else -> "Cari nama aplikasi atau package..."
                        }
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val activeBlockedCount = firewallRules.count { (_, mode) -> mode in 1..3 }
                        val headerText = when (selectedMode) {
                            0 -> "${filteredApps.size} aplikasi terpasang"
                            1 -> "${filteredApps.size} aplikasi dengan izin sensitif"
                            2 -> "${matchedBloatware.size} bloatware MIUI terdeteksi"
                            else -> "${filteredApps.size} aplikasi pengguna (UID >= 10000)"
                        }
                        Text(
                            text = headerText,
                            color = OxiedColors.TextMid,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )

                        when (selectedMode) {
                            2 -> {
                                val frozenCount = matchedBloatware.count { !it.app.isEnabled }
                                OxiedPillBadge(
                                    text = "$frozenCount DIBEKUKAN",
                                    color = if (frozenCount > 0) OxiedColors.EmeraldOk else OxiedColors.TextLow
                                )
                            }
                            3 -> {
                                OxiedPillBadge(
                                    text = "$activeBlockedCount DIBLOKIR",
                                    color = if (activeBlockedCount > 0) OxiedColors.DangerRed else OxiedColors.TextLow
                                )
                            }
                            else -> {
                                ScopeTogglePill(
                                    showSystem = showSystem,
                                    onSelectSystem = { showSystem = it }
                                )
                            }
                        }
                    }

                    if (!hasUsagePerm && selectedMode == 0) {
                        OutlinedButton(
                            onClick = {
                                try {
                                    context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                                } catch (_: Throwable) {
                                    Toast.makeText(
                                        context,
                                        "Tidak dapat membuka Akses Pemakaian",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            border = BorderStroke(1.dp, OxiedColors.AmberWarn.copy(alpha = 0.45f)),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Aktifkan Akses Pemakaian (lihat app jarang dibuka)",
                                color = OxiedColors.AmberWarn,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }

                    if (selectedMode == 0) {
                        actionFeedback?.let { (msg, isError) ->
                            FeedbackBanner(msg = msg, isError = isError)
                        }
                    }
                }
            }
        }

        if (selectedMode == 3) {
            item {
                val activeBlockedCount = firewallRules.count { (_, mode) -> mode in 1..3 }
                if (!rootGranted) {
                    OxiedCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                        tint = OxiedColors.AmberWarn,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Kernel Firewall (iptables)",
                                        color = OxiedColors.TextHigh,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                OxiedPillBadge(
                                    text = "BUTUH ROOT",
                                    color = OxiedColors.AmberWarn
                                )
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(OxiedColors.AmberWarn.copy(alpha = 0.14f))
                                    .border(
                                        1.dp,
                                        OxiedColors.AmberWarn.copy(alpha = 0.35f),
                                        RoundedCornerShape(10.dp)
                                    )
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = "Kernel Firewall iptables membutuhkan akses Root (uid=0)",
                                    color = OxiedColors.AmberWarn,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                } else {
                    OxiedCard(
                        modifier = Modifier.fillMaxWidth(),
                        highlighted = true,
                        highlightBorder = OxiedColors.GoldRoot.copy(alpha = 0.55f),
                        contentPadding = PaddingValues(14.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Kernel Firewall (iptables)",
                                        color = OxiedColors.TextHigh,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "$activeBlockedCount aplikasi aktif diblokir",
                                        color = OxiedColors.TextMid,
                                        fontSize = 12.sp
                                    )
                                }
                                OxiedPillBadge(
                                    text = "ROOT AKTIF (uid=0)",
                                    color = OxiedColors.GoldRoot
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        isResettingFirewall = true
                                        actionFeedback = null
                                        val res = RootBridge.clearAllFirewallRules(context)
                                        firewallRules = RootBridge.getFirewallRules(context)
                                        res.onSuccess {
                                            val msg = "Semua aturan Firewall iptables berhasil direset"
                                            actionFeedback = msg to false
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }.onFailure { err ->
                                            val msg = err.message ?: "Gagal mereset aturan Firewall"
                                            actionFeedback = msg to true
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                        isResettingFirewall = false
                                    }
                                },
                                enabled = !isResettingFirewall && busyFirewallUid == null,
                                border = BorderStroke(1.dp, OxiedColors.DangerRed.copy(alpha = 0.45f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (isResettingFirewall) {
                                    CircularProgressIndicator(
                                        color = OxiedColors.DangerRed,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.RestartAlt,
                                        contentDescription = null,
                                        tint = OxiedColors.DangerRed,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    text = "Reset Semua Firewall",
                                    color = OxiedColors.DangerRed,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            actionFeedback?.let { (msg, isError) ->
                                FeedbackBanner(msg = msg, isError = isError)
                            }
                        }
                    }
                }
            }
        }

        if (selectedMode == 2) {
            item {
                val (badgeText, badgeColor) = when {
                    rootGranted -> "ROOT AKTIF (uid=0)" to OxiedColors.GoldRoot
                    shizukuReady -> "SHIZUKU AKTIF (uid=2000)" to OxiedColors.CyanPulse
                    else -> "BUTUH ROOT / SHIZUKU" to OxiedColors.AmberWarn
                }
                OxiedCard(
                    modifier = Modifier.fillMaxWidth(),
                    highlighted = shellReady,
                    highlightBorder = if (rootGranted) OxiedColors.GoldRoot.copy(alpha = 0.55f) else OxiedColors.BorderCyan,
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Pembeku Iklan & Bloatware MIUI",
                                color = OxiedColors.TextHigh,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            OxiedPillBadge(
                                text = badgeText,
                                color = badgeColor
                            )
                        }

                        Text(
                            text = when {
                                rootGranted -> "Bekukan layanan iklan & telemetri MIUI 1-tap via akses Root (uid=0). Paket kritis sistem dilindungi anti-bootloop."
                                shizukuReady -> "Bekukan layanan iklan & telemetri MIUI 1-tap tanpa root via Shizuku (uid=2000). Paket kritis sistem dilindungi anti-bootloop."
                                else -> "Aktifkan akses Root (su) atau Shizuku di tab Shield untuk membekukan atau mengaktifkan kembali paket bloatware MIUI."
                            },
                            color = OxiedColors.TextMid,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )

                        actionFeedback?.let { (msg, isError) ->
                            val bannerColor = if (isError) OxiedColors.DangerRed else OxiedColors.EmeraldOk
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(bannerColor.copy(alpha = 0.14f))
                                    .border(1.dp, bannerColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = msg,
                                    color = bannerColor,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isLoading) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(36.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = OxiedColors.EmberCore)
                }
            }
        } else if (selectedMode == 2) {
            if (matchedBloatware.isEmpty()) {
                item {
                    OxiedCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(24.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerifiedUser,
                                contentDescription = null,
                                tint = OxiedColors.EmeraldOk,
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                text = "Tidak ada bloatware MIUI ditemukan",
                                color = OxiedColors.TextHigh,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = if (searchQuery.isNotBlank()) {
                                    "Tidak ada paket bloatware yang cocok dengan \"$searchQuery\"."
                                } else {
                                    "Daftar paket bloatware aman MIUI tidak terpasang pada perangkat ini."
                                },
                                color = OxiedColors.TextMid,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                items(matchedBloatware, key = { it.spec.packageName }) { item ->
                    BloatwarePackageCard(
                        item = item,
                        shizukuReady = shellReady,
                        isBusy = busyPackage == item.spec.packageName,
                        anyBusy = busyPackage != null,
                        onOpenInfo = { openAppInfo(context, item.spec.packageName) },
                        onToggleEnabled = {
                            val targetEnable = !item.app.isEnabled
                            scope.launch {
                                busyPackage = item.spec.packageName
                                actionFeedback = null
                                val result = ShizukuBridge.setPackageEnabled(
                                    context = context,
                                    packageName = item.spec.packageName,
                                    enabled = targetEnable
                                )
                                result.onSuccess {
                                    val updated = withContext(Dispatchers.IO) {
                                        loadAllInstalledApps(context, hasUsagePerm = hasUsagePerm)
                                    }
                                    apps = updated
                                    val msg = if (targetEnable) {
                                        "${item.spec.title} berhasil diaktifkan kembali"
                                    } else {
                                        "${item.spec.title} berhasil dibekukan"
                                    }
                                    actionFeedback = msg to false
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }.onFailure { err ->
                                    val msg = err.message ?: "Gagal mengubah status ${item.spec.title}"
                                    actionFeedback = msg to true
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                                busyPackage = null
                            }
                        }
                    )
                }
            }
        } else {
            if (filteredApps.isEmpty()) {
                item {
                    OxiedCard(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(24.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Tidak ada aplikasi yang cocok",
                                color = OxiedColors.TextHigh,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Coba ubah filter Pengguna/Semua atau kata kunci pencarian.",
                                color = OxiedColors.TextMid,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            } else {
                items(filteredApps, key = { it.packageName }) { app ->
                    if (selectedMode == 3) {
                        val currentMode = firewallRules[app.uid] ?: 0
                        FirewallAppCard(
                            app = app,
                            mode = currentMode,
                            rootGranted = rootGranted,
                            isBusy = busyFirewallUid == app.uid || isResettingFirewall,
                            anyBusy = busyFirewallUid != null || isResettingFirewall,
                            onToggleWifi = {
                                val nextMode = currentMode xor 1
                                scope.launch {
                                    busyFirewallUid = app.uid
                                    actionFeedback = null
                                    val res = RootBridge.setAppFirewallRule(context, app.uid, nextMode)
                                    firewallRules = RootBridge.getFirewallRules(context)
                                    res.onSuccess {
                                        val blocked = (nextMode and 1) != 0
                                        val msg = "${app.label}: Wi-Fi ${if (blocked) "diblokir" else "diizinkan"}"
                                        actionFeedback = msg to false
                                    }.onFailure { err ->
                                        val msg = err.message ?: "Gagal mengatur firewall Wi-Fi ${app.label}"
                                        actionFeedback = msg to true
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                    busyFirewallUid = null
                                }
                            },
                            onToggleCellular = {
                                val nextMode = currentMode xor 2
                                scope.launch {
                                    busyFirewallUid = app.uid
                                    actionFeedback = null
                                    val res = RootBridge.setAppFirewallRule(context, app.uid, nextMode)
                                    firewallRules = RootBridge.getFirewallRules(context)
                                    res.onSuccess {
                                        val blocked = (nextMode and 2) != 0
                                        val msg = "${app.label}: Seluler ${if (blocked) "diblokir" else "diizinkan"}"
                                        actionFeedback = msg to false
                                    }.onFailure { err ->
                                        val msg = err.message ?: "Gagal mengatur firewall Seluler ${app.label}"
                                        actionFeedback = msg to true
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                    busyFirewallUid = null
                                }
                            },
                            onOpenInfo = { openAppInfo(context, app.packageName) }
                        )
                    } else {
                        InstalledAppCard(
                            app = app,
                            auditMode = selectedMode == 1,
                            rootGranted = rootGranted,
                            isCompiling = compilingPackage == app.packageName,
                            anyCompiling = compilingPackage != null,
                            onCompileArt = {
                                scope.launch {
                                    compilingPackage = app.packageName
                                    actionFeedback = null
                                    val res = RootBridge.compileApp(app.packageName, "speed-profile")
                                    res.onSuccess {
                                        val msg = "Optimasi ART (speed-profile) selesai: ${app.label}"
                                        actionFeedback = msg to false
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        val msg = err.message ?: "Gagal optimasi ART ${app.label}"
                                        actionFeedback = msg to true
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                    compilingPackage = null
                                }
                            },
                            onOpenInfo = { openAppInfo(context, app.packageName) },
                            onUninstall = {
                                val intent = Intent(Intent.ACTION_DELETE).apply {
                                    data = Uri.parse("package:${app.packageName}")
                                }
                                try {
                                    context.startActivity(intent)
                                } catch (_: Throwable) {
                                    Toast.makeText(
                                        context,
                                        "Tidak dapat membuka uninstall untuk ${app.label}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScopeTogglePill(
    showSystem: Boolean,
    onSelectSystem: (Boolean) -> Unit
) {
    val shape = RoundedCornerShape(12.dp)
    val innerShape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(OxiedColors.Surface2)
            .border(1.dp, OxiedColors.BorderHairline, shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ScopePillItem(
            label = "Pengguna",
            selected = !showSystem,
            shape = innerShape,
            onClick = { onSelectSystem(false) }
        )
        ScopePillItem(
            label = "Semua",
            selected = showSystem,
            shape = innerShape,
            onClick = { onSelectSystem(true) }
        )
    }
}

@Composable
private fun ScopePillItem(
    label: String,
    selected: Boolean,
    shape: RoundedCornerShape,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(shape)
            .then(
                if (selected) {
                    Modifier
                        .background(OxiedColors.EmberCore.copy(alpha = 0.22f), shape)
                        .border(1.dp, OxiedColors.BorderGlow, shape)
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) OxiedColors.TextHigh else OxiedColors.TextMid,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun InstalledAppCard(
    app: InstalledAppUi,
    auditMode: Boolean,
    rootGranted: Boolean,
    isCompiling: Boolean,
    anyCompiling: Boolean,
    onCompileArt: () -> Unit,
    onOpenInfo: () -> Unit,
    onUninstall: () -> Unit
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
            AppIconBox(icon = app.icon, label = app.label)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = app.label,
                        color = OxiedColors.TextHigh,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (!app.isEnabled) {
                        OxiedPillBadge(
                            text = "DIBEKUKAN",
                            color = OxiedColors.EmeraldOk
                        )
                    }
                }

                if (auditMode) {
                    val permCount = app.grantedSensitivePerms.size
                    val riskColor = when {
                        permCount >= 4 -> OxiedColors.DangerRed
                        permCount >= 2 -> OxiedColors.AmberWarn
                        else -> OxiedColors.EmeraldOk
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OxiedPillBadge(
                            text = riskBadge(permCount),
                            color = riskColor
                        )
                    }
                    Text(
                        text = app.grantedSensitivePerms.joinToString(", "),
                        color = OxiedColors.TextMid,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OxiedPillBadge(
                            text = formatSizeOnly(app.apkSizeBytes),
                            color = OxiedColors.CyanPulse
                        )
                        if (app.lastTimeUsedMs > 0L) {
                            val dateStr = SimpleDateFormat("dd MMM", Locale.getDefault())
                                .format(Date(app.lastTimeUsedMs))
                            Text(
                                text = "Dipakai $dateStr",
                                color = OxiedColors.TextMid,
                                fontSize = 11.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                Text(
                    text = app.packageName,
                    color = OxiedColors.TextLow,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!auditMode && rootGranted) {
                    IconButton(
                        onClick = onCompileArt,
                        enabled = !anyCompiling,
                        modifier = Modifier.size(36.dp)
                    ) {
                        if (isCompiling) {
                            CircularProgressIndicator(
                                color = OxiedColors.GoldRoot,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Bolt,
                                contentDescription = "Optimasi ART",
                                tint = OxiedColors.GoldRoot,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }
                IconButton(
                    onClick = onOpenInfo,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Info Aplikasi",
                        tint = OxiedColors.TextMid,
                        modifier = Modifier.size(20.dp)
                    )
                }
                if (!app.isSystem) {
                    IconButton(
                        onClick = onUninstall,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Uninstall",
                            tint = OxiedColors.EmberCore,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FeedbackBanner(msg: String, isError: Boolean) {
    val bannerColor = if (isError) OxiedColors.DangerRed else OxiedColors.EmeraldOk
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bannerColor.copy(alpha = 0.14f))
            .border(1.dp, bannerColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = msg,
            color = bannerColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun FirewallAppCard(
    app: InstalledAppUi,
    mode: Int,
    rootGranted: Boolean,
    isBusy: Boolean,
    anyBusy: Boolean,
    onToggleWifi: () -> Unit,
    onToggleCellular: () -> Unit,
    onOpenInfo: () -> Unit
) {
    val wifiBlocked = (mode and 1) != 0
    val cellBlocked = (mode and 2) != 0
    val isAnyBlocked = wifiBlocked || cellBlocked
    val statusBadgeText = when (mode) {
        1 -> "WI-FI BLOK"
        2 -> "SELULER BLOK"
        3 -> "SEMUA BLOK"
        else -> "DIIZINKAN"
    }
    val statusBadgeColor = if (isAnyBlocked) OxiedColors.DangerRed else OxiedColors.EmeraldOk

    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = isAnyBlocked,
        highlightBorder = OxiedColors.DangerRed.copy(alpha = 0.45f),
        contentPadding = PaddingValues(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppIconBox(icon = app.icon, label = app.label)

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = app.label,
                        color = OxiedColors.TextHigh,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${app.packageName} • UID ${app.uid}",
                        color = OxiedColors.TextLow,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OxiedPillBadge(
                    text = statusBadgeText,
                    color = statusBadgeColor
                )
            }

            HorizontalDivider(color = OxiedColors.BorderHairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenInfo,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Info Aplikasi",
                        tint = OxiedColors.TextMid,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            color = OxiedColors.GoldRoot,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    FirewallTogglePill(
                        label = "Wi-Fi",
                        blocked = wifiBlocked,
                        enabled = rootGranted && !anyBusy,
                        onClick = onToggleWifi
                    )
                    FirewallTogglePill(
                        label = "Seluler",
                        blocked = cellBlocked,
                        enabled = rootGranted && !anyBusy,
                        onClick = onToggleCellular
                    )
                }
            }
        }
    }
}

@Composable
private fun FirewallTogglePill(
    label: String,
    blocked: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(10.dp)
    val accentColor = if (blocked) OxiedColors.DangerRed else OxiedColors.EmeraldOk
    val bgColor = when {
        !enabled -> OxiedColors.Surface2.copy(alpha = 0.6f)
        blocked -> OxiedColors.DangerRed.copy(alpha = 0.20f)
        else -> OxiedColors.Surface2
    }
    val borderColor = when {
        !enabled -> OxiedColors.BorderHairline
        blocked -> OxiedColors.DangerRed.copy(alpha = 0.55f)
        else -> OxiedColors.BorderHairline
    }
    val textColor = when {
        !enabled -> OxiedColors.TextLow
        blocked -> OxiedColors.DangerRed
        else -> OxiedColors.TextHigh
    }

    Row(
        modifier = Modifier
            .clip(shape)
            .background(bgColor, shape)
            .border(1.dp, borderColor, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(RoundedCornerShape(50))
                .background(if (enabled) accentColor else OxiedColors.TextLow)
        )
        Text(
            text = if (blocked) "$label Blok" else label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun BloatwarePackageCard(
    item: MatchedBloatwareUi,
    shizukuReady: Boolean,
    isBusy: Boolean,
    anyBusy: Boolean,
    onOpenInfo: () -> Unit,
    onToggleEnabled: () -> Unit
) {
    val isFrozen = !item.app.isEnabled
    OxiedCard(
        modifier = Modifier.fillMaxWidth(),
        highlighted = isFrozen,
        highlightBorder = OxiedColors.EmeraldOk.copy(alpha = 0.4f),
        contentPadding = PaddingValues(14.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppIconBox(icon = item.app.icon, label = item.spec.title)

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = item.spec.title,
                        color = OxiedColors.TextHigh,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = item.spec.packageName,
                        color = OxiedColors.TextLow,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OxiedPillBadge(
                    text = if (isFrozen) "DIBEKUKAN" else "AKTIF",
                    color = if (isFrozen) OxiedColors.EmeraldOk else OxiedColors.AmberWarn
                )
            }

            Text(
                text = item.spec.description,
                color = OxiedColors.TextMid,
                fontSize = 12.sp,
                lineHeight = 16.sp
            )

            HorizontalDivider(color = OxiedColors.BorderHairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = onOpenInfo,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Info Paket",
                        tint = OxiedColors.TextMid,
                        modifier = Modifier.size(19.dp)
                    )
                }

                Button(
                    onClick = onToggleEnabled,
                    enabled = shizukuReady && !anyBusy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isFrozen) OxiedColors.EmeraldOk else OxiedColors.CyanPulse,
                        contentColor = Color(0xFF07080C),
                        disabledContainerColor = OxiedColors.Surface2,
                        disabledContentColor = OxiedColors.TextLow
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            color = Color(0xFF07080C),
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    } else {
                        Icon(
                            imageVector = if (isFrozen) Icons.Rounded.PlayArrow else Icons.Rounded.AcUnit,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = if (isFrozen) "Aktifkan" else "Bekukan",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun AppIconBox(
    icon: ImageBitmap?,
    label: String
) {
    val shape = RoundedCornerShape(12.dp)
    if (icon != null) {
        Image(
            bitmap = icon,
            contentDescription = label,
            modifier = Modifier
                .size(44.dp)
                .clip(shape)
        )
    } else {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(shape)
                .background(OxiedColors.Surface2)
                .border(1.dp, OxiedColors.BorderHairline, shape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Android,
                contentDescription = label,
                tint = OxiedColors.TextLow,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

private fun openAppInfo(context: Context, packageName: String) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.parse("package:$packageName")
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (_: Throwable) {
        Toast.makeText(context, "Gagal membuka info $packageName", Toast.LENGTH_SHORT).show()
    }
}

private fun hasUsageStatsPermission(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
    } else {
        @Suppress("DEPRECATION")
        appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )
    }
    return mode == AppOpsManager.MODE_ALLOWED
}

@Suppress("DEPRECATION")
private fun loadAllInstalledApps(
    context: Context,
    hasUsagePerm: Boolean
): List<InstalledAppUi> {
    val pm = context.packageManager
    val usageMap = if (hasUsagePerm) {
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        val end = System.currentTimeMillis()
        val start = end - 30L * 24L * 60L * 60L * 1000L
        usm?.queryUsageStats(UsageStatsManager.INTERVAL_MONTHLY, start, end)
            ?.associate { it.packageName to it.lastTimeUsed }
            ?: emptyMap()
    } else {
        emptyMap()
    }

    val flags = PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS
    val packages = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(flags.toLong()))
    } else {
        pm.getInstalledPackages(flags)
    }

    return packages.mapNotNull { pkg ->
        val info = pkg.applicationInfo ?: return@mapNotNull null
        val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        val label = try {
            info.loadLabel(pm).toString()
        } catch (_: Throwable) {
            info.packageName
        }
        val size = info.sourceDir?.let { File(it).length() } ?: 0L
        val icon = try {
            info.loadIcon(pm).toBitmap(88, 88).asImageBitmap()
        } catch (_: Throwable) {
            null
        }
        val sensitive = extractGrantedSensitivePerms(pkg)
        InstalledAppUi(
            packageName = info.packageName,
            uid = info.uid,
            label = label,
            apkSizeBytes = size,
            isSystem = isSys,
            isEnabled = info.enabled,
            lastTimeUsedMs = usageMap[info.packageName] ?: 0L,
            icon = icon,
            grantedSensitivePerms = sensitive
        )
    }.sortedByDescending { it.apkSizeBytes }
}

private val SENSITIVE_PERM_LABELS = mapOf(
    "android.permission.ACCESS_BACKGROUND_LOCATION" to "Lokasi Latar Belakang",
    "android.permission.ACCESS_FINE_LOCATION" to "Lokasi Presisi",
    "android.permission.CAMERA" to "Kamera",
    "android.permission.RECORD_AUDIO" to "Mikrofon",
    "android.permission.READ_SMS" to "Baca SMS",
    "android.permission.RECEIVE_SMS" to "Terima SMS",
    "android.permission.SEND_SMS" to "Kirim SMS",
    "android.permission.READ_CONTACTS" to "Kontak",
    "android.permission.READ_CALL_LOG" to "Log Panggilan",
    "android.permission.REQUEST_INSTALL_PACKAGES" to "Pasang APK",
    "android.permission.SYSTEM_ALERT_WINDOW" to "Overlay Layar"
)

private fun extractGrantedSensitivePerms(pkg: PackageInfo): List<String> {
    val req = pkg.requestedPermissions ?: return emptyList()
    val flags = pkg.requestedPermissionsFlags ?: return emptyList()
    val result = mutableListOf<String>()
    for (i in req.indices) {
        val isGranted = i < flags.size && (flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
        if (isGranted) {
            SENSITIVE_PERM_LABELS[req[i]]?.let { result.add(it) }
        }
    }
    return result.distinct()
}

private fun riskBadge(count: Int): String = when {
    count >= 4 -> "Risiko Tinggi ($count)"
    count >= 2 -> "Sedang ($count)"
    else -> "Rendah ($count)"
}

private fun formatSizeOnly(bytes: Long): String {
    val mb = bytes / (1024f * 1024f)
    return String.format(Locale.getDefault(), "%.1f MB", mb)
}

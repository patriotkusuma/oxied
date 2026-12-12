package com.oxied.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.os.IBinder
import android.os.RemoteException
import android.os.StatFs
import android.view.inputmethod.InputMethodManager
import com.oxied.app.nativebridge.OxiedNative
import com.oxied.app.root.RootBridge
import com.oxied.app.root.RootStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import rikka.shizuku.Shizuku

enum class ShizukuStatus {
    NOT_INSTALLED,
    NOT_RUNNING,
    PERMISSION_REQUIRED,
    READY
}

data class BoostReport(
    val stoppedCount: Int,
    val freedRamMb: Long,
    val perfModeApplied: Boolean
)

data class BloatwareSpec(
    val packageName: String,
    val title: String,
    val description: String
)

object ShizukuBridge {
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val SHIZUKU_URL = "https://shizuku.rikka.app/"
    private const val BIND_TIMEOUT_MS = 8_000L

    val SAFE_MIUI_BLOATWARE: List<BloatwareSpec> = listOf(
        BloatwareSpec(
            "com.miui.msa.global",
            "MSA (MIUI System Ads)",
            "Daemon utama penampil iklan di aplikasi sistem MIUI"
        ),
        BloatwareSpec(
            "com.miui.analytics",
            "MIUI Analytics",
            "Pelacak perilaku pengguna & telemetri iklan Xiaomi"
        ),
        BloatwareSpec(
            "com.xiaomi.mipicks",
            "GetApps",
            "Toko aplikasi bawaan sumber notifikasi promosi & rekomendasi"
        ),
        BloatwareSpec(
            "com.miui.Daemon",
            "MIUI Daemon",
            "Pengumpul statistik diagnostik latar belakang"
        ),
        BloatwareSpec(
            "com.miui.hybrid",
            "Quick Apps",
            "Kerangka aplikasi instan yang sering dipakai pop-up promosi"
        ),
        BloatwareSpec(
            "com.miui.hybrid.accessory",
            "Quick Apps Service",
            "Layanan pendukung Quick Apps latar belakang"
        ),
        BloatwareSpec(
            "com.miui.videoplayer",
            "Mi Video",
            "Pemutar video bawaan dengan iklan & notifikasi rekomendasi"
        ),
        BloatwareSpec(
            "com.miui.player",
            "Mi Music",
            "Pemutar musik bawaan dengan konten promosi online"
        ),
        BloatwareSpec(
            "com.mi.globalbrowser",
            "Mi Browser",
            "Peramban bawaan dengan feed berita & iklan"
        ),
        BloatwareSpec(
            "com.xiaomi.glgm",
            "Game Center",
            "Pusat promosi game bawaan Xiaomi"
        ),
        BloatwareSpec(
            "com.miui.yellowpage",
            "Yellow Pages",
            "Direktori nomor komersial & promosi Xiaomi"
        ),
        BloatwareSpec(
            "com.miui.bugreport",
            "Mi Feedback",
            "Layanan pelaporan log & umpan balik latar belakang"
        ),
        BloatwareSpec(
            "com.xiaomi.payment",
            "Mi Coin Payment",
            "Layanan pembayaran koin tema/promosi Xiaomi"
        ),
        BloatwareSpec(
            "com.mipay.wallet.id",
            "Mi Pay ID",
            "Dompet digital bawaan Xiaomi"
        ),
        BloatwareSpec(
            "com.mipay.wallet.in",
            "Mi Pay IN",
            "Dompet digital bawaan Xiaomi"
        )
    )

    private val _status = MutableStateFlow(ShizukuStatus.NOT_INSTALLED)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    private val _uid = MutableStateFlow(-1)
    val uid: StateFlow<Int> = _uid.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var listenersRegistered = false

    @Volatile
    private var cachedService: IOxiedShellService? = null

    private val bindMutex = Mutex()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        appContext?.let { refreshStatus(it) }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        cachedService = null
        appContext?.let { refreshStatus(it) }
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        appContext?.let { refreshStatus(it) } ?: run {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                _status.value = ShizukuStatus.READY
            } else {
                _status.value = ShizukuStatus.PERMISSION_REQUIRED
            }
        }
    }

    fun registerListeners(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!listenersRegistered) {
            try {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
                listenersRegistered = true
            } catch (_: Throwable) {
            }
        }
        refreshStatus(ctx)
    }

    fun unregisterListeners() {
        if (!listenersRegistered) return
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        } catch (_: Throwable) {
        } finally {
            listenersRegistered = false
        }
    }

    fun refreshStatus(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        try {
            val binderAlive = try {
                Shizuku.pingBinder()
            } catch (_: Throwable) {
                false
            }

            if (!binderAlive) {
                cachedService = null
                _uid.value = -1
                _status.value = if (isShizukuInstalled(ctx)) {
                    ShizukuStatus.NOT_RUNNING
                } else {
                    ShizukuStatus.NOT_INSTALLED
                }
                return
            }

            val granted = try {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }

            if (granted) {
                val currentUid = try {
                    Shizuku.getUid()
                } catch (_: Throwable) {
                    -1
                }
                _uid.value = currentUid
                _status.value = ShizukuStatus.READY
            } else {
                _uid.value = -1
                _status.value = ShizukuStatus.PERMISSION_REQUIRED
            }
        } catch (_: Throwable) {
            _uid.value = -1
            _status.value = if (isShizukuInstalled(ctx)) {
                ShizukuStatus.NOT_RUNNING
            } else {
                ShizukuStatus.NOT_INSTALLED
            }
        }
    }

    fun requestPermission(requestCode: Int = 1001) {
        try {
            if (Shizuku.pingBinder() && !Shizuku.isPreV11()) {
                if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                    Shizuku.requestPermission(requestCode)
                }
            }
        } catch (_: Throwable) {
        }
    }

    fun hasShellOrRootPrivilege(): Boolean =
        RootBridge.status.value == RootStatus.GRANTED || _status.value == ShizukuStatus.READY

    fun openShizukuAppOrWebsite(context: Context) {
        val ctx = context.applicationContext
        try {
            if (isShizukuInstalled(ctx)) {
                val launchIntent = ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                if (launchIntent != null) {
                    launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    ctx.startActivity(launchIntent)
                    return
                }
            }
            val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_URL)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(webIntent)
        } catch (_: Throwable) {
        }
    }

    suspend fun runValidatedAction(
        context: Context,
        action: String,
        target: String = ""
    ): Result<String> {
        val ctx = context.applicationContext
        return try {
            val planJson = OxiedNative.validateShizukuCommand(action, target)
            val plan = JSONObject(planJson)
            if (!plan.optBoolean("allowed", false)) {
                val reason = plan.optString("reason", "Command denied by validator")
                return Result.failure(IllegalArgumentException(reason))
            }

            val argsJson = plan.optJSONArray("args")
                ?: return Result.failure(IllegalStateException("Missing args in validator output"))
            val argsArray = Array(argsJson.length()) { i -> argsJson.getString(i) }
            if (argsArray.isEmpty()) {
                return Result.failure(IllegalStateException("Empty command args"))
            }

            if (RootBridge.status.value == RootStatus.GRANTED) {
                return RootBridge.execRawArgsAsRoot(argsArray)
            }

            val binderAlive = try {
                Shizuku.pingBinder()
            } catch (_: Throwable) {
                false
            }
            if (!binderAlive) {
                return Result.failure(IllegalStateException("Shizuku binder is not running"))
            }
            val permitted = try {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
            if (!permitted) {
                return Result.failure(SecurityException("Shizuku permission not granted"))
            }

            val service = getOrBindShellService(ctx)
            val execResult = withContext(Dispatchers.IO) {
                try {
                    service.execCommand(argsArray)
                } catch (e: RemoteException) {
                    cachedService = null
                    throw e
                }
            }
            Result.success(execResult)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun trimSystemCaches(context: Context): Result<Long> {
        val ctx = context.applicationContext
        return try {
            val beforeAvail = withContext(Dispatchers.IO) {
                StatFs(Environment.getExternalStorageDirectory().path).availableBytes
            }

            val firstResult = runValidatedAction(ctx, "trim_caches", "")
            val firstJson = firstResult.getOrElse { return Result.failure(it) }
            val firstExit = JSONObject(firstJson).optInt("exit_code", -1)

            if (firstExit != 0) {
                val retryResult = runValidatedAction(ctx, "cmd_trim_caches", "")
                val retryJson = retryResult.getOrElse { return Result.failure(it) }
                val retryObj = JSONObject(retryJson)
                val retryExit = retryObj.optInt("exit_code", -1)
                if (retryExit != 0) {
                    val stderr = retryObj.optString("stderr", "").ifBlank {
                        "trim-caches failed with exit code $retryExit"
                    }
                    return Result.failure(IllegalStateException(stderr))
                }
            }

            delay(400L)
            val afterAvail = withContext(Dispatchers.IO) {
                StatFs(Environment.getExternalStorageDirectory().path).availableBytes
            }
            Result.success((afterAvail - beforeAvail).coerceAtLeast(0L))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun setPackageEnabled(
        context: Context,
        packageName: String,
        enabled: Boolean
    ): Result<Boolean> {
        val action = if (enabled) "enable_pkg" else "disable_pkg"
        val raw = runValidatedAction(context, action, packageName).getOrElse {
            return Result.failure(it)
        }
        return parseShellSuccess(raw, "$action failed for $packageName")
    }

    suspend fun setFixedPerformanceMode(
        context: Context,
        enabled: Boolean
    ): Result<Boolean> {
        val action = if (enabled) "perf_mode_on" else "perf_mode_off"
        val raw = runValidatedAction(context, action, "").getOrElse {
            return Result.failure(it)
        }
        return parseShellSuccess(raw, "$action failed")
    }

    @Suppress("DEPRECATION")
    suspend fun boostForGame(
        context: Context,
        targetGamePkg: String = "",
        enablePerfMode: Boolean = false
    ): Result<BoostReport> {
        val ctx = context.applicationContext
        return try {
            if (RootBridge.status.value != RootStatus.GRANTED) {
                val binderAlive = try {
                    Shizuku.pingBinder()
                } catch (_: Throwable) {
                    false
                }
                if (!binderAlive) {
                    return Result.failure(IllegalStateException("Shizuku binder is not running"))
                }
                val permitted = try {
                    Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
                } catch (_: Throwable) {
                    false
                }
                if (!permitted) {
                    return Result.failure(SecurityException("Shizuku permission not granted"))
                }
            }

            val beforeKb = withContext(Dispatchers.IO) { readAvailableRamKb() }

            val protectedSet = buildSet {
                if (targetGamePkg.isNotBlank()) add(targetGamePkg.trim())
                add(ctx.packageName)
                add(SHIZUKU_PACKAGE)
                add("com.whatsapp")
                add("com.whatsapp.w4b")
                add("org.telegram.messenger")
                add("com.android.deskclock")

                try {
                    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                    imm?.enabledInputMethodList?.forEach { imi ->
                        imi.packageName?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                } catch (_: Throwable) {
                }

                try {
                    val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    ctx.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
                        ?.activityInfo?.packageName?.takeIf { it.isNotBlank() }?.let { add(it) }
                } catch (_: Throwable) {
                }
            }

            val candidates = withContext(Dispatchers.IO) {
                ctx.packageManager.getInstalledApplications(0)
                    .asSequence()
                    .filter { app ->
                        (app.flags and ApplicationInfo.FLAG_SYSTEM) == 0 &&
                            (app.flags and ApplicationInfo.FLAG_STOPPED) == 0 &&
                            app.packageName !in protectedSet
                    }
                    .map { it.packageName }
                    .distinct()
                    .take(25)
                    .toList()
            }

            var stoppedCount = 0
            for (pkg in candidates) {
                val res = runValidatedAction(ctx, "force_stop", pkg)
                val raw = res.getOrNull() ?: continue
                if (JSONObject(raw).optInt("exit_code", -1) == 0) {
                    stoppedCount++
                }
            }

            val perfApplied = if (enablePerfMode) {
                setFixedPerformanceMode(ctx, true).getOrDefault(false)
            } else {
                false
            }

            delay(300L)
            val afterKb = withContext(Dispatchers.IO) { readAvailableRamKb() }
            val freedMb = (afterKb - beforeKb).coerceAtLeast(0L) / 1024L
            Result.success(BoostReport(stoppedCount, freedMb, perfApplied))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun parseShellSuccess(rawJson: String, fallbackMessage: String): Result<Boolean> {
        return try {
            val obj = JSONObject(rawJson)
            val exitCode = obj.optInt("exit_code", -1)
            if (exitCode == 0) {
                Result.success(true)
            } else {
                val stderr = obj.optString("stderr", "").ifBlank {
                    "$fallbackMessage (exit code $exitCode)"
                }
                Result.failure(IllegalStateException(stderr))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun readAvailableRamKb(): Long {
        return try {
            val metricsJson = OxiedNative.getSystemMetrics()
            JSONObject(metricsJson).optLong("mem_available_kb", 0L)
        } catch (_: Throwable) {
            0L
        }
    }

    private suspend fun getOrBindShellService(context: Context): IOxiedShellService {
        val existing = cachedService
        if (existing != null) {
            val alive = try {
                existing.asBinder().isBinderAlive && existing.asBinder().pingBinder()
            } catch (_: Throwable) {
                false
            }
            if (alive) return existing
            cachedService = null
        }

        return bindMutex.withLock {
            val recheck = cachedService
            if (recheck != null) {
                val alive = try {
                    recheck.asBinder().isBinderAlive && recheck.asBinder().pingBinder()
                } catch (_: Throwable) {
                    false
                }
                if (alive) return@withLock recheck
                cachedService = null
            }

            val deferred = CompletableDeferred<IOxiedShellService>()
            val userServiceArgs = Shizuku.UserServiceArgs(
                ComponentName(context.packageName, OxiedShellService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("shizuku_shell")
                .debuggable(false)
                .version(4)

            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                    if (service != null && service.pingBinder()) {
                        val stub = IOxiedShellService.Stub.asInterface(service)
                        cachedService = stub
                        if (!deferred.isCompleted) {
                            deferred.complete(stub)
                        }
                    } else if (!deferred.isCompleted) {
                        deferred.completeExceptionally(
                            IllegalStateException("Received null or dead Shizuku UserService binder")
                        )
                    }
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    cachedService = null
                    if (!deferred.isCompleted) {
                        deferred.completeExceptionally(
                            IllegalStateException("Shizuku UserService disconnected")
                        )
                    }
                }
            }

            withContext(Dispatchers.Main) {
                Shizuku.bindUserService(userServiceArgs, connection)
            }

            try {
                withTimeout(BIND_TIMEOUT_MS) {
                    deferred.await()
                }
            } catch (t: Throwable) {
                withContext(Dispatchers.Main) {
                    try {
                        Shizuku.unbindUserService(userServiceArgs, connection, true)
                    } catch (_: Throwable) {
                    }
                }
                throw t
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun isShizukuInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        } catch (_: Throwable) {
            false
        }
    }
}

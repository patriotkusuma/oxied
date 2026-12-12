package com.oxied.app.root

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.oxied.app.nativebridge.OxiedNative
import com.oxied.app.shizuku.ShizukuStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class RootStatus {
    NOT_AVAILABLE,
    DENIED_OR_PENDING,
    GRANTED
}

enum class PrivilegeTier {
    NON_ROOT,
    SHIZUKU,
    ROOT
}

data class KernelSnapshot(
    val kernelVersion: String,
    val cpu0Gov: String,
    val cpu0CurMhz: Int,
    val cpu0MaxMhz: Int,
    val cpu0AvailGovs: List<String>,
    val cpu4Gov: String,
    val cpu4CurMhz: Int,
    val cpu4MaxMhz: Int,
    val cpu4AvailGovs: List<String>,
    val gpuGov: String,
    val gpuCurMhz: Int,
    val gpuAvailGovs: List<String>,
    val swappiness: Int,
    val zramMb: Long,
    val ioSchedulerActive: String,
    val ioAvailSchedulers: List<String>,
    val ioReadAheadKb: Int,
    val hostsModuleActive: Boolean,
    val cpuTempC: Float = 0f,
    val gpuTempC: Float = 0f,
    val batTempC: Float = 0f,
    val skinTempC: Float = 0f,
    val chargingNodeSupported: Boolean = false,
    val chargingSuspended: Boolean = false,
    val zramCompActive: String = "",
    val zramCompAvail: List<String> = emptyList(),
    val vfsCachePressure: Int = 100,
    val dirtyRatio: Int = 20,
    val phantomProcessesUnlocked: Boolean = false,
    val tcpCongestionActive: String = "",
    val tcpCongestionAvail: List<String> = emptyList(),
    val tcpFastOpen: Int = 1,
    val powerKeeperTamed: Boolean = false,
    val animScale: String = "1.0",
    val miuiFastAnim: Boolean = false,
    val ioStatsOff: Boolean = false
)

data class GameHudTelemetry(
    val drmFps: Float = 0f,
    val surfaceFlingerFrames: Long = -1L,
    val cpuTempC: Float = 0f,
    val batTempC: Float = 0f,
    val chargingSuspended: Boolean = false,
    val cpu4Gov: String = ""
)

object RootBridge {
    private const val PROBE_TIMEOUT_SECONDS = 6L
    private const val COMMAND_TIMEOUT_SECONDS = 25L
    private const val FIREWALL_PREFS_NAME = "oxied_firewall_prefs"
    private const val KEY_FIREWALL_RULES = "rules_json"

    private val STANDARD_SU_PATHS = listOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/product/bin/su",
        "/system_ext/bin/su",
        "/vendor/bin/su",
        "/debug_ramdisk/su",
        "/data/adb/ksu/bin/su",
        "/data/adb/ap/bin/su"
    )

    private data class SuExecResult(
        val exitCode: Int,
        val stdout: String,
        val stderr: String
    )

    private val _status = MutableStateFlow(RootStatus.NOT_AVAILABLE)
    val status: StateFlow<RootStatus> = _status.asStateFlow()

    fun currentTier(rootStatus: RootStatus, shizukuStatus: ShizukuStatus): PrivilegeTier {
        return when {
            rootStatus == RootStatus.GRANTED -> PrivilegeTier.ROOT
            shizukuStatus == ShizukuStatus.READY -> PrivilegeTier.SHIZUKU
            else -> PrivilegeTier.NON_ROOT
        }
    }

    fun hasSuBinary(): Boolean {
        for (path in STANDARD_SU_PATHS) {
            val file = File(path)
            if (file.exists() && !file.isDirectory) return true
        }
        val pathEnv = System.getenv("PATH").orEmpty()
        for (dir in pathEnv.split(File.pathSeparatorChar)) {
            if (dir.isBlank()) continue
            val candidate = File(dir, "su")
            if (candidate.exists() && !candidate.isDirectory) return true
        }
        return false
    }

    suspend fun probeRoot(forcePrompt: Boolean = false): RootStatus {
        if (!forcePrompt && !hasSuBinary()) {
            _status.value = RootStatus.NOT_AVAILABLE
            return RootStatus.NOT_AVAILABLE
        }

        val execResult = runSuCommand("id", timeoutSeconds = PROBE_TIMEOUT_SECONDS)
        val nextStatus = execResult.fold(
            onSuccess = { res ->
                if (res.exitCode == 0 && res.stdout.contains("uid=0")) {
                    RootStatus.GRANTED
                } else {
                    RootStatus.DENIED_OR_PENDING
                }
            },
            onFailure = { err ->
                if (err is IOException && !hasSuBinary()) {
                    RootStatus.NOT_AVAILABLE
                } else {
                    RootStatus.DENIED_OR_PENDING
                }
            }
        )
        _status.value = nextStatus
        return nextStatus
    }

    suspend fun execRawArgsAsRoot(args: Array<String>): Result<String> {
        if (args.isEmpty()) {
            return Result.failure(IllegalArgumentException("Empty command args"))
        }
        val joined = args.joinToString(" ") { shellSingleQuote(it) }
        return runSuCommand(joined, timeoutSeconds = COMMAND_TIMEOUT_SECONDS).map { res ->
            JSONObject().apply {
                put("exit_code", res.exitCode)
                put("stdout", res.stdout)
                put("stderr", res.stderr)
            }.toString()
        }
    }

    suspend fun runKernelAction(
        action: String,
        param1: String = "",
        param2: String = "",
        timeoutSeconds: Long = COMMAND_TIMEOUT_SECONDS
    ): Result<String> {
        return try {
            val planJson = OxiedNative.buildKernelCommand(action, param1, param2)
            val plan = JSONObject(planJson)
            if (!plan.optBoolean("allowed", false)) {
                val reason = plan.optString("reason", "Command denied by kernel validator")
                return Result.failure(IllegalArgumentException(reason))
            }
            val script = plan.optString("script", "")
            if (script.isBlank()) {
                return Result.failure(IllegalStateException("Empty kernel script"))
            }

            val res = runSuCommand(script, timeoutSeconds = timeoutSeconds)
                .getOrElse { return Result.failure(it) }

            if (res.exitCode == 0) {
                Result.success(res.stdout)
            } else {
                val errMsg = res.stderr.trim().ifBlank {
                    "Kernel action '$action' failed (exit code ${res.exitCode})"
                }
                Result.failure(IllegalStateException(errMsg))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun readKernelSnapshot(): KernelSnapshot {
        if (_status.value != RootStatus.GRANTED) {
            return emptySnapshot(readKernelVersionFallback())
        }

        val raw = runKernelAction("read_kernel_snapshot").getOrElse {
            return emptySnapshot(readKernelVersionFallback())
        }

        val values = HashMap<String, String>()
        raw.lineSequence().forEach { line ->
            val eqIdx = line.indexOf('=')
            if (eqIdx > 0) {
                val key = line.substring(0, eqIdx).trim()
                val value = line.substring(eqIdx + 1).trim()
                values[key] = value
            }
        }

        val (ioActive, ioAvail) = parseBracketedList(values["IO_SCHED"])
        val (zramCompActive, zramCompAvail) = parseBracketedList(values["ZRAM_COMP"])
        val phantomMax = values["PHANTOM_MAX"]?.trim()?.toLongOrNull()

        return KernelSnapshot(
            kernelVersion = values["KERNEL"].orEmpty().ifBlank { readKernelVersionFallback() },
            cpu0Gov = values["CPU0_GOV"].orEmpty(),
            cpu0CurMhz = khzToMhz(values["CPU0_CUR"]),
            cpu0MaxMhz = khzToMhz(values["CPU0_MAX"]),
            cpu0AvailGovs = parseSpaceTokens(values["CPU0_AVAIL"]),
            cpu4Gov = values["CPU4_GOV"].orEmpty(),
            cpu4CurMhz = khzToMhz(values["CPU4_CUR"]),
            cpu4MaxMhz = khzToMhz(values["CPU4_MAX"]),
            cpu4AvailGovs = parseSpaceTokens(values["CPU4_AVAIL"]),
            gpuGov = values["GPU_GOV"].orEmpty(),
            gpuCurMhz = parseGpuMhz(values["GPU_CUR"]),
            gpuAvailGovs = parseSpaceTokens(values["GPU_AVAIL"]),
            swappiness = values["SWAPPINESS"]?.toIntOrNull() ?: 0,
            zramMb = (values["ZRAM_BYTES"]?.toLongOrNull() ?: 0L) / (1024L * 1024L),
            ioSchedulerActive = ioActive,
            ioAvailSchedulers = ioAvail,
            ioReadAheadKb = values["IO_READAHEAD"]?.toIntOrNull() ?: 0,
            hostsModuleActive = values["HOSTS_ACTIVE"] == "1",
            cpuTempC = normalizeThermalC(values["THERM_CPU"]),
            gpuTempC = normalizeThermalC(values["THERM_GPU"]),
            batTempC = normalizeThermalC(values["THERM_BAT"]),
            skinTempC = normalizeThermalC(values["THERM_SKIN"]),
            chargingNodeSupported = values["CHG_NODE_SUPPORTED"] == "1",
            chargingSuspended = values["CHG_SUSPENDED"] == "1",
            zramCompActive = zramCompActive,
            zramCompAvail = zramCompAvail,
            vfsCachePressure = values["VFS_PRESSURE"]?.toIntOrNull() ?: 100,
            dirtyRatio = values["DIRTY_RATIO"]?.toIntOrNull() ?: 20,
            phantomProcessesUnlocked = phantomMax != null && phantomMax > 32L,
            tcpCongestionActive = values["TCP_CONG"].orEmpty(),
            tcpCongestionAvail = parseSpaceTokens(values["TCP_AVAIL"]),
            tcpFastOpen = values["TCP_FASTOPEN"]?.toIntOrNull() ?: 1,
            powerKeeperTamed = values["PK_TAMED"] == "1",
            animScale = normalizeAnimScale(values["ANIM_SCALE"]),
            miuiFastAnim = values["MIUI_ANIM_RATE"]?.trim() == "2",
            ioStatsOff = values["IOSTATS_OFF"] == "1"
        )
    }

    suspend fun applyProfile(profile: String): Result<String> {
        val normalized = when (profile.trim().lowercase()) {
            "hemat" -> "powersave"
            "seimbang" -> "balanced"
            "performa" -> "performance"
            else -> profile.trim().lowercase()
        }
        return runKernelAction("apply_profile", normalized)
    }

    suspend fun setCpuGovernor(cluster: String, governor: String): Result<String> {
        return runKernelAction("set_cpu_governor", cluster.trim(), governor.trim())
    }

    suspend fun setGpuGovernor(governor: String): Result<String> {
        return runKernelAction("set_gpu_governor", governor.trim())
    }

    suspend fun dropCaches(level: String = "3"): Result<Long> {
        return try {
            val beforeKb = withContext(Dispatchers.IO) { readAvailableRamKb() }
            runKernelAction("drop_caches", level.trim()).getOrElse {
                return Result.failure(it)
            }
            delay(250L)
            val afterKb = withContext(Dispatchers.IO) { readAvailableRamKb() }
            val freedMb = (afterKb - beforeKb).coerceAtLeast(0L) / 1024L
            Result.success(freedMb)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun setSwappiness(value: Int): Result<String> {
        return runKernelAction("set_swappiness", value.toString())
    }

    suspend fun setIoScheduler(scheduler: String, readAheadKb: Int): Result<String> {
        return runKernelAction("set_io_scheduler", scheduler.trim(), readAheadKb.toString())
    }

    suspend fun setChargingEnabled(enabled: Boolean): Result<String> {
        return runKernelAction("set_charging_enabled", if (enabled) "1" else "0")
    }

    suspend fun setDeepDoze(active: Boolean): Result<String> {
        return runKernelAction("set_deep_doze", if (active) "1" else "0")
    }

    suspend fun applyZramConfig(sizeMb: Int, algorithm: String): Result<String> {
        return runKernelAction(
            action = "set_zram_config",
            param1 = sizeMb.toString(),
            param2 = algorithm.trim(),
            timeoutSeconds = 45L
        )
    }

    suspend fun setVmExtra(vfsCachePressure: Int, dirtyRatio: Int): Result<String> {
        return runKernelAction(
            action = "set_vm_extra",
            param1 = vfsCachePressure.toString(),
            param2 = dirtyRatio.toString()
        )
    }

    suspend fun compileApp(packageName: String, mode: String = "speed-profile"): Result<String> {
        return runKernelAction(
            action = "compile_app",
            param1 = packageName.trim(),
            param2 = mode.trim(),
            timeoutSeconds = 60L
        )
    }

    suspend fun runFstrim(): Result<String> {
        return runKernelAction("run_fstrim", timeoutSeconds = 45L)
    }

    suspend fun setPhantomProcessUnlock(unlocked: Boolean): Result<String> {
        return runKernelAction("set_phantom_unlock", if (unlocked) "1" else "0")
    }

    suspend fun setTcpCongestion(algorithm: String, fastOpen: Int = 3): Result<String> {
        return runKernelAction(
            action = "set_tcp_congestion",
            param1 = algorithm.trim(),
            param2 = fastOpen.toString()
        )
    }

    suspend fun setPowerKeeperTamed(tamed: Boolean): Result<String> =
        runKernelAction("set_powerkeeper_tame", if (tamed) "1" else "0")

    suspend fun setUiSmoothness(scale: String, fastMiuiHome: Boolean): Result<String> =
        runKernelAction("set_ui_smoothness", scale.trim(), if (fastMiuiHome) "1" else "0")

    suspend fun setIoLogQuiet(quiet: Boolean): Result<String> =
        runKernelAction("set_io_log_quiet", if (quiet) "1" else "0")

    suspend fun apply6GbRamProfile(withZramReset: Boolean = false): Result<String> =
        runKernelAction(
            "apply_6gb_ram_profile",
            if (withZramReset) "with_zram" else "vm_only",
            timeoutSeconds = if (withZramReset) 45L else COMMAND_TIMEOUT_SECONDS
        )

    suspend fun readGameHudTelemetry(): GameHudTelemetry? {
        if (_status.value != RootStatus.GRANTED) return null
        val raw = runKernelAction("read_game_hud_telemetry", timeoutSeconds = 5L).getOrNull() ?: return null
        val values = HashMap<String, String>()
        raw.lineSequence().forEach { line ->
            val eq = line.indexOf('=')
            if (eq > 0) {
                values[line.substring(0, eq).trim()] = line.substring(eq + 1).trim()
            }
        }
        val sfFrames = values["SF_HEX"]?.takeIf { it.isNotBlank() }?.toLongOrNull(16) ?: -1L
        return GameHudTelemetry(
            drmFps = values["DRM_FPS"]?.toFloatOrNull() ?: 0f,
            surfaceFlingerFrames = sfFrames,
            cpuTempC = normalizeThermalC(values["CPU_TEMP"]),
            batTempC = normalizeThermalC(values["BAT_TEMP"]),
            chargingSuspended = values["CHG_SUSPENDED"] == "1",
            cpu4Gov = values["CPU4_GOV"].orEmpty()
        )
    }

    suspend fun captureScreenForOcr(): Result<String> {
        return runKernelAction(
            action = "capture_screen",
            param1 = "oxied_scan.png",
            timeoutSeconds = 10L
        )
    }

    fun getFirewallRules(context: Context): Map<Int, Int> {
        val raw = context.getSharedPreferences(FIREWALL_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_FIREWALL_RULES, "{}") ?: "{}"
        return try {
            val obj = JSONObject(raw)
            val result = LinkedHashMap<Int, Int>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val uid = key.toIntOrNull() ?: continue
                val mode = obj.optInt(key, 0)
                if (uid in 10_000..99_999 && mode in 1..3) {
                    result[uid] = mode
                }
            }
            result
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    suspend fun setAppFirewallRule(context: Context, uid: Int, mode: Int): Result<Boolean> {
        if (uid !in 10_000..99_999 || mode !in 0..3) {
            return Result.failure(IllegalArgumentException("Invalid firewall UID ($uid) or mode ($mode)"))
        }
        val updated = getFirewallRules(context).toMutableMap()
        if (mode == 0) {
            updated.remove(uid)
        } else {
            updated[uid] = mode
        }
        saveFirewallRules(context, updated)
        return syncSavedFirewall(context)
    }

    suspend fun clearAllFirewallRules(context: Context): Result<Boolean> {
        saveFirewallRules(context, emptyMap())
        return runKernelAction("firewall_clear").map { true }
    }

    suspend fun syncSavedFirewall(context: Context): Result<Boolean> {
        val rules = getFirewallRules(context)
            .filterKeys { it in 10_000..99_999 }
            .filterValues { it in 1..3 }
        if (rules.isEmpty()) {
            return runKernelAction("firewall_clear").map { true }
        }
        val payload = rules.entries
            .sortedBy { it.key }
            .joinToString(",") { "${it.key}:${it.value}" }
        return runKernelAction("firewall_sync", payload).map { true }
    }

    private fun saveFirewallRules(context: Context, rules: Map<Int, Int>) {
        val obj = JSONObject()
        rules.forEach { (uid, mode) ->
            if (uid in 10_000..99_999 && mode in 1..3) {
                obj.put(uid.toString(), mode)
            }
        }
        context.getSharedPreferences(FIREWALL_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_FIREWALL_RULES, obj.toString())
            .apply()
    }

    suspend fun deepCleanAppCaches(): Result<Long> {
        return try {
            val beforeAvail = withContext(Dispatchers.IO) {
                StatFs(Environment.getDataDirectory().path).availableBytes
            }
            runKernelAction("deep_clean_app_caches").getOrElse {
                return Result.failure(it)
            }
            delay(300L)
            val afterAvail = withContext(Dispatchers.IO) {
                StatFs(Environment.getDataDirectory().path).availableBytes
            }
            Result.success((afterAvail - beforeAvail).coerceAtLeast(0L))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun setSystemlessHosts(enabled: Boolean): Result<Boolean> {
        if (!enabled) {
            return runKernelAction("remove_hosts_module").map { false }
        }

        return try {
            val hostsContent = withContext(Dispatchers.Default) {
                OxiedNative.generateHostsBlocklist()
            }
            val script = """
                mkdir -p /data/adb/modules/oxied_hosts/system/etc && \
                rm -f /data/adb/modules/oxied_hosts/disable && \
                cat <<'OXIED_PROP_EOF' > /data/adb/modules/oxied_hosts/module.prop
                id=oxied_hosts
                name=Oxied Systemless Hosts
                version=v4.1.0
                versionCode=8
                author=Oxied
                description=Systemless ad & tracker hosts blocker managed by Oxied.
                OXIED_PROP_EOF
                cat > /data/adb/modules/oxied_hosts/system/etc/hosts && \
                chmod 644 /data/adb/modules/oxied_hosts/module.prop /data/adb/modules/oxied_hosts/system/etc/hosts && \
                umount -l /system/etc/hosts 2>/dev/null || true; \
                mount -o bind /data/adb/modules/oxied_hosts/system/etc/hosts /system/etc/hosts 2>/dev/null || true
            """.trimIndent()

            val res = runSuCommand(
                command = script,
                timeoutSeconds = COMMAND_TIMEOUT_SECONDS,
                stdinBytes = hostsContent.toByteArray(Charsets.UTF_8)
            ).getOrElse { return Result.failure(it) }

            if (res.exitCode == 0) {
                Result.success(true)
            } else {
                val errMsg = res.stderr.trim().ifBlank {
                    "Failed to install systemless hosts module (exit code ${res.exitCode})"
                }
                Result.failure(IllegalStateException(errMsg))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun runSuCommand(
        command: String,
        timeoutSeconds: Long,
        stdinBytes: ByteArray? = null
    ): Result<SuExecResult> = withContext(Dispatchers.IO) {
        try {
            val process = ProcessBuilder("su", "-c", command).start()
            var stdoutText = ""
            var stderrText = ""

            val stdoutThread = Thread {
                stdoutText = runCatching {
                    process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrDefault("")
            }.apply {
                isDaemon = true
                start()
            }

            val stderrThread = Thread {
                stderrText = runCatching {
                    process.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrDefault("")
            }.apply {
                isDaemon = true
                start()
            }

            if (stdinBytes != null) {
                process.outputStream.use { os ->
                    os.write(stdinBytes)
                    os.flush()
                }
            } else {
                runCatching { process.outputStream.close() }
            }

            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                stdoutThread.join(1000)
                stderrThread.join(1000)
                return@withContext Result.failure(
                    IllegalStateException("Root command timed out after ${timeoutSeconds}s")
                )
            }

            stdoutThread.join(1000)
            stderrThread.join(1000)
            Result.success(SuExecResult(process.exitValue(), stdoutText, stderrText))
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun shellSingleQuote(arg: String): String {
        return "'" + arg.replace("'", "'\"'\"'") + "'"
    }

    private fun readAvailableRamKb(): Long {
        return try {
            val metricsJson = OxiedNative.getSystemMetrics()
            JSONObject(metricsJson).optLong("mem_available_kb", 0L)
        } catch (_: Throwable) {
            0L
        }
    }

    private fun readKernelVersionFallback(): String {
        val procVersion = runCatching {
            val file = File("/proc/version")
            if (file.canRead()) file.readText(Charsets.UTF_8).trim() else null
        }.getOrNull()

        if (!procVersion.isNullOrBlank()) {
            val tokens = procVersion.split(Regex("\\s+"))
            if (tokens.size >= 3 &&
                tokens[0].equals("Linux", ignoreCase = true) &&
                tokens[1].equals("version", ignoreCase = true)
            ) {
                return tokens[2]
            }
            return procVersion.lineSequence().firstOrNull().orEmpty()
        }

        return System.getProperty("os.version")?.trim().orEmpty().ifBlank { "Linux" }
    }

    private fun emptySnapshot(kernelVersion: String): KernelSnapshot {
        return KernelSnapshot(
            kernelVersion = kernelVersion,
            cpu0Gov = "",
            cpu0CurMhz = 0,
            cpu0MaxMhz = 0,
            cpu0AvailGovs = emptyList(),
            cpu4Gov = "",
            cpu4CurMhz = 0,
            cpu4MaxMhz = 0,
            cpu4AvailGovs = emptyList(),
            gpuGov = "",
            gpuCurMhz = 0,
            gpuAvailGovs = emptyList(),
            swappiness = 0,
            zramMb = 0L,
            ioSchedulerActive = "",
            ioAvailSchedulers = emptyList(),
            ioReadAheadKb = 0,
            hostsModuleActive = false
        )
    }

    private fun parseBracketedList(raw: String?): Pair<String, List<String>> {
        val tokens = raw.orEmpty()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        val active = tokens.firstOrNull { it.startsWith("[") && it.endsWith("]") }
            ?.removePrefix("[")?.removeSuffix("]")
            ?: tokens.firstOrNull().orEmpty()
        val available = tokens
            .map { it.removePrefix("[").removeSuffix("]") }
            .filter { it.isNotBlank() }
            .distinct()
        return active to available
    }

    private fun normalizeThermalC(raw: String?): Float {
        val value = raw?.trim()?.toLongOrNull()
            ?: return raw?.trim()?.toFloatOrNull() ?: 0f
        return when {
            value >= 1000L -> value / 1000f
            value >= 200L -> value / 10f
            else -> value.toFloat()
        }
    }

    private fun parseSpaceTokens(raw: String?): List<String> {
        return raw.orEmpty()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun khzToMhz(raw: String?): Int {
        val khz = raw?.trim()?.toLongOrNull() ?: return 0
        return (khz / 1000L).toInt()
    }

    private fun normalizeAnimScale(raw: String?): String {
        return when (raw?.trim()) {
            "0", "0.0" -> "0.0"
            "0.5" -> "0.5"
            "0.7" -> "0.7"
            else -> "1.0"
        }
    }

    private fun parseGpuMhz(raw: String?): Int {
        val value = raw?.trim()?.toLongOrNull() ?: return 0
        return when {
            value >= 1_000_000L -> (value / 1_000_000L).toInt()
            value >= 1_000L -> (value / 1_000L).toInt()
            else -> value.toInt()
        }
    }
}

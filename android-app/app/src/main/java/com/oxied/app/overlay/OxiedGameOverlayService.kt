package com.oxied.app.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.oxied.app.MainActivity
import com.oxied.app.R
import com.oxied.app.nativebridge.OxiedNative
import com.oxied.app.root.RootBridge
import com.oxied.app.root.RootStatus
import com.oxied.app.vpn.OxiedVpnState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class OxiedGameOverlayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager

    private var handleView: View? = null
    private var handleParams: WindowManager.LayoutParams? = null

    private var fpsPillView: TextView? = null
    private var fpsPillParams: WindowManager.LayoutParams? = null

    private var itemPillView: TextView? = null
    private var itemPillParams: WindowManager.LayoutParams? = null

    private var sidebarView: View? = null
    private var sidebarParams: WindowManager.LayoutParams? = null

    private var telemetryJob: Job? = null
    private var showFpsPill = true
    private var lastSfFrames = -1L
    private var lastSfTimeMs = 0L
    private var currentProfile = "Seimbang"
    private var bypassChargingOn = false

    private var tvSidebarStats: TextView? = null
    private var btnFpsToggle: TextView? = null
    private var btnBypassToggle: TextView? = null
    private var btnDndToggle: TextView? = null
    private var btnShieldToggle: TextView? = null
    private var profileButtons: Map<String, TextView> = emptyMap()

    private var selectedSidebarTab = 0
    private var selectedMlbbRole = "tank"
    private val selectedMlbbTags = LinkedHashSet<String>()
    private val pickedHeroes = LinkedHashSet<String>()
    private var heroPickerExpanded = false
    private var heroAlphaFilter = "ALL"
    private var lastMlbbAdvice: MlbbAdviceResult? = null
    private var showItemPill = false
    private var btnPinItemPill: TextView? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }

        if (!canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Aktifkan izin 'Tampilkan di atas aplikasi lain' untuk Game Sidebar",
                Toast.LENGTH_SHORT
            ).show()
            stopSelf()
            return START_NOT_STICKY
        }

        showFpsPill = intent?.getBooleanExtra(EXTRA_SHOW_FPS_PILL, true) ?: isFpsPillEnabled(this)
        if (!_isRunning.value) {
            startForeground(NOTIFICATION_ID, buildNotification())
            _isRunning.value = true
        }

        ensureOverlayViews()
        updateFpsPillVisibility()
        if (telemetryJob?.isActive != true) {
            startTelemetryLoop()
        }
        if (intent?.action == ACTION_OPEN_SIDEBAR) {
            openSidebar()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        _isRunning.value = false
        telemetryJob?.cancel()
        removeAllViewsSafely()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureOverlayViews() {
        if (handleView == null) {
            createEdgeHandle()
        }
        if (fpsPillView == null) {
            createFpsPill()
        }
        if (itemPillView == null) {
            createItemPill()
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun createEdgeHandle() {
        val hitWidth = dp(20)
        val hitHeight = dp(76)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(2), 0, 0, 0)
        }

        val bar = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(Color.parseColor("#CCFF5722"))
                setStroke(dp(1), Color.parseColor("#88FFB74D"))
            }
        }
        container.addView(bar, LinearLayout.LayoutParams(dp(5), dp(56)))

        val params = WindowManager.LayoutParams(
            hitWidth,
            hitHeight,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = dp(180)
        }

        var downRawX = 0f
        var downRawY = 0f
        var startY = 0
        var movedVertically = false

        container.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startY = params.y
                    movedVertically = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (dx > dp(24) && abs(dx) > abs(dy)) {
                        openSidebar()
                        true
                    } else if (abs(dy) > dp(10)) {
                        movedVertically = true
                        params.y = (startY + dy.roundToInt()).coerceAtLeast(dp(24))
                        runCatching { windowManager.updateViewLayout(container, params) }
                        true
                    } else {
                        true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!movedVertically && (dx > dp(18) || (abs(dx) < dp(10) && abs(dy) < dp(10)))) {
                        openSidebar()
                    }
                    true
                }
                else -> false
            }
        }

        handleView = container
        handleParams = params
        runCatching { windowManager.addView(container, params) }
    }

    private fun createFpsPill() {
        val pill = TextView(this).apply {
            text = "-- FPS  •  --°C"
            setTextColor(Color.parseColor("#F5F7FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(50).toFloat()
                setColor(Color.parseColor("#CC0C0E16"))
                setStroke(dp(1), Color.parseColor("#66FF5722"))
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(38)
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var isDrag = false

        pill.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    isDrag = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        isDrag = true
                        params.x = (startX + dx).coerceAtLeast(0)
                        params.y = (startY + dy).coerceAtLeast(0)
                        runCatching { windowManager.updateViewLayout(pill, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDrag) {
                        openSidebar()
                    }
                    true
                }
                else -> false
            }
        }

        fpsPillView = pill
        fpsPillParams = params
        runCatching { windowManager.addView(pill, params) }
    }

    private fun updateFpsPillVisibility() {
        fpsPillView?.visibility = if (showFpsPill) View.VISIBLE else View.GONE
    }

    private fun createItemPill() {
        val pill = TextView(this).apply {
            text = ""
            visibility = View.GONE
            setTextColor(Color.parseColor("#E6EAF2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#CC0C0E16"))
                setStroke(dp(1), Color.parseColor("#6638BDF8"))
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(72)
        }

        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var isDrag = false

        pill.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = params.x
                    startY = params.y
                    isDrag = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).roundToInt()
                    val dy = (event.rawY - downRawY).roundToInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        isDrag = true
                        params.x = (startX + dx).coerceAtLeast(0)
                        params.y = (startY + dy).coerceAtLeast(0)
                        runCatching { windowManager.updateViewLayout(pill, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDrag) {
                        selectedSidebarTab = 1
                        openSidebar()
                    }
                    true
                }
                else -> false
            }
        }

        itemPillView = pill
        itemPillParams = params
        runCatching { windowManager.addView(pill, params) }
    }

    private fun updateItemPill() {
        val pill = itemPillView ?: return
        val items = lastMlbbAdvice?.items.orEmpty()
        if (!showItemPill || items.isEmpty()) {
            pill.visibility = View.GONE
            return
        }
        val summary = items.take(3).joinToString(" • ") { it.name }
        pill.text = "Beli: $summary"
        pill.visibility = View.VISIBLE
    }

    private fun openSidebar() {
        if (sidebarView != null) return
        handleView?.visibility = View.GONE

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#EB0C0E16"))
                setStroke(dp(1), Color.parseColor("#77FF5722"))
            }
        }

        // Header row
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "OXIED TURBO"
            setTextColor(Color.parseColor("#FF8A50"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCollapse = makeChipButton("‹ Lipat", "#1E2436", "#B0B8C9") {
            closeSidebar()
        }
        header.addView(title)
        header.addView(btnCollapse)
        root.addView(header)

        // Live stats
        val statsTv = TextView(this).apply {
            text = "Memuat telemetri..."
            setTextColor(Color.parseColor("#E6EAF2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(6), 0, dp(8))
        }
        tvSidebarStats = statsTv
        root.addView(statsTv)

        // Sub-tab switcher: Kontrol | MLBB Item
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        lateinit var btnTabCtrl: TextView
        lateinit var btnTabMlbb: TextView
        val controlsPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val mlbbPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        fun applyTabState() {
            val isCtrl = selectedSidebarTab == 0
            controlsPanel.visibility = if (isCtrl) View.VISIBLE else View.GONE
            mlbbPanel.visibility = if (isCtrl) View.GONE else View.VISIBLE
            styleToggleButton(btnTabCtrl, isCtrl, "#FF5722")
            styleToggleButton(btnTabMlbb, !isCtrl, "#38BDF8")
        }

        btnTabCtrl = makeGridButton("Kontrol") {
            selectedSidebarTab = 0
            applyTabState()
        }
        btnTabMlbb = makeGridButton("MLBB Item") {
            selectedSidebarTab = 1
            applyTabState()
        }
        tabRow.addView(btnTabCtrl, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        tabRow.addView(
            btnTabMlbb,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        )
        root.addView(tabRow)

        // --- PANEL 0: Kontrol ---
        val profLabel = TextView(this).apply {
            text = "Profil Kernel"
            setTextColor(Color.parseColor("#8D96A8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(0, 0, 0, dp(4))
        }
        controlsPanel.addView(profLabel)

        val profRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val profMap = LinkedHashMap<String, TextView>()
        listOf("Hemat", "Seimbang", "Performa").forEachIndexed { idx, name ->
            val btn = makeGridButton(name) {
                if (RootBridge.status.value != RootStatus.GRANTED) {
                    toast("Butuh akses Root untuk ubah profil kernel")
                    return@makeGridButton
                }
                currentProfile = name
                refreshSidebarButtonStates()
                serviceScope.launch {
                    RootBridge.applyProfile(name)
                    toast("Profil $name aktif")
                }
            }
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(6)
            }
            profRow.addView(btn, lp)
            profMap[name] = btn
        }
        profileButtons = profMap
        controlsPanel.addView(profRow)

        // Quick toggles grid 2x2
        val gridRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val fpsBtn = makeGridButton("FPS Pill") {
            showFpsPill = !showFpsPill
            setFpsPillEnabled(this, showFpsPill)
            updateFpsPillVisibility()
            refreshSidebarButtonStates()
        }
        btnFpsToggle = fpsBtn
        gridRow1.addView(fpsBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val bypassBtn = makeGridButton("Bypass Cas") {
            if (RootBridge.status.value != RootStatus.GRANTED) {
                toast("Butuh akses Root untuk Bypass Charging")
                return@makeGridButton
            }
            val nextBypass = !bypassChargingOn
            serviceScope.launch {
                val res = RootBridge.setChargingEnabled(!nextBypass)
                res.onSuccess {
                    bypassChargingOn = nextBypass
                    refreshSidebarButtonStates()
                    toast(if (nextBypass) "Bypass Charging aktif" else "Charging normal")
                }.onFailure {
                    toast(it.message ?: "Node charging tidak didukung")
                }
            }
        }
        btnBypassToggle = bypassBtn
        gridRow1.addView(
            bypassBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        )
        controlsPanel.addView(gridRow1)

        val gridRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        val dndBtn = makeGridButton("Mode DND") {
            toggleDnd()
            refreshSidebarButtonStates()
        }
        btnDndToggle = dndBtn
        gridRow2.addView(dndBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val boostBtn = makeGridButton("Boost RAM") {
            serviceScope.launch {
                if (RootBridge.status.value == RootStatus.GRANTED) {
                    val freed = RootBridge.dropCaches("3").getOrDefault(0L)
                    toast("RAM dibersihkan (+${freed} MB)")
                } else {
                    toast("Gunakan tab Game untuk boost penuh")
                }
            }
        }
        gridRow2.addView(
            boostBtn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        )
        controlsPanel.addView(gridRow2)
        root.addView(controlsPanel)

        // --- PANEL 1: MLBB Item Advisor ---
        val mlbbStatusTv = TextView(this).apply {
            text = lastMlbbAdvice?.statusMessage
                ?: "Ketuk 'Scan Layar' saat Draft/Loading atau pilih ancaman."
            setTextColor(Color.parseColor("#B0B8C9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setPadding(0, 0, 0, dp(6))
        }
        val mlbbResultsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val roleButtons = LinkedHashMap<String, TextView>()
        val tagButtons = LinkedHashMap<String, TextView>()

        fun renderMlbbAdvice(advice: MlbbAdviceResult) {
            lastMlbbAdvice = advice
            mlbbStatusTv.text = advice.statusMessage
            mlbbResultsBox.removeAllViews()
            if (advice.items.isEmpty()) {
                val emptyTv = TextView(this).apply {
                    text = "Belum ada item. Pilih ancaman di atas atau scan layar."
                    setTextColor(Color.parseColor("#7D8596"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                }
                mlbbResultsBox.addView(emptyTv)
            } else {
                advice.items.take(4).forEach { item ->
                    val row = TextView(this).apply {
                        text = "• ${item.name}\n  ${item.reason}"
                        setTextColor(Color.parseColor("#E6EAF2"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(8).toFloat()
                            setColor(Color.parseColor("#161B28"))
                            setStroke(dp(1), Color.parseColor("#2A3144"))
                        }
                    }
                    mlbbResultsBox.addView(
                        row,
                        LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(4) }
                    )
                }
            }
            updateItemPill()
            btnPinItemPill?.let { btn ->
                styleToggleButton(btn, showItemPill && advice.items.isNotEmpty(), "#38BDF8")
                btn.text = if (showItemPill) "Lepas Pin Item" else "Pin Item ke Layar"
            }
        }

        fun refreshMlbbSelections() {
            roleButtons.forEach { (id, tv) ->
                styleToggleButton(tv, selectedMlbbRole == id, "#FFB74D")
            }
            tagButtons.forEach { (id, tv) ->
                styleToggleButton(tv, selectedMlbbTags.contains(id), "#38BDF8")
            }
        }

        val scanRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        lateinit var btnHeroPickerToggle: TextView
        val heroPickerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (heroPickerExpanded) View.VISIBLE else View.GONE
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#111521"))
                setStroke(dp(1), Color.parseColor("#2A3144"))
            }
        }
        val heroGridList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val alphaButtons = LinkedHashMap<String, TextView>()
        val allHeroAssets = MlbbAdvisor.loadHeroes(this)

        fun updatePickerToggleLabel() {
            btnHeroPickerToggle.text = "Hero (${pickedHeroes.size}/5)"
            styleToggleButton(btnHeroPickerToggle, heroPickerExpanded || pickedHeroes.isNotEmpty(), "#38BDF8")
        }

        fun rebuildHeroGrid() {
            alphaButtons.forEach { (key, tv) ->
                styleToggleButton(tv, heroAlphaFilter == key, "#FFB74D")
            }
            heroGridList.removeAllViews()
            val filtered = allHeroAssets.filter { hero ->
                val ch = hero.name.firstOrNull()?.uppercaseChar() ?: 'A'
                when (heroAlphaFilter) {
                    "AE" -> ch in 'A'..'E'
                    "FK" -> ch in 'F'..'K'
                    "LR" -> ch in 'L'..'R'
                    "SZ" -> ch in 'S'..'Z'
                    else -> true
                }
            }
            var idx = 0
            while (idx < filtered.size) {
                val pairRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 0, 0, dp(4))
                }
                for (col in 0..1) {
                    val h = filtered.getOrNull(idx + col)
                    if (h != null) {
                        val isSelected = pickedHeroes.contains(h.name)
                        val hb = makeGridButton(h.name) {
                            if (pickedHeroes.contains(h.name)) {
                                pickedHeroes.remove(h.name)
                            } else {
                                if (pickedHeroes.size >= 5) {
                                    toast("Maksimal 5 hero musuh")
                                    return@makeGridButton
                                }
                                pickedHeroes.add(h.name)
                            }
                            updatePickerToggleLabel()
                            rebuildHeroGrid()
                            renderMlbbAdvice(
                                MlbbAdvisor.analyzeManual(selectedMlbbTags, selectedMlbbRole, pickedHeroes.toList())
                            )
                        }
                        hb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                        hb.setPadding(dp(4), dp(4), dp(4), dp(4))
                        styleToggleButton(hb, isSelected, "#3DDC97")
                        pairRow.addView(
                            hb,
                            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                if (col == 1) marginStart = dp(4)
                            }
                        )
                    } else {
                        pairRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    }
                }
                heroGridList.addView(pairRow)
                idx += 2
            }
        }

        val scanBtn = makeChipButton("Scan Layar", "#1B3347", "#38BDF8") {
            if (RootBridge.status.value != RootStatus.GRANTED) {
                toast("Scan layar butuh Root. Gunakan Hero Picker / Quick Counter.")
                return@makeChipButton
            }
            mlbbStatusTv.text = "Memindai layar..."
            serviceScope.launch {
                sidebarView?.visibility = View.INVISIBLE
                fpsPillView?.visibility = View.INVISIBLE
                delay(180L)
                val res = MlbbAdvisor.scanScreenAndAnalyze(
                    context = this@OxiedGameOverlayService,
                    manualTags = selectedMlbbTags,
                    role = selectedMlbbRole
                )
                sidebarView?.visibility = View.VISIBLE
                updateFpsPillVisibility()
                if (res.detectedHeroes.isNotEmpty()) {
                    pickedHeroes.clear()
                    pickedHeroes.addAll(res.detectedHeroes.take(5))
                    updatePickerToggleLabel()
                    rebuildHeroGrid()
                }
                renderMlbbAdvice(res)
            }
        }

        btnHeroPickerToggle = makeGridButton("Hero (${pickedHeroes.size}/5)") {
            heroPickerExpanded = !heroPickerExpanded
            heroPickerBox.visibility = if (heroPickerExpanded) View.VISIBLE else View.GONE
            updatePickerToggleLabel()
            if (heroPickerExpanded) rebuildHeroGrid()
        }
        btnHeroPickerToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
        btnHeroPickerToggle.setPadding(dp(8), dp(6), dp(8), dp(6))

        scanRow.addView(scanBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        scanRow.addView(
            btnHeroPickerToggle,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        )
        mlbbPanel.addView(
            scanRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        )

        val alphaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(4))
        }
        listOf("ALL" to "All", "AE" to "A-E", "FK" to "F-K", "LR" to "L-R", "SZ" to "S-Z").forEachIndexed { i, (key, lbl) ->
            val ab = makeGridButton(lbl) {
                heroAlphaFilter = key
                rebuildHeroGrid()
            }
            ab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
            ab.setPadding(dp(2), dp(3), dp(2), dp(3))
            alphaRow.addView(
                ab,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i > 0) marginStart = dp(3)
                }
            )
            alphaButtons[key] = ab
        }
        val resetHeroBtn = makeChipButton("Reset", "#3A171C", "#FF6B6B") {
            pickedHeroes.clear()
            updatePickerToggleLabel()
            rebuildHeroGrid()
            renderMlbbAdvice(MlbbAdvisor.analyzeManual(selectedMlbbTags, selectedMlbbRole, emptyList()))
        }
        resetHeroBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f)
        resetHeroBtn.setPadding(dp(6), dp(3), dp(6), dp(3))
        alphaRow.addView(
            resetHeroBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(3)
            }
        )
        heroPickerBox.addView(alphaRow)

        val heroScroll = ScrollView(this).apply {
            addView(heroGridList)
        }
        heroPickerBox.addView(
            heroScroll,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(122))
        )
        mlbbPanel.addView(
            heroPickerBox,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        )
        updatePickerToggleLabel()
        if (heroPickerExpanded) rebuildHeroGrid()

        val roleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        MlbbAdvisor.ROLES.forEachIndexed { idx, (id, label) ->
            val rb = makeGridButton(label) {
                selectedMlbbRole = id
                refreshMlbbSelections()
                renderMlbbAdvice(MlbbAdvisor.analyzeManual(selectedMlbbTags, selectedMlbbRole, pickedHeroes.toList()))
            }
            rb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            rb.setPadding(dp(2), dp(5), dp(2), dp(5))
            roleRow.addView(
                rb,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(4)
                }
            )
            roleButtons[id] = rb
        }
        mlbbPanel.addView(
            roleRow,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        )

        val tagsGrid1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tagsGrid2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(6))
        }
        MlbbAdvisor.THREAT_TAGS.forEachIndexed { idx, (id, label) ->
            val tb = makeGridButton(label) {
                if (selectedMlbbTags.contains(id)) selectedMlbbTags.remove(id) else selectedMlbbTags.add(id)
                refreshMlbbSelections()
                renderMlbbAdvice(MlbbAdvisor.analyzeManual(selectedMlbbTags, selectedMlbbRole, pickedHeroes.toList()))
            }
            tb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            tb.setPadding(dp(2), dp(5), dp(2), dp(5))
            val targetRow = if (idx < 4) tagsGrid1 else tagsGrid2
            val posInRow = if (idx < 4) idx else idx - 4
            targetRow.addView(
                tb,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (posInRow > 0) marginStart = dp(4)
                }
            )
            tagButtons[id] = tb
        }
        mlbbPanel.addView(tagsGrid1)
        mlbbPanel.addView(tagsGrid2)
        mlbbPanel.addView(mlbbStatusTv)
        mlbbPanel.addView(mlbbResultsBox)

        val pinBtn = makeGridButton(if (showItemPill) "Lepas Pin Item" else "Pin Item ke Layar") {
            val items = lastMlbbAdvice?.items.orEmpty()
            if (!showItemPill && items.isEmpty()) {
                toast("Pilih ancaman atau scan layar dulu")
                return@makeGridButton
            }
            showItemPill = !showItemPill
            updateItemPill()
            lastMlbbAdvice?.let { renderMlbbAdvice(it) }
            if (showItemPill) {
                closeSidebar()
            }
        }
        btnPinItemPill = pinBtn
        mlbbPanel.addView(
            pinBtn,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        )
        root.addView(mlbbPanel)

        refreshMlbbSelections()
        renderMlbbAdvice(lastMlbbAdvice ?: MlbbAdvisor.analyzeManual(selectedMlbbTags, selectedMlbbRole, pickedHeroes.toList()))
        applyTabState()

        // Bottom row: Shield + Stop Overlay
        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val shieldBtn = makeGridButton("Oxied Shield") {
            val active = OxiedVpnState.isRunning.value
            if (!active) {
                toast("Aktifkan Oxied Shield dari aplikasi Oxied")
            } else {
                toast("Oxied Shield DNS aktif")
            }
        }
        btnShieldToggle = shieldBtn
        bottomRow.addView(shieldBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val stopBtn = makeChipButton("Matikan HUD", "#3A171C", "#FF6B6B") {
            stopSelf()
        }
        bottomRow.addView(
            stopBtn,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(6)
            }
        )
        root.addView(bottomRow)

        val params = WindowManager.LayoutParams(
            dp(248),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            x = dp(10)
            y = 0
        }

        sidebarView = root
        sidebarParams = params
        refreshSidebarButtonStates()
        runCatching { windowManager.addView(root, params) }
    }

    private fun closeSidebar() {
        sidebarView?.let { v ->
            runCatching { windowManager.removeView(v) }
        }
        sidebarView = null
        sidebarParams = null
        handleView?.visibility = View.VISIBLE
    }

    private fun removeAllViewsSafely() {
        handleView?.let { runCatching { windowManager.removeView(it) } }
        fpsPillView?.let { runCatching { windowManager.removeView(it) } }
        itemPillView?.let { runCatching { windowManager.removeView(it) } }
        sidebarView?.let { runCatching { windowManager.removeView(it) } }
        handleView = null
        fpsPillView = null
        itemPillView = null
        sidebarView = null
    }

    private fun startTelemetryLoop() {
        telemetryJob?.cancel()
        telemetryJob = serviceScope.launch {
            while (isActive) {
                val nowMs = SystemClock.elapsedRealtime()
                val snapshot = withContext(Dispatchers.IO) {
                    val hud = RootBridge.readGameHudTelemetry()
                    val memJson = runCatching { JSONObject(OxiedNative.getSystemMetrics()) }.getOrNull()
                    val totalMb = (memJson?.optLong("mem_total_kb", 0L) ?: 0L) / 1024L
                    val usedMb = (memJson?.optLong("mem_used_kb", 0L) ?: 0L) / 1024L

                    val batIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                    val batTenths = batIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
                    val fallbackBatC = batTenths / 10f

                    val fps = computeFps(hud?.drmFps ?: 0f, hud?.surfaceFlingerFrames ?: -1L, nowMs)
                    val tempC = when {
                        (hud?.cpuTempC ?: 0f) > 0f -> hud!!.cpuTempC
                        (hud?.batTempC ?: 0f) > 0f -> hud!!.batTempC
                        else -> fallbackBatC
                    }
                    if (hud != null) {
                        bypassChargingOn = hud.chargingSuspended
                        currentProfile = when (hud.cpu4Gov.lowercase()) {
                            "powersave" -> "Hemat"
                            "performance" -> "Performa"
                            else -> "Seimbang"
                        }
                    }
                    QuadTelemetry(fps, tempC, usedMb, totalMb)
                }

                val fpsLabel = if (snapshot.fps > 0) "${snapshot.fps} FPS" else "-- FPS"
                val tempLabel = if (snapshot.tempC > 0f) {
                    String.format(Locale.US, "%.0f°C", snapshot.tempC)
                } else "--°C"
                val ramLabel = if (snapshot.totalMb > 0L) {
                    String.format(Locale.US, "%.1f/%.1fG", snapshot.usedMb / 1024f, snapshot.totalMb / 1024f)
                } else ""

                fpsPillView?.let { pill ->
                    pill.text = "$fpsLabel  •  $tempLabel" + if (ramLabel.isNotBlank()) "  •  $ramLabel" else ""
                    val fpsColor = when {
                        snapshot.fps >= 50 -> Color.parseColor("#3DDC97")
                        snapshot.fps in 30..49 -> Color.parseColor("#FFB74D")
                        snapshot.fps in 1..29 -> Color.parseColor("#FF5252")
                        else -> Color.parseColor("#F5F7FA")
                    }
                    pill.setTextColor(fpsColor)
                }

                tvSidebarStats?.text = "$fpsLabel  •  Suhu $tempLabel" + if (ramLabel.isNotBlank()) "  •  RAM $ramLabel" else ""
                refreshSidebarButtonStates()
                delay(1000L)
            }
        }
    }

    private fun computeFps(drmFps: Float, sfFrames: Long, nowMs: Long): Int {
        if (drmFps >= 1f) {
            lastSfFrames = sfFrames
            lastSfTimeMs = nowMs
            return drmFps.roundToInt().coerceIn(1, 120)
        }
        var computed = 0
        if (sfFrames >= 0L && lastSfFrames >= 0L && sfFrames >= lastSfFrames && lastSfTimeMs > 0L) {
            val dtMs = nowMs - lastSfTimeMs
            if (dtMs in 300L..4000L) {
                val raw = ((sfFrames - lastSfFrames) * 1000f) / dtMs.toFloat()
                if (raw >= 1f) {
                    computed = raw.roundToInt().coerceIn(1, 120)
                }
            }
        }
        lastSfFrames = sfFrames
        lastSfTimeMs = nowMs
        return computed
    }

    private fun refreshSidebarButtonStates() {
        profileButtons.forEach { (name, tv) ->
            styleToggleButton(tv, active = currentProfile == name, activeColor = "#FF5722")
        }
        btnFpsToggle?.let { styleToggleButton(it, showFpsPill, "#3DDC97") }
        btnBypassToggle?.let { styleToggleButton(it, bypassChargingOn, "#FFB74D") }

        val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
        val dndOn = nm?.isNotificationPolicyAccessGranted == true &&
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        btnDndToggle?.let { styleToggleButton(it, dndOn, "#38BDF8") }

        val shieldOn = OxiedVpnState.isRunning.value
        btnShieldToggle?.let { styleToggleButton(it, shieldOn, "#3DDC97") }
    }

    private fun toggleDnd() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (!nm.isNotificationPolicyAccessGranted) {
            toast("Aktifkan izin Jangan Ganggu di Tab Game")
            return
        }
        val isAll = nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL
        nm.setInterruptionFilter(
            if (isAll) NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else NotificationManager.INTERRUPTION_FILTER_ALL
        )
        toast(if (isAll) "Mode DND aktif" else "Mode DND dimatikan")
    }

    private fun makeGridButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#E6EAF2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), dp(8), dp(6), dp(8))
            setOnClickListener { onClick() }
        }.also {
            styleToggleButton(it, active = false, activeColor = "#FF5722")
        }
    }

    private fun makeChipButton(
        label: String,
        bgHex: String,
        textHex: String,
        onClick: () -> Unit
    ): TextView {
        return TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor(bgHex))
            }
            setOnClickListener { onClick() }
        }
    }

    private fun styleToggleButton(tv: TextView, active: Boolean, activeColor: String) {
        val parsed = Color.parseColor(activeColor)
        tv.setTextColor(if (active) parsed else Color.parseColor("#C7D0E0"))
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            if (active) {
                setColor(Color.argb(46, Color.red(parsed), Color.green(parsed), Color.blue(parsed)))
                setStroke(dp(1), Color.argb(150, Color.red(parsed), Color.green(parsed), Color.blue(parsed)))
            } else {
                setColor(Color.parseColor("#181D2B"))
                setStroke(dp(1), Color.parseColor("#2A3144"))
            }
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).roundToInt()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Oxied Game Sidebar",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Bilah geser & FPS HUD di atas game"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OxiedGameOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_oxied_shield)
            .setContentTitle("Oxied Game Sidebar Aktif")
            .setContentText("Geser bilah tepi kiri untuk kontrol cepat & FPS HUD")
            .setContentIntent(openAppIntent)
            .addAction(0, "Matikan", stopIntent)
            .setOngoing(true)
            .build()
    }

    private data class QuadTelemetry(
        val fps: Int,
        val tempC: Float,
        val usedMb: Long,
        val totalMb: Long
    )

    companion object {
        const val ACTION_START = "com.oxied.app.overlay.ACTION_START"
        const val ACTION_STOP = "com.oxied.app.overlay.ACTION_STOP"
        const val ACTION_OPEN_SIDEBAR = "com.oxied.app.overlay.ACTION_OPEN_SIDEBAR"
        const val EXTRA_SHOW_FPS_PILL = "extra_show_fps_pill"

        private const val CHANNEL_ID = "oxied_game_overlay"
        private const val NOTIFICATION_ID = 4201
        private const val PREFS_NAME = "oxied_game_mode_prefs"
        private const val KEY_AUTO_OVERLAY = "auto_game_overlay"
        private const val KEY_SHOW_FPS_PILL = "overlay_show_fps_pill"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun canDrawOverlays(context: Context): Boolean {
            return Settings.canDrawOverlays(context)
        }

        fun isAutoOverlayEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_AUTO_OVERLAY, true)
        }

        fun setAutoOverlayEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_AUTO_OVERLAY, enabled)
                .apply()
        }

        fun isFpsPillEnabled(context: Context): Boolean {
            return context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(KEY_SHOW_FPS_PILL, true)
        }

        fun setFpsPillEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SHOW_FPS_PILL, enabled)
                .apply()
        }

        fun startOverlay(context: Context, openSidebarNow: Boolean = false) {
            val intent = Intent(context, OxiedGameOverlayService::class.java).apply {
                action = if (openSidebarNow) ACTION_OPEN_SIDEBAR else ACTION_START
                putExtra(EXTRA_SHOW_FPS_PILL, isFpsPillEnabled(context))
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopOverlay(context: Context) {
            val intent = Intent(context, OxiedGameOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}

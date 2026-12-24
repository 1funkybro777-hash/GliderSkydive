package com.glider.agent

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Glider Android Launcher — Neo-Brutalist 5-Slot UI (HOME · CONTROL · MODELS · HISTORY · KEYS).
 * Supports warm cream paper (default) and bold warm charcoal dark mode via the header toggle.
 * Uses solid hard-offset ink drop shadows, bold borders, hazard-gold alert stripes, and the
 * redesigned geometric paper-glider emblem.
 */
class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("glider_prefs", Context.MODE_PRIVATE) }

    // ─── Dynamic Neo-Brutalist Palette (Paper default / Dark brutalist toggle) ───
    private var darkMode = false
    private var cBg = Color.parseColor("#F4EFE6")
    private var cBand = Color.parseColor("#E7DFCC")
    private var cSurface = Color.parseColor("#FAF7F1")
    private var cInputBg = Color.parseColor("#FFFFFF")
    private var cInk = Color.parseColor("#141414")
    private var cMuted = Color.parseColor("#544E45")
    private var cBorder = Color.parseColor("#111111")
    private var cShadow = Color.parseColor("#111111")
    private var cRed = Color.parseColor("#C8282B")
    private var cGold = Color.parseColor("#F5B400")
    private var cGoldStripe = Color.parseColor("#DFA000")
    private var cGreen = Color.parseColor("#0F7A4D")
    private var cGreenBg = Color.parseColor("#DFF4E9")
    private var cRedSoftBg = Color.parseColor("#FCE6E6")
    private var cDotColor = Color.parseColor("#D8D0C0")

    private val slots = listOf("home", "control", "models", "history", "keys")
    private var currentSlot = "home"
    private val slotViews = mutableMapOf<String, View>()
    private val slotTabButtons = mutableMapOf<String, TextView>()
    private lateinit var mainScroll: ScrollView

    // Header & Banner
    private lateinit var heroStatusDot: TextView
    private lateinit var hazardBanner: LinearLayout
    private lateinit var hazardText: TextView
    private lateinit var hazardActionBtn: TextView
    private lateinit var hazardDismissBtn: TextView
    private var hazardDismissed = false
    private var hazardAction: (() -> Unit)? = null

    // Home Slot
    private lateinit var heroModelPill: TextView
    private lateinit var startButton: TextView
    private lateinit var secondaryHomeBtn: TextView
    private lateinit var accessibilityTile: TextView
    private lateinit var micTile: TextView
    private lateinit var overlayTile: TextView
    private lateinit var apiKeyTile: TextView
    private lateinit var quickTextCard: LinearLayout
    private lateinit var quickTextInput: EditText

    // Control Slot
    private val speedButtons = mutableMapOf<String, TextView>()
    private val qualityButtons = mutableMapOf<String, TextView>()

    // Models Slot
    private lateinit var modelLiveActiveText: TextView
    private lateinit var modelLiveReasonText: TextView
    private lateinit var modelRestActiveText: TextView
    private lateinit var modelRestReasonText: TextView
    private lateinit var modelAutoFallbackSwitch: Switch
    private lateinit var modelAutoReturnSwitch: Switch
    private lateinit var modelLivePrimaryBtn: TextView
    private lateinit var modelRestPrimaryBtn: TextView
    private lateinit var modelLiveFallbacksContainer: LinearLayout
    private lateinit var modelRestFallbacksContainer: LinearLayout
    private lateinit var modelSwitchHistoryContainer: LinearLayout
    private lateinit var modelCheckButton: TextView
    private var updatingModelToggles = false

    // History Slot
    private lateinit var histDoneCountText: TextView
    private lateinit var histFailCountText: TextView
    private lateinit var histPendCountText: TextView
    private lateinit var historyPendingCard: LinearLayout
    private lateinit var historyPendingText: TextView
    private lateinit var historyListContainer: LinearLayout
    private lateinit var undoLastButton: TextView
    private var pendingActionId: Int = -1

    // Keys Slot
    private lateinit var apiKeyStatus: TextView
    private lateinit var apiKeySubtitle: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var apiKeyClearButton: TextView
    private var apiKeyVisible = false
    private var pendingStartFlow = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val shouldStart = pendingStartFlow
        pendingStartFlow = false
        updateStatusIndicators()
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            if (shouldStart) {
                requestScreenCaptureAndGoBackground()
            }
        } else {
            Toast.makeText(this, "Microphone permission is required for voice control", Toast.LENGTH_SHORT).show()
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(this, GliderAgentService::class.java).apply {
                action = GliderAgentService.ACTION_START
                putExtra(GliderAgentService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(GliderAgentService.EXTRA_RESULT_DATA, result.data)
                putExtra(GliderAgentService.EXTRA_SPEAK_REPLIES, prefs.getBoolean("speak_replies", true))
                putExtra(GliderAgentService.EXTRA_SHARE_SCREEN, prefs.getBoolean("share_screen", true))
                putExtra(GliderAgentService.EXTRA_PLANNING, prefs.getString("planning", "live_only"))
                putExtra(GliderAgentService.EXTRA_TEACHING_MODE, prefs.getBoolean("teaching_mode", false))
                putExtra(GliderAgentService.EXTRA_CONFIRM_SENSITIVE, prefs.getBoolean("confirm_sensitive", true))
                putExtra(GliderAgentService.EXTRA_SPEED_MODE, prefs.getString("speed_mode", "balanced"))
                putExtra(GliderAgentService.EXTRA_SCREEN_QUALITY, prefs.getString("screen_quality", "auto"))
                putExtra(GliderAgentService.EXTRA_CUSTOM_INSTRUCTIONS, prefs.getString("custom_instructions", ""))
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            moveTaskToBack(true)
        }
    }

    private fun applyPalette() {
        darkMode = prefs.getBoolean("dark_theme", false)
        if (darkMode) {
            cBg = Color.parseColor("#161513")
            cBand = Color.parseColor("#211F1B")
            cSurface = Color.parseColor("#262420")
            cInputBg = Color.parseColor("#1A1916")
            cInk = Color.parseColor("#F4EFE6")
            cMuted = Color.parseColor("#B5AD9E")
            cBorder = Color.parseColor("#F4EFE6")
            cShadow = Color.parseColor("#000000")
            cRed = Color.parseColor("#DC3538")
            cGold = Color.parseColor("#F5B400")
            cGoldStripe = Color.parseColor("#D99B00")
            cGreen = Color.parseColor("#34D399")
            cGreenBg = Color.parseColor("#143326")
            cRedSoftBg = Color.parseColor("#3B1A1B")
            cDotColor = Color.parseColor("#2E2B26")
        } else {
            cBg = Color.parseColor("#F4EFE6")
            cBand = Color.parseColor("#E7DFCC")
            cSurface = Color.parseColor("#FAF7F1")
            cInputBg = Color.parseColor("#FFFFFF")
            cInk = Color.parseColor("#141414")
            cMuted = Color.parseColor("#544E45")
            cBorder = Color.parseColor("#111111")
            cShadow = Color.parseColor("#111111")
            cRed = Color.parseColor("#C8282B")
            cGold = Color.parseColor("#F5B400")
            cGoldStripe = Color.parseColor("#DFA000")
            cGreen = Color.parseColor("#0F7A4D")
            cGreenBg = Color.parseColor("#DFF4E9")
            cRedSoftBg = Color.parseColor("#FCE6E6")
            cDotColor = Color.parseColor("#DFD7C8")
        }
        window.statusBarColor = if (darkMode) Color.parseColor("#0C0B0A") else Color.parseColor("#111111")
        window.navigationBarColor = cSurface
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ModelManager.ensureLoaded(this)
        AppMemoryStore.ensureLoaded(this)
        applyPalette()
        currentSlot = prefs.getString("active_slot", "home")?.takeIf { it in slots } ?: "home"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = HalftoneDrawable(cBg, cDotColor)
        }

        // ─── 1. Hazard Alert Banner (shown when permission/key missing or pending confirmation) ───
        hazardBanner = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = HazardStripeDrawable(cGold, cGoldStripe, Color.parseColor("#111111"))
        }
        hazardText = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#111111"))
            letterSpacing = 0.03f
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        hazardBanner.addView(hazardText)
        hazardActionBtn = TextView(this).apply {
            text = "FIX →"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#111111"))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = hardBox(Color.parseColor("#FAF7F1"), Color.parseColor("#111111"), Color.parseColor("#111111"), 2, 2)
            setOnClickListener { hazardAction?.invoke() }
        }
        hazardBanner.addView(hazardActionBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(8) })
        hazardDismissBtn = TextView(this).apply {
            text = "×"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#111111"))
            gravity = Gravity.CENTER
            setPadding(dp(9), dp(3), dp(9), dp(3))
            background = hardBox(Color.parseColor("#FAF7F1"), Color.parseColor("#111111"), Color.parseColor("#111111"), 2, 2)
            setOnClickListener {
                hazardDismissed = true
                hazardBanner.visibility = View.GONE
            }
        }
        hazardBanner.addView(hazardDismissBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) })
        root.addView(hazardBanner)

        // ─── 2. Sticky Neo-Brutalist Top Header Bar ───
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = bottomBorderBox(cSurface, cBorder, 3)
        }
        val logoBox = FrameLayout(this).apply {
            setPadding(dp(4), dp(4), dp(6), dp(6))
            background = hardBox(Color.parseColor("#F4EFE6"), cBorder, cShadow, 2, 2)
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.glider_mark)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER)
            })
        }
        header.addView(logoBox)

        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        brandCol.addView(TextView(this).apply {
            text = "GLIDER"
            textSize = 20f
            letterSpacing = 0.06f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cInk)
        })
        heroStatusDot = TextView(this).apply {
            text = "● READY"
            textSize = 10f
            letterSpacing = 0.08f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cGreen)
        }
        brandCol.addView(heroStatusDot)
        header.addView(brandCol)

        header.addView(makeHeaderIconBtn("≡") { switchSlot("history") })
        header.addView(makeHeaderIconBtn(if (darkMode) "☀" else "☾") {
            prefs.edit()
                .putBoolean("dark_theme", !darkMode)
                .putString("active_slot", currentSlot)
                .apply()
            recreate()
        }, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(8) })
        root.addView(header)

        // ─── 3. Scrollable Slot Viewport ───
        mainScroll = ScrollView(this).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val slotHost = FrameLayout(this)

        slotViews["home"] = buildHomeSlot()
        slotViews["control"] = buildControlSlot()
        slotViews["models"] = buildModelsSlot()
        slotViews["history"] = buildHistorySlot()
        slotViews["keys"] = buildKeysSlot()

        slots.forEach { key ->
            slotViews[key]?.let { v ->
                v.visibility = if (key == currentSlot) View.VISIBLE else View.GONE
                slotHost.addView(v, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                ))
            }
        }
        mainScroll.addView(slotHost)
        root.addView(mainScroll)

        // ─── 4. Chunky Bottom Slot Navigation Bar ───
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(10))
            background = topBorderBox(cSurface, cBorder, 3)
        }
        listOf(
            "home" to "HOME",
            "control" to "CTRL",
            "models" to "MODEL",
            "history" to "LOG",
            "keys" to "KEY",
        ).forEachIndexed { idx, (key, label) ->
            val btn = TextView(this).apply {
                text = label
                textSize = 11f
                letterSpacing = 0.06f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(10), dp(2), dp(10))
                setOnClickListener { switchSlot(key) }
            }
            slotTabButtons[key] = btn
            navBar.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(6)
            })
        }
        root.addView(navBar)

        setContentView(root)

        updateSlotTabs()
        updateStatusIndicators()
        updateApiKeyUI()
        updateModelUI()
        updateTaskHistoryUI()
        GliderAgentService.onHistoryChanged = { updateTaskHistoryUI() }
        ModelManager.onChanged = { updateModelUI() }
    }

    // ─── Slot 1: HOME ───
    private fun buildHomeSlot(): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Upper hero section
        val heroBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(24), dp(18), dp(22))
        }

        heroBlock.addView(makeRibbon("FULL RELEASE · LIVE AGENT", -2.5f))

        heroBlock.addView(TextView(this).apply {
            text = "SPEAK ONCE.\nGLIDER FINISHES IT."
            textSize = 27f
            letterSpacing = 0.02f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(cInk)
            setPadding(0, dp(16), 0, dp(8))
        })

        heroBlock.addView(TextView(this).apply {
            text = "Real-time voice, adaptive 1080p vision, OS gestures, smooth vector drawing & automatic model fallback."
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(cMuted)
            setPadding(dp(6), 0, dp(6), dp(14))
        })

        // Active model badge (tap to switch Live model)
        heroModelPill = TextView(this).apply {
            textSize = 11f
            letterSpacing = 0.04f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cInk)
            setPadding(dp(12), dp(7), dp(14), dp(9))
            background = hardBox(cSurface, cBorder, cShadow, 2, 3)
            setOnClickListener { showPrimaryPickerDialog(ModelManager.Track.LIVE) }
        }
        heroBlock.addView(heroModelPill, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        // Giant Crimson CTA Button (echoing DOWNLOAD button in reference)
        startButton = TextView(this).apply {
            text = "▶  START GLIDER"
            textSize = 16f
            letterSpacing = 0.08f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(18), dp(16), dp(22), dp(20))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { startBackgroundFlow() }
        }
        heroBlock.addView(startButton)

        // Secondary Outlined Action Button (echoing SOURCE button in reference)
        secondaryHomeBtn = TextView(this).apply {
            text = "⚙  MANAGE MODELS"
            textSize = 14f
            letterSpacing = 0.07f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(cInk)
            setPadding(dp(18), dp(13), dp(22), dp(17))
            background = hardBox(cSurface, cBorder, cShadow, 2, 4)
            setOnClickListener {
                if (GliderAgentService.isRunning) {
                    quickTextCard.visibility = if (quickTextCard.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                } else {
                    switchSlot("models")
                }
            }
        }
        heroBlock.addView(secondaryHomeBtn, spacedParams(dp(12)))

        // Always-available command box (instant offline commands + mid-session live chat)
        quickTextCard = makeCard(cSurface).apply {
            visibility = View.VISIBLE
            addView(TextView(this@MainActivity).apply {
                text = "QUICK COMMAND (OFFLINE + LIVE)"
                textSize = 11f
                letterSpacing = 0.08f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cInk)
                setPadding(0, 0, 0, dp(8))
            })
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            quickTextInput = EditText(this@MainActivity).apply {
                hint = "open youtube, volume 50%, torch on, calc 12*8..."
                setHintTextColor(cMuted)
                setTextColor(cInk)
                textSize = 13f
                isSingleLine = true
                setPadding(dp(10), dp(10), dp(10), dp(10))
                background = flatBox(cInputBg, cBorder, 2)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(quickTextInput)
            row.addView(TextView(this@MainActivity).apply {
                text = "SEND"
                textSize = 12f
                letterSpacing = 0.06f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(14), dp(10), dp(16), dp(12))
                background = hardBox(cRed, cBorder, cShadow, 2, 2)
                setOnClickListener {
                    val cmd = quickTextInput.text.toString().trim()
                    if (cmd.isEmpty()) return@setOnClickListener
                    val local = OfflineCommandRouter.tryExecute(this@MainActivity, cmd)
                    if (local != null && local.handled) {
                        quickTextInput.text.clear()
                        Toast.makeText(this@MainActivity, local.summary, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    if (GliderAgentService.isRunning) {
                        startService(Intent(this@MainActivity, GliderAgentService::class.java).apply {
                            action = GliderAgentService.ACTION_SEND_TEXT
                            putExtra(GliderAgentService.EXTRA_TEXT_COMMAND, cmd)
                        })
                        quickTextInput.text.clear()
                        Toast.makeText(this@MainActivity, "Sent to Glider", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this@MainActivity, "Start Glider for full AI commands (offline commands work anytime).", Toast.LENGTH_SHORT).show()
                    }
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) })
            addView(row)
        }
        heroBlock.addView(quickTextCard, spacedParams(dp(14)))

        // Inline credibility / capability line (echoing stars line in reference)
        heroBlock.addView(TextView(this).apply {
            text = "★  Gemini Live  ·  Fast Flash-Lite  ·  Offline + Zero-Storage"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cMuted)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })
        wrap.addView(heroBlock)

        // Secondary Parchment Sand Band (echoing AVAILABLE ON 2x2 grid in reference!)
        val sandBand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(22))
            background = topBottomBorderBox(cBand, cBorder, 2)
        }
        sandBand.addView(TextView(this).apply {
            text = "SYSTEM STATUS"
            textSize = 12f
            letterSpacing = 0.12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(cInk)
            setPadding(0, 0, 0, dp(12))
        })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        accessibilityTile = makeChipTile { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        micTile = makeChipTile { micPermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO)) }
        row1.addView(accessibilityTile, chipParams(0))
        row1.addView(micTile, chipParams(dp(10)))
        sandBand.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        overlayTile = makeChipTile {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        apiKeyTile = makeChipTile { switchSlot("keys") }
        row2.addView(overlayTile, chipParams(0))
        row2.addView(apiKeyTile, chipParams(dp(10)))
        sandBand.addView(row2, spacedParams(dp(10)))

        // Quick-jump Feature Slots Grid
        val jumpWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(22), 0, dp(4))
        }
        jumpWrap.addView(makeRibbon("SLOTS", -2.5f))
        jumpWrap.addView(TextView(this).apply {
            text = "EVERYTHING ORGANIZED"
            textSize = 18f
            letterSpacing = 0.04f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cInk)
            setPadding(0, dp(12), 0, dp(12))
        })

        val slotRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        slotRow.addView(makeQuickSlotCard("CTRL", "Speed, Vision\n& Safety") { switchSlot("control") }, chipParams(0))
        slotRow.addView(makeQuickSlotCard("MODEL", "Helium, Live\n& Fallback") { switchSlot("models") }, chipParams(dp(8)))
        slotRow.addView(makeQuickSlotCard("LOG", "History &\nUndo Last") { switchSlot("history") }, chipParams(dp(8)))
        jumpWrap.addView(slotRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        sandBand.addView(jumpWrap)
        wrap.addView(sandBand)
        return wrap
    }

    // ─── Slot 2: CONTROL ───
    private fun buildControlSlot(): View {
        val wrap = slotContainer()
        wrap.addView(makeSlotHeader("CONTROL SLOT", "AGENT CONTROLS", "Tune voice, screen resolution, speed, safety & custom prompts."))

        val toggleCard = makeCard(cSurface)
        toggleCard.addView(makeSwitchRow(
            "SPEAK REPLIES",
            "Natural voice updates in Hindi or English.",
            prefs.getBoolean("speak_replies", true)
        ) { checked -> prefs.edit().putBoolean("speak_replies", checked).apply() })
        toggleCard.addView(divider())
        toggleCard.addView(makeSwitchRow(
            "LIVE SCREEN VISION",
            "Live screen stream (never saved to storage).",
            prefs.getBoolean("share_screen", true)
        ) { checked -> prefs.edit().putBoolean("share_screen", checked).apply() })
        toggleCard.addView(divider())
        toggleCard.addView(makeSwitchRow(
            "TEACHING MODE",
            "Highlights targets instead of tapping.",
            prefs.getBoolean("teaching_mode", false)
        ) { checked -> prefs.edit().putBoolean("teaching_mode", checked).apply() })
        toggleCard.addView(divider())
        toggleCard.addView(makeSwitchRow(
            "CONFIRM DESTRUCTIVE ACTIONS",
            "Ask before uninstall, settings, or sensitive app taps.",
            prefs.getBoolean("confirm_sensitive", true)
        ) { checked -> prefs.edit().putBoolean("confirm_sensitive", checked).apply() })
        wrap.addView(toggleCard, spacedParams(dp(14)))

        // Screen Vision Quality Slot (Full 1080p default — no "lite" cap!)
        val qualCard = makeCard(cSurface)
        qualCard.addView(makeFieldTitle("SCREEN VISION QUALITY (FULL ADAPTIVE)"))
        val qualBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        qualityButtons.clear()
        listOf(
            "auto" to "AUTO 1080p",
            "native" to "NATIVE",
            "720" to "720p"
        ).forEachIndexed { idx, (id, label) ->
            val btn = TextView(this).apply {
                text = label
                textSize = 11f
                letterSpacing = 0.04f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(10), dp(6), dp(12))
                setOnClickListener {
                    prefs.edit().putString("screen_quality", id).apply()
                    updateQualitySelector()
                }
            }
            qualityButtons[id] = btn
            qualBar.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(8)
            })
        }
        qualCard.addView(qualBar, spacedParams(dp(8)))
        updateQualitySelector()

        // Segmented Speed Control
        qualCard.addView(makeFieldTitle("ACTION SPEED PRESET").apply {
            setPadding(0, dp(16), 0, 0)
        })
        val speedBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        speedButtons.clear()
        listOf(
            "deliberate" to "DELIBERATE",
            "balanced" to "BALANCED",
            "fast" to "FAST"
        ).forEachIndexed { idx, (id, label) ->
            val btn = TextView(this).apply {
                text = label
                textSize = 11f
                letterSpacing = 0.04f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(6), dp(10), dp(6), dp(12))
                setOnClickListener {
                    prefs.edit().putString("speed_mode", id).apply()
                    updateSpeedSelector()
                }
            }
            speedButtons[id] = btn
            speedBar.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) marginStart = dp(8)
            })
        }
        qualCard.addView(speedBar, spacedParams(dp(8)))
        updateSpeedSelector()
        wrap.addView(qualCard, spacedParams(dp(14)))

        // Custom Instructions Slot
        val ciCard = makeCard(cSurface)
        ciCard.addView(makeFieldTitle("CUSTOM INSTRUCTIONS"))
        val customInput = EditText(this).apply {
            hint = "e.g. Always reply in Hindi. Be concise."
            setHintTextColor(cMuted)
            setText(prefs.getString("custom_instructions", ""))
            setTextColor(cInk)
            textSize = 13f
            minLines = 3
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = flatBox(cInputBg, cBorder, 2)
        }
        ciCard.addView(customInput, spacedParams(dp(8)))
        val ciBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        ciBtns.addView(makeActionButton("SAVE INSTRUCTIONS", true) {
            prefs.edit().putString("custom_instructions", customInput.text.toString().trim()).apply()
            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(customInput.windowToken, 0)
            Toast.makeText(this@MainActivity, "Instructions saved", Toast.LENGTH_SHORT).show()
        })
        ciBtns.addView(makeActionButton("APP CARDS", false) { showAppCardsDialog() },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) })
        ciCard.addView(ciBtns, spacedParams(dp(10)))
        wrap.addView(ciCard, spacedParams(dp(14)))

        // Privacy Stamp
        wrap.addView(TextView(this).apply {
            text = "●  ZERO MEDIA RETENTION — FRAMES & AUDIO STAY IN RAM ONLY."
            textSize = 11f
            letterSpacing = 0.03f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cGreen)
            setPadding(dp(12), dp(10), dp(14), dp(12))
            background = hardBox(cGreenBg, cBorder, cShadow, 2, 3)
        }, spacedParams(dp(14)))
        return wrap
    }

    // ─── Slot 3: MODELS ───
    private fun buildModelsSlot(): View {
        val wrap = slotContainer()
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(makeSlotHeader("MODEL SLOT", "MODELS & FALLBACK", "Separate Live WS & REST tracks with automatic quota recovery.").apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        wrap.addView(headRow)

        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        modelCheckButton = makeActionButton("CHECK MODELS", false) { checkModelsAvailability() }
        actionBar.addView(modelCheckButton)
        actionBar.addView(makeActionButton("+ CUSTOM MODEL", true) { showAddCustomModelDialog() },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) })
        wrap.addView(actionBar)

        // Active status cards
        val activeCard = makeCard(cBand)
        modelLiveActiveText = TextView(this).apply {
            textSize = 14f
            letterSpacing = 0.02f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cInk)
        }
        modelLiveReasonText = TextView(this).apply {
            textSize = 11f
            setTextColor(cMuted)
            setPadding(0, dp(2), 0, dp(8))
        }
        modelRestActiveText = TextView(this).apply {
            textSize = 13f
            letterSpacing = 0.02f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cInk)
        }
        modelRestReasonText = TextView(this).apply {
            textSize = 11f
            setTextColor(cMuted)
            setPadding(0, dp(2), 0, 0)
        }
        activeCard.addView(modelLiveActiveText)
        activeCard.addView(modelLiveReasonText)
        activeCard.addView(divider())
        activeCard.addView(modelRestActiveText.apply { setPadding(0, dp(8), 0, 0) })
        activeCard.addView(modelRestReasonText)
        wrap.addView(activeCard, spacedParams(dp(12)))

        // Toggles card
        val toggleCard = makeCard(cSurface)
        modelAutoFallbackSwitch = Switch(this).apply {
            isChecked = ModelManager.autoFallback
            setOnCheckedChangeListener { _, checked ->
                if (!updatingModelToggles) {
                    ModelManager.updateToggles(this@MainActivity, checked, modelAutoReturnSwitch.isChecked)
                }
            }
        }
        toggleCard.addView(makeBoundSwitchRow(
            "AUTOMATIC FALLBACK",
            "Switch on quota (429) or outage. Stops on invalid API key.",
            modelAutoFallbackSwitch,
        ))
        toggleCard.addView(divider())
        modelAutoReturnSwitch = Switch(this).apply {
            isChecked = ModelManager.autoReturnPrimary
            setOnCheckedChangeListener { _, checked ->
                if (!updatingModelToggles) {
                    ModelManager.updateToggles(this@MainActivity, modelAutoFallbackSwitch.isChecked, checked)
                }
            }
        }
        toggleCard.addView(makeBoundSwitchRow(
            "AUTO-RETURN TO PRIMARY",
            "Switch back cleanly when idle and cooldown expires.",
            modelAutoReturnSwitch,
        ))
        wrap.addView(toggleCard, spacedParams(dp(12)))

        // Live WS card
        val liveCard = makeCard(cSurface)
        liveCard.addView(makeFieldTitle("LIVE VOICE & SCREEN (BIDI WEBSOCKET)"))
        liveCard.addView(TextView(this).apply {
            text = "Only native Live API models support real-time audio streaming."
            textSize = 11f
            setTextColor(cMuted)
            setPadding(0, dp(2), 0, dp(8))
        })
        modelLivePrimaryBtn = makePickerButton { showPrimaryPickerDialog(ModelManager.Track.LIVE) }
        liveCard.addView(modelLivePrimaryBtn)
        modelLiveFallbacksContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        liveCard.addView(modelLiveFallbacksContainer)
        wrap.addView(liveCard, spacedParams(dp(12)))

        // REST card (Helium & Hydrogen)
        val restCard = makeCard(cSurface)
        restCard.addView(makeFieldTitle("VISION, VERIFY & SKETCH (REST)"))
        restCard.addView(TextView(this).apply {
            text = "Gemini Helium & 4 Hydrogen run here (no Live WS audio)."
            textSize = 11f
            setTextColor(cMuted)
            setPadding(0, dp(2), 0, dp(8))
        })
        modelRestPrimaryBtn = makePickerButton { showPrimaryPickerDialog(ModelManager.Track.REST) }
        restCard.addView(modelRestPrimaryBtn)
        modelRestFallbacksContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        restCard.addView(modelRestFallbacksContainer)
        wrap.addView(restCard, spacedParams(dp(12)))

        // Switch history card
        val swCard = makeCard(cSurface)
        swCard.addView(makeFieldTitle("SWITCH HISTORY"))
        modelSwitchHistoryContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        swCard.addView(modelSwitchHistoryContainer)
        wrap.addView(swCard, spacedParams(dp(12)))
        return wrap
    }

    // ─── Slot 4: HISTORY ───
    private fun buildHistorySlot(): View {
        val wrap = slotContainer()
        wrap.addView(makeSlotHeader("LOG SLOT", "TASK HISTORY", "Track completed, failed & pending actions and undo recent changes."))

        val statRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        histDoneCountText = makeStatBox("0", "DONE", cGreenBg, cGreen)
        histFailCountText = makeStatBox("0", "FAIL", cRedSoftBg, cRed)
        histPendCountText = makeStatBox("0", "WAIT", cBand, cInk)
        statRow.addView(histDoneCountText, chipParams(0))
        statRow.addView(histFailCountText, chipParams(dp(8)))
        statRow.addView(histPendCountText, chipParams(dp(8)))
        wrap.addView(statRow, spacedParams(dp(14)))

        // Pending confirmation hazard card
        historyPendingCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(12), dp(14), dp(14))
            background = hardBox(cGold, Color.parseColor("#111111"), cShadow, 2, 4)
            historyPendingText = TextView(this@MainActivity).apply {
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#111111"))
                setPadding(0, 0, 0, dp(10))
            }
            addView(historyPendingText)
            val pBtnRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            pBtnRow.addView(TextView(this@MainActivity).apply {
                text = "APPROVE"
                textSize = 12f
                letterSpacing = 0.05f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(14), dp(8), dp(16), dp(10))
                background = hardBox(Color.parseColor("#0F7A4D"), Color.parseColor("#111111"), Color.parseColor("#111111"), 2, 2)
                setOnClickListener {
                    if (pendingActionId > 0) {
                        startService(Intent(this@MainActivity, GliderAgentService::class.java).apply {
                            action = GliderAgentService.ACTION_APPROVE_PENDING
                            putExtra(GliderAgentService.EXTRA_PENDING_ID, pendingActionId)
                        })
                    }
                }
            })
            pBtnRow.addView(TextView(this@MainActivity).apply {
                text = "CANCEL"
                textSize = 12f
                letterSpacing = 0.05f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(14), dp(8), dp(16), dp(10))
                background = hardBox(cRed, Color.parseColor("#111111"), Color.parseColor("#111111"), 2, 2)
                setOnClickListener {
                    if (pendingActionId > 0) {
                        startService(Intent(this@MainActivity, GliderAgentService::class.java).apply {
                            action = GliderAgentService.ACTION_DISMISS_PENDING
                            putExtra(GliderAgentService.EXTRA_PENDING_ID, pendingActionId)
                        })
                    }
                }
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) })
            addView(pBtnRow)
        }
        wrap.addView(historyPendingCard, spacedParams(dp(12)))

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        undoLastButton = makeActionButton("UNDO LAST", true) {
            startService(Intent(this@MainActivity, GliderAgentService::class.java).apply {
                action = GliderAgentService.ACTION_UNDO_LAST
            })
        }
        btnRow.addView(undoLastButton)
        btnRow.addView(makeActionButton("REFRESH", false) { updateTaskHistoryUI() },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) })
        btnRow.addView(makeActionButton("CLEAR", false) { GliderAgentService.clearTaskHistory() },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) })
        wrap.addView(btnRow, spacedParams(dp(12)))

        val listCard = makeCard(cSurface)
        historyListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        listCard.addView(historyListContainer)
        wrap.addView(listCard, spacedParams(dp(12)))
        return wrap
    }

    // ─── Slot 5: KEYS ───
    private fun buildKeysSlot(): View {
        val wrap = slotContainer()
        wrap.addView(makeSlotHeader("KEY VAULT", "GEMINI API KEY", "Stored encrypted on-device with Android Keystore AES-GCM."))

        val apiCard = makeCard(cSurface)
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusRow.addView(makeFieldTitle("KEY STATUS").apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        apiKeyStatus = TextView(this).apply {
            textSize = 11f
            letterSpacing = 0.05f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = flatBox(cBand, cBorder, 2)
        }
        statusRow.addView(apiKeyStatus)
        apiCard.addView(statusRow)

        apiKeySubtitle = TextView(this).apply {
            textSize = 12f
            setTextColor(cMuted)
            setPadding(0, dp(6), 0, dp(12))
        }
        apiCard.addView(apiKeySubtitle)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = flatBox(cInputBg, cBorder, 2)
            setPadding(dp(10), dp(2), dp(8), dp(2))
        }
        apiKeyInput = EditText(this).apply {
            hint = "Paste Gemini API key"
            setHintTextColor(cMuted)
            setTextColor(cInk)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(0, dp(11), dp(8), dp(11))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val toggleVisibility = TextView(this).apply {
            text = "SHOW"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cRed)
            setPadding(dp(8), dp(8), dp(4), dp(8))
            setOnClickListener {
                apiKeyVisible = !apiKeyVisible
                val sel = apiKeyInput.selectionEnd
                apiKeyInput.inputType = if (apiKeyVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                apiKeyInput.typeface = Typeface.MONOSPACE
                if (sel >= 0) apiKeyInput.setSelection(sel.coerceAtMost(apiKeyInput.text.length))
                text = if (apiKeyVisible) "HIDE" else "SHOW"
            }
        }
        inputRow.addView(apiKeyInput)
        inputRow.addView(toggleVisibility)
        apiCard.addView(inputRow)

        val apiBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        apiBtnRow.addView(makeActionButton("SAVE KEY", true) { saveApiKey() })
        apiKeyClearButton = makeActionButton("CLEAR", false) { clearCustomApiKey() }
        apiCard.addView(apiBtnRow.apply {
            addView(apiKeyClearButton, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) })
        })
        wrap.addView(apiCard, spacedParams(dp(14)))

        val infoCard = makeCard(cBand)
        infoCard.addView(makeFieldTitle("BUILD & PLUGINS"))
        infoCard.addView(TextView(this).apply {
            text = "Build: Full Release APK (v${BuildConfig.VERSION_NAME})\nPlugins: SmoothDraw · VectorText · System\nTheme: ${if (darkMode) "Dark Brutalist" else "Paper Cream"}"
            textSize = 12f
            setTextColor(cInk)
            setPadding(0, dp(6), 0, dp(10))
        })
        val infoBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        var checkUpdateBtn: TextView? = null
        checkUpdateBtn = makeActionButton("CHECK FOR UPDATES ↻", true) {
            checkUpdateBtn?.isEnabled = false
            checkUpdateBtn?.text = "CHECKING..."
            Thread {
                val (info, err) = UpdateChecker.checkForUpdate()
                runOnUiThread {
                    checkUpdateBtn?.isEnabled = true
                    checkUpdateBtn?.text = "CHECK FOR UPDATES ↻"
                    when {
                        err != null -> Toast.makeText(this, err, Toast.LENGTH_LONG).show()
                        info == null -> Toast.makeText(this, "You're on the latest version (v${BuildConfig.VERSION_NAME}).", Toast.LENGTH_SHORT).show()
                        else -> AlertDialog.Builder(this)
                            .setTitle("Update Available: v${info.version}")
                            .setMessage(info.notes.ifBlank { "A newer Glider APK is ready. Install over the current app to update in place." })
                            .setPositiveButton("UPDATE NOW") { _, _ ->
                                Toast.makeText(this, "Downloading Glider v${info.version}...", Toast.LENGTH_SHORT).show()
                                Thread {
                                    val (_, msg) = UpdateChecker.downloadAndPromptInstall(this, info)
                                    runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
                                }.start()
                            }
                            .setNegativeButton("LATER", null)
                            .show()
                    }
                }
            }.start()
        }
        infoBtnRow.addView(checkUpdateBtn)
        infoBtnRow.addView(makeActionButton("GITHUB →", false) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/1funkybro777-hash/GliderSkydive")))
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(10) })
        infoCard.addView(infoBtnRow)
        wrap.addView(infoCard, spacedParams(dp(14)))
        return wrap
    }

    override fun onDestroy() {
        GliderAgentService.onHistoryChanged = null
        ModelManager.onChanged = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        updateStatusIndicators()
        updateApiKeyUI()
        updateSpeedSelector()
        updateQualitySelector()
        updateModelUI()
        updateTaskHistoryUI()
        quickTextCard.visibility = View.VISIBLE
    }

    private fun switchSlot(slot: String) {
        if (slot !in slots) return
        currentSlot = slot
        prefs.edit().putString("active_slot", slot).apply()
        slots.forEach { key ->
            slotViews[key]?.visibility = if (key == slot) View.VISIBLE else View.GONE
        }
        updateSlotTabs()
        mainScroll.scrollTo(0, 0)
    }

    private fun updateSlotTabs() {
        slots.forEach { key ->
            val tv = slotTabButtons[key]
            if (tv != null) {
                if (key == currentSlot) {
                    tv.setTextColor(Color.WHITE)
                    tv.background = hardBox(cRed, cBorder, cShadow, 2, 2)
                } else {
                    tv.setTextColor(cInk)
                    tv.background = flatBox(cBg, cBorder, 2)
                }
            }
        }
    }

    private fun updateQualitySelector() {
        val active = prefs.getString("screen_quality", "auto") ?: "auto"
        qualityButtons.forEach { (id, tv) ->
            if (id == active) {
                tv.setTextColor(Color.WHITE)
                tv.background = hardBox(cRed, cBorder, cShadow, 2, 2)
            } else {
                tv.setTextColor(cInk)
                tv.background = flatBox(cInputBg, cBorder, 2)
            }
        }
    }

    private fun updateSpeedSelector() {
        val active = prefs.getString("speed_mode", "balanced") ?: "balanced"
        speedButtons.forEach { (id, tv) ->
            if (id == active) {
                tv.setTextColor(Color.WHITE)
                tv.background = hardBox(cRed, cBorder, cShadow, 2, 2)
            } else {
                tv.setTextColor(cInk)
                tv.background = flatBox(cInputBg, cBorder, 2)
            }
        }
    }

    private fun updateHazardBanner() {
        val pending = GliderAgentService.getPendingEntry()
        if (pending != null) {
            hazardText.text = "CONFIRM: ${pending.detail.ifBlank { pending.tool }}"
            hazardActionBtn.text = "OPEN →"
            hazardAction = { switchSlot("history") }
            hazardBanner.visibility = View.VISIBLE
            return
        }
        if (hazardDismissed) {
            hazardBanner.visibility = View.GONE
            return
        }
        val missingKey = ApiKeyStore.resolve(this).isBlank()
        val missingAcc = GliderAccessibilityService.instance == null
        val missingOvl = !Settings.canDrawOverlays(this)
        when {
            missingKey -> {
                hazardText.text = "API KEY REQUIRED TO ACTIVATE GLIDER"
                hazardActionBtn.text = "ADD →"
                hazardAction = { switchSlot("keys") }
                hazardBanner.visibility = View.VISIBLE
            }
            missingAcc -> {
                hazardText.text = "ENABLE ACCESSIBILITY CONTROL"
                hazardActionBtn.text = "NOW"
                hazardAction = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                hazardBanner.visibility = View.VISIBLE
            }
            missingOvl -> {
                hazardText.text = "ENABLE DISPLAY OVER OTHER APPS"
                hazardActionBtn.text = "NOW"
                hazardAction = {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
                hazardBanner.visibility = View.VISIBLE
            }
            else -> hazardBanner.visibility = View.GONE
        }
    }

    private fun updateStatusIndicators() {
        val running = GliderAgentService.isRunning
        if (running) {
            heroStatusDot.text = "● LIVE ACTIVE"
            heroStatusDot.setTextColor(cRed)
            startButton.text = "■  STOP GLIDER"
            startButton.background = hardBox(Color.parseColor("#111111"), cRed, cRed, 3, 4)
            secondaryHomeBtn.text = "✎  LIVE COMMAND"
        } else {
            heroStatusDot.text = "● READY"
            heroStatusDot.setTextColor(cGreen)
            startButton.text = "▶  START GLIDER"
            startButton.background = hardBox(cRed, cBorder, cShadow, 3, 4)
            secondaryHomeBtn.text = "⚙  MANAGE MODELS"
        }

        val accOn = GliderAccessibilityService.instance != null
        styleChipTile(accessibilityTile, "Control", accOn)

        val micOn = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        styleChipTile(micTile, "Mic", micOn)

        val overlayOn = Settings.canDrawOverlays(this)
        styleChipTile(overlayTile, "Overlay", overlayOn)

        val keyOn = ApiKeyStore.resolve(this).isNotBlank()
        styleChipTile(apiKeyTile, "API Key", keyOn)

        updateHazardBanner()
    }

    private fun updateModelUI() {
        val liveActive = ModelManager.displayName(ModelManager.activeLiveModel)
        val restActive = ModelManager.displayName(ModelManager.activeRestModel)
        heroModelPill.text = "ACTIVE: ${liveActive.uppercase()}  ▾"
        modelLiveActiveText.text = "ACTIVE MODEL: ${liveActive.uppercase()}"
        modelLiveReasonText.text = "Reason: ${ModelManager.lastLiveReason}"
        modelRestActiveText.text = "VISION / SKETCH: ${restActive.uppercase()}"
        modelRestReasonText.text = "Reason: ${ModelManager.lastRestReason}"

        updatingModelToggles = true
        modelAutoFallbackSwitch.isChecked = ModelManager.autoFallback
        modelAutoReturnSwitch.isChecked = ModelManager.autoReturnPrimary
        updatingModelToggles = false

        val livePrimarySpec = ModelManager.getSpec(ModelManager.livePrimary)
        val restPrimarySpec = ModelManager.getSpec(ModelManager.restPrimary)
        modelLivePrimaryBtn.text = "PRIMARY: ${ModelManager.displayName(ModelManager.livePrimary)}  [${livePrimarySpec?.badge ?: "Live WS"}]  ▾"
        modelRestPrimaryBtn.text = "PRIMARY: ${ModelManager.displayName(ModelManager.restPrimary)}  [${restPrimarySpec?.badge ?: "REST"}]  ▾"

        renderFallbackRows(modelLiveFallbacksContainer, ModelManager.Track.LIVE)
        renderFallbackRows(modelRestFallbacksContainer, ModelManager.Track.REST)

        modelSwitchHistoryContainer.removeAllViews()
        val events = ModelManager.getSwitchHistory()
        if (events.isEmpty()) {
            modelSwitchHistoryContainer.addView(TextView(this).apply {
                text = "No model switches yet."
                textSize = 12f
                setTextColor(cMuted)
                setPadding(0, dp(2), 0, dp(2))
            })
        } else {
            events.takeLast(10).asReversed().forEach { ev ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(7), dp(8), dp(7))
                    background = flatBox(cInputBg, cBorder, 1)
                }
                row.addView(TextView(this).apply {
                    text = ev.time
                    textSize = 10f
                    typeface = Typeface.MONOSPACE
                    setTextColor(cMuted)
                    setPadding(0, 0, dp(6), 0)
                })
                row.addView(TextView(this).apply {
                    text = if (ev.track == ModelManager.Track.LIVE) "LIVE" else "REST"
                    textSize = 9f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    setPadding(dp(5), dp(2), dp(5), dp(2))
                    background = flatBox(if (ev.track == ModelManager.Track.LIVE) cRed else Color.parseColor("#111111"), cBorder, 1)
                })
                row.addView(TextView(this).apply {
                    text = "${ev.fromModel} → ${ev.toModel} · ${ev.reason}"
                    textSize = 11f
                    setTextColor(cInk)
                    maxLines = 2
                    setPadding(dp(7), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                modelSwitchHistoryContainer.addView(row, spacedParams(dp(5)))
            }
        }
    }

    private fun renderFallbackRows(container: LinearLayout, track: ModelManager.Track) {
        container.removeAllViews()
        val fallbacks = ModelManager.getFallbacks(track)
        if (fallbacks.isEmpty()) {
            container.addView(TextView(this).apply {
                text = "No fallback models configured."
                textSize = 11f
                setTextColor(cMuted)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            })
            return
        }
        fallbacks.forEachIndexed { idx, mid ->
            val status = ModelManager.statusLabel(mid)
            val statusColor = when {
                status.startsWith("Cooldown") -> Color.parseColor("#B45309")
                status == "Not listed" -> cRed
                status == "Available" -> cGreen
                else -> cMuted
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(7), dp(6), dp(7))
                background = flatBox(cInputBg, cBorder, 2)
            }
            val infoCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            infoCol.addView(TextView(this).apply {
                text = "#${idx + 1}  ${ModelManager.displayName(mid)}"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(cInk)
            })
            infoCol.addView(TextView(this).apply {
                text = "$mid · $status"
                textSize = 10f
                setTextColor(statusColor)
            })
            row.addView(infoCol)
            row.addView(makeSmallIconButton("↑") {
                ModelManager.moveFallback(this, track, mid, -1)
            })
            row.addView(makeSmallIconButton("↓") {
                ModelManager.moveFallback(this, track, mid, 1)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(5) })
            container.addView(row, spacedParams(dp(5)))
        }
    }

    private fun updateTaskHistoryUI() {
        val entries = GliderAgentService.getTaskHistory()
        val doneCount = entries.count { it.status == "completed" }
        val failCount = entries.count { it.status == "failed" }
        val pendCount = entries.count { it.status == "pending" }
        histDoneCountText.text = "$doneCount\nDONE"
        histFailCountText.text = "$failCount\nFAIL"
        histPendCountText.text = "$pendCount\nWAIT"

        val uCount = GliderAgentService.undoCount()
        undoLastButton.text = if (uCount > 0) "UNDO LAST ($uCount)" else "UNDO LAST"

        val pending = GliderAgentService.getPendingEntry()
        if (pending != null) {
            pendingActionId = pending.id
            historyPendingText.text = "PENDING [${pending.time}]: ${pending.detail.ifBlank { pending.tool }}"
            historyPendingCard.visibility = View.VISIBLE
        } else {
            pendingActionId = -1
            historyPendingCard.visibility = View.GONE
        }
        updateHazardBanner()

        historyListContainer.removeAllViews()
        if (entries.isEmpty()) {
            historyListContainer.addView(TextView(this).apply {
                text = "Completed, failed, and pending actions will appear here with timestamps."
                textSize = 12f
                setTextColor(cMuted)
                setPadding(0, dp(4), 0, dp(4))
            })
            return
        }

        entries.takeLast(16).asReversed().forEach { entry ->
            val (badgeFg, badgeBg, statusText) = when (entry.status) {
                "completed" -> Triple(cGreen, cGreenBg, "DONE")
                "failed" -> Triple(cRed, cRedSoftBg, "FAIL")
                "pending" -> Triple(Color.parseColor("#111111"), cGold, "WAIT")
                else -> Triple(cInk, cBand, entry.status.uppercase())
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(7), dp(8), dp(7))
                background = flatBox(cInputBg, cBorder, 1)
            }
            row.addView(TextView(this).apply {
                text = entry.time
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setTextColor(cMuted)
                setPadding(0, 0, dp(6), 0)
            })
            row.addView(TextView(this).apply {
                text = statusText
                textSize = 9f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(badgeFg)
                setPadding(dp(6), dp(2), dp(6), dp(2))
                background = flatBox(badgeBg, cBorder, 1)
            })
            val desc = if (entry.detail.isNotBlank()) "${entry.tool} · ${entry.detail}" else entry.tool
            row.addView(TextView(this).apply {
                text = desc
                textSize = 11f
                setTextColor(cInk)
                maxLines = 2
                setPadding(dp(8), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            historyListContainer.addView(row, spacedParams(dp(5)))
        }
    }

    private fun updateApiKeyUI() {
        val customKey = ApiKeyStore.getCustomKey(this)
        val buildKey = BuildConfig.GEMINI_API_KEY.trim()
        when {
            customKey.isNotBlank() -> {
                apiKeyStatus.text = "● CUSTOM KEY"
                apiKeyStatus.setTextColor(cGreen)
                apiKeySubtitle.text = "Encrypted on device (${ApiKeyStore.maskedPreview(customKey)})"
                apiKeyClearButton.visibility = View.VISIBLE
                apiKeyClearButton.text = if (buildKey.isNotBlank()) "USE BUILT-IN" else "CLEAR"
            }
            buildKey.isNotBlank() -> {
                apiKeyStatus.text = "● BUILT-IN"
                apiKeyStatus.setTextColor(cInk)
                apiKeySubtitle.text = "Using default key (${ApiKeyStore.maskedPreview(buildKey)}). Paste below to override."
                apiKeyClearButton.visibility = View.GONE
            }
            else -> {
                apiKeyStatus.text = "MISSING"
                apiKeyStatus.setTextColor(cRed)
                apiKeySubtitle.text = "Paste your Gemini API key to activate Glider."
                apiKeyClearButton.visibility = View.GONE
            }
        }
        updateHazardBanner()
    }

    private fun saveApiKey() {
        val entered = apiKeyInput.text.toString().trim()
        if (entered.isBlank()) {
            Toast.makeText(this, "Please enter a Gemini API key.", Toast.LENGTH_SHORT).show()
            return
        }
        ApiKeyStore.save(this, entered)
        apiKeyInput.text.clear()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(apiKeyInput.windowToken, 0)
        apiKeyInput.clearFocus()
        updateApiKeyUI()
        updateStatusIndicators()
        Toast.makeText(
            this,
            if (GliderAgentService.isRunning) "Saved. Restart Glider to apply." else "API key saved encrypted.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun clearCustomApiKey() {
        ApiKeyStore.clear(this)
        updateApiKeyUI()
        updateStatusIndicators()
        Toast.makeText(
            this,
            if (ApiKeyStore.hasBuildKey()) "Reverted to built-in key." else "API key removed.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showPrimaryPickerDialog(track: ModelManager.Track) {
        val models = ModelManager.allModels(track)
        val currentId = if (track == ModelManager.Track.LIVE) ModelManager.livePrimary else ModelManager.restPrimary
        val labels = models.map { spec ->
            "${spec.displayName} (${spec.id})\n${spec.badge} · ${ModelManager.statusLabel(spec.id)}"
        }.toTypedArray()
        val checkedIdx = models.indexOfFirst { it.id == currentId }.coerceAtLeast(0)
        val title = if (track == ModelManager.Track.LIVE) "Select Live Voice Model" else "Select Vision / Sketch Model"

        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val chosen = models[which]
                if (track == ModelManager.Track.LIVE && GliderAgentService.isRunning) {
                    startService(Intent(this, GliderAgentService::class.java).apply {
                        action = GliderAgentService.ACTION_SWITCH_MODEL
                        putExtra(GliderAgentService.EXTRA_MODEL_ID, chosen.id)
                    })
                    Toast.makeText(this, "Switching Live model to ${chosen.displayName}...", Toast.LENGTH_SHORT).show()
                } else {
                    val (ok, msg) = ModelManager.setPrimary(this, track, chosen.id, "Manual selection")
                    if (!ok) Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    else Toast.makeText(this, "Active ${if (track == ModelManager.Track.LIVE) "Live" else "REST"} model: ${chosen.displayName}", Toast.LENGTH_SHORT).show()
                }
                updateModelUI()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddCustomModelDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        val idInput = EditText(this).apply {
            hint = "e.g. gemini-4-pro"
            isSingleLine = true
            setTextColor(Color.parseColor("#111111"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = flatBox(Color.WHITE, Color.parseColor("#111111"), 2)
        }
        wrap.addView(idInput)
        var chosenTrack = ModelManager.Track.REST
        val trackRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(4))
        }
        val restBtn = TextView(this)
        val liveBtn = TextView(this)
        fun styleTrackBtns() {
            val restSel = chosenTrack == ModelManager.Track.REST
            restBtn.text = "REST (Vision/Sketch)"
            restBtn.textSize = 11f
            restBtn.typeface = Typeface.DEFAULT_BOLD
            restBtn.gravity = Gravity.CENTER
            restBtn.setPadding(dp(10), dp(8), dp(10), dp(10))
            restBtn.setTextColor(if (restSel) Color.WHITE else Color.parseColor("#111111"))
            restBtn.background = flatBox(if (restSel) cRed else Color.parseColor("#E7DFCC"), Color.parseColor("#111111"), 2)
            liveBtn.text = "Live WS (Audio)"
            liveBtn.textSize = 11f
            liveBtn.typeface = Typeface.DEFAULT_BOLD
            liveBtn.gravity = Gravity.CENTER
            liveBtn.setPadding(dp(10), dp(8), dp(10), dp(10))
            liveBtn.setTextColor(if (!restSel) Color.WHITE else Color.parseColor("#111111"))
            liveBtn.background = flatBox(if (!restSel) cRed else Color.parseColor("#E7DFCC"), Color.parseColor("#111111"), 2)
        }
        restBtn.setOnClickListener {
            chosenTrack = ModelManager.Track.REST
            styleTrackBtns()
        }
        liveBtn.setOnClickListener {
            chosenTrack = ModelManager.Track.LIVE
            styleTrackBtns()
        }
        styleTrackBtns()
        trackRow.addView(restBtn, chipParams(0))
        trackRow.addView(liveBtn, chipParams(dp(8)))
        wrap.addView(trackRow)

        AlertDialog.Builder(this)
            .setTitle("Add Custom Gemini Model")
            .setMessage("Add a model ID to the fallback list. REST-only models cannot run Live WS audio.")
            .setView(wrap)
            .setPositiveButton("Add") { _, _ ->
                val raw = idInput.text.toString().trim()
                val (ok, msg) = ModelManager.addCustomModel(this, raw, chosenTrack)
                Toast.makeText(
                    this,
                    if (ok) "Added ${if (chosenTrack == ModelManager.Track.LIVE) "LIVE" else "REST"} model: $msg" else msg,
                    Toast.LENGTH_LONG
                ).show()
                updateModelUI()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAppCardsDialog() {
        val scroll = ScrollView(this)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(10))
        }
        val cardsView = TextView(this).apply {
            textSize = 11f
            setTextColor(Color.parseColor("#111111"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = flatBox(Color.parseColor("#F4EFE6"), Color.parseColor("#111111"), 2)
        }
        fun reloadCardsText() {
            val sb = StringBuilder()
            AppMemoryStore.listCards(this).forEach { (k, v) ->
                sb.append("• ").append(k.uppercase()).append(": ").append(v).append('\n')
            }
            cardsView.text = sb.toString().trim().ifEmpty { "No App Cards yet." }
        }
        reloadCardsText()
        wrap.addView(TextView(this).apply {
            text = "LEARNED APP CARDS"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#111111"))
            setPadding(0, 0, 0, dp(4))
        })
        wrap.addView(cardsView)

        val appInput = EditText(this).apply {
            hint = "app name (e.g. youtube)"
            isSingleLine = true
            setTextColor(Color.parseColor("#111111"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = flatBox(Color.WHITE, Color.parseColor("#111111"), 2)
        }
        val ruleInput = EditText(this).apply {
            hint = "concise shortcut or rule..."
            setTextColor(Color.parseColor("#111111"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = flatBox(Color.WHITE, Color.parseColor("#111111"), 2)
        }
        wrap.addView(appInput, spacedParams(dp(8)))
        wrap.addView(ruleInput, spacedParams(dp(6)))
        wrap.addView(TextView(this).apply {
            text = "SAVE APP CARD"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = flatBox(cRed, Color.parseColor("#111111"), 2)
            setOnClickListener {
                val ok = AppMemoryStore.saveCard(this@MainActivity, appInput.text.toString(), ruleInput.text.toString())
                if (ok) {
                    appInput.text.clear()
                    ruleInput.text.clear()
                    reloadCardsText()
                    Toast.makeText(this@MainActivity, "App Card saved", Toast.LENGTH_SHORT).show()
                }
            }
        }, spacedParams(dp(6)))

        wrap.addView(TextView(this).apply {
            text = "DRAWING STYLE RULES (style.md)"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#111111"))
            setPadding(0, dp(12), 0, dp(4))
        })
        val styleInput = EditText(this).apply {
            setText(AppMemoryStore.getStyleRules(this@MainActivity))
            setTextColor(Color.parseColor("#111111"))
            textSize = 11f
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = flatBox(Color.WHITE, Color.parseColor("#111111"), 2)
        }
        wrap.addView(styleInput)

        val notes = AppMemoryStore.recentLessons(this, 6)
        wrap.addView(TextView(this).apply {
            text = "RECENT NOTETAKER LESSONS"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#111111"))
            setPadding(0, dp(12), 0, dp(4))
        })
        wrap.addView(TextView(this).apply {
            text = if (notes.isEmpty()) "No lessons recorded yet." else notes.asReversed().joinToString("\n") { n ->
                val tag = if (n.optBoolean("ok", false)) "OK" else "FIX"
                "[${n.optString("t")}] $tag · ${n.optString("app")}: ${n.optString("lesson")}"
            }
            textSize = 10f
            setTextColor(Color.parseColor("#4F4A42"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = flatBox(Color.parseColor("#F4EFE6"), Color.parseColor("#111111"), 2)
        })

        scroll.addView(wrap)
        AlertDialog.Builder(this)
            .setTitle("Teaching Memory & App Cards")
            .setView(scroll)
            .setPositiveButton("Save style.md") { _, _ ->
                AppMemoryStore.saveStyleRules(this, styleInput.text.toString())
                Toast.makeText(this, "Drawing style rules saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun checkModelsAvailability() {
        val key = ApiKeyStore.resolve(this)
        if (key.isBlank()) {
            Toast.makeText(this, "Enter your Gemini API key first.", Toast.LENGTH_SHORT).show()
            switchSlot("keys")
            return
        }
        modelCheckButton.isEnabled = false
        modelCheckButton.text = "CHECKING..."
        ModelManager.checkAvailability(key) { ok, msg ->
            modelCheckButton.isEnabled = true
            modelCheckButton.text = "CHECK MODELS"
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            if (ok) updateModelUI()
        }
    }

    private fun startBackgroundFlow() {
        if (GliderAgentService.isRunning) {
            startService(Intent(this, GliderAgentService::class.java).apply {
                action = GliderAgentService.ACTION_STOP
            })
            quickTextCard.visibility = View.VISIBLE
            updateStatusIndicators()
            return
        }
        if (ApiKeyStore.resolve(this).isBlank()) {
            Toast.makeText(this, "Enter your Gemini API key to start.", Toast.LENGTH_LONG).show()
            switchSlot("keys")
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        if (GliderAccessibilityService.instance == null) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            pendingStartFlow = true
            micPermissionLauncher.launch(missing.toTypedArray())
            return
        }
        requestScreenCaptureAndGoBackground()
    }

    private fun requestScreenCaptureAndGoBackground() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    // ─── Neo-Brutalist UI Factory Helpers ───
    private fun slotContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(18), dp(16), dp(22))
    }

    private fun makeSlotHeader(tag: String, title: String, subtitle: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(makeRibbon(tag, -2f))
        addView(TextView(this@MainActivity).apply {
            text = title
            textSize = 22f
            letterSpacing = 0.04f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cInk)
            setPadding(0, dp(10), 0, dp(3))
        })
        addView(TextView(this@MainActivity).apply {
            text = subtitle
            textSize = 12f
            setTextColor(cMuted)
        })
    }

    private fun makeRibbon(label: String, angle: Float): TextView = TextView(this).apply {
        text = label
        textSize = 10f
        letterSpacing = 0.12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        setPadding(dp(10), dp(4), dp(12), dp(6))
        rotation = angle
        background = hardBox(cRed, cBorder, cShadow, 2, 3)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    private fun makeCard(fillColor: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(13), dp(16), dp(16))
        background = hardBox(fillColor, cBorder, cShadow, 2, 4)
    }

    private fun makeFieldTitle(textStr: String): TextView = TextView(this).apply {
        text = textStr
        textSize = 11f
        letterSpacing = 0.08f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(cInk)
    }

    private fun makeHeaderIconBtn(symbol: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = symbol
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(cInk)
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
        background = hardBox(cInputBg, cBorder, cShadow, 2, 2)
        setOnClickListener { onClick() }
    }

    private fun makeActionButton(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 11f
        letterSpacing = 0.06f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(if (primary) Color.WHITE else cInk)
        setPadding(dp(14), dp(9), dp(16), dp(11))
        background = hardBox(if (primary) cRed else cInputBg, cBorder, cShadow, 2, 3)
        setOnClickListener { onClick() }
    }

    private fun makeSmallIconButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(cInk)
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(5), dp(12), dp(7))
        background = hardBox(cBand, cBorder, cShadow, 2, 2)
        setOnClickListener { onClick() }
    }

    private fun makePickerButton(onClick: () -> Unit): TextView = TextView(this).apply {
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(cInk)
        setPadding(dp(12), dp(10), dp(14), dp(12))
        background = hardBox(cInputBg, cBorder, cShadow, 2, 3)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        setOnClickListener { onClick() }
    }

    private fun makeChipTile(onClick: () -> Unit): TextView = TextView(this).apply {
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(11), dp(12), dp(13))
        setOnClickListener { onClick() }
    }

    private fun styleChipTile(view: TextView, label: String, active: Boolean) {
        view.text = if (active) "●  $label" else "○  $label"
        view.setTextColor(if (active) cGreen else cRed)
        view.background = hardBox(if (active) cInputBg else cRedSoftBg, cBorder, cShadow, 2, 3)
    }

    private fun makeQuickSlotCard(tag: String, desc: String, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(12), dp(10), dp(14))
        background = hardBox(cInputBg, cBorder, cShadow, 2, 3)
        setOnClickListener { onClick() }
        addView(TextView(this@MainActivity).apply {
            text = "$tag →"
            textSize = 11f
            letterSpacing = 0.06f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cRed)
        })
        addView(TextView(this@MainActivity).apply {
            text = desc
            textSize = 10f
            gravity = Gravity.CENTER
            setTextColor(cInk)
            setPadding(0, dp(4), 0, 0)
        })
    }

    private fun makeStatBox(value: String, label: String, bg: Int, fg: Int): TextView = TextView(this).apply {
        text = "$value\n$label"
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(fg)
        setPadding(dp(8), dp(10), dp(10), dp(12))
        background = hardBox(bg, cBorder, cShadow, 2, 3)
    }

    private fun makeSwitchRow(titleText: String, descText: String, initial: Boolean, onToggle: (Boolean) -> Unit): LinearLayout {
        val sw = Switch(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }
        return makeBoundSwitchRow(titleText, descText, sw)
    }

    private fun makeBoundSwitchRow(titleText: String, descText: String, sw: Switch): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = titleText
            textSize = 12f
            letterSpacing = 0.03f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cInk)
        })
        col.addView(TextView(this).apply {
            text = descText
            textSize = 11f
            setTextColor(cMuted)
        })
        row.addView(col)
        row.addView(sw)
        return row
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(cBorder)
        alpha = 0.22f
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun hardBox(fillColor: Int, borderColor: Int, shadowColor: Int, borderDp: Int, shadowDp: Int): LayerDrawable {
        val sh = dp(shadowDp)
        val shadow = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(shadowColor)
            cornerRadius = dp(1).toFloat()
        }
        val face = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            setStroke(dp(borderDp), borderColor)
            cornerRadius = dp(1).toFloat()
        }
        return LayerDrawable(arrayOf(shadow, face)).apply {
            setLayerInset(0, sh, sh, 0, 0)
            setLayerInset(1, 0, 0, sh, sh)
        }
    }

    private fun flatBox(fillColor: Int, borderColor: Int, borderDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            setStroke(dp(borderDp), borderColor)
            cornerRadius = dp(1).toFloat()
        }

    private fun bottomBorderBox(fillColor: Int, borderColor: Int, borderDp: Int): LayerDrawable {
        val line = GradientDrawable().apply { setColor(borderColor) }
        val face = GradientDrawable().apply { setColor(fillColor) }
        return LayerDrawable(arrayOf(line, face)).apply {
            setLayerInset(0, 0, 0, 0, 0)
            setLayerInset(1, 0, 0, 0, dp(borderDp))
        }
    }

    private fun topBorderBox(fillColor: Int, borderColor: Int, borderDp: Int): LayerDrawable {
        val line = GradientDrawable().apply { setColor(borderColor) }
        val face = GradientDrawable().apply { setColor(fillColor) }
        return LayerDrawable(arrayOf(line, face)).apply {
            setLayerInset(0, 0, 0, 0, 0)
            setLayerInset(1, 0, dp(borderDp), 0, 0)
        }
    }

    private fun topBottomBorderBox(fillColor: Int, borderColor: Int, borderDp: Int): LayerDrawable {
        val line = GradientDrawable().apply { setColor(borderColor) }
        val face = GradientDrawable().apply { setColor(fillColor) }
        return LayerDrawable(arrayOf(line, face)).apply {
            setLayerInset(0, 0, 0, 0, 0)
            setLayerInset(1, 0, dp(borderDp), 0, dp(borderDp))
        }
    }

    private fun chipParams(startMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = startMargin
        }

    private fun spacedParams(topMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, topMargin, 0, 0) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /** Subtle halftone comic-paper dot pattern background matching reference design. */
    private class HalftoneDrawable(private val bgColor: Int, private val dotColor: Int) : Drawable() {
        private val bgPaint = Paint().apply { color = bgColor; style = Paint.Style.FILL }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor; style = Paint.Style.FILL }
        override fun draw(canvas: Canvas) {
            val b = bounds
            canvas.drawRect(b, bgPaint)
            val step = 36f
            var y = b.top + step * 0.5f
            var row = 0
            while (y < b.bottom) {
                var x = b.left + if (row % 2 == 0) step * 0.5f else step
                while (x < b.right) {
                    canvas.drawCircle(x, y, 2.2f, dotPaint)
                    x += step
                }
                y += step
                row++
            }
        }
        override fun setAlpha(alpha: Int) { dotPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { dotPaint.colorFilter = cf }
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    /** Diagonal hazard-gold striped alert banner echoing the top banner in the reference image. */
    private class HazardStripeDrawable(
        private val baseColor: Int,
        private val stripeColor: Int,
        private val borderColor: Int,
    ) : Drawable() {
        private val basePaint = Paint().apply { color = baseColor; style = Paint.Style.FILL }
        private val stripePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = stripeColor; style = Paint.Style.FILL }
        private val borderPaint = Paint().apply { color = borderColor; style = Paint.Style.FILL }
        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            canvas.drawRect(b, basePaint)
            val stripeW = 28f
            var x = -h
            while (x < w + h) {
                val p = Path().apply {
                    moveTo(b.left + x, b.bottom.toFloat())
                    lineTo(b.left + x + stripeW, b.bottom.toFloat())
                    lineTo(b.left + x + stripeW + h, b.top.toFloat())
                    lineTo(b.left + x + h, b.top.toFloat())
                    close()
                }
                canvas.drawPath(p, stripePaint)
                x += stripeW * 2.2f
            }
            canvas.drawRect(b.left.toFloat(), b.bottom - 6f, b.right.toFloat(), b.bottom.toFloat(), borderPaint)
        }
        override fun setAlpha(alpha: Int) { stripePaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { stripePaint.colorFilter = cf }
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }
}

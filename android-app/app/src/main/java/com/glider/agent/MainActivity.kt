package com.glider.agent

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Clean light lavender-indigo launcher screen matching the companion design.
 * Provides real toggles for Speak replies, Share screen images, Visual planning,
 * live Accessibility & Microphone permission rows, and a primary "Start automating"
 * button that launches GliderAgentService and immediately minimizes to the background.
 */
class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("glider_prefs", Context.MODE_PRIVATE) }

    private lateinit var startButton: TextView
    private lateinit var accessibilityStatus: TextView
    private lateinit var micStatus: TextView
    private var pendingStartFlow = false

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val shouldStart = pendingStartFlow
        pendingStartFlow = false
        updatePermissionLabels()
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
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            // Minimize immediately so Glider operates over REAL Android apps
            moveTaskToBack(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val bg = Color.parseColor("#F7F7FC")
        val indigo = Color.parseColor("#5242D6")
        val ink = Color.parseColor("#1A1829")
        val muted = Color.parseColor("#646179")

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bg)
            isFillViewport = true
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(28))
        }

        // Top Brand Row
        val header = TextView(this).apply {
            text = "Glider"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
        }
        root.addView(header)

        // Hero Prompt
        val title = TextView(this).apply {
            text = "How can I help?"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(ink)
            setPadding(0, dp(28), 0, dp(6))
        }
        val subtitle = TextView(this).apply {
            text = "Tap Start and say \"Open Clock\""
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(0, 0, 0, dp(24))
        }
        root.addView(title)
        root.addView(subtitle)

        // Primary Indigo "Start automating" button
        startButton = TextView(this).apply {
            text = "Start automating"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(20), dp(16), dp(20), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(indigo)
            }
            setOnClickListener { startBackgroundFlow() }
        }
        root.addView(startButton)

        // Mode & Privacy Settings Card
        val settingsCard = makeCard()
        val cardTitle = TextView(this).apply {
            text = "Gemini Live  ·  Beta"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(0, 0, 0, dp(14))
        }
        settingsCard.addView(cardTitle)

        // Speak replies switch
        settingsCard.addView(
            makeSwitchRow(
                "Speak replies",
                "Stays quiet during actions.",
                prefs.getBoolean("speak_replies", true)
            ) { checked -> prefs.edit().putBoolean("speak_replies", checked).apply() }
        )

        // Share screen images switch
        settingsCard.addView(
            makeSwitchRow(
                "Share screen images",
                "During live sessions only.",
                prefs.getBoolean("share_screen", true)
            ) { checked -> prefs.edit().putBoolean("share_screen", checked).apply() }
        )

        // Visual planning radio group
        val planLabel = TextView(this).apply {
            text = "Visual planning"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(0, dp(14), 0, dp(6))
        }
        settingsCard.addView(planLabel)

        val radioGroup = RadioGroup(this)
        val savedPlan = prefs.getString("planning", "live_only")
        listOf(
            "live_only" to "Live tools only",
            "flash" to "Computer Use · Flash",
            "flash_lite" to "Computer Use · Flash-Lite"
        ).forEach { (id, label) ->
            val rb = RadioButton(this).apply {
                text = label
                setTextColor(ink)
                isChecked = savedPlan == id
                setOnClickListener { prefs.edit().putString("planning", id).apply() }
            }
            radioGroup.addView(rb)
        }
        settingsCard.addView(radioGroup)
        root.addView(settingsCard, spacedParams(dp(22)))

        // Permissions Card
        val permHeading = TextView(this).apply {
            text = "Permissions"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(dp(4), dp(20), 0, dp(10))
        }
        root.addView(permHeading)

        val permCard = makeCard()
        accessibilityStatus = TextView(this).apply { textSize = 13f }
        micStatus = TextView(this).apply { textSize = 13f }

        permCard.addView(makePermRow("Accessibility", accessibilityStatus) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        permCard.addView(makePermRow("Microphone", micStatus) {
            micPermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        })
        root.addView(permCard)

        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        updatePermissionLabels()
        startButton.text = if (GliderAgentService.isRunning) "Stop automating" else "Start automating"
    }

    private fun updatePermissionLabels() {
        val accOn = GliderAccessibilityService.instance != null
        accessibilityStatus.text = if (accOn) "● Active" else "Tap to enable"
        accessibilityStatus.setTextColor(Color.parseColor(if (accOn) "#10B981" else "#646179"))

        val micOn = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        micStatus.text = if (micOn) "● Active" else "Tap to allow"
        micStatus.setTextColor(Color.parseColor(if (micOn) "#10B981" else "#646179"))
    }

    private fun startBackgroundFlow() {
        if (GliderAgentService.isRunning) {
            startService(Intent(this, GliderAgentService::class.java).apply {
                action = GliderAgentService.ACTION_STOP
            })
            startButton.text = "Start automating"
            return
        }

        if (BuildConfig.GEMINI_API_KEY.isBlank()) {
            Toast.makeText(
                this,
                "Add GEMINI_API_KEY in GitHub Secrets or local.properties before building.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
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

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        background = GradientDrawable().apply {
            cornerRadius = dp(24).toFloat()
            setColor(Color.WHITE)
            setStroke(dp(1), Color.parseColor("#E8E6F3"))
        }
    }

    private fun makeSwitchRow(
        titleText: String,
        descText: String,
        initial: Boolean,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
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
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1A1829"))
        })
        col.addView(TextView(this).apply {
            text = descText
            textSize = 12f
            setTextColor(Color.parseColor("#7A7790"))
        })
        val sw = Switch(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        }
        row.addView(col)
        row.addView(sw)
        return row
    }

    private fun makePermRow(titleText: String, statusView: TextView, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { onClick() }
            addView(TextView(this@MainActivity).apply {
                text = titleText
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#1A1829"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(statusView)
        }
    }

    private fun spacedParams(topMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, topMargin, 0, 0) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

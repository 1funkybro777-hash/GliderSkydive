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
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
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
    private lateinit var overlayStatus: TextView
    private lateinit var micStatus: TextView
    private lateinit var apiKeyStatus: TextView
    private lateinit var apiKeySubtitle: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var apiKeyClearButton: TextView
    private lateinit var quickTextCard: LinearLayout
    private lateinit var quickTextInput: EditText
    private var apiKeyVisible = false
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
            startAgentService(result.resultCode, result.data)
        } else {
            Toast.makeText(this, "Screen capture was cancelled. Glider did not start.", Toast.LENGTH_LONG).show()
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

        // Mid-session Quick Text Command card (visible when session is active)
        quickTextCard = makeCard().apply {
            visibility = if (GliderAgentService.isRunning) View.VISIBLE else View.GONE
            addView(TextView(this@MainActivity).apply {
                text = "Send typed command"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
                setPadding(0, 0, 0, dp(8))
            })
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.parseColor("#F7F7FC"))
                    setStroke(dp(1), Color.parseColor("#E8E6F3"))
                }
                setPadding(dp(12), dp(2), dp(8), dp(2))
            }
            quickTextInput = EditText(this@MainActivity).apply {
                hint = "Type instead of speaking..."
                setHintTextColor(Color.parseColor("#9B98AE"))
                setTextColor(ink)
                textSize = 14f
                isSingleLine = true
                background = null
                setPadding(0, dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(quickTextInput)
            row.addView(TextView(this@MainActivity).apply {
                text = "Send"
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(indigo)
                }
                setOnClickListener {
                    val cmd = quickTextInput.text.toString().trim()
                    if (cmd.isNotEmpty() && GliderAgentService.isRunning) {
                        startService(Intent(this@MainActivity, GliderAgentService::class.java).apply {
                            action = GliderAgentService.ACTION_SEND_TEXT
                            putExtra(GliderAgentService.EXTRA_TEXT_COMMAND, cmd)
                        })
                        quickTextInput.text.clear()
                        Toast.makeText(this@MainActivity, "Sent to Glider", Toast.LENGTH_SHORT).show()
                    }
                }
            })
            addView(row)
        }
        root.addView(quickTextCard, spacedParams(dp(14)))

        // Mode, Speed & Safety Settings Card
        val settingsCard = makeCard()
        val cardTitle = TextView(this).apply {
            text = "Gemini 4 Live  ·  Agent Controls"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(0, 0, 0, dp(12))
        }
        settingsCard.addView(cardTitle)

        // Speak replies switch
        settingsCard.addView(
            makeSwitchRow(
                "Speak replies",
                "Voice replies with live on-screen text.",
                prefs.getBoolean("speak_replies", true)
            ) { checked -> prefs.edit().putBoolean("speak_replies", checked).apply() }
        )

        // Share screen images switch
        settingsCard.addView(
            makeSwitchRow(
                "Live video control",
                "Streams sharp 720p frames in RAM only.",
                prefs.getBoolean("share_screen", true)
            ) { checked -> prefs.edit().putBoolean("share_screen", checked).apply() }
        )

        // Teaching Mode switch
        settingsCard.addView(
            makeSwitchRow(
                "Teaching Mode",
                "Circles buttons & guides without tapping.",
                prefs.getBoolean("teaching_mode", false)
            ) { checked -> prefs.edit().putBoolean("teaching_mode", checked).apply() }
        )

        // 2-Tier Safeguards switch
        settingsCard.addView(
            makeSwitchRow(
                "2-tier safeguards",
                "Pause for Allow/Cancel on risky actions.",
                prefs.getBoolean("safeguards", true)
            ) { checked -> prefs.edit().putBoolean("safeguards", checked).apply() }
        )

        // Cursor & Action Speed selector
        val speedLabel = TextView(this).apply {
            text = "Cursor & action speed"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(0, dp(14), 0, dp(6))
        }
        settingsCard.addView(speedLabel)

        val speedGroup = RadioGroup(this)
        val savedSpeed = prefs.getString("speed_mode", "balanced")
        listOf(
            "deliberate" to "Deliberate (easy to watch)",
            "balanced" to "Balanced (recommended)",
            "fast" to "Fast (quickest actions)"
        ).forEach { (id, label) ->
            val rb = RadioButton(this).apply {
                text = label
                setTextColor(ink)
                isChecked = savedSpeed == id
                setOnClickListener { prefs.edit().putString("speed_mode", id).apply() }
            }
            speedGroup.addView(rb)
        }
        settingsCard.addView(speedGroup)

        // Custom Instructions (persistent across sessions)
        val customLabel = TextView(this).apply {
            text = "Custom instructions (all sessions)"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(0, dp(14), 0, dp(6))
        }
        settingsCard.addView(customLabel)

        val customInput = EditText(this).apply {
            hint = "e.g. Always reply in Hindi. Confirm before posting."
            setHintTextColor(Color.parseColor("#9B98AE"))
            setText(prefs.getString("custom_instructions", ""))
            setTextColor(ink)
            textSize = 13f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#F7F7FC"))
                setStroke(dp(1), Color.parseColor("#E8E6F3"))
            }
        }
        settingsCard.addView(customInput)
        settingsCard.addView(TextView(this).apply {
            text = "Save instructions"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(indigo)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#EEECFA"))
            }
            setOnClickListener {
                prefs.edit().putString("custom_instructions", customInput.text.toString().trim()).apply()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(customInput.windowToken, 0)
                Toast.makeText(this@MainActivity, "Custom instructions saved", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        // Zero Media Retention badge
        settingsCard.addView(TextView(this).apply {
            text = "● Zero media retention: screen video & mic audio stream strictly in RAM and are never saved to storage."
            textSize = 12f
            setTextColor(Color.parseColor("#047857"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#ECFDF5"))
            }
        }, spacedParams(dp(14)))

        root.addView(settingsCard, spacedParams(dp(20)))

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
        overlayStatus = TextView(this).apply { textSize = 13f }
        micStatus = TextView(this).apply { textSize = 13f }

        permCard.addView(makePermRow("Accessibility", accessibilityStatus) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        permCard.addView(makePermRow("Display over apps", overlayStatus) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        })
        permCard.addView(makePermRow("Microphone", micStatus) {
            micPermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        })
        root.addView(permCard)

        // Gemini API Key Card
        val apiHeading = TextView(this).apply {
            text = "API Key"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(dp(4), dp(20), 0, dp(10))
        }
        root.addView(apiHeading)

        val apiCard = makeCard()
        val apiHeaderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        apiHeaderRow.addView(TextView(this).apply {
            text = "Gemini API key"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        apiKeyStatus = TextView(this).apply { textSize = 13f }
        apiHeaderRow.addView(apiKeyStatus)
        apiCard.addView(apiHeaderRow)

        apiKeySubtitle = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#7A7790"))
            setPadding(0, dp(4), 0, dp(12))
        }
        apiCard.addView(apiKeySubtitle)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#F7F7FC"))
                setStroke(dp(1), Color.parseColor("#E8E6F3"))
            }
            setPadding(dp(12), dp(2), dp(12), dp(2))
        }
        apiKeyInput = EditText(this).apply {
            hint = "Paste Gemini API key"
            setHintTextColor(Color.parseColor("#9B98AE"))
            setTextColor(ink)
            textSize = 14f
            typeface = Typeface.MONOSPACE
            background = null
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(0, dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val toggleVisibility = TextView(this).apply {
            text = "Show"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(indigo)
            setPadding(dp(8), dp(8), dp(2), dp(8))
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
                text = if (apiKeyVisible) "Hide" else "Show"
            }
        }
        inputRow.addView(apiKeyInput)
        inputRow.addView(toggleVisibility)
        apiCard.addView(inputRow)

        val apiButtonRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        val saveKeyButton = TextView(this).apply {
            text = "Save key"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(18), dp(11), dp(18), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(indigo)
            }
            setOnClickListener { saveApiKey() }
        }
        apiKeyClearButton = TextView(this).apply {
            text = if (ApiKeyStore.hasBuildKey()) "Use built-in" else "Clear"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(muted)
            setPadding(dp(16), dp(11), dp(16), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#F1F0F8"))
            }
            setOnClickListener { clearCustomApiKey() }
        }
        apiButtonRow.addView(saveKeyButton)
        apiButtonRow.addView(apiKeyClearButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(10) })
        apiCard.addView(apiButtonRow)
        root.addView(apiCard)

        updateApiKeyUI()

        scroll.addView(root)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        updatePermissionLabels()
        updateApiKeyUI()
        startButton.text = if (GliderAgentService.isRunning) "Stop automating" else "Start automating"
        quickTextCard.visibility = if (GliderAgentService.isRunning) View.VISIBLE else View.GONE
    }

    private fun updateApiKeyUI() {
        val customKey = ApiKeyStore.getCustomKey(this)
        val buildKey = BuildConfig.GEMINI_API_KEY.trim()
        when {
            customKey.isNotBlank() -> {
                apiKeyStatus.text = "● Custom key"
                apiKeyStatus.setTextColor(Color.parseColor("#10B981"))
                apiKeySubtitle.text = "Saved encrypted on device (${ApiKeyStore.maskedPreview(customKey)})"
                apiKeyClearButton.visibility = View.VISIBLE
                apiKeyClearButton.text = if (buildKey.isNotBlank()) "Use built-in" else "Clear"
            }
            buildKey.isNotBlank() -> {
                apiKeyStatus.text = "● Built-in key"
                apiKeyStatus.setTextColor(Color.parseColor("#5242D6"))
                apiKeySubtitle.text = "Using build-time key (${ApiKeyStore.maskedPreview(buildKey)}). Paste a key below to override."
                apiKeyClearButton.visibility = View.GONE
            }
            else -> {
                apiKeyStatus.text = "Missing"
                apiKeyStatus.setTextColor(Color.parseColor("#D97706"))
                apiKeySubtitle.text = "Paste your Gemini API key to enable voice and screen control."
                apiKeyClearButton.visibility = View.GONE
            }
        }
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
        val msg = if (GliderAgentService.isRunning) {
            "API key saved. Restart Glider to use the new key."
        } else {
            "API key saved on device."
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun clearCustomApiKey() {
        ApiKeyStore.clear(this)
        updateApiKeyUI()
        val msg = when {
            GliderAgentService.isRunning && ApiKeyStore.hasBuildKey() ->
                "Switched to built-in key. Restart Glider to apply."
            GliderAgentService.isRunning ->
                "Custom key cleared. Restart Glider after adding a new key."
            ApiKeyStore.hasBuildKey() ->
                "Reverted to built-in API key."
            else ->
                "API key removed."
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun updatePermissionLabels() {
        val accOn = GliderAccessibilityService.instance != null
        accessibilityStatus.text = if (accOn) "● Active" else "Tap to enable"
        accessibilityStatus.setTextColor(Color.parseColor(if (accOn) "#10B981" else "#646179"))

        val overlayOn = Settings.canDrawOverlays(this)
        overlayStatus.text = if (overlayOn) "● Active" else "Tap to enable"
        overlayStatus.setTextColor(Color.parseColor(if (overlayOn) "#10B981" else "#646179"))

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
            quickTextCard.visibility = View.GONE
            return
        }

        if (ApiKeyStore.resolve(this).isBlank()) {
            Toast.makeText(
                this,
                "Enter your Gemini API key below to start.",
                Toast.LENGTH_LONG
            ).show()
            apiKeyInput.requestFocus()
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Allow Display over other apps, then tap Start again.", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }

        if (GliderAccessibilityService.instance == null) {
            Toast.makeText(this, "Enable Glider Screen Control, then tap Start again.", Toast.LENGTH_LONG).show()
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

        if (prefs.getBoolean("share_screen", true)) {
            requestScreenCaptureAndGoBackground()
        } else {
            startAgentService(Activity.RESULT_OK, null)
        }
    }

    private fun requestScreenCaptureAndGoBackground() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun startAgentService(resultCode: Int, data: Intent?) {
        val serviceIntent = Intent(this, GliderAgentService::class.java).apply {
            action = GliderAgentService.ACTION_START
            putExtra(GliderAgentService.EXTRA_RESULT_CODE, resultCode)
            if (data != null) putExtra(GliderAgentService.EXTRA_RESULT_DATA, data)
            putExtra(GliderAgentService.EXTRA_SPEAK_REPLIES, prefs.getBoolean("speak_replies", true))
            putExtra(GliderAgentService.EXTRA_SHARE_SCREEN, prefs.getBoolean("share_screen", true))
            putExtra(GliderAgentService.EXTRA_PLANNING, prefs.getString("planning", "live_only"))
            putExtra(GliderAgentService.EXTRA_TEACHING_MODE, prefs.getBoolean("teaching_mode", false))
            putExtra(GliderAgentService.EXTRA_SPEED_MODE, prefs.getString("speed_mode", "balanced"))
            putExtra(GliderAgentService.EXTRA_CUSTOM_INSTRUCTIONS, prefs.getString("custom_instructions", ""))
            putExtra(GliderAgentService.EXTRA_SAFEGUARDS, prefs.getBoolean("safeguards", true))
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        moveTaskToBack(true)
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

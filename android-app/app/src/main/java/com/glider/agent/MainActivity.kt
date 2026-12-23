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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Polished Glider launcher matching the cobalt-blue & deep-navy wings logo.
 * Features a deep-navy hero header, live status pills, gradient Start/Stop button,
 * segmented speed selector, persistent custom instructions, encrypted API key storage,
 * and mid-session typed command box.
 */
class MainActivity : AppCompatActivity() {

    private val prefs by lazy { getSharedPreferences("glider_prefs", Context.MODE_PRIVATE) }

    // Brand Palette (matched to uploaded Glider logo)
    private val bgLight = Color.parseColor("#F1F5FB")
    private val navyDeep = Color.parseColor("#071B38")
    private val navyCard = Color.parseColor("#0B2A5B")
    private val cobalt = Color.parseColor("#005AE0")
    private val electricBlue = Color.parseColor("#0088FF")
    private val ink = Color.parseColor("#0D1B2E")
    private val muted = Color.parseColor("#5B6B82")
    private val borderLight = Color.parseColor("#DDE6F2")
    private val emerald = Color.parseColor("#10B981")
    private val amber = Color.parseColor("#D97706")
    private val crimson = Color.parseColor("#DC2626")

    private lateinit var heroStatusDot: TextView
    private lateinit var startButton: TextView
    private lateinit var accessibilityPill: TextView
    private lateinit var micPill: TextView
    private lateinit var overlayPill: TextView
    private lateinit var apiKeyStatus: TextView
    private lateinit var apiKeySubtitle: TextView
    private lateinit var apiKeyInput: EditText
    private lateinit var apiKeyClearButton: TextView
    private lateinit var quickTextCard: LinearLayout
    private lateinit var quickTextInput: EditText
    private lateinit var historySummaryText: TextView
    private lateinit var historyPendingCard: LinearLayout
    private lateinit var historyPendingText: TextView
    private lateinit var historyListContainer: LinearLayout
    private lateinit var undoLastButton: TextView
    private var pendingActionId: Int = -1
    private val speedButtons = mutableMapOf<String, TextView>()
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
                putExtra(GliderAgentService.EXTRA_CUSTOM_INSTRUCTIONS, prefs.getString("custom_instructions", ""))
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            moveTaskToBack(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(bgLight)
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // ─── Deep Navy Hero Header with Glider Logo ───
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(34), dp(22), dp(26))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(navyDeep, navyCard)
            ).apply {
                cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, dp(32).toFloat(), dp(32).toFloat(), dp(32).toFloat(), dp(32).toFloat())
            }
        }

        // Top badge row
        val badgeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        badgeRow.addView(TextView(this).apply {
            text = "AUTONOMOUS AI AGENT"
            textSize = 10f
            letterSpacing = 0.14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#93C5FD"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        heroStatusDot = TextView(this).apply {
            text = "● Ready"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#34D399"))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(999).toFloat()
                setColor(Color.parseColor("#1AFFFFFF"))
            }
        }
        badgeRow.addView(heroStatusDot)
        hero.addView(badgeRow)

        // Logo Emblem Pill
        val logoFrame = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(16), dp(22), dp(16))
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                setColor(Color.WHITE)
                setStroke(dp(2), Color.parseColor("#3360A5FA"))
            }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(R.drawable.glider_mark)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(dp(96), dp(44))
            })
        }
        hero.addView(logoFrame, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(20) })

        hero.addView(TextView(this).apply {
            text = "Glider"
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(14), 0, dp(4))
        })

        hero.addView(TextView(this).apply {
            text = "Speak once. Glider thinks, navigates & finishes it."
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#BFD7FF"))
            setPadding(dp(8), 0, dp(8), dp(20))
        })

        // Primary Gradient Action Button inside hero
        startButton = TextView(this).apply {
            text = "Start Glider"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(24), dp(15), dp(24), dp(15))
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { startBackgroundFlow() }
        }
        hero.addView(startButton)
        root.addView(hero)

        // ─── Main Content Container ───
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(28))
        }

        // Compact Permission Status Pills Row
        val permRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        accessibilityPill = makeStatusPill {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        micPill = makeStatusPill {
            micPermissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
        overlayPill = makeStatusPill {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        permRow.addView(accessibilityPill, pillParams(0))
        permRow.addView(micPill, pillParams(dp(8)))
        permRow.addView(overlayPill, pillParams(dp(8)))
        body.addView(permRow)

        // Mid-session Quick Text Command card (visible only while active)
        quickTextCard = makeCard().apply {
            visibility = if (GliderAgentService.isRunning) View.VISIBLE else View.GONE
            addView(TextView(this@MainActivity).apply {
                text = "Send live command"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ink)
                setPadding(0, 0, 0, dp(8))
            })
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBox("#F4F7FC", borderLight, 14)
                setPadding(dp(12), dp(2), dp(6), dp(2))
            }
            quickTextInput = EditText(this@MainActivity).apply {
                hint = "Type instead of speaking..."
                setHintTextColor(Color.parseColor("#8A9AB0"))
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
                    setColor(cobalt)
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
        body.addView(quickTextCard, spacedParams(dp(14)))

        // ─── Intelligence & Speed Card ───
        val settingsCard = makeCard()
        settingsCard.addView(TextView(this).apply {
            text = "Agent Controls"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            setPadding(0, 0, 0, dp(8))
        })

        settingsCard.addView(
            makeSwitchRow(
                "Speak replies",
                "Natural voice updates in Hindi or English.",
                prefs.getBoolean("speak_replies", true)
            ) { checked -> prefs.edit().putBoolean("speak_replies", checked).apply() }
        )
        settingsCard.addView(divider())
        settingsCard.addView(
            makeSwitchRow(
                "Live screen vision",
                "Low-latency 640p video stream in RAM only.",
                prefs.getBoolean("share_screen", true)
            ) { checked -> prefs.edit().putBoolean("share_screen", checked).apply() }
        )
        settingsCard.addView(divider())
        settingsCard.addView(
            makeSwitchRow(
                "Teaching Mode",
                "Highlights buttons instead of tapping.",
                prefs.getBoolean("teaching_mode", false)
            ) { checked -> prefs.edit().putBoolean("teaching_mode", checked).apply() }
        )
        settingsCard.addView(divider())
        settingsCard.addView(
            makeSwitchRow(
                "Confirm destructive actions",
                "Ask before uninstall, settings, or sensitive app taps.",
                prefs.getBoolean("confirm_sensitive", true)
            ) { checked -> prefs.edit().putBoolean("confirm_sensitive", checked).apply() }
        )

        // Segmented Speed Control
        settingsCard.addView(TextView(this).apply {
            text = "Speed preset"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(muted)
            setPadding(0, dp(14), 0, dp(8))
        })

        val speedBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = roundedBox("#EEF3FA", borderLight, 14)
        }
        speedButtons.clear()
        listOf(
            "deliberate" to "Deliberate",
            "balanced" to "Balanced",
            "fast" to "Fast"
        ).forEach { (id, label) ->
            val btn = TextView(this).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(9), dp(8), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    prefs.edit().putString("speed_mode", id).apply()
                    updateSpeedSelector()
                }
            }
            speedButtons[id] = btn
            speedBar.addView(btn)
        }
        settingsCard.addView(speedBar)
        updateSpeedSelector()

        // Custom Instructions
        settingsCard.addView(TextView(this).apply {
            text = "Custom instructions"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(muted)
            setPadding(0, dp(16), 0, dp(6))
        })
        val customInput = EditText(this).apply {
            hint = "e.g. Always reply in Hindi. Be concise."
            setHintTextColor(Color.parseColor("#8A9AB0"))
            setText(prefs.getString("custom_instructions", ""))
            setTextColor(ink)
            textSize = 13f
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBox("#F4F7FC", borderLight, 14)
        }
        settingsCard.addView(customInput)
        settingsCard.addView(TextView(this).apply {
            text = "Save instructions"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cobalt)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#E6F0FF"))
            }
            setOnClickListener {
                prefs.edit().putString("custom_instructions", customInput.text.toString().trim()).apply()
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                imm.hideSoftInputFromWindow(customInput.windowToken, 0)
                Toast.makeText(this@MainActivity, "Instructions saved", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        // Zero Media Retention badge
        settingsCard.addView(TextView(this).apply {
            text = "● Zero media retention — frames & audio stay in RAM only."
            textSize = 11f
            setTextColor(Color.parseColor("#047857"))
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#ECFDF5"))
            }
        }, spacedParams(dp(14)))
        body.addView(settingsCard, spacedParams(dp(14)))

        // ─── Lightweight Task History & Recovery Card ───
        val historyCard = makeCard()
        val histHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        histHeader.addView(TextView(this).apply {
            text = "Task History"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        historySummaryText = TextView(this).apply {
            text = "✓ 0 · ✗ 0 · ⏳ 0"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(muted)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = roundedBox("#EEF3FA", borderLight, 10)
        }
        histHeader.addView(historySummaryText)
        historyCard.addView(histHeader)

        // Pending confirmation banner (shown only when an action awaits confirmation)
        historyPendingCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBox("#FFFBEB", Color.parseColor("#F59E0B"), 12)
            historyPendingText = TextView(this@MainActivity).apply {
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#92400E"))
                setPadding(0, 0, 0, dp(8))
            }
            addView(historyPendingText)
            val pBtnRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            pBtnRow.addView(TextView(this@MainActivity).apply {
                text = "Approve"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(dp(14), dp(7), dp(14), dp(7))
                background = GradientDrawable().apply {
                    cornerRadius = dp(9).toFloat()
                    setColor(emerald)
                }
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
                text = "Cancel"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(crimson)
                setPadding(dp(14), dp(7), dp(14), dp(7))
                background = roundedBox("#FEF2F2", Color.parseColor("#FECACA"), 9)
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
            ).apply { marginStart = dp(8) })
            addView(pBtnRow)
        }
        historyCard.addView(historyPendingCard, spacedParams(dp(10)))

        historyListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        historyCard.addView(historyListContainer)

        val histBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        undoLastButton = TextView(this).apply {
            text = "Undo Last"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(cobalt)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#E6F0FF"))
            }
            setOnClickListener {
                startService(Intent(this@MainActivity, GliderAgentService::class.java).apply {
                    action = GliderAgentService.ACTION_UNDO_LAST
                })
            }
        }
        histBtnRow.addView(undoLastButton)
        histBtnRow.addView(TextView(this).apply {
            text = "Refresh"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(muted)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBox("#EEF3FA", borderLight, 10)
            setOnClickListener { updateTaskHistoryUI() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(8) })
        histBtnRow.addView(TextView(this).apply {
            text = "Clear"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(muted)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundedBox("#EEF3FA", borderLight, 10)
            setOnClickListener { GliderAgentService.clearTaskHistory() }
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(8) })
        historyCard.addView(histBtnRow)
        body.addView(historyCard, spacedParams(dp(14)))

        // ─── API Key Card ───
        val apiCard = makeCard()
        val apiHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        apiHeader.addView(TextView(this).apply {
            text = "Gemini API Key"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        apiKeyStatus = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
        }
        apiHeader.addView(apiKeyStatus)
        apiCard.addView(apiHeader)

        apiKeySubtitle = TextView(this).apply {
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(4), 0, dp(10))
        }
        apiCard.addView(apiKeySubtitle)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox("#F4F7FC", borderLight, 14)
            setPadding(dp(12), dp(2), dp(12), dp(2))
        }
        apiKeyInput = EditText(this).apply {
            hint = "Paste Gemini API key"
            setHintTextColor(Color.parseColor("#8A9AB0"))
            setTextColor(ink)
            textSize = 13f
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
            setTextColor(cobalt)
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

        val apiBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        apiBtnRow.addView(TextView(this).apply {
            text = "Save key"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(cobalt)
            }
            setOnClickListener { saveApiKey() }
        })
        apiKeyClearButton = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(muted)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#EEF3FA"))
            }
            setOnClickListener { clearCustomApiKey() }
        }
        apiBtnRow.addView(apiKeyClearButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(10) })
        apiCard.addView(apiBtnRow)
        body.addView(apiCard, spacedParams(dp(14)))

        // Subtle footer branding
        body.addView(TextView(this).apply {
            text = "Gemini 4 Live · Plugins: SmoothDraw · VectorText · System"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#8A9AB0"))
            setPadding(0, dp(18), 0, dp(4))
        })

        root.addView(body)
        scroll.addView(root)
        setContentView(scroll)

        updateStatusIndicators()
        updateApiKeyUI()
        updateTaskHistoryUI()
        GliderAgentService.onHistoryChanged = { updateTaskHistoryUI() }
    }

    override fun onDestroy() {
        GliderAgentService.onHistoryChanged = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        updateStatusIndicators()
        updateApiKeyUI()
        updateSpeedSelector()
        updateTaskHistoryUI()
        quickTextCard.visibility = if (GliderAgentService.isRunning) View.VISIBLE else View.GONE
    }

    private fun updateTaskHistoryUI() {
        val entries = GliderAgentService.getTaskHistory()
        val doneCount = entries.count { it.status == "completed" }
        val failCount = entries.count { it.status == "failed" }
        val pendCount = entries.count { it.status == "pending" }
        historySummaryText.text = "✓ $doneCount · ✗ $failCount · ⏳ $pendCount"

        val uCount = GliderAgentService.undoCount()
        undoLastButton.text = if (uCount > 0) "Undo Last ($uCount)" else "Undo Last"

        val pending = GliderAgentService.getPendingEntry()
        if (pending != null) {
            pendingActionId = pending.id
            historyPendingText.text = "Pending confirmation [${pending.time}]: ${pending.detail.ifBlank { pending.tool }}"
            historyPendingCard.visibility = View.VISIBLE
        } else {
            pendingActionId = -1
            historyPendingCard.visibility = View.GONE
        }

        historyListContainer.removeAllViews()
        if (entries.isEmpty()) {
            historyListContainer.addView(TextView(this).apply {
                text = "Completed, failed, and pending actions will appear here with timestamps."
                textSize = 12f
                setTextColor(muted)
                setPadding(0, dp(4), 0, dp(4))
            })
            return
        }

        entries.takeLast(12).asReversed().forEach { entry ->
            val (badgeColor, badgeBg, statusText) = when (entry.status) {
                "completed" -> Triple(Color.parseColor("#047857"), "#ECFDF5", "done")
                "failed" -> Triple(crimson, "#FEF2F2", "failed")
                "pending" -> Triple(amber, "#FFFBEB", "pending")
                else -> Triple(muted, "#EEF3FA", entry.status)
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(5), 0, dp(5))
            }
            row.addView(TextView(this).apply {
                text = entry.time
                textSize = 10f
                typeface = Typeface.MONOSPACE
                setTextColor(muted)
                setPadding(0, 0, dp(6), 0)
            })
            row.addView(TextView(this).apply {
                text = statusText
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(badgeColor)
                setPadding(dp(6), dp(2), dp(6), dp(2))
                background = roundedBox(badgeBg, badgeColor, 8)
            })
            val desc = if (entry.detail.isNotBlank()) "${entry.tool} · ${entry.detail}" else entry.tool
            row.addView(TextView(this).apply {
                text = desc
                textSize = 11f
                setTextColor(ink)
                maxLines = 2
                setPadding(dp(8), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            historyListContainer.addView(row)
        }
    }

    private fun updateSpeedSelector() {
        val active = prefs.getString("speed_mode", "balanced")
        speedButtons.forEach { (id, tv) ->
            if (id == active) {
                tv.setTextColor(Color.WHITE)
                tv.background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(cobalt)
                }
            } else {
                tv.setTextColor(muted)
                tv.background = null
            }
        }
    }

    private fun updateStatusIndicators() {
        val running = GliderAgentService.isRunning
        if (running) {
            heroStatusDot.text = "● Active"
            heroStatusDot.setTextColor(Color.parseColor("#38BDF8"))
            startButton.text = "Stop Glider"
            startButton.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(crimson, Color.parseColor("#EF4444"))
            ).apply { cornerRadius = dp(16).toFloat() }
        } else {
            heroStatusDot.text = "● Ready"
            heroStatusDot.setTextColor(Color.parseColor("#34D399"))
            startButton.text = "Start Glider"
            startButton.background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(cobalt, electricBlue)
            ).apply { cornerRadius = dp(16).toFloat() }
        }

        val accOn = GliderAccessibilityService.instance != null
        styleStatusPill(accessibilityPill, "Control", accOn)

        val micOn = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        styleStatusPill(micPill, "Mic", micOn)

        val overlayOn = Settings.canDrawOverlays(this)
        styleStatusPill(overlayPill, "Overlay", overlayOn)
    }

    private fun styleStatusPill(view: TextView, label: String, active: Boolean) {
        view.text = if (active) "● $label" else "○ $label"
        view.setTextColor(if (active) Color.parseColor("#047857") else amber)
        view.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (active) Color.parseColor("#ECFDF5") else Color.parseColor("#FFFBEB"))
            setStroke(dp(1), if (active) Color.parseColor("#A7F3D0") else Color.parseColor("#FDE68A"))
        }
    }

    private fun makeStatusPill(onClick: () -> Unit): TextView = TextView(this).apply {
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(10), dp(8), dp(10))
        setOnClickListener { onClick() }
    }

    private fun pillParams(startMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = startMargin
        }

    private fun updateApiKeyUI() {
        val customKey = ApiKeyStore.getCustomKey(this)
        val buildKey = BuildConfig.GEMINI_API_KEY.trim()
        when {
            customKey.isNotBlank() -> {
                apiKeyStatus.text = "● Custom key"
                apiKeyStatus.setTextColor(emerald)
                apiKeySubtitle.text = "Encrypted on device (${ApiKeyStore.maskedPreview(customKey)})"
                apiKeyClearButton.visibility = View.VISIBLE
                apiKeyClearButton.text = if (buildKey.isNotBlank()) "Use built-in" else "Clear"
            }
            buildKey.isNotBlank() -> {
                apiKeyStatus.text = "● Built-in key"
                apiKeyStatus.setTextColor(cobalt)
                apiKeySubtitle.text = "Using default key (${ApiKeyStore.maskedPreview(buildKey)}). Paste below to override."
                apiKeyClearButton.visibility = View.GONE
            }
            else -> {
                apiKeyStatus.text = "Missing"
                apiKeyStatus.setTextColor(amber)
                apiKeySubtitle.text = "Paste your Gemini API key to activate Glider."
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
        Toast.makeText(
            this,
            if (GliderAgentService.isRunning) "Saved. Restart Glider to apply." else "API key saved encrypted.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun clearCustomApiKey() {
        ApiKeyStore.clear(this)
        updateApiKeyUI()
        Toast.makeText(
            this,
            if (ApiKeyStore.hasBuildKey()) "Reverted to built-in key." else "API key removed.",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun startBackgroundFlow() {
        if (GliderAgentService.isRunning) {
            startService(Intent(this, GliderAgentService::class.java).apply {
                action = GliderAgentService.ACTION_STOP
            })
            quickTextCard.visibility = View.GONE
            updateStatusIndicators()
            return
        }

        if (ApiKeyStore.resolve(this).isBlank()) {
            Toast.makeText(this, "Enter your Gemini API key below to start.", Toast.LENGTH_LONG).show()
            apiKeyInput.requestFocus()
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

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(16))
        elevation = dp(1).toFloat()
        background = roundedBox("#FFFFFF", borderLight, 22)
    }

    private fun roundedBox(fillHex: String, strokeColor: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(fillHex))
            setStroke(dp(1), strokeColor)
        }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(Color.parseColor("#EEF3FA"))
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun makeSwitchRow(
        titleText: String,
        descText: String,
        initial: Boolean,
        onToggle: (Boolean) -> Unit,
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = titleText
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ink)
        })
        col.addView(TextView(this).apply {
            text = descText
            textSize = 12f
            setTextColor(muted)
        })
        row.addView(col)
        row.addView(Switch(this).apply {
            isChecked = initial
            setOnCheckedChangeListener { _, checked -> onToggle(checked) }
        })
        return row
    }

    private fun spacedParams(topMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, topMargin, 0, 0) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

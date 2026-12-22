package com.glider.agent

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/**
 * Minimal launcher Activity: displays ONLY the giant cobalt-blue GO button.
 * The moment you tap GO and approve permissions, Glider moves to the background
 * (moveTaskToBack(true)) and runs as a floating overlay + foreground service
 * across every real app on your Android phone.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true
        if (micGranted) {
            requestScreenCaptureAndGoBackground()
        } else {
            statusText.text = "Microphone permission is required for voice control"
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
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            // Immediately minimize so the user interacts with their REAL Android apps
            moveTaskToBack(true)
        } else {
            statusText.text = "Screen capture cancelled"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#050608"))
            setPadding(48, 48, 48, 48)
        }

        val goButton = TextView(this).apply {
            text = "GO"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1D5BFF"))
            }
            val sizePx = (200 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(sizePx, sizePx)
            setOnClickListener { startBackgroundFlow() }
        }

        statusText = TextView(this).apply {
            text = "Tap GO to run Glider in the background"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 40, 0, 0)
        }

        root.addView(goButton)
        root.addView(statusText)
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        if (GliderAgentService.isRunning) {
            statusText.text = "Running in background — tap GO to stop"
        } else {
            statusText.text = "Tap GO to run Glider in the background"
        }
    }

    private fun startBackgroundFlow() {
        if (GliderAgentService.isRunning) {
            startService(Intent(this, GliderAgentService::class.java).apply {
                action = GliderAgentService.ACTION_STOP
            })
            statusText.text = "Stopped"
            return
        }

        if (BuildConfig.GEMINI_API_KEY.isBlank()) {
            Toast.makeText(
                this,
                "Add GEMINI_API_KEY to local.properties or GitHub Secrets before building.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        // 1. Require "Display over other apps" permission for floating cursor & timer pill
        if (!Settings.canDrawOverlays(this)) {
            statusText.text = "Enable 'Display over other apps' for Glider"
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }

        // 2. Require Accessibility Service for real taps, drags, typing, and opening apps
        if (GliderAccessibilityService.instance == null) {
            statusText.text = "Enable 'Glider Screen Control' in Accessibility settings"
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        }

        // 3. Request Microphone (+ notifications on Android 13+)
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            micPermissionLauncher.launch(missing.toTypedArray())
            return
        }

        requestScreenCaptureAndGoBackground()
    }

    private fun requestScreenCaptureAndGoBackground() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }
}

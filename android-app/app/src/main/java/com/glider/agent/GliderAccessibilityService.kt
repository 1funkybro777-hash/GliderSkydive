package com.glider.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-control Android AccessibilityService powering Glider across ANY installed app:
 * - Synchronous gesture confirmation for tap, double-tap, long-press, swipe/drag, scroll
 * - Smooth Bezier touch drawing + exact parametric shapes via [GliderShapeMath]
 * - Multi-window UI tree reading & click-by-text (covers system dialogs, popups, pickers)
 * - Smart text input with ACTION_SET_TEXT + clipboard ACTION_PASTE fallback
 * - System navigation: Home, Back, Recents, Notifications, Quick Settings
 * - App & web control: launch apps, list apps, open URLs, open App Info, launch uninstall prompt
 */
class GliderAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: GliderAccessibilityService? = null
            private set
    }

    private val knownPackages = mapOf(
        "instagram" to "com.instagram.android",
        "camera" to "com.google.android.GoogleCamera",
        "chrome" to "com.android.chrome",
        "browser" to "com.android.chrome",
        "photos" to "com.google.android.apps.photos",
        "gallery" to "com.google.android.apps.photos",
        "youtube" to "com.google.android.youtube",
        "yt studio" to "com.google.android.apps.youtube.creator",
        "youtube studio" to "com.google.android.apps.youtube.creator",
        "whatsapp" to "com.whatsapp",
        "telegram" to "org.telegram.messenger",
        "gmail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps",
        "google maps" to "com.google.android.apps.maps",
        "settings" to "com.android.settings",
        "play store" to "com.android.vending",
        "playstore" to "com.android.vending",
        "spotify" to "com.spotify.music",
        "clock" to "com.google.android.deskclock",
        "calculator" to "com.google.android.calculator",
        "messages" to "com.google.android.apps.messaging",
        "files" to "com.google.android.apps.nbu.files",
        "calendar" to "com.google.android.calendar",
        "contacts" to "com.google.android.contacts",
        "x" to "com.twitter.android",
        "twitter" to "com.twitter.android",
        "facebook" to "com.facebook.katana",
        "snapchat" to "com.snapchat.android",
    )

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen vision is streamed via MediaProjection; UI tree is read on demand.
    }

    override fun onInterrupt() {
        // Required override
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /** Returns all interactive window roots (dialogs, popups, active app) with active window first. */
    private fun allRoots(): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        val active = rootInActiveWindow
        if (active != null) result.add(active)
        try {
            val allWindows = windows
            if (allWindows != null) {
                for (w in allWindows) {
                    val r = w.root ?: continue
                    if (r.packageName?.toString() == packageName) continue
                    if (result.none { it == r }) result.add(r)
                }
            }
        } catch (_: Exception) {
        }
        return result
    }

    /** Dispatches a gesture and waits briefly for completion so tool responses reflect reality. */
    private fun dispatchAndWait(gesture: GestureDescription, waitTimeoutMs: Long = 1200L): Boolean {
        val latch = CountDownLatch(1)
        val ok = AtomicBoolean(false)
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    ok.set(true)
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    ok.set(false)
                    latch.countDown()
                }
            },
            null
        )
        if (!dispatched) return false
        return try {
            latch.await(waitTimeoutMs, TimeUnit.MILLISECONDS)
            ok.get()
        } catch (_: InterruptedException) {
            false
        }
    }

    /** Injects a real single touch tap at pixel coordinates (x, y). */
    fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 75)
        return dispatchAndWait(GestureDescription.Builder().addStroke(stroke).build(), 900L)
    }

    /** Injects a real double-tap gesture (e.g., like a post or zoom). */
    fun doubleTap(x: Float, y: Float): Boolean {
        val p1 = Path().apply { moveTo(x, y) }
        val p2 = Path().apply { moveTo(x, y) }
        val s1 = GestureDescription.StrokeDescription(p1, 0, 55)
        val s2 = GestureDescription.StrokeDescription(p2, 110, 55)
        val gesture = GestureDescription.Builder().addStroke(s1).addStroke(s2).build()
        return dispatchAndWait(gesture, 1100L)
    }

    /** Injects a real long-press gesture at pixel coordinates (x, y). */
    fun longPress(x: Float, y: Float, durationMs: Long = 700): Boolean {
        val clamped = durationMs.coerceIn(400, 3000)
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, clamped)
        return dispatchAndWait(GestureDescription.Builder().addStroke(stroke).build(), clamped + 800L)
    }

    /** Injects a real swipe/drag gesture from (x1, y1) to (x2, y2). */
    fun swipeDrag(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 400,
    ): Boolean {
        val clamped = durationMs.coerceIn(100, 3000)
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, clamped)
        return dispatchAndWait(GestureDescription.Builder().addStroke(stroke).build(), clamped + 900L)
    }

    private fun buildSmoothPath(points: List<PointF>): Path {
        val path = Path()
        if (points.isEmpty()) return path
        path.moveTo(points[0].x, points[0].y)
        if (points.size == 2) {
            path.lineTo(points[1].x, points[1].y)
            return path
        }
        for (i in 1 until points.size - 1) {
            val midX = (points[i].x + points[i + 1].x) * 0.5f
            val midY = (points[i].y + points[i + 1].y) * 0.5f
            path.quadTo(points[i].x, points[i].y, midX, midY)
        }
        val last = points.last()
        path.lineTo(last.x, last.y)
        return path
    }

    /** Draws a smooth continuous Bezier touch stroke along [points] (pixel coordinates). */
    fun drawGesture(points: List<Pair<Float, Float>>, durationMs: Long = 950): Boolean {
        if (points.size < 2) return false
        val clamped = durationMs.coerceIn(180, 5000)
        val path = buildSmoothPath(points.map { PointF(it.first, it.second) })
        val stroke = GestureDescription.StrokeDescription(path, 0, clamped)
        return dispatchAndWait(GestureDescription.Builder().addStroke(stroke).build(), clamped + 1200L)
    }

    /** Draws multiple sequential strokes, lifting the virtual finger cleanly between strokes. */
    fun drawMultiStroke(
        strokes: List<List<PointF>>,
        totalDurationMs: Long = 1400,
        gapMs: Long = 80,
        onProgress: ((Float, Float) -> Unit)? = null,
    ): Int {
        val valid = strokes.filter { it.size >= 2 }
        if (valid.isEmpty()) return 0
        val perStroke = (totalDurationMs / valid.size).coerceIn(220L, 1800L)
        var completed = 0
        for (strokePts in valid) {
            if (Thread.currentThread().isInterrupted) break
            val lastPt = strokePts.last()
            onProgress?.invoke(lastPt.x, lastPt.y)
            val path = buildSmoothPath(strokePts)
            val stroke = GestureDescription.StrokeDescription(path, 0, perStroke)
            if (dispatchAndWait(GestureDescription.Builder().addStroke(stroke).build(), perStroke + 1200L)) {
                completed++
            }
            if (valid.size > 1) {
                try { Thread.sleep(gapMs) } catch (_: InterruptedException) { break }
            }
        }
        return completed
    }

    /** Draws a mathematically exact smooth shape with real touch input via [GliderShapeMath]. */
    fun drawTouchShape(
        shapeName: String,
        cx: Float,
        cy: Float,
        radiusX: Float,
        radiusY: Float,
        durationMs: Long = 1400,
        onProgress: ((Float, Float) -> Unit)? = null,
    ): Int {
        val strokes = GliderShapeMath.generateStrokes(shapeName, cx, cy, radiusX, radiusY)
        return drawMultiStroke(strokes, durationMs, gapMs = 80L, onProgress = onProgress)
    }

    /** Convenience scroll helper in a cardinal direction. */
    fun scroll(direction: String, screenW: Int, screenH: Int): Boolean {
        val cx = screenW * 0.5f
        val cy = screenH * 0.5f
        return when (direction.lowercase().trim()) {
            "down" -> swipeDrag(cx, screenH * 0.78f, cx, screenH * 0.24f, 360)
            "up" -> swipeDrag(cx, screenH * 0.24f, cx, screenH * 0.78f, 360)
            "left" -> swipeDrag(screenW * 0.82f, cy, screenW * 0.18f, cy, 340)
            "right" -> swipeDrag(screenW * 0.18f, cy, screenW * 0.82f, cy, 340)
            else -> swipeDrag(cx, screenH * 0.78f, cx, screenH * 0.24f, 360)
        }
    }

    /**
     * Types text into the focused or first visible editable field.
     * Falls back to clipboard ACTION_PASTE when an app rejects ACTION_SET_TEXT.
     */
    fun typeText(text: String, submit: Boolean = false): Boolean {
        val roots = allRoots()
        if (roots.isEmpty()) return false
        var target: AccessibilityNodeInfo? = null
        for (r in roots) {
            target = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
                ?: findFirstEditable(r)
            if (target != null) break
        }
        if (target == null) return false

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        var ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        if (!ok && text.isNotEmpty() && setClipboard(text)) {
            ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        if (ok && submit) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                target.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }
        }
        return ok
    }

    /**
     * Compound input action (like droid-agent's type_into):
     * optionally clicks [targetQuery] first to focus the field, waits briefly,
     * enters [text] (with clipboard paste fallback), and optionally submits.
     */
    fun typeInto(text: String, targetQuery: String = "", submit: Boolean = false): String {
        if (targetQuery.isNotBlank()) {
            val clickRes = clickByText(targetQuery)
            if (clickRes == "not_found" || clickRes == "no_active_window") {
                return "target_not_found:$targetQuery"
            }
            try { Thread.sleep(280L) } catch (_: InterruptedException) {}
        }
        val ok = typeText(text, submit)
        return if (ok) {
            if (submit) "typed_and_submitted" else "typed"
        } else {
            "no_editable_field"
        }
    }

    /** Clears text from the currently focused or first editable input field. */
    fun clearText(): Boolean = typeText("", submit = false)

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditable(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    /** Copies text to the Android clipboard so it can be pasted anywhere. */
    fun setClipboard(text: String): Boolean {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Glider", text))
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Returns the package name of the currently active window for fast settle polling. */
    fun getCurrentPackage(): String = rootInActiveWindow?.packageName?.toString().orEmpty()

    /**
     * Searches across ALL interactive windows (active app + system dialogs/popups)
     * and clicks the best ranked visible node matching [query]:
     *   exact clickable > exact visible > shortest partial clickable > shortest partial visible.
     * Ignores empty/zero-size nodes so clicks never hit invisible containers.
     */
    fun clickByText(query: String): String {
        val needle = query.lowercase().trim()
        if (needle.isEmpty()) return "empty_query"
        val roots = allRoots()
        if (roots.isEmpty()) return "no_active_window"

        val candidates = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
        val rect = Rect()
        for (r in roots) {
            collectTextMatches(r, needle, candidates, rect)
        }
        if (candidates.isEmpty()) return "not_found"
        val match = candidates.sortedBy { it.second }.first().first

        var clickable: AccessibilityNodeInfo? = match
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
            return "clicked:${match.text ?: match.contentDescription ?: query}"
        }

        match.getBoundsInScreen(rect)
        if (!rect.isEmpty) {
            val tapped = tap(rect.exactCenterX(), rect.exactCenterY())
            return if (tapped) "tapped:${match.text ?: match.contentDescription ?: query}" else "tap_failed"
        }
        return "not_clickable"
    }

    private fun collectTextMatches(
        node: AccessibilityNodeInfo?,
        needle: String,
        out: MutableList<Pair<AccessibilityNodeInfo, Int>>,
        tmpRect: Rect,
    ) {
        if (node == null || !node.isVisibleToUser) return
        val t = node.text?.toString()?.lowercase()?.trim().orEmpty()
        val d = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
        val exact = (t == needle || d == needle)
        val partial = !exact && (t.contains(needle) || d.contains(needle))
        if (exact || partial) {
            node.getBoundsInScreen(tmpRect)
            if (!tmpRect.isEmpty && tmpRect.width() > 2 && tmpRect.height() > 2) {
                val len = minOf(
                    if (t.isNotEmpty()) t.length else 999,
                    if (d.isNotEmpty()) d.length else 999
                )
                val baseScore = when {
                    exact && node.isClickable -> 0
                    exact -> 100
                    node.isClickable -> 200
                    else -> 400
                }
                out.add(node to (baseScore + len.coerceAtMost(95)))
            }
        }
        for (i in 0 until node.childCount) {
            collectTextMatches(node.getChild(i), needle, out, tmpRect)
        }
    }

    /**
     * Scans ALL interactive windows (active app + system dialogs/pickers/uninstall prompts)
     * and returns visible labeled/interactive elements with exact 0-1000 normalized coordinates.
     */
    fun getScreenTree(screenW: Int, screenH: Int, maxNodes: Int = 85): String {
        val roots = allRoots()
        if (roots.isEmpty()) return "no_active_window"
        val sb = StringBuilder()
        var count = 0
        val rect = Rect()

        for (root in roots) {
            if (count >= maxNodes) break
            val pkg = root.packageName?.toString().orEmpty()
            sb.append("window=").append(pkg).append('\n')

            fun walk(node: AccessibilityNodeInfo?) {
                if (node == null || count >= maxNodes || !node.isVisibleToUser) return
                val label = node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    ?: node.hintText?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                val interesting = node.isClickable || node.isEditable || node.isCheckable || label != null
                if (interesting) {
                    node.getBoundsInScreen(rect)
                    if (!rect.isEmpty && screenW > 0 && screenH > 0) {
                        val nx = ((rect.exactCenterX() / screenW) * 1000).toInt().coerceIn(0, 1000)
                        val ny = ((rect.exactCenterY() / screenH) * 1000).toInt().coerceIn(0, 1000)
                        val flags = buildString {
                            if (node.isClickable) append('C')
                            if (node.isEditable) append('E')
                            if (node.isScrollable) append('S')
                            if (node.isCheckable) append(if (node.isChecked) "[x]" else "[ ]")
                        }
                        val viewId = node.viewIdResourceName?.substringAfterLast('/') ?: ""
                        val safeLabel = (label ?: viewId).replace('\n', ' ').take(48)
                        if (safeLabel.isNotEmpty() || flags.isNotEmpty()) {
                            sb.append('[').append(flags).append("] ")
                                .append('"').append(safeLabel).append("\" @(")
                                .append(nx).append(',').append(ny).append(')')
                            if (viewId.isNotEmpty() && viewId != safeLabel) {
                                sb.append(" id=").append(viewId.take(28))
                            }
                            sb.append('\n')
                            count++
                        }
                    }
                }
                for (i in 0 until node.childCount) {
                    walk(node.getChild(i))
                }
            }

            walk(root)
        }
        return sb.toString().trim()
    }

    fun pressHome() = performGlobalAction(GLOBAL_ACTION_HOME)
    fun pressBack() = performGlobalAction(GLOBAL_ACTION_BACK)
    fun openRecents() = performGlobalAction(GLOBAL_ACTION_RECENTS)
    fun openNotifications() = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    fun openQuickSettings() = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    /** Opens a URL or deep link in the default browser or matching app. */
    fun openUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val fullUrl = if (trimmed.contains("://")) trimmed else "https://$trimmed"
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(fullUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Returns up to [limit] installed launcher apps as "App Label (package)". */
    fun listInstalledApps(limit: Int = 80): List<String> {
        val pm = packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        return pm.queryIntentActivities(mainIntent, 0)
            .map { "${it.loadLabel(pm)} (${it.activityInfo.packageName})" }
            .distinct()
            .sorted()
            .take(limit)
    }

    /** Resolves a friendly app name or package name to an installed package name. */
    fun resolvePackageName(appNameOrPackage: String): String? {
        val normalized = appNameOrPackage.lowercase().trim()
        if (normalized.isEmpty()) return null
        val pm = packageManager

        knownPackages[normalized]?.let { pkg ->
            if (pm.getLaunchIntentForPackage(pkg) != null) return pkg
        }

        try {
            pm.getPackageInfo(appNameOrPackage.trim(), 0)
            return appNameOrPackage.trim()
        } catch (_: Exception) {
        }

        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val exact = apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().trim() == normalized ||
                it.activityInfo.packageName.lowercase() == normalized
        }
        if (exact != null) return exact.activityInfo.packageName

        return apps.firstOrNull {
            it.loadLabel(pm).toString().lowercase().contains(normalized) ||
                it.activityInfo.packageName.lowercase().contains(normalized)
        }?.activityInfo?.packageName
    }

    /** Launches any real installed Android app by friendly name or package name. */
    fun openApp(appName: String): Boolean {
        val normalized = appName.lowercase().trim()
        val pm = packageManager

        val pkg = resolvePackageName(appName)
        if (pkg != null) {
            pm.getLaunchIntentForPackage(pkg)?.let { intent ->
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return true
            }
        }

        if (normalized == "camera") {
            val camIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (camIntent.resolveActivity(pm) != null) {
                startActivity(camIntent)
                return true
            }
        }
        return false
    }

    /** Opens Android's App Info settings screen for an app. */
    fun openAppInfo(appNameOrPackage: String): Boolean {
        val pkg = resolvePackageName(appNameOrPackage) ?: return false
        return try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$pkg")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Launches Android's official uninstall confirmation dialog for another installed app. */
    fun uninstallApp(appNameOrPackage: String): String {
        val pkg = resolvePackageName(appNameOrPackage) ?: return "app_not_found"
        if (pkg == packageName) return "cannot_uninstall_self"
        return try {
            val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            "uninstall_dialog_opened:$pkg"
        } catch (e: Exception) {
            "error:${e.message ?: "failed"}"
        }
    }
}

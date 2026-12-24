package com.glider.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * In-App Auto-Updater for Glider Android.
 *
 * Fetches `version.json` from the rolling `latest` GitHub Release, compares
 * `versionCode` against [BuildConfig.VERSION_CODE], downloads the new APK to
 * app cache, verifies its SHA-256 checksum, and opens Android's native
 * package installer so the OLD app updates cleanly in place (when signed with
 * the same release keystore).
 */
object UpdateChecker {

    private const val VERSION_MANIFEST_URL =
        "https://github.com/1funkybro777-hash/GliderSkydive/releases/download/latest/version.json"

    data class UpdateInfo(
        val version: String,
        val versionCode: Int,
        val apkUrl: String,
        val apkSha256: String,
        val notes: String,
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun checkForUpdate(): Pair<UpdateInfo?, String?> {
        return try {
            val req = Request.Builder()
                .url(VERSION_MANIFEST_URL)
                .header("User-Agent", "Glider-Android-Updater")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.code == 404) {
                    return null to "No published release yet (run Release workflow on GitHub)."
                }
                if (!resp.isSuccessful) {
                    return null to "Update check failed (HTTP ${resp.code})"
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val remoteCode = json.optInt("versionCode", 0)
                val apkUrl = json.optString("apkUrl", "").trim()
                if (remoteCode > BuildConfig.VERSION_CODE && apkUrl.startsWith("https://")) {
                    UpdateInfo(
                        version = json.optString("version", "latest"),
                        versionCode = remoteCode,
                        apkUrl = apkUrl,
                        apkSha256 = json.optString("apkSha256", "").lowercase().trim(),
                        notes = json.optString("notes", ""),
                    ) to null
                } else {
                    null to null
                }
            }
        } catch (e: Exception) {
            null to "Update check error: ${e.message ?: "offline"}"
        }
    }

    fun downloadAndPromptInstall(context: Context, info: UpdateInfo): Pair<Boolean, String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return false to "Allow 'Install unknown apps' for Glider, then tap Check Updates again."
        }

        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(dir, "Glider-${info.versionCode}.apk")
        return try {
            val req = Request.Builder()
                .url(info.apkUrl)
                .header("User-Agent", "Glider-Android-Updater")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return false to "Download failed (HTTP ${resp.code})"
                val body = resp.body ?: return false to "Empty APK response"
                apkFile.outputStream().use { out -> body.byteStream().copyTo(out) }
            }

            if (info.apkSha256.isNotEmpty()) {
                val actual = sha256Hex(apkFile)
                if (actual != info.apkSha256) {
                    apkFile.delete()
                    return false to "Checksum mismatch — update aborted for safety."
                }
            }

            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            true to "Installing Glider v${info.version}..."
        } catch (e: Exception) {
            false to "Update failed: ${e.message ?: "error"}"
        }
    }

    private fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(65536)
            var n = input.read(buf)
            while (n >= 0) {
                if (n > 0) md.update(buf, 0, n)
                n = input.read(buf)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}

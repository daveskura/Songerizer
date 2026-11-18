package com.songerizer.server.routes

import android.content.Context
import com.songerizer.data.local.AppSettings
import org.json.JSONObject
import java.io.File

/**
 * `/api/settings*` -- display name + API key overrides (see [AppSettings]), and uploading/
 * resetting the custom icon files that both `admin.html`'s nav icons and the native app's
 * `MenuOption` tiles read (see [com.songerizer.server.SongerizerServer]'s NAV_ICON_REGEX handling
 * and MainActivity's `overridableIconPainter`). One shared override directory keyed by the same
 * short names already used for the bundled `web/images/icons` PNG assets, so a single upload
 * changes the icon everywhere it appears. Also reports on the "distribution" APK (the
 * personal-data-free build meant to be shared with other people -- see the `distribution` build
 * type in app/build.gradle.kts and push_distribution.ps1, which is what actually puts the file
 * here) that about.html offers as a download.
 */
class SettingsRoutes(context: Context) {
    private val iconOverrideDir = File(context.getExternalFilesDir(null), "custom_icons")
    private val distributionFile = File(context.getExternalFilesDir(null), "distribute/songerizer-public.apk")

    fun get(): JSONObject = JSONObject()
        .put("displayName", AppSettings.displayName)
        .put("hasAnthropicKeyOverride", AppSettings.anthropicApiKeyOverride != null)
        .put("hasGeminiKeyOverride", AppSettings.geminiApiKeyOverride != null)

    /** Never echoes key values back -- write-only, even though anyone who can reach admin.html can set them. */
    fun update(body: JSONObject): JSONObject {
        if (body.has("displayName")) AppSettings.displayName = body.optString("displayName").trim()
        if (body.has("anthropicApiKey")) AppSettings.anthropicApiKeyOverride = body.optString("anthropicApiKey").trim()
        if (body.has("geminiApiKey")) AppSettings.geminiApiKeyOverride = body.optString("geminiApiKey").trim()
        return JSONObject().put("ok", true)
    }

    fun saveIcon(name: String, upload: File): JSONObject {
        require(name in ICON_KEYS) { "unknown icon: $name" }
        iconOverrideDir.mkdirs()
        upload.copyTo(File(iconOverrideDir, "$name.png"), overwrite = true)
        return JSONObject().put("ok", true)
    }

    fun resetIcon(name: String): JSONObject {
        require(name in ICON_KEYS) { "unknown icon: $name" }
        File(iconOverrideDir, "$name.png").delete()
        return JSONObject().put("ok", true)
    }

    fun distributionInfo(): JSONObject = JSONObject()
        .put("available", distributionFile.isFile)
        .put("bytes", if (distributionFile.isFile) distributionFile.length() else 0L)
        .put("uploadedAt", if (distributionFile.isFile) distributionFile.lastModified() else JSONObject.NULL)

    fun distributionApkFile(): File = distributionFile

    companion object {
        val ICON_KEYS = setOf(
            "songbook", "dylan", "kasem", "gig", "rockyokie", "recording-studio",
            "playlists", "fhz", "about", "shared", "car-audio", "karaoke", "admin"
        )
    }
}

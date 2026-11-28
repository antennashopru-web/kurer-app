package ru.kurer.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates for APKs installed outside a store.
 * The app reads update.json from [UPDATE_URLS]; it lists the latest version of each app:
 * {"client": {"code": 8, "name": "1.4", "url": "https://…/kurer-client.apk", "notes": "…"}, "courier": {…}}
 * A newer "code" than the installed versionCode means an update is offered.
 * The download is installed by the system installer, which checks that it is signed with the same key.
 */
object Updater {
    private const val RAW = "https://raw.githubusercontent.com/antennashopru-web/kurer-app"
    /**
     * Where to look, in order. "main" is the permanent home; the working branch is a fallback
     * until main exists. update.json may also name a new address in "update_url" (saved and tried
     * first next time), so the location can move later without leaving installed phones behind.
     */
    val UPDATE_URLS = listOf("$RAW/main/updates/update.json", "$RAW/claude/project-thread-jec4wp/updates/update.json")
    const val MIME = "application/vnd.android.package-archive"

    class Info(val code: Int, val name: String, val url: String, val notes: String)

    fun installedCode(ctx: Context): Int = try {
        @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode
    } catch (e: Exception) { 0 }

    fun installedName(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    } catch (e: Exception) { "" }

    /** Blocking. Returns the newer version, or null when this one is the latest. */
    fun check(ctx: Context): Info? {
        val prefs = ctx.getSharedPreferences("kurer", 0)
        val urls = (listOfNotNull(prefs.getString("upd_url", null)) + UPDATE_URLS).distinct()
        var root: JSONObject? = null; var err: Exception? = null
        for (u in urls) {
            try { root = JSONObject(get(u + "?t=" + System.currentTimeMillis() / 60000)); break } catch (e: Exception) { err = e }
        }
        if (root == null) throw err ?: RuntimeException("нет адреса обновлений")
        root.optString("update_url").takeIf { it.startsWith("https://") }?.let { prefs.edit().putString("upd_url", it).apply() }
        val j = root.optJSONObject(ROLE) ?: return null
        val info = Info(j.optInt("code"), j.optString("name"), j.optString("url"), j.optString("notes"))
        ctx.getSharedPreferences("kurer", 0).edit().putLong("upd_checked", System.currentTimeMillis()).apply()
        return if (info.code > installedCode(ctx) && info.url.startsWith("https://")) info else null
    }

    fun apkFile(ctx: Context) = File(File(ctx.filesDir, "update").apply { mkdirs() }, "update.apk")

    /** Blocking download with progress 0..100. Checks the file is really a newer build of this app. */
    fun download(ctx: Context, info: Info, progress: (Int) -> Unit): File {
        val out = apkFile(ctx); val tmp = File(out.path + ".part")
        val c = open(info.url)
        try {
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
            val total = c.contentLength.toLong()
            var done = 0L; var last = -1
            c.inputStream.use { inp -> tmp.outputStream().use { o ->
                val buf = ByteArray(32 * 1024)
                while (true) {
                    val n = inp.read(buf); if (n < 0) break
                    o.write(buf, 0, n); done += n
                    if (total > 0) { val p = (done * 100 / total).toInt(); if (p != last) { last = p; progress(p) } }
                }
            } }
        } finally { c.disconnect() }
        @Suppress("DEPRECATION")
        val pi = ctx.packageManager.getPackageArchiveInfo(tmp.path, 0)
        @Suppress("DEPRECATION")
        if (pi == null || pi.packageName != ctx.packageName || pi.versionCode <= installedCode(ctx)) {
            tmp.delete(); throw RuntimeException("скачанный файл не подходит")
        }
        out.delete(); tmp.renameTo(out)
        return out
    }

    /** Android 8+: the user must allow this app to install apps once. */
    fun canInstall(ctx: Context): Boolean = if (Build.VERSION.SDK_INT < 26) true else try {
        ctx.packageManager.javaClass.getMethod("canRequestPackageInstalls").invoke(ctx.packageManager) as Boolean
    } catch (e: Exception) { true }

    fun allowInstallsIntent(ctx: Context) =
        Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES", Uri.parse("package:" + ctx.packageName))

    fun installIntent(ctx: Context, f: File): Intent {
        val uri = if (Build.VERSION.SDK_INT >= 24) Uri.parse("content://${ctx.packageName}.apk/update.apk") else Uri.fromFile(f)
        @Suppress("DEPRECATION")
        return Intent(Intent.ACTION_INSTALL_PACKAGE).setDataAndType(uri, MIME)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
    }

    private fun open(url: String): HttpURLConnection {
        var u = url
        repeat(5) {
            val c = URL(u).openConnection() as HttpURLConnection
            c.connectTimeout = 10000; c.readTimeout = 20000; c.instanceFollowRedirects = true
            val code = c.responseCode
            if (code in 301..308) { u = c.getHeaderField("Location") ?: return c; c.disconnect() } else return c
        }
        throw RuntimeException("слишком много перенаправлений")
    }

    private fun get(url: String): String {
        val c = open(url)
        try {
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally { c.disconnect() }
    }
}

/** Hands the downloaded update to the system installer (a minimal FileProvider without AndroidX). */
class ApkProvider : ContentProvider() {
    override fun onCreate() = true
    override fun getType(uri: Uri) = Updater.MIME
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = Updater.apkFile(context!!)
        if (uri.lastPathSegment != "update.apk" || !f.exists()) throw java.io.FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? {
        val f = Updater.apkFile(context!!)
        return android.database.MatrixCursor(arrayOf("_display_name", "_size")).apply { addRow(arrayOf<Any>("update.apk", f.length())) }
    }
    override fun insert(uri: Uri, v: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
}

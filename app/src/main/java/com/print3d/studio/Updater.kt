package com.print3d.studio

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Updater {
  const val REPO = "zarzouramahmoudabdo-commits/print3d-studio"
  class Info(val tag: String, val url: String)

  private fun parts(v: String) = v.removePrefix("v").split(".").map { it.toIntOrNull() ?: 0 }
  private fun newer(a: String, b: String): Boolean {
    val x = parts(a); val y = parts(b)
    for (i in 0 until maxOf(x.size, y.size)) {
      val p = x.getOrElse(i) { 0 }; val q = y.getOrElse(i) { 0 }
      if (p != q) return p > q
    }
    return false
  }

  suspend fun check(ctx: Context): Info? = withContext(Dispatchers.IO) {
    runCatching {
      val cur = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "0"
      val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
      c.setRequestProperty("Accept", "application/vnd.github+json")
      val j = JSONObject(c.inputStream.bufferedReader().readText())
      val tag = j.getString("tag_name"); val a = j.getJSONArray("assets")
      var url = ""
      for (i in 0 until a.length()) {
        val o = a.getJSONObject(i)
        if (o.getString("name").endsWith(".apk")) url = o.getString("browser_download_url")
      }
      if (url.isNotEmpty() && newer(tag, cur)) Info(tag, url) else null
    }.getOrNull()
  }

  suspend fun install(ctx: Context, i: Info, onP: (Float) -> Unit) {
    val f = withContext(Dispatchers.IO) {
      val dir = File(ctx.cacheDir, "upd").apply { mkdirs() }
      val out = File(dir, "update.apk")
      val c = URL(i.url).openConnection() as HttpURLConnection
      val len = c.contentLengthLong
      c.inputStream.use { ins ->
        out.outputStream().use { os ->
          val buf = ByteArray(32768); var done = 0L
          while (true) {
            val n = ins.read(buf); if (n < 0) break
            os.write(buf, 0, n); done += n
            if (len > 0) onP(done.toFloat() / len)
          }
        }
      }
      out
    }
    if (!ctx.packageManager.canRequestPackageInstalls()) {
      ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
      return
    }
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fp", f)
    ctx.startActivity(Intent(Intent.ACTION_VIEW)
      .setDataAndType(uri, "application/vnd.android.package-archive")
      .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
  }
}

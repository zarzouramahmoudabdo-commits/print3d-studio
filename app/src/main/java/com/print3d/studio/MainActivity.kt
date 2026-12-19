package com.print3d.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.*

class MainActivity : ComponentActivity() {
  override fun onCreate(s: Bundle?) {
    super.onCreate(s)
    setContent { MaterialTheme(colorScheme = darkColorScheme()) { App() } }
  }
}

fun toast(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_SHORT).show()

fun loadBmp(ctx: Context, u: Uri): Bitmap? = runCatching {
  val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
  ctx.contentResolver.openInputStream(u)!!.use { BitmapFactory.decodeStream(it, null, o) }
  var s = 1
  while (max(o.outWidth, o.outHeight) / s > 1400) s *= 2
  val b = ctx.contentResolver.openInputStream(u)!!.use {
    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
  }!!
  val k = 900f / max(b.width, b.height)
  if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true) else b
}.getOrNull()

@Composable
fun Sl(label: String, v: Float, r: ClosedFloatingPointRange<Float>, on: (Float) -> Unit) {
  Column {
    Text("$label: ${"%.1f".format(v)}")
    Slider(value = v, onValueChange = on, valueRange = r)
  }
}

class Geo(t: Tris) {
  val nt = t.n / 9
  val a = t.a
  val tc = t.c
  var cx = 0f; var cy = 0f; var cz = 0f
  var r = 1f
  var dx = 0f; var dy = 0f; var dz = 0f
  val nrm = FloatArray(nt * 3)
  val verts = FloatArray(nt * 6)
  val cols = IntArray(nt * 3)
  val keys = LongArray(nt)

  init {
    if (nt > 0) {
      var x0 = 1e9f; var x1 = -1e9f; var y0 = 1e9f; var y1 = -1e9f; var z0 = 1e9f; var z1 = -1e9f
      for (i in 0 until nt * 3) {
        val o = i * 3
        x0 = min(x0, a[o]); x1 = max(x1, a[o])
        y0 = min(y0, a[o + 1]); y1 = max(y1, a[o + 1])
        z0 = min(z0, a[o + 2]); z1 = max(z1, a[o + 2])
      }
      cx = (x0 + x1) / 2; cy = (y0 + y1) / 2; cz = (z0 + z1) / 2
      dx = x1 - x0; dy = y1 - y0; dz = z1 - z0
      r = max(0.001f, 0.5f * sqrt(dx * dx + dy * dy + dz * dz))
      for (k in 0 until nt) {
        val o = k * 9
        val ux = a[o + 3] - a[o]; val uy = a[o + 4] - a[o + 1]; val uz = a[o + 5] - a[o + 2]
        val vx = a[o + 6] - a[o]; val vy = a[o + 7] - a[o + 1]; val vz = a[o + 8] - a[o + 2]
        val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
        val l = sqrt(nx * nx + ny * ny + nz * nz).let { if (it == 0f) 1f else it }
        nrm[k * 3] = nx / l; nrm[k * 3 + 1] = ny / l; nrm[k * 3 + 2] = nz / l
      }
    }
  }
}

@Composable
fun Preview(geo: Geo, useColor: Boolean, mod: Modifier) {
  var spin by remember { mutableFloatStateOf(0.6f) }
  var tilt by remember { mutableFloatStateOf(0.75f) }
  var zoom by remember { mutableFloatStateOf(1f) }
  val paint = remember { android.graphics.Paint().apply { isAntiAlias = false } }

  Canvas(mod.pointerInput(Unit) {
    detectTransformGestures { _, pan, z, _ ->
      spin += pan.x * 0.01f
      tilt = (tilt + pan.y * 0.01f).coerceIn(0f, 1.57f)
      zoom = (zoom * z).coerceIn(0.4f, 5f)
    }
  }) {
    val ss = sin(spin); val cs = cos(spin); val st = sin(tilt); val ct = cos(tilt)
    val k = min(size.width, size.height) / 2f / geo.r * 0.85f * zoom
    val a = geo.a
    var m = 0
    for (q in 0 until geo.nt) {
      val nx = geo.nrm[q * 3]; val ny = geo.nrm[q * 3 + 1]; val nz = geo.nrm[q * 3 + 2]
      val ny1 = nx * ss + ny * cs
      val vc = -ny1 * ct + nz * st
      if (vc <= 0f) continue
      val o = q * 9
      val gx = (a[o] + a[o + 3] + a[o + 6]) / 3f - geo.cx
      val gy = (a[o + 1] + a[o + 4] + a[o + 7]) / 3f - geo.cy
      val gz = (a[o + 2] + a[o + 5] + a[o + 8]) / 3f - geo.cz
      val depth = (gx * ss + gy * cs) * ct - gz * st
      val kq = ((depth / geo.r + 3f) * 1000000f).toInt()
      geo.keys[m++] = ((6000000 - kq).toLong() shl 32) or q.toLong()
    }
    java.util.Arrays.sort(geo.keys, 0, m)
    var vi = 0; var ci = 0
    for (n in 0 until m) {
      val q = (geo.keys[n] and 0xffffffffL).toInt()
      val nx = geo.nrm[q * 3]; val ny = geo.nrm[q * 3 + 1]; val nz = geo.nrm[q * 3 + 2]
      val nx1 = nx * cs - ny * ss; val ny1 = nx * ss + ny * cs
      val vu = nz * ct + ny1 * st
      val vc = -ny1 * ct + nz * st
      val lam = max(0f, nx1 * -0.35f + vu * 0.5f + vc * 0.79f)
      val li = 0.3f + 0.75f * lam
      val bc = if (useColor) geo.tc[q] else 0xFFFAC346.toInt()
      val rr = (bc shr 16) and 255; val gg = (bc shr 8) and 255; val bl = bc and 255
      val col = android.graphics.Color.rgb(
        min(255, (rr * li).toInt()), min(255, (gg * li).toInt()), min(255, (bl * li).toInt()))
      for (e in 0 until 3) {
        val o = q * 9 + e * 3
        val x = a[o] - geo.cx; val y = a[o + 1] - geo.cy; val z = a[o + 2] - geo.cz
        val x1 = x * cs - y * ss; val y1 = x * ss + y * cs
        geo.verts[vi++] = size.width / 2f + x1 * k
        geo.verts[vi++] = size.height / 2f - (z * ct + y1 * st) * k
        geo.cols[ci++] = col
      }
    }
    if (vi > 0) {
      drawContext.canvas.nativeCanvas.drawVertices(
        android.graphics.Canvas.VertexMode.TRIANGLES, vi, geo.verts, 0,
        null, 0, geo.cols, 0, null, 0, 0, paint)
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App() {
  val ctx = LocalContext.current
  val scope = rememberCoroutineScope()
  var bmp by remember { mutableStateOf<Bitmap?>(null) }
  var p by remember { mutableStateOf(Params()) }
  var update by remember { mutableStateOf<Updater.Info?>(null) }
  var prog by remember { mutableStateOf(-1f) }
  var fmt by remember { mutableStateOf("stl") }
  var useColor by remember { mutableStateOf(true) }

  val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
    if (u != null) bmp = loadBmp(ctx, u)
  }
  val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
    val b = bmp
    if (u != null && b != null) scope.launch(Dispatchers.Default) {
      val mm = buildMesh(b, p, 300)
      val d = when (fmt) { "stl" -> mm.stl(); "3mfc" -> mm.threeMfColor(); "ply" -> mm.ply(); else -> mm.threeMf() }
      ctx.contentResolver.openOutputStream(u)?.use { it.write(d) }
      withContext(Dispatchers.Main) { toast(ctx, "تم الحفظ ✅") }
    }
  }
  LaunchedEffect(Unit) { update = Updater.check(ctx) }

  Scaffold(topBar = {
    TopAppBar(title = { Text("Print3D Studio") }, actions = {
      IconButton(onClick = {
        scope.launch {
          val u = update
          if (u == null) {
            val nn = Updater.check(ctx); update = nn
            toast(ctx, if (nn == null) "أنت على آخر نسخة ✅" else "فيه تحديث ${nn.tag}")
          } else {
            runCatching { Updater.install(ctx, u) { prog = it } }.onFailure { toast(ctx, "فشل التحديث") }
            prog = -1f
          }
        }
      }) {
        BadgedBox(badge = { if (update != null) Badge() }) { Text("⬇️") }
      }
    })
  }) { pad ->
    Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(10.dp)) {
      if (prog >= 0f) LinearProgressIndicator(progress = { prog }, modifier = Modifier.fillMaxWidth())
      Button(onClick = { pick.launch("image/*") }, Modifier.fillMaxWidth()) { Text("📷 اختر صورة") }
      val m = remember(bmp, p) { bmp?.let { buildMesh(it, p, 100) } }
      val g = remember(m) { if (m != null && m.n >= 9) Geo(m) else null }
      if (bmp != null) {
        if (g != null) {
          Preview(g, useColor, Modifier.fillMaxWidth().height(380.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF111418)))
          Text("المقاس: ${"%.0f".format(g.dx)} × ${"%.0f".format(g.dy)} × ${"%.0f".format(g.dz)} مم  •  لف بإصبع، كبّر بإصبعين")
        } else {
          Text("مفيش شكل واضح. جرّب تغيّر حساسية الخلفية أو تضغط عكس.")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(p.mode == 0, { p = p.copy(mode = 0, thickness = 12f) }, { Text("منفوخ 3D") })
          FilterChip(p.mode == 1, { p = p.copy(mode = 1, thickness = 3f) }, { Text("Silhouette") })
          FilterChip(p.mode == 2, { p = p.copy(mode = 2, thickness = 1.2f) }, { Text("Litho") })
        }
        Sl("الحجم (مم)", p.sizeMm, 20f..200f) { p = p.copy(sizeMm = it) }
        Sl(when (p.mode) { 0 -> "ارتفاع التجسيم (مم)"; 1 -> "السمك (مم)"; else -> "سمك القاعدة (مم)" },
          p.thickness, 0.6f..40f) { p = p.copy(thickness = it) }
        if (p.mode == 0) Sl("الاستدارة", p.round, 0.1f..1f) { p = p.copy(round = it) }
        if (p.mode == 0) Sl("تفاصيل اللون (غور العين والمنقار)", p.detail, 0f..5f) { p = p.copy(detail = it) }
        if (p.mode == 0) Sl("خطوط التفاصيل (حدود الجناح)", p.edge, 0f..4f) { p = p.copy(edge = it) }
        if (p.mode == 2) Sl("عمق التفاصيل (مم)", p.relief, 0.5f..8f) { p = p.copy(relief = it) }
        if (p.mode != 1) Sl("تنعيم", p.smooth.toFloat(), 0f..5f) { p = p.copy(smooth = it.roundToInt()) }
        if (p.mode != 2) Sl("حساسية الخلفية", p.tol, 0.02f..0.6f) { p = p.copy(tol = it) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(p.invert, { p = p.copy(invert = !p.invert) }, { Text("عكس") })
          if (p.mode != 2) FilterChip(p.fill, { p = p.copy(fill = !p.fill) }, { Text("ملء الفجوات") })
          OutlinedButton(onClick = { p = p.copy(rot = (p.rot + 1) % 4) }) { Text("🔄 تدوير") }
        }
        FilterChip(useColor, { useColor = !useColor }, { Text("🎨 ألوان الصورة في المعاينة") })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(onClick = { fmt = "stl"; save.launch("model.stl") }, Modifier.weight(1f)) { Text("تصدير STL") }
          Button(onClick = { fmt = "3mf"; save.launch("model.3mf") }, Modifier.weight(1f)) { Text("تصدير 3MF") }
        }
      }
    }
  }
}

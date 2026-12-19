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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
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
  while (max(o.outWidth, o.outHeight) / s > 1024) s *= 2
  val b = ctx.contentResolver.openInputStream(u)!!.use {
    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s })
  }!!
  val k = 512f / max(b.width, b.height)
  if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true) else b
}.getOrNull()

@Composable
fun Sl(label: String, v: Float, r: ClosedFloatingPointRange<Float>, on: (Float) -> Unit) {
  Column {
    Text("$label: ${"%.1f".format(v)}")
    Slider(value = v, onValueChange = on, valueRange = r)
  }
}

@Composable
fun Preview(t: Tris, mod: Modifier) {
  var spin by remember { mutableFloatStateOf(0.5f) }
  var tilt by remember { mutableFloatStateOf(0.9f) }
  val info = remember(t) {
    var x0 = 1e9f; var x1 = -1e9f; var y0 = 1e9f; var y1 = -1e9f; var z0 = 1e9f; var z1 = -1e9f
    for (i in 0 until t.n / 3) {
      val o = i * 3
      x0 = min(x0, t.a[o]); x1 = max(x1, t.a[o])
      y0 = min(y0, t.a[o + 1]); y1 = max(y1, t.a[o + 1])
      z0 = min(z0, t.a[o + 2]); z1 = max(z1, t.a[o + 2])
    }
    floatArrayOf((x0 + x1) / 2, (y0 + y1) / 2, (z0 + z1) / 2,
      0.5f * sqrt((x1 - x0).pow(2) + (y1 - y0).pow(2) + (z1 - z0).pow(2)))
  }
  Canvas(mod.pointerInput(Unit) {
    detectDragGestures { _, d -> spin += d.x * 0.01f; tilt = (tilt + d.y * 0.01f).coerceIn(-0.2f, 1.57f) }
  }) {
    val cs = cos(spin); val ss = sin(spin); val ct = cos(tilt); val st = sin(tilt)
    val k = min(size.width, size.height) / 2f / max(info[3], 0.001f) * 0.9f
    val nv = t.n / 3
    val sx = FloatArray(nv); val sy = FloatArray(nv); val sd = FloatArray(nv)
    for (i in 0 until nv) {
      val x = t.a[i * 3] - info[0]; val y = t.a[i * 3 + 1] - info[1]; val z = t.a[i * 3 + 2] - info[2]
      val x1 = x * cs - y * ss; val y1 = x * ss + y * cs
      sx[i] = size.width / 2 + x1 * k
      sy[i] = size.height / 2 - (z * ct + y1 * st) * k
      sd[i] = y1 * ct - z * st
    }
    val nt = nv / 3
    val order = (0 until nt).sortedByDescending { sd[it * 3] + sd[it * 3 + 1] + sd[it * 3 + 2] }
    val path = Path()
    for (q in order) {
      val i = q * 3
      val ax = sx[i + 1] - sx[i]; val ay = sy[i + 1] - sy[i]; val ad = (sd[i + 1] - sd[i]) * k
      val bx = sx[i + 2] - sx[i]; val by = sy[i + 2] - sy[i]; val bd = (sd[i + 2] - sd[i]) * k
      val c1 = ay * bd - ad * by; val c2 = ad * bx - ax * bd; val c3 = ax * by - ay * bx
      val len = sqrt(c1 * c1 + c2 * c2 + c3 * c3)
      if (len < 1e-6f) continue
      val l = 0.3f + 0.5f * abs(c3) / len + 0.2f * abs(c2) / len
      val col = Color(0.30f * l * 1.4f, 0.65f * l * 1.4f, l)
      path.reset()
      path.moveTo(sx[i], sy[i]); path.lineTo(sx[i + 1], sy[i + 1]); path.lineTo(sx[i + 2], sy[i + 2]); path.close()
      drawPath(path, col)
      drawPath(path, col, style = Stroke(1f))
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

  val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { u ->
    if (u != null) bmp = loadBmp(ctx, u)
  }
  val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u ->
    val b = bmp
    if (u != null && b != null) scope.launch(Dispatchers.Default) {
      val m = buildMesh(b, p, 200)
      val d = if (fmt == "stl") m.stl() else m.threeMf()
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
      val m = remember(bmp, p) { bmp?.let { buildMesh(it, p, 40) } }
      if (m != null) {
        Preview(m, Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF111418)))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(!p.silhouette, { p = p.copy(silhouette = false) }, { Text("Lithophane") })
          FilterChip(p.silhouette, { p = p.copy(silhouette = true) }, { Text("Silhouette") })
        }
        Sl("الحجم (مم)", p.sizeMm, 20f..200f) { p = p.copy(sizeMm = it) }
        Sl(if (p.silhouette) "السمك (مم)" else "سمك القاعدة (مم)", p.thickness, 0.6f..20f) { p = p.copy(thickness = it) }
        if (!p.silhouette) {
          Sl("عمق التفاصيل (مم)", p.relief, 0.5f..8f) { p = p.copy(relief = it) }
          Sl("تنعيم", p.smooth.toFloat(), 0f..4f) { p = p.copy(smooth = it.roundToInt()) }
        } else {
          Sl("الحد (Threshold)", p.threshold, 0.1f..0.95f) { p = p.copy(threshold = it) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          FilterChip(p.invert, { p = p.copy(invert = !p.invert) }, { Text("عكس") })
          OutlinedButton(onClick = { p = p.copy(rot = (p.rot + 1) % 4) }) { Text("🔄 تدوير") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          Button(onClick = { fmt = "stl"; save.launch("model.stl") }, Modifier.weight(1f)) { Text("تصدير STL") }
          Button(onClick = { fmt = "3mf"; save.launch("model.3mf") }, Modifier.weight(1f)) { Text("تصدير 3MF") }
        }
      }
    }
  }
}

package com.print3d.studio

import android.graphics.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.*

data class Params(
  val mode: Int = 0,
  val sizeMm: Float = 80f,
  val thickness: Float = 12f,
  val relief: Float = 2f,
  val round: Float = 0.6f,
  val invert: Boolean = false,
  val smooth: Int = 2,
  val tol: Float = 0.18f,
  val fill: Boolean = true,
  val rot: Int = 0,
  val detail: Float = 1.5f,
  val edge: Float = 1.0f
)

class Tris {
  var a = FloatArray(1 shl 16); var n = 0
  var c = IntArray(1 shl 13); var cn = 0
  var cur = 0xFFE0B040.toInt()
  fun v(x: Float, y: Float, z: Float) {
    if (n + 3 > a.size) a = a.copyOf(a.size * 2)
    a[n++] = x; a[n++] = y; a[n++] = z
  }
  fun t(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float) {
    v(ax, ay, az); v(bx, by, bz); v(cx, cy, cz)
    if (cn >= c.size) c = c.copyOf(c.size * 2)
    c[cn++] = cur
  }
  fun q(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float) {
    t(ax, ay, az, bx, by, bz, cx, cy, cz); t(ax, ay, az, cx, cy, cz, dx, dy, dz)
  }
}

fun detect(px: IntArray, w: Int, h: Int, tol: Float, invert: Boolean): BooleanArray {
  val cs = intArrayOf(px[0], px[w - 1], px[(h - 1) * w], px[h * w - 1])
  val transparent = cs.count { Color.alpha(it) < 128 } >= 2
  var br = 0f; var bg = 0f; var bb = 0f
  for (q in cs) { br += Color.red(q); bg += Color.green(q); bb += Color.blue(q) }
  br /= 4f; bg /= 4f; bb /= 4f
  return BooleanArray(w * h) { i ->
    val q = px[i]
    val f = if (transparent) Color.alpha(q) >= 128
    else max(abs(Color.red(q) - br), max(abs(Color.green(q) - bg), abs(Color.blue(q) - bb))) / 255f > tol
    f != invert
  }
}

fun blur(v: FloatArray, w: Int, h: Int, keep: BooleanArray?) {
  val o = v.copyOf()
  for (y in 0 until h) for (x in 0 until w) {
    val i = y * w + x
    if (keep != null && !keep[i]) { v[i] = 0f; continue }
    var sum = 0f; var n = 0
    for (dy in -1..1) for (dx in -1..1) {
      val xx = x + dx; val yy = y + dy
      if (xx in 0 until w && yy in 0 until h) { sum += o[yy * w + xx]; n++ }
    }
    v[i] = sum / n
  }
}

fun lumOf(q: Int): Float {
  val al = Color.alpha(q) / 255f
  val l = (0.299f * Color.red(q) + 0.587f * Color.green(q) + 0.114f * Color.blue(q)) / 255f
  return l * al + (1f - al)
}

fun buildMesh(src: Bitmap, p: Params, maxDim: Int): Tris {
  val t = Tris()
  val m = Matrix().apply { postRotate(p.rot * 90f) }
  var r = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)

  if (p.mode != 2) {
    val k0 = 96f / max(r.width, r.height)
    val sw = max(2, (r.width * k0).toInt()); val sh = max(2, (r.height * k0).toInt())
    val sm = Bitmap.createScaledBitmap(r, sw, sh, true)
    val spx = IntArray(sw * sh); sm.getPixels(spx, 0, sw, 0, 0, sw, sh)
    val f = detect(spx, sw, sh, p.tol, p.invert)
    var x0 = sw; var x1 = -1; var y0 = sh; var y1 = -1
    for (y in 0 until sh) for (x in 0 until sw) if (f[y * sw + x]) {
      x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
    }
    if (x1 >= x0 && y1 >= y0) {
      val cx0 = max(0, x0 - 1); val cy0 = max(0, y0 - 1)
      val cx1 = min(sw - 1, x1 + 1); val cy1 = min(sh - 1, y1 + 1)
      val fx = r.width.toFloat() / sw; val fy = r.height.toFloat() / sh
      val left = (cx0 * fx).toInt(); val top = (cy0 * fy).toInt()
      val right = min(r.width, ((cx1 + 1) * fx).toInt() + 1)
      val bottom = min(r.height, ((cy1 + 1) * fy).toInt() + 1)
      r = Bitmap.createBitmap(r, left, top, max(1, right - left), max(1, bottom - top))
    }
  }

  val s = maxDim.toFloat() / max(r.width, r.height)
  val iw = max(2, (r.width * s).toInt()); val ih = max(2, (r.height * s).toInt())
  val b = Bitmap.createScaledBitmap(r, iw, ih, true)
  val px = IntArray(iw * ih); b.getPixels(px, 0, iw, 0, 0, iw, ih)
  val w = iw + 2; val h = ih + 2
  val c = p.sizeMm / max(iw, ih)
  val fg = BooleanArray(w * h)
  val ht = FloatArray(w * h)

  fun rawAt(i: Int, j: Int): Int {
    val x = (i - 1).coerceIn(0, iw - 1); val y = (j - 1).coerceIn(0, ih - 1)
    return px[y * iw + x]
  }
  fun colAt(i: Int, j: Int): Int {
    val q = rawAt(i, j)
    return if (Color.alpha(q) < 128) 0xFFB0B0B0.toInt() else (q or (0xFF shl 24))
  }

  if (p.mode == 2) {
    for (y in 0 until ih) for (x in 0 until iw) {
      val lum = lumOf(px[y * iw + x])
      val i = (y + 1) * w + x + 1
      ht[i] = if (p.invert) lum else 1f - lum
      fg[i] = true
    }
    repeat(p.smooth) { blur(ht, w, h, fg) }
    for (i in 0 until w * h) if (fg[i]) ht[i] = p.thickness + p.relief * ht[i]
  } else {
    val fi = detect(px, iw, ih, p.tol, p.invert)
    for (y in 0 until ih) for (x in 0 until iw) fg[(y + 1) * w + x + 1] = fi[y * iw + x]
    if (p.fill) {
      val seen = BooleanArray(w * h); val st = IntArray(w * h); var sp = 0
      fun push(i: Int) { if (!fg[i] && !seen[i]) { seen[i] = true; st[sp++] = i } }
      for (x in 0 until w) { push(x); push((h - 1) * w + x) }
      for (y in 0 until h) { push(y * w); push(y * w + w - 1) }
      while (sp > 0) {
        val i = st[--sp]; val x = i % w; val y = i / w
        if (x > 0) push(i - 1); if (x < w - 1) push(i + 1)
        if (y > 0) push(i - w); if (y < h - 1) push(i + w)
      }
      for (i in 0 until w * h) if (!fg[i] && !seen[i]) fg[i] = true
    }
    if (p.mode == 1) {
      for (i in 0 until w * h) if (fg[i]) ht[i] = p.thickness
    } else {
      val inf = 1e9f
      val d = FloatArray(w * h) { if (fg[it]) inf else 0f }
      for (y in 0 until h) for (x in 0 until w) {
        val i = y * w + x; if (d[i] == 0f) continue
        var v = d[i]
        if (x > 0) v = min(v, d[i - 1] + 1f)
        if (y > 0) v = min(v, d[i - w] + 1f)
        if (x > 0 && y > 0) v = min(v, d[i - w - 1] + 1.414f)
        if (x < w - 1 && y > 0) v = min(v, d[i - w + 1] + 1.414f)
        d[i] = v
      }
      for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
        val i = y * w + x; if (d[i] == 0f) continue
        var v = d[i]
        if (x < w - 1) v = min(v, d[i + 1] + 1f)
        if (y < h - 1) v = min(v, d[i + w] + 1f)
        if (x < w - 1 && y < h - 1) v = min(v, d[i + w + 1] + 1.414f)
        if (x > 0 && y < h - 1) v = min(v, d[i + w - 1] + 1.414f)
        d[i] = v
      }
      var dm = 1f
      for (v in d) if (v < inf && v > dm) dm = v
      val rr = max(2f, dm * p.round)
      for (i in 0 until w * h) if (fg[i]) {
        val dd = max(d[i] - 0.5f, 0.05f)
        val tt = min(dd / rr, 1f); val u = 1f - tt
        ht[i] = p.thickness * sqrt(max(0f, 1f - u * u))
      }
      repeat(p.smooth) { blur(ht, w, h, fg) }

      if (p.detail > 0f || p.edge > 0f) {
        val lum = FloatArray(w * h)
        var sum = 0f; var cnt = 0
        for (y in 0 until h) for (x in 0 until w) {
          val i = y * w + x
          lum[i] = lumOf(rawAt(x, y))
          if (fg[i]) { sum += lum[i]; cnt++ }
        }
        val mean = if (cnt > 0) sum / cnt else 0.5f
        val dk = FloatArray(w * h) { i -> if (fg[i]) ((mean - lum[i] - 0.08f) / 0.35f).coerceIn(0f, 1f) else 0f }
        val eg = FloatArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
          val i = y * w + x
          if (!(fg[i] && fg[i - 1] && fg[i + 1] && fg[i - w] && fg[i + w])) continue
          val gx = lum[i + 1] - lum[i - 1]; val gy = lum[i + w] - lum[i - w]
          eg[i] = (sqrt(gx * gx + gy * gy) * 4f).coerceIn(0f, 1f)
        }
        blur(dk, w, h, fg); blur(eg, w, h, fg)
        for (i in 0 until w * h) if (fg[i] && ht[i] > 0.4f) {
          ht[i] = max(0.4f, ht[i] - p.detail * dk[i] - p.edge * eg[i])
        }
      }
    }
  }

  if (p.mode == 0) {
    fun gx(i: Int) = i * c
    fun gy(j: Int) = (h - 1 - j) * c
    for (j in 0 until h - 1) for (i in 0 until w - 1) {
      val h00 = ht[j * w + i]; val h10 = ht[j * w + i + 1]
      val h01 = ht[(j + 1) * w + i]; val h11 = ht[(j + 1) * w + i + 1]
      if (h00 + h10 + h01 + h11 <= 0f) continue
      t.cur = colAt(i, j)
      val x0 = gx(i); val x1 = gx(i + 1); val yh = gy(j); val yl = gy(j + 1)
      if (h01 + h11 + h10 > 0f) {
        t.t(x0, yl, h01, x1, yl, h11, x1, yh, h10)
        t.t(x0, yl, 0f, x1, yh, 0f, x1, yl, 0f)
      }
      if (h01 + h10 + h00 > 0f) {
        t.t(x0, yl, h01, x1, yh, h10, x0, yh, h00)
        t.t(x0, yl, 0f, x0, yh, 0f, x1, yh, 0f)
      }
    }
  } else {
    fun nh(i: Int, j: Int) = if (i in 0 until w && j in 0 until h) ht[j * w + i] else 0f
    for (j in 0 until h) for (i in 0 until w) {
      val z = ht[j * w + i]; if (z <= 0f) continue
      t.cur = colAt(i, j)
      val x = i * c; val y = (h - 1 - j) * c; val X = x + c; val Y = y + c
      t.q(x, y, z, X, y, z, X, Y, z, x, Y, z)
      t.q(x, Y, 0f, X, Y, 0f, X, y, 0f, x, y, 0f)
      var n = nh(i + 1, j); if (n < z) t.q(X, y, n, X, Y, n, X, Y, z, X, y, z)
      n = nh(i - 1, j); if (n < z) t.q(x, Y, n, x, y, n, x, y, z, x, Y, z)
      n = nh(i, j - 1); if (n < z) t.q(X, Y, n, x, Y, n, x, Y, z, X, Y, z)
      n = nh(i, j + 1); if (n < z) t.q(x, y, n, X, y, n, X, y, z, x, y, z)
    }
  }
  return t
}

fun Tris.stl(): ByteArray {
  val cnt = n / 9
  val bb = ByteBuffer.allocate(84 + 50 * cnt).order(ByteOrder.LITTLE_ENDIAN)
  bb.position(80); bb.putInt(cnt)
  for (k in 0 until cnt) {
    val o = k * 9
    val ux = a[o + 3] - a[o]; val uy = a[o + 4] - a[o + 1]; val uz = a[o + 5] - a[o + 2]
    val vx = a[o + 6] - a[o]; val vy = a[o + 7] - a[o + 1]; val vz = a[o + 8] - a[o + 2]
    var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
    val l = sqrt(nx * nx + ny * ny + nz * nz).let { if (it == 0f) 1f else it }
    nx /= l; ny /= l; nz /= l
    bb.putFloat(nx).putFloat(ny).putFloat(nz)
    for (q in 0 until 9) bb.putFloat(a[o + q])
    bb.putShort(0)
  }
  return bb.array()
}

fun Tris.threeMf(): ByteArray {
  val idx = HashMap<Triple<Int, Int, Int>, Int>()
  val vs = StringBuilder(); val ts = StringBuilder()
  fun vi(o: Int): Int = idx.getOrPut(Triple(a[o].toBits(), a[o + 1].toBits(), a[o + 2].toBits())) {
    vs.append("<vertex x=\"${a[o]}\" y=\"${a[o + 1]}\" z=\"${a[o + 2]}\"/>"); idx.size
  }
  for (k in 0 until n / 9) {
    val o = k * 9
    ts.append("<triangle v1=\"${vi(o)}\" v2=\"${vi(o + 3)}\" v3=\"${vi(o + 6)}\"/>")
  }
  val model = """<?xml version="1.0" encoding="UTF-8"?><model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02"><resources><object id="1" type="model"><mesh><vertices>$vs</vertices><triangles>$ts</triangles></mesh></object></resources><build><item objectid="1"/></build></model>"""
  val types = """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/></Types>"""
  val rels = """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>"""
  val bo = ByteArrayOutputStream()
  ZipOutputStream(bo).use { z ->
    fun put(nm: String, s: String) { z.putNextEntry(ZipEntry(nm)); z.write(s.toByteArray()); z.closeEntry() }
    put("[Content_Types].xml", types); put("_rels/.rels", rels); put("3D/3dmodel.model", model)
  }
  return bo.toByteArray()
}

fun Tris.ply(): ByteArray {
  val idx = HashMap<Triple<Int, Int, Int>, Int>()
  val vs = StringBuilder(); val fs = StringBuilder()
  fun vi(o: Int): Int = idx.getOrPut(Triple(a[o].toBits(), a[o + 1].toBits(), a[o + 2].toBits())) {
    vs.append("${a[o]} ${a[o + 1]} ${a[o + 2]}\n"); idx.size
  }
  val tn = n / 9
  for (k in 0 until tn) {
    val o = k * 9
    val col = c[k]
    fs.append("3 ${vi(o)} ${vi(o + 3)} ${vi(o + 6)} ${(col shr 16) and 255} ${(col shr 8) and 255} ${col and 255}\n")
  }
  val head = "ply\nformat ascii 1.0\nelement vertex ${idx.size}\nproperty float x\nproperty float y\nproperty float z\nelement face $tn\nproperty list uchar int vertex_indices\nproperty uchar red\nproperty uchar green\nproperty uchar blue\nend_header\n"
  return (head + vs + fs).toByteArray()
}

fun Tris.threeMfColor(k: Int = 8): ByteArray {
  val tn = n / 9
  val qc = IntArray(tn) { i ->
    val col = c[i]
    val r = ((col shr 16) and 255) / 64; val g = ((col shr 8) and 255) / 64; val b = (col and 255) / 64
    ((r * 64 + 32) shl 16) or ((g * 64 + 32) shl 8) or (b * 64 + 32)
  }
  val cnt = HashMap<Int, Int>()
  for (x in qc) cnt[x] = (cnt[x] ?: 0) + 1
  val pal = cnt.entries.sortedByDescending { it.value }.take(k).map { it.key }
  val cache = HashMap<Int, Int>()
  fun near(x: Int): Int = cache.getOrPut(x) {
    var best = 0; var bd = Int.MAX_VALUE
    for ((i, pc) in pal.withIndex()) {
      val dr = ((x shr 16) and 255) - ((pc shr 16) and 255)
      val dg = ((x shr 8) and 255) - ((pc shr 8) and 255)
      val db = (x and 255) - (pc and 255)
      val d = dr * dr + dg * dg + db * db
      if (d < bd) { bd = d; best = i }
    }
    best
  }
  val idx = HashMap<Triple<Int, Int, Int>, Int>()
  val vs = StringBuilder(); val ts = StringBuilder()
  fun vi(o: Int): Int = idx.getOrPut(Triple(a[o].toBits(), a[o + 1].toBits(), a[o + 2].toBits())) {
    vs.append("<vertex x=\"${a[o]}\" y=\"${a[o + 1]}\" z=\"${a[o + 2]}\"/>"); idx.size
  }
  for (i in 0 until tn) {
    val o = i * 9
    ts.append("<triangle v1=\"${vi(o)}\" v2=\"${vi(o + 3)}\" v3=\"${vi(o + 6)}\" pid=\"2\" p1=\"${near(qc[i])}\"/>")
  }
  val mats = StringBuilder()
  for ((i, pc) in pal.withIndex()) mats.append("<base name=\"color$i\" displaycolor=\"#%02X%02X%02XFF\"/>".format((pc shr 16) and 255, (pc shr 8) and 255, pc and 255))
  val model = """<?xml version="1.0" encoding="UTF-8"?><model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02"><resources><basematerials id="2">$mats</basematerials><object id="1" type="model"><mesh><vertices>$vs</vertices><triangles>$ts</triangles></mesh></object></resources><build><item objectid="1"/></build></model>"""
  val types = """<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/></Types>"""
  val rels = """<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>"""
  val bo = ByteArrayOutputStream()
  ZipOutputStream(bo).use { z ->
    fun put(nm: String, s: String) { z.putNextEntry(ZipEntry(nm)); z.write(s.toByteArray()); z.closeEntry() }
    put("[Content_Types].xml", types); put("_rels/.rels", rels); put("3D/3dmodel.model", model)
  }
  return bo.toByteArray()
}

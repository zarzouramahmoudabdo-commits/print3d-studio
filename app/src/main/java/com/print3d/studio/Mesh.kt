package com.print3d.studio

import android.graphics.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.*

data class Params(
  val silhouette: Boolean = false,
  val sizeMm: Float = 60f,
  val thickness: Float = 3f,
  val relief: Float = 2f,
  val invert: Boolean = false,
  val smooth: Int = 1,
  val threshold: Float = 0.8f,
  val rot: Int = 0
)

class Tris {
  var a = FloatArray(1 shl 16); var n = 0
  fun v(x: Float, y: Float, z: Float) {
    if (n + 3 > a.size) a = a.copyOf(a.size * 2)
    a[n++] = x; a[n++] = y; a[n++] = z
  }
  fun t(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, cx: Float, cy: Float, cz: Float) {
    v(ax, ay, az); v(bx, by, bz); v(cx, cy, cz)
  }
  fun q(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float,
        cx: Float, cy: Float, cz: Float, dx: Float, dy: Float, dz: Float) {
    t(ax, ay, az, bx, by, bz, cx, cy, cz); t(ax, ay, az, cx, cy, cz, dx, dy, dz)
  }
}

fun buildMesh(src: Bitmap, p: Params, maxDim: Int): Tris {
  val m = Matrix().apply { postRotate(p.rot * 90f) }
  val r = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
  val s = maxDim.toFloat() / max(r.width, r.height)
  val w = max(2, (r.width * s).toInt()); val h = max(2, (r.height * s).toInt())
  val b = Bitmap.createScaledBitmap(r, w, h, true)
  val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
  val v = FloatArray(w * h) { i ->
    val c = px[i]; val al = Color.alpha(c) / 255f
    val l = (0.299f * Color.red(c) + 0.587f * Color.green(c) + 0.114f * Color.blue(c)) / 255f
    if (p.silhouette) {
      val on = al > 0.5f && l < p.threshold
      if (on != p.invert) 1f else 0f
    } else if (p.invert) l else 1f - l
  }
  if (!p.silhouette) repeat(p.smooth) {
    val o = v.copyOf()
    for (y in 0 until h) for (x in 0 until w) {
      var sum = 0f; var c = 0
      for (dy in -1..1) for (dx in -1..1) {
        val xx = x + dx; val yy = y + dy
        if (xx in 0 until w && yy in 0 until h) { sum += o[yy * w + xx]; c++ }
      }
      v[y * w + x] = sum / c
    }
  }
  val ht = FloatArray(w * h) { i ->
    if (p.silhouette) (if (v[i] > 0.5f) p.thickness else 0f) else p.thickness + p.relief * v[i]
  }
  fun nh(i: Int, j: Int) = if (i in 0 until w && j in 0 until h) ht[j * w + i] else 0f
  val t = Tris(); val c = p.sizeMm / max(w, h)
  for (j in 0 until h) for (i in 0 until w) {
    val z = ht[j * w + i]; if (z <= 0f) continue
    val x = i * c; val y = (h - 1 - j) * c; val X = x + c; val Y = y + c
    t.q(x, y, z, X, y, z, X, Y, z, x, Y, z)
    t.q(x, Y, 0f, X, Y, 0f, X, y, 0f, x, y, 0f)
    var n = nh(i + 1, j); if (n < z) t.q(X, y, n, X, Y, n, X, Y, z, X, y, z)
    n = nh(i - 1, j); if (n < z) t.q(x, Y, n, x, y, n, x, y, z, x, Y, z)
    n = nh(i, j - 1); if (n < z) t.q(X, Y, n, x, Y, n, x, Y, z, X, Y, z)
    n = nh(i, j + 1); if (n < z) t.q(x, y, n, X, y, n, X, y, z, x, y, z)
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

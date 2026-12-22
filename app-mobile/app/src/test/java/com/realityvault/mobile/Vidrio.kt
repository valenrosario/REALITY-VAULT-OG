package com.realityvault.mobile

import kotlin.math.*

/** El shader de LiquidGlass.kt pasado a Kotlin, línea por línea, para poder dibujarlo sin placa de video. */
object Vidrio {
    private fun cl(x: Float, a: Float = 0f, b: Float = 1f) = max(a, min(b, x))
    private fun ss(a: Float, b: Float, x: Float): Float { val t = cl((x - a) / (b - a)); return t * t * (3 - 2 * t) }
    private fun rr(px: Float, py: Float, r: FloatArray, rad: Float): Float {
        val qx = abs(px - (r[0] + r[2]) * .5f) - (r[2] - r[0]) * .5f + rad; val qy = abs(py - (r[1] + r[3]) * .5f) - (r[3] - r[1]) * .5f + rad
        val mx = max(qx, 0f); val my = max(qy, 0f); return sqrt(mx * mx + my * my) + min(max(qx, qy), 0f) - rad
    }
    private fun lens(d: Float, band: Float): Float { val t = cl(1f - d / band); return 1f - sqrt(max(1f - t * t, 0f)) }
    fun pintar(src: IntArray, out: IntArray, w: Int, h: Int, u: Map<String, FloatArray>) {
        val bar = u["bar"]!!; val rad = u["radius"]!![0]; val th = u["thumb"]!!; val tr = u["thumbRad"]!![0]; val ta = u["thumbA"]!![0]; val tt = u["thumbTint"]!!; val sc = u["sc"]!![0]; val dp = u["dp"]!![0]
        val ll = sqrt(.25f + .7396f); val lx = -.5f / ll; val ly = -.86f / ll
        fun ch(fx: Float, fy: Float, sh: Int): Float {
            val x = cl(fx - .5f, 0f, w - 1.001f); val y = cl(fy - .5f, 0f, h - 1.001f); val x0 = x.toInt(); val y0 = y.toInt(); val dx = x - x0; val dy = y - y0; val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
            fun g(a: Int, b: Int) = ((src[b * w + a] shr sh) and 255).toFloat()
            return ((g(x0, y0) * (1 - dx) + g(x1, y0) * dx) * (1 - dy) + (g(x0, y1) * (1 - dx) + g(x1, y1) * dx) * dy) / 255f
        }
        java.util.stream.IntStream.range(0, h).parallel().forEach { yy -> for (xx in 0 until w) {
            val x = xx + .5f; val y = yy + .5f; val d = rr(x, y, bar, rad); val aa = cl(.5f - d)
            val ds = rr(x, y - 7 * dp * sc, bar, rad); val sh = .34f * sc * exp(-max(ds, 0f) / (9 * dp * sc)) * (1 - aa)
            if (aa <= 0f) { out[yy * w + xx] = (sh * 255).toInt() shl 24; continue }
            var nx = rr(x + 1, y, bar, rad) - rr(x - 1, y, bar, rad); var ny = rr(x, y + 1, bar, rad) - rr(x, y - 1, bar, rad); var q = max(sqrt(nx * nx + ny * ny), .0001f); nx /= q; ny /= q
            val depth = max(-d, 0f); val k = lens(depth, 22 * dp * sc)
            var ox = -nx * k * 34 * dp * sc + ((bar[0] + bar[2]) * .5f - x) * .035f * sc; var oy = -ny * k * 34 * dp * sc + ((bar[1] + bar[3]) * .5f - y) * .035f * sc
            val dT = rr(x, y, th, tr); val inT = cl(.5f - dT) * ta
            var tx = rr(x + 1, y, th, tr) - rr(x - 1, y, th, tr); var ty = rr(x, y + 1, th, tr) - rr(x, y - 1, th, tr); q = max(sqrt(tx * tx + ty * ty), .0001f); tx /= q; ty /= q
            val depthT = max(-dT, 0f); val kT = lens(depthT, 13 * dp * sc)
            ox += inT * (-tx * kT * 16 * dp * sc + ((th[0] + th[2]) * .5f - x) * .09f); oy += inT * (-ty * kT * 16 * dp * sc + ((th[1] + th[3]) * .5f - y) * .09f)
            val c = floatArrayOf(ch(x + ox * 1.14f, y + oy * 1.14f, 16), ch(x + ox, y + oy, 8), ch(x + ox * .86f, y + oy * .86f, 0))
            val l = c[0] * .299f + c[1] * .587f + c[2] * .114f; val m = .24f + .34f * ss(.25f, .85f, l); val tinte = floatArrayOf(.06f, .06f, .075f)
            val ring = (1 - cl(.5f - dT)) * exp(-max(dT, 0f) / (5 * dp)) * ta
            val nl = nx * lx + ny * ly; val rim = 1 - ss(0f, 1.5f * dp, depth); val sp = max(nl, 0f).pow(1.3f) + max(-nl, 0f).pow(2.2f) * .5f + .12f
            val tl = tx * lx + ty * ly; val rimT = (1 - ss(0f, 1.3f * dp, depthT)) * inT; val spT = max(tl, 0f).pow(1.3f) * .95f + max(-tl, 0f).pow(2.2f) * .45f + .1f
            var px = 0
            for (i in 0..2) {
                var v = l + (c[i] - l) * 1.22f; v += (tinte[i] - v) * m; v += .035f * (1 - l); v += inT * (.10f + .05f * (1 - l)) * (1 - tt[3])
                v += (tt[i] * (.97f + .1f * l) - v) * tt[3] * inT; v *= 1 - .22f * ring; v += rim * sp * .8f; v += k * (.1f + .1f * max(nl, 0f))
                v *= 1 - .16f * (1 - ss(1.5f * dp, 7 * dp, depth)) * max(-nl, 0f) * (1 - rim); v += rimT * spT * .7f + inT * kT * (.06f + .08f * max(tl, 0f))
                px = (px shl 8) or (cl(v) * 255).toInt()
            }
            out[yy * w + xx] = ((cl(aa + sh) * 255).toInt() shl 24) or px
        } }
    }
}

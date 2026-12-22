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
    private fun canto(d: Float, band: Float): Float { val t = cl(1f - d / band); return 1f - sqrt(max(1f - t * t, 0f)) }
    /** Promedio de una caja de radio [r]; tres pasadas equivalen a un desenfoque gaussiano. */
    fun caja(p: IntArray, w: Int, h: Int, r: Int): IntArray {
        fun pasada(s: IntArray, w: Int, h: Int): IntArray { val o = IntArray(s.size)   // horizontal, y devuelve la imagen acostada
            java.util.stream.IntStream.range(0, h).parallel().forEach { y -> for (sh in intArrayOf(16, 8, 0)) { var a = 0; fun g(x: Int) = (s[y * w + x.coerceIn(0, w - 1)] shr sh) and 255
                for (x in -r..r) a += g(x); for (x in 0 until w) { o[x * h + y] = o[x * h + y] or ((a / (2 * r + 1)) shl sh); a += g(x + r + 1) - g(x - r) } } }; return o }
        return pasada(pasada(p, w, h), h, w)
    }
    fun pintar(src: IntArray, out: IntArray, w: Int, h: Int, u: Map<String, FloatArray>) {
        val bar = u["bar"]!!; val rad = u["radius"]!![0]; val th = u["thumb"]!!; val tr = u["thumbRad"]!![0]; val ta = u["thumbA"]!![0]; val pr = u["press"]!![0]; val dp = u["dp"]!![0]
        val ll = sqrt(.45f * .45f + .89f * .89f); val lx = -.45f / ll; val ly = -.89f / ll
        fun ch(fx: Float, fy: Float, sh: Int): Float {
            val x = cl(fx - .5f, 0f, w - 1.001f); val y = cl(fy - .5f, 0f, h - 1.001f); val x0 = x.toInt(); val y0 = y.toInt(); val dx = x - x0; val dy = y - y0; val x1 = min(x0 + 1, w - 1); val y1 = min(y0 + 1, h - 1)
            fun g(a: Int, b: Int) = ((src[b * w + a] shr sh) and 255).toFloat()
            return ((g(x0, y0) * (1 - dx) + g(x1, y0) * dx) * (1 - dy) + (g(x0, y1) * (1 - dx) + g(x1, y1) * dx) * dy) / 255f
        }
        fun luz(x: Float, y: Float) = ch(x, y, 16) * .299f + ch(x, y, 8) * .587f + ch(x, y, 0) * .114f
        fun forma(x: Float, y: Float): Float { val a = rr(x, y, bar, rad); if (pr <= .001f) return a; val b = rr(x, y, th, tr); val k = 16 * dp * pr; val q = max(k - abs(a - b), 0f) / k; return min(a, b) - q * q * k * .25f }
        val bx = (bar[0] + bar[2]) * .5f; val by = (bar[1] + bar[3]) * .5f; val tcx = (th[0] + th[2]) * .5f; val tcy = (th[1] + th[3]) * .5f
        val hh = (bar[3] - bar[1]) * .32f; val ww = 26 * dp
        val lum = FloatArray(w) { i -> val x = i + .5f; (luz(x - ww, by - hh) + luz(x, by - hh) + luz(x + ww, by - hh) + luz(x, by) + luz(x - ww, by + hh) + luz(x, by + hh) + luz(x + ww, by + hh)) / 7f }
        val tinte = floatArrayOf(.05f, .05f, .065f)
        java.util.stream.IntStream.range(0, h).parallel().forEach { yy -> for (xx in 0 until w) {
            val x = xx + .5f; val y = yy + .5f; val d = forma(x, y); val aa = cl(.5f - d); val ds = max(forma(x, y - 6 * dp), 0f)
            val sh = (.20f * exp(-ds / (3 * dp)) + .20f * exp(-ds / (11 * dp))) * (1 - aa)
            if (aa <= 0f) { out[yy * w + xx] = (sh * 255).toInt() shl 24; continue }
            var nx = forma(x + 1, y) - forma(x - 1, y); var ny = forma(x, y + 1) - forma(x, y - 1); var q = max(sqrt(nx * nx + ny * ny), .0001f); nx /= q; ny /= q
            val depth = max(-d, 0f); val k = canto(depth, 19 * dp)
            var ox = -nx * k * 44 * dp + (bx - x) * .012f; var oy = -ny * k * 44 * dp + (by - y) * .05f
            val dT = rr(x, y, th, tr); val inT = cl(.5f - dT) * ta
            var tx = rr(x + 1, y, th, tr) - rr(x - 1, y, th, tr); var ty = rr(x, y + 1, th, tr) - rr(x, y - 1, th, tr); q = max(sqrt(tx * tx + ty * ty), .0001f); tx /= q; ty /= q
            val depthT = max(-dT, 0f); val kT = canto(depthT, (11 + 5 * pr) * dp); val e = 1 - .6f * pr; val fz = kT * (12 + 16 * pr) * dp; val ag = .06f + .12f * pr
            ox += (ox * e - tx * fz + (tcx - x) * ag - ox) * inT; oy += (oy * e - ty * fz + (tcy - y) * ag - oy) * inT
            val cr = .04f + .09f * max(k, kT * inT)
            val c = floatArrayOf(ch(x + ox * (1 + cr), y + oy * (1 + cr), 16), ch(x + ox, y + oy, 8), ch(x + ox * (1 - cr), y + oy * (1 - cr), 0))
            val claro = ss(.22f, .80f, lum[xx]); val l = c[0] * .299f + c[1] * .587f + c[2] * .114f
            val ring = (1 - cl(.5f - dT)) * exp(-max(dT, 0f) / (4 * dp)) * ta
            val nl = nx * lx + ny * ly; val rim = 1 - ss(0f, 1.4f * dp, depth); val sp = max(nl, 0f).pow(1.6f) + max(-nl, 0f).pow(2.4f) * .65f + .16f
            val borde = (1 - ss(1.2f * dp, 5.5f * dp, depth)) * (1 - rim); val tl = tx * lx + ty * ly; val rimT = (1 - ss(0f, 1.2f * dp, depthT)) * inT
            val spT = max(tl, 0f).pow(1.6f) * .75f + max(-tl, 0f).pow(2.4f) * .55f + .10f
            var px = 0
            for (i in 0..2) {
                var v = l + (c[i] - l) * 1.32f; v += (tinte[i] - v) * (.28f + .30f * claro); v += (1 - claro) * .040f; v += .030f * (1 - ss(bar[1], bar[3], y))
                val a = .135f - .03f * claro; v += inT * (a + (.05f - a) * pr); v *= 1 - (.13f + .12f * pr) * ring
                val refl = ch(x - nx * 40 * dp, y - ny * 40 * dp, 16 - 8 * i)
                v += rim * sp * (.42f + .75f * refl); v += borde * (.10f * max(nl, 0f) + .05f * refl); v *= 1 - .20f * borde * max(-nl, 0f)
                v += rimT * spT * (.42f + .40f * pr) + inT * kT * .05f * (1 + 2 * pr * max(tl, 0f))
                px = (px shl 8) or (cl(v) * 255).toInt()
            }
            out[yy * w + xx] = ((cl(aa + sh) * 255).toInt() shl 24) or px
        } }
    }
}

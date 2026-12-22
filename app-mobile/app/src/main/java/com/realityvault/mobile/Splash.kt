package com.realityvault.mobile

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.realityvault.tv.R
import com.realityvault.tv.Store
import java.util.Calendar
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/*
 * Al abrir la app (menos de 2 segundos con el catálogo ya guardado):
 *  1. aparece la estrella del logo y desde ella se abre "Reality VAULT", chico y al centro;
 *  2. la estrella se vuelve una ventana: crece hasta llenar la pantalla y del otro lado ya está el inicio;
 *  3. mientras tanto el logo viaja a su lugar de siempre, arriba al centro.
 * El inicio se arma por detrás durante la intro, así no hay ningún corte ni espera al final.
 */

private val outE = CubicBezierEasing(.16f, 1f, .3f, 1f)
private val ioE = CubicBezierEasing(.7f, 0f, .2f, 1f)
private val openE = CubicBezierEasing(.45f, 0f, .35f, 1f)
private fun c01(v: Float) = v.coerceIn(0f, 1f)
private const val LOGO_MS = 760f
private const val OPEN_MS = 940f
private val LOGO_W = 212.dp
private const val RATIO = 137f / 900f
// centro y radio de la estrella dentro del logo
private const val SX = .6578f
private const val SY = .453f
private const val SR = .0238f
private val StarYellow = Color(0xFFF0F20C)

object Intro {
    /** 0 = tapado, 1 = la app a la vista. Las pantallas lo usan para entrar junto con la estrella. */
    var open by mutableFloatStateOf(0f)
    var done by mutableStateOf(false)
    /** La foto de la portada ya está dibujada: se puede abrir. */
    var lista = false
}

/** Navidad y Año Nuevo: nieva apenas sobre la intro. */
private fun snowSeason(): Boolean { val c = Calendar.getInstance(); val m = c.get(Calendar.MONTH); return m == Calendar.DECEMBER || (m == Calendar.JANUARY && c.get(Calendar.DAY_OF_MONTH) <= 6) }

@Composable
fun IntroGate(nav: Nav, content: @Composable () -> Unit) {
    val ms = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        if (Intro.done) return@LaunchedEffect
        // el catálogo guardado se lee en el acto; la primera vez se espera un poco a que llegue
        val t0 = withFrameMillis { it }
        var gone = false; var openAt = -1L
        while (Intro.open < 1f) withFrameMillis { now ->
            val e = now - t0; ms.floatValue = e.toFloat()
            if (!gone && nav.top == Screen.Splash && (Store.loaded || e > 1500)) { gone = true; nav.section(if (Store.session != null) Screen.Home else Screen.Login(required = true)) }
            val ready = nav.top != Screen.Splash && (nav.top is Screen.Login || Store.askProfile || Intro.lista || e > 2600)
            if (openAt < 0 && ready && e >= LOGO_MS) openAt = now
            if (openAt >= 0) Intro.open = c01((now - openAt) / OPEN_MS)
        }
        Intro.done = true
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.fillMaxSize().drawWithContent {
            if (Intro.done) { drawContent(); return@drawWithContent }
            val p = Intro.open; if (p <= 0f) return@drawWithContent
            val lw = LOGO_W.toPx(); val ctr = Offset(size.width / 2 + lw * (SX - .5f), size.height / 2 + lw * RATIO * (SY - .5f))
            val far = hypot(max(ctr.x, size.width - ctr.x), max(ctr.y, size.height - ctr.y)) / .4f
            val k = openE.transform(p); val r0 = lw * SR
            val r = r0 * (far / r0).pow(k)   // crece siempre al mismo ritmo, como si te acercaras
            clipPath(star(ctr, r, 24f * k)) {
                this@drawWithContent.drawContent()
                val y = 1f - c01((p - .22f) / .4f); if (y > 0f) drawRect(StarYellow, alpha = y)   // el amarillo se derrite sobre el inicio
            }
        }) { if (nav.top != Screen.Splash) content() }
        if (!Intro.done) IntroLogo(nav) { ms.floatValue }
    }
}

@Composable
private fun IntroLogo(nav: Nav, ms: () -> Float) {
    val logo = painterResource(R.drawable.site_logo_w)
    val flakes = remember { if (snowSeason()) java.util.Random(7).let { r -> List(54) { floatArrayOf(r.nextFloat(), r.nextFloat(), .5f + r.nextFloat(), r.nextFloat() * 6f) } } else emptyList() }
    // si detrás está el inicio de sesión o la elección de perfil, el logo se va en vez de viajar
    val arriba = topPad
    val toHome = nav.top !is Screen.Login && !Store.askProfile && !Store.locked
    Canvas(Modifier.fillMaxSize()) {
        val e = ms(); val p = Intro.open; val k = ioE.transform(p)
        val a = outE.transform(c01(e / 420f))          // la estrella
        val b = outE.transform(c01((e - 170f) / 640f)) // las letras
        flakes.forEach { f ->
            val y = (f[1] + e / 1000f * .13f * f[2]) % 1f; val x = f[0] + .012f * sin(e / 700f * f[2] + f[3])
            drawCircle(Color.White.copy(alpha = .55f * c01(e / 500f) * (1f - k)), 1.6.dp.toPx() * f[2], Offset(x * size.width, y * size.height))
        }
        // del centro a la esquina donde queda en el inicio
        val w0 = LOGO_W.toPx(); val w1 = 19.dp.toPx() / RATIO
        val w = w0 + (w1 - w0) * k; val h = w * RATIO
        val x = (size.width - w0) / 2 + ((size.width - w1) / 2 - (size.width - w0) / 2) * k
        val y = (size.height - w0 * RATIO) / 2 + ((arriba + 12.dp).toPx() - (size.height - w0 * RATIO) / 2) * k
        if (b > 0f) clipRect(x + w * SX * (1 - b), 0f, x + w * (SX + (1 - SX) * b), size.height) {
            translate(x, y) { with(logo) { draw(androidx.compose.ui.geometry.Size(w, h), alpha = c01(b * 1.4f) * (if (toHome) 1f else 1f - k)) } }
        }
        if (p <= 0f) {
            val s = 1f + 2.6f * (1 - a)
            val beat = if (e > LOGO_MS + 250) .07f * sin((e - LOGO_MS - 250) / 170f) else 0f   // si falta cargar, late
            drawPath(star(Offset(x + w * SX, y + h * SY), w * SR * (s + beat), -70f * (1 - a)), StarYellow, alpha = a)
        }
    }
}

private inline fun androidx.compose.ui.graphics.drawscope.DrawScope.translate(x: Float, y: Float, f: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    drawContext.transform.translate(x, y); f(); drawContext.transform.translate(-x, -y)
}

/** Estrella de 5 puntas centrada en [c], de radio [r], girada [deg] grados. */
fun star(c: Offset, r: Float, deg: Float = 0f): Path = Path().apply {
    for (k in 0 until 10) {
        val rad = if (k % 2 == 0) r else r * .4f; val g = Math.toRadians((-90 + k * 36 + deg).toDouble())
        val px = c.x + (rad * cos(g)).toFloat(); val py = c.y + (rad * sin(g)).toFloat()
        if (k == 0) moveTo(px, py) else lineTo(px, py)
    }
    close()
}

/** Espera corta: la estrella del logo latiendo, en vez del círculo de Android. */
@Composable
fun StarWait(modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "sw")
    val v by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = CubicBezierEasing(.6f, 0f, .3f, 1f))), label = "v")
    Canvas(modifier.size(44.dp)) { drawPath(star(center, size.minDimension * (.3f + .14f * sin(v * Math.PI).toFloat()), 72f * v), Color.White, alpha = .65f + .35f * sin(v * Math.PI).toFloat()) }
}

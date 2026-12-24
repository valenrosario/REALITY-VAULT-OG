package com.realityvault.tv

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/* ======================================================================
   El escenario: la pantalla entera es el título que tenés elegido.
   Todo se mueve con resortes y solo con transformaciones (nada se vuelve a medir
   mientras se anima), así corre parejo en cualquier tele.
   ====================================================================== */

val PadX = 48.dp
private val CardR = 10.dp
private val Soft = Color.White.copy(alpha = .74f)
private val OutX = CubicBezierEasing(.16f, 1f, .3f, 1f)
private fun <T> glide() = spring<T>(dampingRatio = .88f, stiffness = 260f)
private fun <T> settle() = spring<T>(dampingRatio = 1f, stiffness = 170f)
private fun cl(x: Float) = x.coerceIn(0f, 1f)

/* ---------------- fondo ---------------- */

/** Lo que se ve de fondo. Vive por encima de las pantallas: de una a otra, la foto sigue ahí. */
class StageCtl {
    var art by mutableStateOf("")
    /** Cuánto se oscurece (0 a 1), para leer listas encima. */
    var dim by mutableFloatStateOf(0f)
    // las fotos viven acá: al pasar de pantalla siguen en el mismo punto, sin corte
    internal val layers = mutableStateListOf<ArtLayer>()
    internal var n = 0
}
val LocalStage = staticCompositionLocalOf { StageCtl() }

internal class ArtLayer(val url: String, val n: Int) {
    val a = Animatable(0f); val z = Animatable(1.09f)
    var ready by mutableStateOf(false)
}

@Composable
fun StageBackdrop(ctl: StageCtl, bare: () -> Float = { 0f }, over: @Composable BoxScope.() -> Unit = {}) {
    val layers = ctl.layers
    LaunchedEffect(ctl.art) {
        if (ctl.art.isBlank()) return@LaunchedEffect
        if (layers.isNotEmpty()) delay(130)   // si pasás rápido por una fila no se cargan todas las fotos
        if (layers.lastOrNull()?.url != ctl.art) layers.add(ArtLayer(ctl.art, ctl.n++))
    }
    val tint = rememberTint(layers.lastOrNull { it.ready }?.url.orEmpty())
    val base by animateColorAsState(lerp(tint, Color.Black, .62f), tween(800), label = "amb")
    val dim by animateFloatAsState(ctl.dim, tween(420), label = "dim")
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().drawBehind { drawRect(base) }) {
        layers.forEach { l ->
            key(l.n) {
                LaunchedEffect(l.ready) {
                    if (!l.ready) return@LaunchedEffect
                    launch { l.z.animateTo(1f, tween(1500, easing = OutX)); l.z.animateTo(1.05f, tween(16000, easing = LinearEasing)) }
                    l.a.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
                    while (layers.isNotEmpty() && layers.first() !== l) layers.removeAt(0)
                }
                AsyncImage(
                    remember { ImageRequest.Builder(ctx).data(l.url).crossfade(false).build() }, null, onSuccess = { l.ready = true },
                    contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = l.a.value; scaleX = l.z.value; scaleY = l.z.value; transformOrigin = TransformOrigin(.7f, .3f) }
                )
            }
        }
        over()
        // el texto se apoya en el color de la propia foto, no en un negro parejo
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - bare() }.drawBehind {
            drawRect(Brush.horizontalGradient(0f to base.copy(alpha = .95f), .28f to base.copy(alpha = .8f), .46f to base.copy(alpha = .46f), .7f to Color.Transparent))
            drawRect(Brush.verticalGradient(0f to base.copy(alpha = .35f), .2f to Color.Transparent, .5f to Color.Transparent, .8f to base.copy(alpha = .86f), 1f to base))
            if (dim > 0f) drawRect(base.copy(alpha = cl(dim * .82f)))
        })
    }
}

/* ---------------- estantes ---------------- */

/** Medidas de una tarjeta: ancho y alto de la elegida, cuánto más chicas son las demás y la separación. */
enum class Kind(val fw: Dp, val fh: Dp, val r: Float, val gap: Dp) {
    WIDE(264.dp, 148.5.dp, .69f, 14.dp)
}

class Shot(val id: String, val img: String, val t: Title? = null, val badge: String = "", val frac: Float? = null, val on: Boolean = true, val ok: () -> Unit = {})
class Shelf(val key: String, val title: String, val kind: Kind, val shots: List<Shot>)

private val LabelH = 30.dp
private val Shelf.h get() = kind.fh + LabelH

/**
 * Los estantes. El elegido queda siempre en el mismo lugar y todo lo demás se mueve alrededor;
 * el siguiente asoma por abajo. [col] guarda en qué tarjeta quedó cada uno.
 */
@Composable
fun Shelves(shelves: List<Shelf>, row: Int, col: Map<String, Int>, active: Boolean, bottom: Dp, peek: Dp = 12.dp) {
    val rp = remember { Animatable(row.toFloat()) }
    LaunchedEffect(row) { rp.animateTo(row.toFloat(), glide()) }
    val on by animateFloatAsState(if (active) 1f else 0f, glide(), label = "on")
    Box(Modifier.fillMaxSize()) {
        for (i in (row - 1)..(row + 2)) {
            val s = shelves.getOrNull(i) ?: continue
            key(s.key) {
                Box(
                    Modifier.align(Alignment.TopStart).offset(y = bottom - s.h).fillMaxWidth().height(s.h).graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        val d = i - rp.value
                        translationY = if (d >= 0) d * (s.h + peek).toPx() else d * 80.dp.toPx()
                        alpha = if (d < 0) cl(1f + d * 1.7f) else 1f
                    }
                ) { ShelfRow(s, col[s.key] ?: 0) { cl(1f - abs(i - rp.value)) * on } }
            }
        }
    }
}

@Composable
private fun ShelfRow(s: Shelf, col: Int, lit: () -> Float) {
    val k = s.kind
    val pos = remember(s.key) { Animatable(col.toFloat()) }
    LaunchedEffect(col) { pos.animateTo(col.toFloat(), glide()) }
    Text(s.title, style = ts(16, FontWeight.Bold, Color.White), maxLines = 1, modifier = Modifier.padding(start = PadX).graphicsLayer {
        alpha = .62f + .38f * lit()
    })
    Box(Modifier.fillMaxSize()) {
        for (i in (col - 2).coerceAtLeast(0)..(col + 6).coerceAtMost(s.shots.lastIndex)) {
            val c = s.shots[i]
            key(c.id) {
                val e = { cl(1f - abs(i - pos.value)) * lit() }
                Box(
                    Modifier.align(Alignment.BottomStart).padding(start = PadX).size(k.fw, k.fh).graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        val d = i - pos.value; val w = k.fw.toPx() * k.r + k.gap.toPx(); val f = lit()
                        translationX = if (d >= 0) d * w + k.fw.toPx() * (1 - k.r) * minOf(d, 1f) * f else d * w * 1.05f
                        val z = k.r + (1f - k.r) * e(); scaleX = z; scaleY = z
                        translationY = -(1f - f) * k.fh.toPx() * (1f - k.r)   // sin ninguna agrandada, se apoyan bajo el nombre
                        transformOrigin = TransformOrigin(0f, 1f)
                        alpha = if (d < 0) cl(1f + d * .9f) else 1f
                    }
                ) {
                    ShotCard(c, k, e, Modifier.align(Alignment.BottomEnd).size(k.fw, k.fh))
                }
            }
        }
    }
}

@Composable
private fun ShotCard(c: Shot, k: Kind, e: () -> Float, m: Modifier) {
    Box(
        m.drawWithContent {
            drawContent()
            val f = e()
            if (f > .01f) {   // aro blanco separado de la foto, aparece con el resorte
                val g = 3.5.dp.toPx(); val w = 2.5.dp.toPx(); val r = CardR.toPx() + g
                drawRoundRect(Color.White.copy(alpha = f), Offset(-g, -g), Size(size.width + 2 * g, size.height + 2 * g), CornerRadius(r, r), Stroke(w))
            }
        }.clip(RoundedCornerShape(CardR)).background(Color.White.copy(alpha = .08f))
    ) {
        if (c.img.isNotBlank()) Img(c.img, Modifier.fillMaxSize(), crossfade = false)
        else Placeholder(c.t, Modifier.fillMaxSize())
        // las que no están elegidas quedan un paso atrás
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - e() }.background(Color.Black.copy(alpha = if (c.on) .22f else .5f)))
        if (c.badge.isNotBlank()) Text(c.badge, style = ts(14, FontWeight.Bold, Color.White), modifier = Modifier.align(Alignment.TopStart).padding(9.dp).background(Color.Black.copy(alpha = .62f), RoundedCornerShape(5.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
        if (c.frac != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(5.dp).background(Color.Black.copy(alpha = .45f))) {
            Box(Modifier.fillMaxWidth(c.frac.coerceIn(.02f, 1f)).fillMaxHeight().background(C.accent))
        }
    }
}

/* ---------------- botón de la bandeja ---------------- */

@Composable
private fun BigBtn(label: String, icon: ImageVector?, on: Boolean) {
    val f by animateFloatAsState(if (on) 1f else 0f, glide(), label = "b")
    val fg = lerp(Color.White, Color.Black, cl(f))
    Row(
        Modifier.height(46.dp).graphicsLayer { val z = 1f + .05f * f; scaleX = z; scaleY = z }.drawBehind { drawRoundRect(lerp(Color.White.copy(alpha = .16f), Color.White, cl(f)), cornerRadius = CornerRadius(12.dp.toPx())) }.padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(9.dp)) }
        Text(label, style = ts(16, FontWeight.Bold, fg), maxLines = 1)
    }
}

/* ---------------- reproductor: lo que se ve encima del video ---------------- */

/**
 * [bar] controles a la vista · [tray] bandeja de abajo abierta (0 = opciones, 1 = capítulos) · [jump] segundos del salto que se está haciendo.
 */
@Composable
fun PlayerChrome(t: Title, line: String, posMs: Long, durMs: Long, paused: Boolean, bar: Boolean, tray: Int, opts: List<String>, opt: Int, eps: Shelf?, epCol: Int, jump: Int, desc: String) {
    val v by animateFloatAsState(if (bar) 1f else 0f, spring(1f, 240f), label = "v")
    val tr by animateFloatAsState(if (tray >= 0) 1f else 0f, spring(.92f, 210f), label = "tr")
    val pz by animateFloatAsState(if (paused && tray < 0) 1f else 0f, tween(500), label = "pz")
    var lastJump by remember { mutableIntStateOf(0) }
    if (jump != 0) lastJump = jump
    val jp by animateFloatAsState(if (jump != 0) 1f else 0f, glide(), label = "jp")
    val tint = lerp(rememberTint(t.tvBg), Color.Black, .7f)
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Transparent, 1f to tint), alpha = v)
        if (tr > 0f) drawRect(Brush.verticalGradient(0f to tint.copy(alpha = .1f), .34f to tint.copy(alpha = .7f), .7f to tint), alpha = tr)
        if (pz > 0f) drawRect(Brush.horizontalGradient(0f to tint.copy(alpha = .92f), .7f to Color.Transparent), alpha = pz)
    }) {
        // en pausa: qué estás viendo
        Column(Modifier.align(Alignment.CenterStart).padding(start = PadX, bottom = 60.dp).width(430.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = pz; translationX = (1 - pz) * -24.dp.toPx() }) {
            BigMark(t, 260.dp, 92.dp, 38)
            Text(line, style = ts(19, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp))
            if (desc.isNotBlank()) Text(desc, style = ts(15.5f, color = Color.White).copy(lineHeight = 22.sp), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = PadX).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = (1 - v) * 46.dp.toPx() - tr * 262.dp.toPx(); alpha = v }.padding(bottom = 34.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 13.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f).graphicsLayer { alpha = 1 - pz }) {
                    Text(t.title, style = ts(22, FontWeight.Bold, Color.White), maxLines = 1)
                    Text(line, style = ts(15, color = Color.White), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
                }
                if (durMs > 0) Text(L("Termina a las ", "Ends at ") + java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() + durMs - posMs)), style = ts(14, color = Soft))
            }
            Box(Modifier.fillMaxWidth().height(26.dp).drawBehind {
                val f = if (durMs > 0) posMs.toFloat() / durMs else 0f
                val h = (6 + 5 * jp).dp.toPx(); val y = size.height / 2 - h / 2; val r = CornerRadius(h)
                drawRoundRect(Color.White.copy(alpha = .26f), Offset(0f, y), Size(size.width, h), r)
                drawRoundRect(Color.White, Offset(0f, y), Size(size.width * f, h), r)
                drawCircle(Color.White, (7 + 5 * jp).dp.toPx(), Offset(size.width * f, size.height / 2))
            })
            Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                Text(clock(posMs), style = ts(15, FontWeight.Bold, Color.White)); Spacer(Modifier.weight(1f)); Text(if (durMs > 0) "-" + clock(durMs - posMs) else "", style = ts(15, color = Color.White))
            }
        }
        // el salto se cuenta en grande, donde estás mirando
        Text((if (lastJump < 0) "−" else "+") + (if (abs(lastJump) >= 60) "${abs(lastJump) / 60}:%02d".format(abs(lastJump) % 60) else "${abs(lastJump)} s"), style = ts(64, FontWeight.Bold, Color.White), modifier = Modifier.align(if (lastJump < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 90.dp).graphicsLayer { alpha = jp; val z = .8f + .2f * jp; scaleX = z; scaleY = z })
        // bandeja: capítulos y opciones, sin salir del video
        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = (1 - tr) * 300.dp.toPx(); alpha = tr }) {
            Row(Modifier.padding(start = PadX, top = 262.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { opts.forEachIndexed { i, o -> BigBtn(o, null, tray == 0 && i == opt) } }
            if (eps != null) Shelves(listOf(eps), 0, mapOf(eps.key to epCol), tray == 1, 508.dp)
        }
    }
}

private fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); val h = s / 3600; return if (h > 0) "%d:%02d:%02d".format(h, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

package com.realityvault.tv

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/* ======================================================================
   Lo que se ve encima del video. Todo toma el color del título que estás viendo.
   Cada cosa en su lugar: arriba a la izquierda qué estás viendo; abajo, la línea de tiempo y los botones.
   Se lee una sola opción por vez: de los botones queda el dibujo y aparece el nombre del elegido, y con los
   capítulos pasa lo mismo. Audio y subtítulos se abren a un costado, con el video siempre andando atrás.
   ====================================================================== */

/** Un botón de la barra. */
class Control(val nombre: String, val icono: ImageVector, val ok: () -> Unit)
/** Una opción de audio o de subtítulos; [puesta]: es la que se está usando. */
class Opcion(val nombre: String, val puesta: Boolean, val ok: () -> Unit)

/** Desde dónde, contando de abajo, queda libre la pantalla con los controles puestos (dp): ahí van los subtítulos. */
internal const val SOBRE_CONTROLES = 150f
private val Negro = Color(0xFF0A0A0A)
private val Hora = ts(15.5f, FontWeight.Bold, Color.White).copy(fontFeatureSettings = "tnum")   // todos los números del mismo ancho: la línea no baila

/** El color de lo que estás viendo, oscuro: va detrás de los textos. */
@Composable
private fun tinte(t: Title) = lerp(rememberTint(t.tvBg), Color.Black, .6f)
/** Oscurece solo una esquina de la imagen (la de arriba a la izquierda, o la de abajo a la [derecha]). */
private fun DrawScope.esquina(c: Color, ancho: Float, alto: Float, a: Float, derecha: Boolean = false) {
    val l = size.width * ancho; val o = if (derecha) Offset(size.width, size.height) else Offset.Zero
    scale(1f, alto, o) { drawRect(Brush.radialGradient(0f to c.copy(alpha = .97f), .5f to c.copy(alpha = .76f), .78f to c.copy(alpha = .26f), 1f to c.copy(alpha = 0f), center = o, radius = l), if (derecha) Offset(size.width - l, size.height - l) else Offset.Zero, Size(l, l), a) }
}

/** [zona]: 0 = línea de tiempo, 1 = botones, 2 = audio y subtítulos, 3 = capítulos. [jump]: segundos del salto que se está haciendo. */
@Composable
fun PlayerChrome(t: Title, line: String, posMs: Long, durMs: Long, paused: Boolean, bar: Boolean, zona: Int, botones: List<Control>, at: Int, listas: List<Pair<String, List<Opcion>>>, li: Int, eps: Estante?, epCol: Int, jump: Int, desc: String) {
    val v by animateFloatAsState(if (bar && zona < 2) 1f else 0f, Pagina, label = "v")
    val pn by animateFloatAsState(if (zona == 2) 1f else 0f, Pagina, label = "pn")
    val ep by animateFloatAsState(if (zona == 3) 1f else 0f, Pagina, label = "ep")
    val pz by animateFloatAsState(if (paused && zona < 2) 1f else 0f, tween(420), label = "pz")
    val baja by animateFloatAsState(if (paused) 1f else 0f, Pagina, label = "baja")
    val linea by animateFloatAsState(if (zona == 0) 1f else 0f, Toque, label = "linea")
    var lastJump by remember { mutableIntStateOf(0) }; if (jump != 0) lastJump = jump
    val jp by animateFloatAsState(if (jump != 0) 1f else 0f, Toque, label = "jp")
    // mientras adelantás queda sola la línea de tiempo; lo demás vuelve un ratito después de soltar
    val resto by animateFloatAsState(if (jump == 0) 1f else 0f, if (jump == 0) tween(420, 450) else tween(150), label = "resto")
    val tint = tinte(t)
    Box(Modifier.fillMaxSize().drawBehind {
        fun a(x: Float) = tint.copy(alpha = x)
        val arriba = v * (1 - pz) * resto
        if (v > 0f) drawRect(Brush.verticalGradient(.46f to a(0f), .66f to a(.38f), .84f to a(.86f), 1f to a(1f)), alpha = v)
        // arriba solo se oscurece la esquina del título: el resto de la imagen queda libre
        if (arriba > 0f) esquina(tint, .95f, .34f, arriba)
        if (ep > 0f) drawRect(Brush.verticalGradient(.28f to a(0f), .52f to a(.62f), .72f to a(.96f), 1f to a(1f)), alpha = ep)
        if (pn > 0f) drawRect(Brush.horizontalGradient(.42f to a(0f), .58f to a(.55f), .72f to a(.94f), 1f to a(1f)), alpha = pn)
        if (pz > 0f) drawRect(Brush.horizontalGradient(0f to a(.96f), .36f to a(.86f), .56f to a(.58f), .84f to a(0f)), alpha = pz * resto)
        // de qué lado estás saltando
        if (jp > .01f) drawRect(if (lastJump < 0) Brush.horizontalGradient(0f to a(.86f), .2f to a(.6f), .42f to a(0f)) else Brush.horizontalGradient(.58f to a(0f), .8f to a(.6f), 1f to a(.86f)), alpha = c1(jp))
    }) {
        QueVes(t, line, desc, { baja }, { mez(v, 1f, pz) * resto }, { pz * resto })

        // la capa ocupa todo el ancho: así nada queda recortado mientras aparece
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(160.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = (1 - v) * 34.dp.toPx(); alpha = v }) {
            Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = PadX, end = PadX, bottom = 94.dp).height(26.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(posMs), style = Hora)
                Box(Modifier.weight(1f).padding(horizontal = 18.dp).fillMaxHeight().drawBehind {
                    val f = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
                    val h = (4.5f + 1.5f * linea + 4f * jp).dp.toPx(); val y = size.height / 2 - h / 2; val r = CornerRadius(h)
                    drawRoundRect(Color.White, Offset(0f, y), Size(size.width, h), r, alpha = .28f)
                    drawRoundRect(Color.White, Offset(0f, y), Size(size.width * f, h), r)
                    // el punto está solo cuando ◀ ▶ mueven el video
                    if (linea > .01f) drawCircle(Color.White, (8 + 4 * jp).dp.toPx() * linea, Offset(size.width * f, size.height / 2))
                })
                Text(if (durMs > 0) "-" + clock(durMs - posMs) else "", style = Hora)
            }
            Botonera(botones, if (zona > 0) at else -1, Modifier.align(Alignment.BottomStart).padding(start = PadX - 11.dp, bottom = 30.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = resto })
        }

        // el salto se cuenta en grande, del lado hacia donde vas
        Text((if (lastJump < 0) "−" else "+") + (if (abs(lastJump) >= 60) "${abs(lastJump) / 60}:%02d".format(abs(lastJump) % 60) else "${abs(lastJump)} s"), style = ts(64, FontWeight.Bold, Color.White), modifier = Modifier.align(if (lastJump < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 90.dp).graphicsLayer { alpha = jp; val z = .8f + .2f * jp; scaleX = z; scaleY = z })

        if (listas.isNotEmpty()) Idiomas(listas, if (zona == 2) li else -1) { pn }
        if (eps != null) Capitulos(eps, epCol, Modifier.align(Alignment.BottomStart).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = ep; translationY = (1 - ep) * 90.dp.toPx() }) { ep }
    }
}

/** Qué estás viendo: chico y arriba mientras mirás; en pausa baja, crece y suma de qué se trata. */
@Composable
private fun QueVes(t: Title, line: String, desc: String, baja: () -> Float, luz: () -> Float, cuenta: () -> Float) = Layout({
    Box { Logo(t.logo, t.title, 13_000f, 280f, 108f, 38, fino = 1f) }
    Text(line, style = ts(19, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text(desc, style = ts(16, color = Color.White.copy(alpha = .9f)).copy(lineHeight = 24.sp, lineBreak = LineBreak.Heading), maxLines = 4, overflow = TextOverflow.Ellipsis)
}, Modifier.fillMaxSize()) { ms, c ->
    val lo = ms[0].measure(Constraints(maxWidth = 380.dp.roundToPx())); val re = ms[1].measure(Constraints(maxWidth = 600.dp.roundToPx())); val de = ms[2].measure(Constraints(maxWidth = 480.dp.roundToPx()))
    val x = PadX.roundToPx(); val aire = 12.dp.toPx()
    val chico = (42.dp.toPx() / lo.height.coerceAtLeast(1)).coerceIn(.56f, .86f)   // arriba, todos los logos con un alto parecido
    val finLogo = lo.height + 22.dp.toPx(); val finLinea = finLogo + if (line.isBlank()) 0f else re.height + aire
    // en pausa va al medio de lo que dejan libre los controles
    val y0 = 34.dp.toPx(); val y1 = ((c.maxHeight - 112.dp.toPx() - finLinea - if (desc.isBlank()) -aire else de.height.toFloat()) / 2).coerceAtLeast(y0)
    layout(c.maxWidth, c.maxHeight) {
        val esquina = TransformOrigin(0f, 0f); val entra = -18.dp.toPx()
        lo.placeWithLayer(x, 0) { val b = baja(); val k = mez(chico, 1f, b); transformOrigin = esquina; scaleX = k; scaleY = k; alpha = luz(); translationY = mez(y0, y1, b) + (1 - alpha) * entra }
        re.placeWithLayer(x, 0) { val b = baja(); val k = mez(.84f, 1f, b); transformOrigin = esquina; scaleX = k; scaleY = k; alpha = luz(); translationY = mez(y0 + lo.height * chico + 10.dp.toPx(), y1 + finLogo, b) + (1 - alpha) * entra }
        de.placeWithLayer(x, 0) { alpha = cuenta(); translationY = y1 + finLinea + (1 - alpha) * 20.dp.toPx() }
    }
}

private const val LADO = 46f    // lo que mide un botón cerrado
private const val AIRE = 16f    // entre uno y otro

/** Los botones: queda a la vista el dibujo, y el elegido se abre con su nombre y corre a los que siguen. */
@Composable
internal fun Botonera(botones: List<Control>, at: Int, m: Modifier, lado: Float = LADO, aire: Float = AIRE, k: Float = 1f) {
    val n = botones.size
    val abre = remember(n) { List(n) { Animatable(if (it == at) 1f else 0f) } }
    LaunchedEffect(at, n) { abre.forEachIndexed { i, a -> launch { a.animateTo(if (i == at) 1f else 0f, Corre) } } }
    val mas = remember(n) { FloatArray(n) }   // cuánto crece cada uno al abrirse, en píxeles
    fun Density.x(i: Int): Float { var r = 0f; for (j in 0 until i) r += (lado + aire).dp.toPx() + mas[j] * abre[j].value; return r }
    Layout({
        botones.forEachIndexed { i, b ->
            val p = rememberVectorPainter(b.icono); val a = abre[i]
            Box(Modifier.drawBehind { val l = (24 * k).dp.toPx(); inset((size.width - l) / 2, (size.height - l) / 2) { with(p) { draw(size, colorFilter = ColorFilter.tint(lerp(Color.White, Negro, c1(a.value * 3f)))) } } })
            Text(b.nombre, style = ts(16.5f * k, FontWeight.Bold, Negro), maxLines = 1, softWrap = false, modifier = Modifier.drawWithContent { clipRect(right = (mas[i] * a.value - (7 * k).dp.toPx()).coerceIn(0f, size.width)) { this@drawWithContent.drawContent() } })
        }
    }, m.drawBehind {
        abre.forEachIndexed { i, a -> if (a.value > .01f) drawRoundRect(Color.White, Offset(x(i), 0f), Size(lado.dp.toPx() + mas[i] * a.value, size.height), CornerRadius((11.5f * k).dp.toPx()), alpha = c1(a.value * 3f)) }
    }) { ms, _ ->
        val l = lado.dp.roundToPx()
        val ic = List(n) { ms[it * 2].measure(Constraints.fixed(l, l)) }; val no = List(n) { ms[it * 2 + 1].measure(Constraints()) }
        no.forEachIndexed { i, p -> mas[i] = p.width + (15 * k).dp.toPx() }
        layout(n * l + (n - 1) * aire.dp.roundToPx() + (mas.maxOrNull() ?: 0f).roundToInt(), l) {
            repeat(n) { i ->
                ic[i].placeWithLayer(0, 0) { translationX = x(i) }
                no[i].placeWithLayer(0, (l - no[i].height) / 2) { translationX = x(i) + (lado - 1f).dp.toPx(); alpha = c1(abre[i].value * 2f - .5f) }
            }
        }
    }
}

/** Los capítulos: las fotos solas, y arriba el nombre del elegido. */
@Composable
private fun Capitulos(e: Estante, col: Int, m: Modifier, luz: () -> Float) = Box(m.fillMaxWidth().height(234.dp)) {
    val c = e.cartas.getOrNull(col)
    if (c != null) Column(Modifier.padding(horizontal = PadX)) {
        Text(c.nombre, style = ts(25, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(listOf(e.titulo, c.abajo).filter { it.isNotBlank() }.joinToString(", "), style = ts(16, color = Color.White.copy(alpha = .8f)), maxLines = 1, modifier = Modifier.padding(top = 6.dp))
    }
    Box(Modifier.padding(top = 82.dp)) { Fila(e, col, false, luz) }
}

/**
 * Al terminar un capítulo: la foto del que sigue, con una línea que se llena hasta que arranca solo.
 * OK lo pone ya; Atrás lo saca. [sube]: 1 si están los controles y tiene que correrse para arriba.
 */
@Composable
internal fun Siguiente(t: Title, ep: Episode, remainMs: Long, ended: Boolean, req: FocusRequester, sube: () -> Float, luz: () -> Float = { 1f }, onPlay: () -> Unit) {
    val tint = tinte(t)
    val f by animateFloatAsState(if (ended) 1f else ((20_000 - remainMs) / 20_000f).coerceIn(0f, 1f), tween(420, easing = LinearEasing), label = "falta")
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = luz() }.drawBehind { esquina(tint, .8f, .75f, 1f, true) }) {
        Column(Modifier.align(Alignment.BottomEnd).padding(end = PadX, bottom = 44.dp).width(236.dp).graphicsLayer { translationY = -sube() * (SOBRE_CONTROLES - 44f).dp.toPx() }) {
            Text(L("Siguiente episodio", "Next episode"), style = ts(18, FontWeight.Bold, Color.White), maxLines = 1, modifier = Modifier.padding(bottom = 15.dp))
            Focusable(onPlay, Modifier.size(236.dp, 133.dp).aro(8.dp) { 1f }, shape = RoundedCornerShape(8.dp), scale = 1f, ring = false, requester = req) {
                val foto = ep.thumb.ifBlank { t.wide }
                if (foto.isNotBlank()) Img(foto, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().drawBehind {
                    drawRect(Brush.verticalGradient(.6f to Color.Transparent, 1f to Color.Black.copy(alpha = .6f)))
                    val m = 11.dp.toPx(); val h = 5.dp.toPx(); val w = size.width - 2 * m; val o = Offset(m, size.height - m - h)
                    drawRoundRect(Color.White, o, Size(w, h), CornerRadius(h), alpha = .34f); drawRoundRect(Color.White, o, Size(w * f, h), CornerRadius(h))
                })
            }
        }
    }
}

private const val RENGLON = 50f
private const val TITULO = 38f

/** Audio y subtítulos, a la derecha. El cambio se ve en el acto, sin cerrar nada. [li]: el elegido con el control, contando todo de corrido. */
@Composable
private fun BoxScope.Idiomas(listas: List<Pair<String, List<Opcion>>>, li: Int, pn: () -> Float) {
    // a qué altura queda cada renglón, con los títulos de por medio
    val ys = remember(listas.map { it.second.size }) { buildList { var y = 0f; listas.forEachIndexed { i, (_, l) -> y += TITULO + if (i > 0) 30f else 0f; l.forEach { _ -> add(y); y += RENGLON } } } }
    val alto = (ys.lastOrNull() ?: 0f) + RENGLON; val lugar = 540f - 2 * 62f
    val donde = ys.getOrNull(li)
    var corre by remember { mutableFloatStateOf(0f) }
    if (donde != null && alto > lugar) corre = corre.coerceIn((donde + RENGLON - lugar).coerceAtLeast(0f), donde.coerceAtMost(alto - lugar)).let { if (donde < TITULO + 1) 0f else it }
    val sc by animateFloatAsState(corre, PaginaDp, label = "sc")
    val arriba = if (alto > lugar) 62f else (540f - alto) / 2 - 12f
    Box(Modifier.align(Alignment.TopEnd).width(322.dp).fillMaxHeight().graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = pn(); translationX = (1 - pn()) * 70.dp.toPx(); translationY = -sc.dp.toPx() }) {
        var k = 0
        listas.forEach { (nombre, l) ->
            Text(nombre, style = ts(15, FontWeight.Bold, Color.White.copy(alpha = .62f)), modifier = Modifier.offset(12.dp, (arriba + ys[k] - TITULO).dp))
            l.forEach { o -> val i = k++; Renglon(o, i == li, Modifier.offset(y = (arriba + ys[i]).dp)) }
        }
    }
}

@Composable
private fun Renglon(o: Opcion, foco: Boolean, m: Modifier) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "op")
    val c = lerp(Color.White.copy(alpha = if (o.puesta) 1f else .86f), Color(0xFF0A0A0A), c1(f))
    Row(m.width(274.dp).height(45.dp).drawBehind { if (f > .01f) drawRoundRect(Color.White, cornerRadius = CornerRadius(11.dp.toPx()), alpha = c1(f)) }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(o.nombre, style = ts(18.5f, if (o.puesta) FontWeight.Bold else FontWeight.Normal, c), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (o.puesta) Icon(Ic.check, null, tint = c, modifier = Modifier.padding(start = 10.dp).size(19.dp))
    }
}

private fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); val h = s / 3600; return if (h > 0) "%d:%02d:%02d".format(h, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

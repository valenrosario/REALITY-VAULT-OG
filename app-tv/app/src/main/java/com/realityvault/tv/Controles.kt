package com.realityvault.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

/* ======================================================================
   Lo que se ve encima del video. Todo toma el color del título que estás viendo.
   La línea de tiempo y los botones van juntos abajo; audio y subtítulos se abren a un costado
   y los capítulos desde abajo, con el video siempre andando atrás.
   ====================================================================== */

/** Un botón de la barra. */
class Control(val nombre: String, val icono: ImageVector, val ok: () -> Unit)
/** Una opción de audio o de subtítulos; [puesta]: es la que se está usando. */
class Opcion(val nombre: String, val puesta: Boolean, val ok: () -> Unit)

/** [zona]: 0 = línea de tiempo, 1 = botones, 2 = audio y subtítulos, 3 = capítulos. [jump]: segundos del salto que se está haciendo. */
@Composable
fun PlayerChrome(t: Title, line: String, posMs: Long, durMs: Long, paused: Boolean, bar: Boolean, zona: Int, botones: List<Control>, at: Int, listas: List<Pair<String, List<Opcion>>>, li: Int, eps: Estante?, epCol: Int, jump: Int, desc: String) {
    val v by animateFloatAsState(if (bar && zona < 2) 1f else 0f, Pagina, label = "v")
    val pn by animateFloatAsState(if (zona == 2) 1f else 0f, Pagina, label = "pn")
    val ep by animateFloatAsState(if (zona == 3) 1f else 0f, Pagina, label = "ep")
    val pz by animateFloatAsState(if (paused && zona < 2) 1f else 0f, tween(420), label = "pz")
    val linea by animateFloatAsState(if (zona == 0) 1f else 0f, Toque, label = "linea")
    var lastJump by remember { mutableIntStateOf(0) }; if (jump != 0) lastJump = jump
    val jp by animateFloatAsState(if (jump != 0) 1f else 0f, Toque, label = "jp")
    val tint = lerp(rememberTint(t.tvBg), Color.Black, .68f)
    Box(Modifier.fillMaxSize().drawBehind {
        fun a(x: Float) = tint.copy(alpha = x)
        if (v > 0f) drawRect(Brush.verticalGradient(.38f to a(0f), .58f to a(.3f), .78f to a(.8f), 1f to a(1f)), alpha = v)
        if (ep > 0f) drawRect(Brush.verticalGradient(.24f to a(0f), .5f to a(.62f), .72f to a(.96f), 1f to a(1f)), alpha = ep)
        if (pn > 0f) drawRect(Brush.horizontalGradient(.42f to a(0f), .58f to a(.55f), .72f to a(.94f), 1f to a(1f)), alpha = pn)
        if (pz > 0f) drawRect(Brush.horizontalGradient(0f to a(.92f), .7f to a(0f)), alpha = pz)
    }) {
        // en pausa: qué estás viendo
        Column(Modifier.align(Alignment.CenterStart).padding(start = PadX, bottom = 92.dp).width(430.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = pz; translationX = (1 - pz) * -24.dp.toPx() }) {
            Logo(t.logo, t.title, 13_000f, 280f, 108f, 38)
            if (line.isNotBlank()) Text(line, style = ts(19, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 15.dp))
            if (desc.isNotBlank()) Text(desc, style = ts(15.5f, color = Color.White).copy(lineHeight = 22.sp), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
        }

        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = PadX, end = PadX, bottom = 27.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = (1 - v) * 34.dp.toPx(); alpha = v }) {
            Column(Modifier.graphicsLayer { alpha = 1 - pz }) {
                Text(t.title, style = ts(23, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (line.isNotBlank()) Text(line, style = ts(15.5f, color = Color.White.copy(alpha = .84f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(clock(posMs), style = ts(15, FontWeight.Bold, Color.White))
                Box(Modifier.weight(1f).padding(horizontal = 15.dp).height(26.dp).drawBehind {
                    val f = if (durMs > 0) (posMs.toFloat() / durMs).coerceIn(0f, 1f) else 0f
                    val h = (4.5f + 1.5f * linea + 4f * jp).dp.toPx(); val y = size.height / 2 - h / 2; val r = CornerRadius(h)
                    drawRoundRect(Color.White, Offset(0f, y), Size(size.width, h), r, alpha = .28f)
                    drawRoundRect(Color.White, Offset(0f, y), Size(size.width * f, h), r)
                    // el punto está solo cuando ◀ ▶ mueven el video
                    if (linea > .01f) drawCircle(Color.White, (8 + 4 * jp).dp.toPx() * linea, Offset(size.width * f, size.height / 2))
                })
                Text(if (durMs > 0) "-" + clock(durMs - posMs) else "", style = ts(15, FontWeight.Bold, Color.White))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.offset(x = (-13).dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) { botones.forEachIndexed { i, b -> BotonBarra(b, zona == 1 && i == at) } }
                Spacer(Modifier.weight(1f))
                if (durMs > 0) Text(L("Termina a las ", "Ends at ") + java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() + durMs - posMs)), style = ts(14.5f, color = Color.White.copy(alpha = .74f)))
            }
        }

        // el salto se cuenta en grande, del lado hacia donde vas
        Text((if (lastJump < 0) "−" else "+") + (if (abs(lastJump) >= 60) "${abs(lastJump) / 60}:%02d".format(abs(lastJump) % 60) else "${abs(lastJump)} s"), style = ts(64, FontWeight.Bold, Color.White), modifier = Modifier.align(if (lastJump < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 90.dp).graphicsLayer { alpha = jp; val z = .8f + .2f * jp; scaleX = z; scaleY = z })

        if (listas.isNotEmpty()) Idiomas(listas, if (zona == 2) li else -1) { pn }
        if (eps != null) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(bottom = 10.dp).height(217.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = ep; translationY = (1 - ep) * 90.dp.toPx() }) { Fila(eps, epCol) { ep } }
    }
}

@Composable
private fun BotonBarra(b: Control, foco: Boolean) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "bb")
    val c = lerp(Color.White.copy(alpha = .9f), Color(0xFF0A0A0A), c1(f))
    Row(Modifier.height(38.dp).drawBehind { if (f > .01f) drawRoundRect(Color.White, cornerRadius = CornerRadius(9.5.dp.toPx()), alpha = c1(f)) }.padding(horizontal = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(b.icono, null, tint = c, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(9.dp))
        Text(b.nombre, style = ts(15.5f, FontWeight.Bold, c), maxLines = 1)
    }
}

private const val RENGLON = 46f
private const val TITULO = 34f

/** Audio y subtítulos, a la derecha. El cambio se ve en el acto, sin cerrar nada. [li]: el elegido con el control, contando todo de corrido. */
@Composable
private fun BoxScope.Idiomas(listas: List<Pair<String, List<Opcion>>>, li: Int, pn: () -> Float) {
    // a qué altura queda cada renglón, con los títulos de por medio
    val ys = remember(listas.map { it.second.size }) { buildList { var y = 0f; listas.forEachIndexed { i, (_, l) -> y += TITULO + if (i > 0) 26f else 0f; l.forEach { _ -> add(y); y += RENGLON } } } }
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
    val c = lerp(Color.White.copy(alpha = if (o.puesta) 1f else .78f), Color(0xFF0A0A0A), c1(f))
    Row(m.width(274.dp).height(42.dp).drawBehind { if (f > .01f) drawRoundRect(Color.White, cornerRadius = CornerRadius(9.5.dp.toPx()), alpha = c1(f)) }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(o.nombre, style = ts(18.5f, FontWeight.Bold, c), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (o.puesta) Icon(Ic.check, null, tint = c, modifier = Modifier.padding(start = 10.dp).size(19.dp))
    }
}

private fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); val h = s / 3600; return if (h > 0) "%d:%02d:%02d".format(h, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

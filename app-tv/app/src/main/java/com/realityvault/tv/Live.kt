package com.realityvault.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/* ---------------- la guía (pestaña "En vivo" del menú de arriba) ---------------- */

private typealias Cell = Triple<Block, Long, Long>      // programa, desde, hasta

/** Recuerda el canal elegido para volver a la guía parado en el mismo. */
object LiveUi {
    var lastId: String? = null
    /** Las pruebas en la compu la apagan: ahí no se puede decodificar video. */
    var signal = true
}

/** Canales de videos sueltos: la guía los muestra como un solo programa de 24 hs. */
private fun contTitle(ch: LiveChannel, cells: List<Cell>): String {
    if (ch.guideTitle.isNotBlank()) return ch.guideTitle.trim()
    val n = cells.size
    return if (n >= 6 && cells.count { it.third - it.second < 15 * 60_000L }.toDouble() / n >= .7) L("Las mejores performances 24hs", "The best performances 24/7") else ""
}

private class RowData(val ch: LiveChannel, val sc: Sched, val cont: String, val cur: Cell?, val cells: List<Cell>)

@Composable
private fun rowOf(ch: LiveChannel, now: Long): RowData {
    val sc = remember(ch, Store.titles, Store.live) { buildSched(ch, Store.live?.ads ?: emptyList()) }
    val t0 = now - (now % 60_000L)
    val blocks = remember(sc, t0) { blocksBetween(sc, ch, t0 - 3_600_000L, t0 + 4 * 3_600_000L).sortedBy { it.second } }
    val (cur, _) = curOrNext(blocks, now)
    return RowData(ch, sc, contTitle(ch, blocks), cur, blocks.filter { it.third > now })
}

/** Lo que está pasando ahora en un canal. */
class LiveNow(val ch: LiveChannel, val sc: Sched, val art: String, val thumb: String, val prog: String, val next: String, val left: String, val frac: Float?)

@Composable
fun liveNow(ch: LiveChannel, now: Long): LiveNow {
    val r = rowOf(ch, now)
    val c = r.cur; val it0 = c?.first?.item
    val art = it0?.let { Store.byId(it.titleId)?.tvBg?.ifBlank { null } ?: itemThumb(it) }.orEmpty().ifBlank { ch.guideImage }
    val on = c != null && now in c.second until c.third
    fun full(x: LiveItem) = listOf(itemTitle(x).takeIf { it != ch.name }, itemSub(x)).filterNotNull().filter { it.isNotBlank() }.joinToString(", ")
    val nx = r.cells.firstOrNull { c != null && it.second >= c.third - 1000 }?.first?.item
    return LiveNow(ch, r.sc, art, ch.guideImage.ifBlank { it0?.let { itemThumb(it) }.orEmpty() }, r.cont.ifBlank { it0?.let { full(it) }.orEmpty() }, if (r.cont.isBlank()) nx?.let { full(it) }.orEmpty() else "",
        when { c == null -> ""; !on -> L("Empieza a las ${hhmm(c.second)}", "Starts at ${hhmm(c.second)}"); r.cont.isNotBlank() -> L("En vivo", "Live"); else -> L("En vivo, quedan ", "Live, ") + leftTxt(c.third - now) + L("", " left") },
        if (on && r.cont.isBlank()) ((now - c!!.second).toFloat() / (c.third - c.second)) else null)
}

private fun leftTxt(ms: Long): String {
    val m = ((ms + 59_999) / 60_000).coerceAtLeast(1)
    return if (m >= 60) "${m / 60} h %02d min".format(m % 60) else "$m min"
}

/* ---------------- mirando un canal ---------------- */

/** Letra de los subtítulos: de ancho fijo y en negrita, como los closed captions analógicos (EIA-608). */
val CcFont = FontFamily(Font(R.font.cc_mono, FontWeight.Bold))
/** Letra de los subtítulos de DVD de la época (tipo Arial en negrita). */
val CcSans = FontFamily(Font(R.font.cc_sans, FontWeight.Bold))

@Composable
fun LiveWatch(s: Screen.LiveTv, nav: Nav) {
    val chans = liveChannels()
    var chId by remember { mutableStateOf(s.channelId) }
    val ch = chans.firstOrNull { it.id == chId } ?: chans.firstOrNull()
    if (ch == null) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { Text(L("SIN SEÑAL", "NO SIGNAL"), style = TextStyle(fontFamily = CcFont, fontSize = 40.sp, color = Color.White)) }
        return
    }
    LaunchedEffect(ch.id) { LiveUi.lastId = ch.id }
    val sc = remember(ch, Store.titles, Store.live) { buildSched(ch, Store.live?.ads ?: emptyList()) }
    var banner by remember { mutableIntStateOf(0) }
    var showBanner by remember { mutableStateOf(false) }
    LaunchedEffect(banner) { if (banner > 0) { showBanner = true; delay(5000); showBanner = false } }
    val req = remember { FocusRequester() }
    AutoFocus(req)
    fun zap(d: Int) {
        if (chans.size < 2) { banner++; return }
        val k = chans.indexOfFirst { it.id == ch.id }
        chId = chans[(k + d + chans.size) % chans.size].id
    }
    Box(
        Modifier.fillMaxSize().background(Color.Black).focusRequester(req).focusable()
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionUp, Key.ChannelUp, Key.PageUp -> { zap(1); true }
                    Key.DirectionDown, Key.ChannelDown, Key.PageDown -> { zap(-1); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Info -> { banner++; true }
                    // en vivo no se pausa, ni se adelanta ni se atrasa
                    Key.DirectionLeft, Key.DirectionRight, Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause,
                    Key.MediaFastForward, Key.MediaRewind, Key.MediaNext, Key.MediaPrevious, Key.MediaStop -> true
                    else -> false
                }
            }
    ) {
        // key: al cambiar de canal se arma una señal nueva desde cero
        androidx.compose.runtime.key(ch.id) { LiveSignal(ch, sc, CcFont, CcSans, Modifier.fillMaxSize(), onTune = { banner++ }) }
        // cartel de información (al sintonizar, al cambiar de canal o con OK)
        AnimatedVisibility(showBanner, Modifier.align(Alignment.BottomCenter), enter = fadeIn(tween(200)), exit = fadeOut(tween(400))) {
            val now = Clock.now()
            val (cur, inPod) = remember(sc, banner) { curOrNext(blocksBetween(sc, ch, now - 1, now + 4 * 3_600_000L), now) }
            Row(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .9f))))
                .padding(start = 64.dp, end = 64.dp, top = 60.dp, bottom = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.width(150.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${ch.number}", style = ts(44, FontWeight.Bold, Color.White))
                    Text(ch.name.uppercase(), style = ts(12, FontWeight.Bold, C.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.width(28.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.background(Color(0xFFFF3D8B), RoundedCornerShape(99.dp)).padding(horizontal = 10.dp, vertical = 3.dp)) { Text(if (inPod) L("TANDA", "BREAK") else L("EN VIVO", "LIVE"), style = ts(12, FontWeight.Bold, Color.White)) }
                        if (cur != null) Text(if (inPod) L("   A continuación, ${hhmm(cur.second)}", "   Up next, ${hhmm(cur.second)}") else "   ${hhmm(cur.second)} – ${hhmm(cur.third)}", style = ts(14, FontWeight.Bold, C.muted))
                    }
                    if (cur != null) {
                        Text(itemTitle(cur.first.item), style = ts(28, FontWeight.Bold, Color.White), modifier = Modifier.padding(top = 6.dp))
                        Text(itemSub(cur.first.item), style = ts(16, color = C.fg2))
                        val p = if (inPod) 0f else ((now - cur.second).toFloat() / (cur.third - cur.second)).coerceIn(0f, 1f)
                        Box(Modifier.padding(top = 12.dp).fillMaxWidth(.6f).height(4.dp).background(Color.White.copy(alpha = .2f), RoundedCornerShape(9.dp))) {
                            Box(Modifier.fillMaxWidth(p).fillMaxHeight().background(Color.White, RoundedCornerShape(9.dp)))
                        }
                    }
                }
            }
        }
    }
}

package com.realityvault.tv

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C as M3C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as M3Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clipToBounds
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/* ---------------- la guía (pestaña "En vivo" del menú de arriba) ---------------- */

private val Pink = Color(0xFFFF3D8B)
private typealias Cell = Triple<Block, Long, Long>      // programa, desde, hasta

/** Canales de videos sueltos: la guía los muestra como un solo programa de 24 hs. */
private fun contTitle(ch: LiveChannel, cells: List<Cell>): String {
    if (ch.guideTitle.isNotBlank()) return ch.guideTitle.trim()
    val n = cells.size
    return if (n >= 6 && cells.count { it.third - it.second < 15 * 60_000L }.toDouble() / n >= .7) "Las mejores performances 24hs" else ""
}

private class RowData(val ch: LiveChannel, val cont: String, val cur: Cell?, val inPod: Boolean, val next: List<Cell>)

@Composable
private fun rowOf(ch: LiveChannel, now: Long): RowData {
    val sc = remember(ch, Store.titles, Store.live) { buildSched(ch, Store.live?.ads ?: emptyList()) }
    val t0 = now - (now % (30 * 60_000L))
    val blocks = remember(sc, t0) { blocksBetween(sc, ch, now - 3_600_000L, t0 + 8 * 3_600_000L) }
    val (cur, inPod) = curOrNext(blocks, now)
    val after = cur?.second ?: now
    val next = blocks.filter { it.second > after }.sortedBy { it.second }.take(4)
    return RowData(ch, contTitle(ch, blocks), cur, inPod, next)
}

@Composable
fun LiveGuide(nav: Nav, firstReq: FocusRequester) {
    val chans = liveChannels()
    var now by remember { mutableLongStateOf(Clock.now()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = Clock.now() } }
    // canales nuevos o cambios de programación: se consultan al abrir la guía y cada minuto mientras está abierta
    LaunchedEffect(Unit) { while (true) { Store.refreshLive(); delay(60_000) } }
    val bg = Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF2A1430), Color(0xFF141120), Color(0xFF0B0A12)),
        start = androidx.compose.ui.geometry.Offset(0f, 0f), end = androidx.compose.ui.geometry.Offset(1400f, 1600f)))
    if (chans.isEmpty()) {
        Box(bg, contentAlignment = Alignment.Center) {
            Text("Todavía no hay canales. Se crean desde el panel web, en la sección Canales en vivo.", style = ts(20, color = C.muted))
        }
        return
    }
    var note by remember { mutableStateOf("") }
    LaunchedEffect(note) { if (note.isNotBlank()) { delay(3200); note = "" } }
    var sel by remember { mutableStateOf<Pair<String, Long>?>(null) }     // canal + hora de inicio del programa enfocado
    val rows = chans.map { ch -> key(ch.id) { rowOf(ch, now) } }
    val leftW = 190.dp; val nowW = 330.dp; val gap = 10.dp
    Box(bg) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = 96.dp, start = 48.dp, end = 40.dp, bottom = 12.dp)) {
            val panelH = (maxHeight * 0.30f).coerceIn(120.dp, 190.dp)
            val rowH = ((maxHeight - panelH - 60.dp) / minOf(rows.size, 4).toFloat()).coerceIn(68.dp, 104.dp) - 8.dp
            // el programa que se ve arriba: el enfocado (o lo que está al aire en el primer canal)
            val selRow = rows.firstOrNull { it.ch.id == sel?.first } ?: rows.first()
            val cell = (listOfNotNull(selRow.cur) + selRow.next).firstOrNull { it.second == sel?.second } ?: selRow.cur ?: selRow.next.firstOrNull()
            Column {
                if (cell != null) GuideDetail(selRow, cell, now, panelH)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.height(24.dp)) {
                    Spacer(Modifier.width(leftW + gap))
                    Text("AHORA", style = ts(13, FontWeight.Bold, C.muted).copy(letterSpacing = 1.5.sp), modifier = Modifier.width(nowW + gap))
                    Text("MÁS TARDE", style = ts(13, FontWeight.Bold, C.muted).copy(letterSpacing = 1.5.sp))
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 40.dp)) {
                    itemsIndexed(rows, key = { _, r -> r.ch.id }) { i, r ->
                        GuideRowB(r, now, rowH, leftW, nowW, gap, if (i == 0) firstReq else null, sel,
                            onFocusCell = { s -> sel = r.ch.id to s },
                            onPick = { s, live ->
                                if (live) { val target = Screen.LiveTv(r.ch.id); if (Store.session == null) nav.go(Screen.Login(target)) else nav.go(target) }
                                else note = "Se emite a las ${hhmm(s)} · en vivo no se puede adelantar"
                            })
                    }
                }
            }
        }
        AnimatedVisibility(note.isNotBlank(), Modifier.align(Alignment.BottomCenter).padding(bottom = 36.dp), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.background(Color(0xEE1A1520), RoundedCornerShape(99.dp)).padding(horizontal = 24.dp, vertical = 12.dp)) {
                Text(note, style = ts(16, FontWeight.Bold, Color.White))
            }
        }
    }
}

/** Panel de arriba: el programa enfocado, con foto, horario y qué hacer. */
@Composable
private fun GuideDetail(row: RowData, cell: Cell, now: Long, h: androidx.compose.ui.unit.Dp) {
    val (b, s, e) = cell
    val live = now in s until e
    val th = itemThumb(b.item).ifBlank { row.ch.guideImage }
    Row(Modifier.fillMaxWidth().height(h), horizontalArrangement = Arrangement.spacedBy(26.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.fillMaxHeight().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)).background(Color(0xFF1E1A26))) {
            if (th.isNotBlank()) Img(th, Modifier.fillMaxSize())
            Box(Modifier.align(Alignment.TopStart).padding(12.dp).background(if (live) Pink else Color.Black.copy(alpha = .55f), RoundedCornerShape(99.dp)).padding(horizontal = 12.dp, vertical = 5.dp)) {
                Text(if (live) "●  EN VIVO" else "MÁS TARDE", style = ts(12, FontWeight.Bold, Color.White).copy(letterSpacing = 1.2.sp))
            }
            if (live) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(5.dp).background(Color.White.copy(alpha = .22f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(((now - s).toFloat() / (e - s).toFloat()).coerceIn(0f, 1f)).background(Pink))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("CANAL ${row.ch.number} · ${(row.cont.ifBlank { row.ch.name }).uppercase()}", style = ts(13, FontWeight.Bold, C.muted).copy(letterSpacing = 1.4.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(itemTitle(b.item), style = ts(34, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${itemSub(b.item)} · ${hhmm(s)} – ${hhmm(e)}", style = ts(17, color = Color.White.copy(alpha = .8f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (live) "OK para ver en vivo" else "Se emite a las ${hhmm(s)} · en vivo no se puede adelantar", style = ts(15, color = Color.White.copy(alpha = .6f)))
        }
    }
}

@Composable
private fun GuideRowB(
    r: RowData, now: Long, h: androidx.compose.ui.unit.Dp, leftW: androidx.compose.ui.unit.Dp, nowW: androidx.compose.ui.unit.Dp,
    gap: androidx.compose.ui.unit.Dp, req: FocusRequester?, sel: Pair<String, Long>?,
    onFocusCell: (Long) -> Unit, onPick: (Long, Boolean) -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(Modifier.fillMaxWidth().height(h), horizontalArrangement = Arrangement.spacedBy(gap)) {
        // canal: número y nombre
        Box(Modifier.width(leftW).fillMaxHeight().background(Color.White.copy(alpha = .06f), shape), contentAlignment = Alignment.CenterStart) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${r.ch.number}", style = ts(24, FontWeight.Bold, Color.White.copy(alpha = .45f)))
                if (r.ch.logo.isNotBlank()) Img(r.ch.logo, Modifier.width(96.dp).height(34.dp), scale = ContentScale.Fit)
                else Text(r.ch.name.uppercase(), style = ts(15, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        val cur = r.cur
        val isNow = cur != null && now in cur.second until cur.third
        // ahora
        if (cur == null) Focusable({ onPick(now, true) }, Modifier.width(nowW).fillMaxHeight(), shape = shape, scale = 1f, ring = false, requester = req) { f ->
            Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = if (f) .2f else .07f)).then(if (f) Modifier.border(3.dp, Color.White, shape) else Modifier), contentAlignment = Alignment.CenterStart) {
                Text("Sintonizar", style = ts(18, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 20.dp))
            }
        } else GuideCard(cur, now, isNow, r.inPod, Modifier.width(nowW).fillMaxHeight(), shape, req, onFocusCell, onPick, big = true)
        // más tarde
        if (r.cont.isNotBlank() && r.next.isNotEmpty()) {
            val n = r.next[0]
            Focusable({ onPick(n.second, false) }, Modifier.weight(1f).fillMaxHeight(), shape = shape, scale = 1f, ring = false, onFocus = { onFocusCell(n.second) }) { f ->
                Column(Modifier.fillMaxSize().background(Color.White.copy(alpha = if (f) .2f else .07f)).then(if (f) Modifier.border(3.dp, Color.White, shape) else Modifier)
                    .padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
                    Text("SIGUE · 24 HS", style = ts(12, FontWeight.Bold, Color.White.copy(alpha = .55f)).copy(letterSpacing = 1.1.sp))
                    Text(itemTitle(n.first.item), style = ts(19, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(r.next.getOrNull(1)?.let { "Después: " + itemTitle(it.first.item) } ?: "", style = ts(13.5f, color = Color.White.copy(alpha = .55f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            val shown = r.next.take(3)
            shown.forEach { GuideCard(it, now, false, false, Modifier.weight(1f).fillMaxHeight(), shape, null, onFocusCell, onPick, big = false) }
            repeat(3 - shown.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun GuideCard(
    c: Cell, now: Long, live: Boolean, inPod: Boolean, modifier: Modifier, shape: androidx.compose.ui.graphics.Shape, req: FocusRequester?,
    onFocusCell: (Long) -> Unit, onPick: (Long, Boolean) -> Unit, big: Boolean
) {
    val (b, s, e) = c
    Focusable({ onPick(s, live) }, modifier, shape = shape, scale = 1f, ring = false, requester = req, onFocus = { onFocusCell(s) }) { f ->
        val base = if (live) Brush.linearGradient(listOf(Pink.copy(alpha = .30f), Color.White.copy(alpha = .09f))) else Brush.linearGradient(listOf(Color.White.copy(alpha = .07f), Color.White.copy(alpha = .07f)))
        Box(Modifier.fillMaxSize().background(base).then(if (f) Modifier.border(3.dp, Color.White, shape) else Modifier)) {
            Column(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
                val mins = ((e - now) / 60_000L).coerceAtLeast(1)
                Text(if (live) "●  EN VIVO · QUEDAN $mins MIN" else if (inPod && big) "A CONTINUACIÓN · ${hhmm(s)}" else "${hhmm(s)} – ${hhmm(e)}",
                    style = ts(12, FontWeight.Bold, if (live) Color(0xFFFF8FBA) else Color.White.copy(alpha = .55f)).copy(letterSpacing = 1.1.sp), maxLines = 1)
                Text(itemTitle(b.item), style = ts(if (big) 21 else 19, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(itemSub(b.item), style = ts(13.5f, color = Color.White.copy(alpha = .55f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (live) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = .15f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(((now - s).toFloat() / (e - s).toFloat()).coerceIn(0f, 1f)).background(Pink))
            }
        }
    }
}


/* ---------------- mirando un canal ---------------- */

/** Letra de los subtítulos: de ancho fijo y en negrita, como los closed captions analógicos (EIA-608). */
private val CcFont = FontFamily(Font(R.font.cc_mono, FontWeight.Bold))
/** Letra de los subtítulos de DVD de la época (tipo Arial en negrita). */
private val CcSans = FontFamily(Font(R.font.cc_sans, FontWeight.Bold))

@Composable
fun LiveWatch(s: Screen.LiveTv, nav: Nav) {
    val chans = liveChannels()
    var chId by remember { mutableStateOf(s.channelId) }
    val ch = chans.firstOrNull { it.id == chId } ?: chans.firstOrNull()
    if (ch == null) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) { Text("SIN SEÑAL", style = TextStyle(fontFamily = CcFont, fontSize = 40.sp, color = Color.White)) }
        return
    }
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
                        Box(Modifier.background(Color(0xFFFF3D8B), RoundedCornerShape(99.dp)).padding(horizontal = 10.dp, vertical = 3.dp)) { Text(if (inPod) "TANDA" else "EN VIVO", style = ts(12, FontWeight.Bold, Color.White)) }
                        if (cur != null) Text(if (inPod) "   A continuación, ${hhmm(cur.second)}" else "   ${hhmm(cur.second)} – ${hhmm(cur.third)}", style = ts(14, FontWeight.Bold, C.muted))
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

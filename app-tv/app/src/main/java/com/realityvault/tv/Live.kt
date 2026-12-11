package com.realityvault.tv

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.Crossfade
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.lerp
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

private typealias Cell = Triple<Block, Long, Long>      // programa, desde, hasta

/** Colores de los canales, en orden (la paleta de la guía de referencia). */
private val ChColors = listOf(Color(0xFFFE6BDF), Color(0xFF8E0DFF), Color(0xFFA08582), Color(0xFF1845E5), Color(0xFFAAC832), Color(0xFFFD4400))
private val CellBg = Color(0xFF1C1C1C)
private val CellText = Color(0xFFEDEDED)
private val DescGray = Color(0xFF7B7B7B)

/** Recuerda el canal elegido para volver a la guía parado en el mismo. */
object LiveUi { var lastId: String? = null; var back = false }

/** Canales de videos sueltos: la guía los muestra como un solo programa de 24 hs. */
private fun contTitle(ch: LiveChannel, cells: List<Cell>): String {
    if (ch.guideTitle.isNotBlank()) return ch.guideTitle.trim()
    val n = cells.size
    return if (n >= 6 && cells.count { it.third - it.second < 15 * 60_000L }.toDouble() / n >= .7) L("Las mejores performances 24hs", "The best performances 24/7") else ""
}

/** Nombre del canal con la primera palabra en negrita ("vevo pop"). */
private fun chName(n: String) = buildAnnotatedString {
    val i = n.indexOf(' ')
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(if (i < 0) n else n.substring(0, i)) }
    if (i >= 0) append(n.substring(i))
}

private class RowData(val ch: LiveChannel, val sc: Sched, val color: Color, val cont: String, val cur: Cell?, val cells: List<Cell>)

@Composable
private fun rowOf(ch: LiveChannel, color: Color, now: Long): RowData {
    val sc = remember(ch, Store.titles, Store.live) { buildSched(ch, Store.live?.ads ?: emptyList()) }
    val t0 = now - (now % 60_000L)
    val blocks = remember(sc, t0) { blocksBetween(sc, ch, t0 - 3_600_000L, t0 + 4 * 3_600_000L).sortedBy { it.second } }
    val (cur, _) = curOrNext(blocks, now)
    return RowData(ch, sc, color, contTitle(ch, blocks), cur, blocks.filter { it.third > now })
}

@Composable
fun LiveGuide(nav: Nav, firstReq: FocusRequester) {
    val chans = liveChannels()
    var now by remember { mutableLongStateOf(Clock.now()) }
    LaunchedEffect(Unit) { while (true) { delay(15_000); now = Clock.now() } }
    // canales nuevos o cambios de programación: se consultan al abrir la guía y cada minuto mientras está abierta
    LaunchedEffect(Unit) { while (true) { Store.refreshLive(); delay(60_000) } }
    if (chans.isEmpty()) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Text(L("Todavía no hay canales. Se crean desde el panel web, en la sección Canales en vivo.", "No channels yet. They're created in the web panel, under Live channels."), style = ts(20, color = DescGray))
        }
        return
    }
    val rows = chans.mapIndexed { k, ch -> key(ch.id) { rowOf(ch, ChColors[k % ChColors.size], now) } }
    var idx by remember { mutableIntStateOf(rows.indexOfFirst { it.ch.id == LiveUi.lastId }.coerceAtLeast(0)) }
    val i = idx.coerceIn(0, rows.lastIndex)
    val sel = rows[i]
    LaunchedEffect(sel.ch.id) { LiveUi.lastId = sel.ch.id }
    var focused by remember { mutableStateOf(false) }
    // al volver de mirar un canal, el foco vuelve a la guía (no al menú)
    LaunchedEffect(Unit) {
        if (LiveUi.back) { LiveUi.back = false; repeat(6) { if (runCatching { firstReq.requestFocus() }.isSuccess) return@LaunchedEffect; delay(60) } }
    }
    // vista previa en vivo: arranca cuando el foco se queda quieto en un canal
    var previewId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sel.ch.id, focused) { previewId = null; if (focused) { delay(700); previewId = sel.ch.id } }
    val zoom = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    fun tune() {
        if (zoom.isRunning || zoom.value > 0f) return
        val target = Screen.LiveTv(sel.ch.id)
        if (Store.session == null) { nav.go(Screen.Login(target)); return }
        scope.launch { zoom.animateTo(1f, tween(520, easing = FastOutSlowInEasing)); LiveUi.back = true; nav.go(target) }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val sw = maxWidth; val sh = maxHeight
        val top = 70.dp; val side = 20.dp; val heroH = 150.dp; val gapH = 7.dp
        val tileW = heroH * (16f / 9f)
        val rowH = 46.dp; val pitch = 52.dp; val leftW = 187.dp; val gap = 6.dp
        val gridTop = top + heroH - 12.dp          // la primera fila queda medio tapada por el panel de arriba
        val p = zoom.value
        // arriba de la lista no queda espacio vacío: la fila enfocada baja hasta su lugar y recién ahí la lista se mueve
        val first by animateFloatAsState(maxOf(i - 3, -1).toFloat(), tween(240, easing = FastOutSlowInEasing), label = "gf")
        Box(
            Modifier.fillMaxSize().padding(top = top).alpha(1f - p)
                .focusRequester(firstReq).onFocusChanged { focused = it.isFocused }.focusable()
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionDown, Key.ChannelDown -> { if (i < rows.lastIndex) idx = i + 1; true }
                        Key.DirectionUp, Key.ChannelUp -> if (i > 0) { idx = i - 1; true } else false   // del primero, al menú
                        Key.DirectionLeft, Key.DirectionRight -> true
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { tune(); true }
                        else -> false
                    }
                }
        )
        Box(Modifier.fillMaxSize().alpha(1f - p)) {
            // filas: la enfocada queda siempre en el mismo lugar y la lista se mueve
            rows.forEachIndexed { k, r ->
                val y = gridTop + pitch * (k - first)
                if (y > gridTop - pitch && y < sh) key(r.ch.id) {
                    GuideLine(r, k == i, now, sw - side - leftW - gap, rowH, leftW, gap, Modifier.offset(x = side, y = y))
                }
            }
            // las filas de arriba se apagan debajo del panel
            Box(Modifier.offset(y = gridTop).fillMaxWidth().height(pitch * 2f).alpha((first + 1f).coerceIn(0f, 1f)).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .94f), Color.Black.copy(alpha = .35f), Color.Transparent))))
            Box(Modifier.fillMaxWidth().height(top + heroH).background(Color.Black))
            // panel de arriba: color del canal, vista previa y qué se está emitiendo
            Row(Modifier.padding(start = side, top = top, end = side).height(heroH)) {
                val col by animateColorAsState(sel.color, tween(240), label = "hc")
                Box(Modifier.width(tileW).fillMaxHeight().background(col)) {
                    Text(chName(sel.ch.name), style = ts(25, color = Color.Black).copy(lineHeight = 26.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 9.dp, top = 6.dp, end = 9.dp))
                }
                Spacer(Modifier.width(gapH + tileW + 16.dp))
                Crossfade(sel.ch.id, Modifier.weight(1f), animationSpec = tween(260), label = "ht") { id ->
                    val r = rows.firstOrNull { it.ch.id == id } ?: sel
                    val c = r.cur
                    val title = if (r.cont.isNotBlank()) r.cont else c?.let { itemTitle(it.first.item) } ?: r.ch.name
                    val desc = if (c == null) L("Sin programación", "No schedule") else if (r.cont.isNotBlank()) itemTitle(c.first.item) + " · " + itemSub(c.first.item)
                        else itemSub(c.first.item) + "\n" + (if (now in c.second until c.third) L("Ahora hasta las ${hhmm(c.third)}", "Now until ${hhmm(c.third)}") else L("A las ${hhmm(c.second)}", "At ${hhmm(c.second)}"))
                    Column(Modifier.fillMaxWidth().padding(top = 2.dp)) {
                        Text(title, style = ts(25, color = Color.White).copy(lineHeight = 26.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(desc, style = ts(25, color = DescGray).copy(lineHeight = 26.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        // vista previa (aparte, para poder agrandarla a pantalla completa al elegir el canal)
        val px = side + tileW + gapH
        Box(
            Modifier.offset(x = lerp(px, 0.dp, p), y = lerp(top, 0.dp, p)).size(lerp(tileW, sw, p), lerp(heroH, sh, p))
                .background(Color(0xFF0E0E0E)).clipToBounds()
        ) {
            val th = sel.cur?.let { itemThumb(it.first.item) }.orEmpty().ifBlank { sel.ch.guideImage }
            // la foto queda arriba hasta que la señal muestra su primer cuadro
            var shown by remember(sel.ch.id, previewId) { mutableStateOf(false) }
            if (previewId == sel.ch.id) key(sel.ch.id) { LiveSignal(sel.ch, sel.sc, CcFont, CcSans, Modifier.fillMaxSize(), onFirstFrame = { shown = true }, texture = true) }
            val ta by animateFloatAsState(if (shown) 0f else 1f, tween(300), label = "ta")
            if (ta > 0.01f) Box(Modifier.fillMaxSize().alpha(ta).background(Color(0xFF0E0E0E))) { if (th.isNotBlank()) Img(th, Modifier.fillMaxSize()) }
        }
    }
}

private fun epLabel(it: LiveItem): String {
    if (it.titleId.isBlank() || it.season <= 0) return itemSub(it).ifBlank { itemTitle(it) }
    val ep = Store.byId(it.titleId)?.seasons?.firstOrNull { s -> s.number == it.season }?.episodes?.firstOrNull { e -> e.number == it.episode }
    return ep?.title?.takeIf { x -> x.isNotBlank() } ?: "${L("T", "S")}${it.season} · E${it.episode}"
}

/** Una fila de la guía: el canal y sus programas, cada uno tan ancho como lo que dura. */
@Composable
private fun GuideLine(r: RowData, on: Boolean, now: Long, areaW: Dp, rowH: Dp, leftW: Dp, gap: Dp, modifier: Modifier) {
    val chBg by animateColorAsState(if (on) r.color else CellBg, tween(220), label = "cb")
    val bg by animateColorAsState(if (on) Color.White else CellBg, tween(220), label = "pb")
    val fg by animateColorAsState(if (on) Color.Black else CellText, tween(220), label = "pf")
    val txt = ts(13.5f, color = fg)
    Row(modifier.height(rowH)) {
        Box(Modifier.width(leftW).fillMaxHeight().background(chBg), contentAlignment = Alignment.CenterStart) {
            Text(chName(r.ch.name), style = txt, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp))
        }
        Spacer(Modifier.width(gap))
        Box(Modifier.width(areaW + 40.dp).fillMaxHeight()) {
            if (r.cont.isNotBlank() || r.cells.isEmpty()) {
                Box(Modifier.fillMaxSize().background(bg), contentAlignment = Alignment.CenterStart) {
                    Text(r.cont.ifBlank { L("Sin programación", "No schedule") }, style = txt, maxLines = 1, modifier = Modifier.padding(horizontal = 10.dp))
                }
            } else {
                // 2 horas a lo ancho; ningún programa queda más angosto que su nombre corto
                val perMs = areaW.value / (120 * 60_000f)
                val minW = 64f
                val xs = ArrayList<Float>()
                for ((k, c) in r.cells.withIndex()) {
                    val raw = (c.second - now).coerceAtLeast(0) * perMs
                    val x = if (k == 0) 0f else maxOf(raw, xs[k - 1] + if (k == 1) 120f else minW)   // lo que está al aire, siempre legible
                    if (x > areaW.value + 40f) break
                    xs += x
                }
                // canal de una sola serie: en cada programa va el episodio, no el nombre repetido
                val same = r.cells.map { itemTitle(it.first.item) }.distinct().size == 1
                xs.forEachIndexed { k, x ->
                    val c = r.cells[k]
                    val end = xs.getOrNull(k + 1) ?: maxOf(x + minW, (c.third - now) * perMs)
                    Box(Modifier.offset(x = x.dp).width((end - x).dp - gap).fillMaxHeight().background(bg), contentAlignment = Alignment.CenterStart) {
                        Text(if (same) epLabel(c.first.item) else itemTitle(c.first.item), style = txt, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 10.dp))
                    }
                }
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

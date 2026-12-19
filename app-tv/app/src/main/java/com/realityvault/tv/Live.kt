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
import androidx.compose.material3.Icon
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
    // el menú de arriba baja al botón "Ver en vivo" (firstReq); de ahí, a la guía
    val guideReq = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var btnFocused by remember { mutableStateOf(false) }
    // al volver de mirar un canal, el foco vuelve a la guía (no al menú)
    LaunchedEffect(Unit) {
        if (LiveUi.back) { LiveUi.back = false; repeat(6) { if (runCatching { guideReq.requestFocus() }.isSuccess) return@LaunchedEffect; delay(60) } }
    }
    // vista previa en vivo: arranca cuando el foco se queda quieto en un canal
    var previewId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sel.ch.id, focused || btnFocused) { previewId = null; if (focused || btnFocused) { delay(700); previewId = sel.ch.id } }
    val zoom = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = rememberCoroutineScope()
    fun tune() {
        if (zoom.isRunning || zoom.value > 0f) return
        val target = Screen.LiveTv(sel.ch.id)
        if (Store.session == null) { nav.go(Screen.Login(target)); return }
        scope.launch { zoom.animateTo(1f, tween(520, easing = FastOutSlowInEasing)); LiveUi.back = true; nav.go(target) }
    }
    // 90 minutos a lo ancho, desde la media hora en curso
    val axisStart = now - (now % 1_800_000L)
    val axisEnd = axisStart + 90 * 60_000L
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val sw = maxWidth; val sh = maxHeight
        val side = 48.dp; val top = 78.dp
        val pvW = 333.dp; val pvH = 187.dp
        val leftW = 147.dp; val gap = 6.dp; val rowH = 50.dp; val pitch = rowH + gap
        val gridTop = top + pvH + 46.dp
        val areaW = sw - side * 2 - leftW - gap
        val p = zoom.value
        val visible = ((sh - gridTop) / pitch).toInt().coerceAtLeast(1)
        val first by animateFloatAsState(maxOf(i - (visible - 1), 0).toFloat(), tween(240, easing = FastOutSlowInEasing), label = "gf")
        val nowX = areaW * ((now - axisStart).toFloat() / (axisEnd - axisStart))
        // resplandor rosa arriba, como en la web
        Box(Modifier.fillMaxSize().alpha(1f - p).background(Brush.radialGradient(listOf(Color(0x59FF3D8B), Color.Transparent), center = androidx.compose.ui.geometry.Offset(with(LocalDensity.current) { (sw * .75f).toPx() }, 0f), radius = with(LocalDensity.current) { (sw * .6f).toPx() })))
        Box(
            Modifier.fillMaxSize().padding(top = gridTop).alpha(1f - p)
                .focusRequester(guideReq).onFocusChanged { focused = it.isFocused }.focusable()
                .onPreviewKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (e.key) {
                        Key.DirectionDown, Key.ChannelDown -> { if (i < rows.lastIndex) idx = i + 1; true }
                        Key.DirectionUp, Key.ChannelUp -> { if (i > 0) idx = i - 1 else runCatching { firstReq.requestFocus() }; true }   // del primero, al botón
                        Key.DirectionLeft, Key.DirectionRight -> true
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { tune(); true }
                        else -> false
                    }
                }
        )
        Box(Modifier.fillMaxSize().alpha(1f - p)) {
            // horas arriba de la guía
            Box(Modifier.offset(x = side + leftW + gap, y = gridTop - 26.dp).width(areaW).height(20.dp)) {
                for (k in 0..2) Text(hhmm(axisStart + k * 1_800_000L), style = ts(10, color = Color.White.copy(alpha = .6f)), modifier = Modifier.offset(x = areaW * (k / 3f)))
            }
            Box(Modifier.offset(x = side + leftW + gap + nowX - 1.dp, y = gridTop - 4.dp).width(2.dp).height(sh - gridTop).background(Color(0xFFFF3D8B)))
            // filas: la enfocada queda siempre a la vista y la lista se mueve
            Box(Modifier.offset(y = gridTop).fillMaxWidth().height(sh - gridTop).clipToBounds()) {
                rows.forEachIndexed { k, r ->
                    val y = pitch * (k - first)
                    if (y > -pitch && y < sh - gridTop) key(r.ch.id) {
                        GuideLine(r, k == i && focused, now, axisStart, axisEnd, areaW, rowH, leftW, gap, Modifier.offset(x = side, y = y))
                    }
                }
            }
            Box(Modifier.offset(x = side + leftW + gap + nowX, y = gridTop - 28.dp).height(16.dp)) {
                Box(Modifier.offset(x = (-19).dp).background(Color(0xFFFF3D8B), RoundedCornerShape(99.dp)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                    Text(hhmm(now), style = ts(9.5f, FontWeight.Bold, Color.White))
                }
            }
            // qué se está emitiendo en el canal elegido
            Column(Modifier.offset(x = side + pvW + 21.dp, y = top).width(sw - side * 2 - pvW - 21.dp).height(pvH), verticalArrangement = Arrangement.Center) {
            Crossfade(sel.ch.id, animationSpec = tween(220), label = "ht") { id ->
                val r = rows.firstOrNull { it.ch.id == id } ?: sel
                val c = r.cur
                val onAir = c != null && now in c.second until c.third
                val next = r.cells.firstOrNull { c != null && it.second >= c.third }
                Column(Modifier.fillMaxWidth()) {
                    Text(r.ch.name.uppercase() + if (onAir) L(" · AHORA", " · NOW") else "", style = ts(10, FontWeight.Bold, Color.White.copy(alpha = .6f)).copy(letterSpacing = 1.sp), maxLines = 1)
                    Spacer(Modifier.height(6.dp))
                    Text(if (r.cont.isNotBlank()) r.cont else c?.let { itemTitle(it.first.item) } ?: r.ch.name, style = ts(34, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(6.dp))
                    Text(if (c == null) L("Sin programación", "No schedule") else if (r.cont.isNotBlank()) itemTitle(c.first.item) + " · " + itemSub(c.first.item) else itemSub(c.first.item),
                        style = ts(12.5f, color = Color.White.copy(alpha = .82f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (c != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (r.cont.isBlank()) {
                                Box(Modifier.background(Color.White.copy(alpha = .12f), RoundedCornerShape(99.dp)).padding(horizontal = 9.dp, vertical = 4.dp)) {
                                    Text("${hhmm(c.second)} – ${hhmm(c.third)}", style = ts(11, FontWeight.Bold, Color.White))
                                }
                                Spacer(Modifier.width(9.dp))
                            }
                            val rest = if (!onAir) L("Empieza a las ${hhmm(c.second)}", "Starts at ${hhmm(c.second)}")
                                else if (r.cont.isNotBlank()) L("Todo el día", "All day")
                                else L("Quedan ", "") + leftTxt(c.third - now) + L("", " left")
                            Text(rest + if (next != null && r.cont.isBlank()) L(" · Después: ", " · Next: ") + (if (r.cells.map { itemTitle(it.first.item) }.distinct().size == 1) epLabel(next.first.item) else itemTitle(next.first.item)) else "",
                                style = ts(11, color = Color.White.copy(alpha = .6f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Focusable({ tune() }, Modifier.height(38.dp).onPreviewKeyEvent { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionDown) { runCatching { guideReq.requestFocus() }; true } else false }, shape = RoundedCornerShape(99.dp), scale = 1.06f, ring = false, lift = true, requester = firstReq,
                            onFocus = { btnFocused = true }) { f ->
                            LaunchedEffect(f) { btnFocused = f }
                            Row(Modifier.background(if (f) Color.White else Color.White.copy(alpha = .14f)).padding(horizontal = 21.dp).height(38.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Icon(Ic.play, null, tint = if (f) Color.Black else Color.White, modifier = Modifier.size(12.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(L("Ver en vivo", "Watch live"), style = ts(12.5f, FontWeight.Bold, if (f) Color.Black else Color.White))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(L("Como la tele: no se pausa", "Just like TV: no pausing"), style = ts(11, color = Color.White.copy(alpha = .55f)))
                    }
                }
        }
        // vista previa (aparte, para poder agrandarla a pantalla completa al elegir el canal)
        val corner = lerp(12.dp, 0.dp, p)
        Box(
            Modifier.offset(x = lerp(side, 0.dp, p), y = lerp(top, 0.dp, p)).size(lerp(pvW, sw, p), lerp(pvH, sh, p))
                .clip(RoundedCornerShape(corner)).background(Color(0xFF0E0E0E))
        ) {
            val th = sel.cur?.let { itemThumb(it.first.item) }.orEmpty().ifBlank { sel.ch.guideImage }
            // la foto queda arriba hasta que la señal muestra su primer cuadro
            var shown by remember(sel.ch.id, previewId) { mutableStateOf(false) }
            if (previewId == sel.ch.id) key(sel.ch.id) { LiveSignal(sel.ch, sel.sc, CcFont, CcSans, Modifier.fillMaxSize(), onFirstFrame = { shown = true }, texture = true) }
            val ta by animateFloatAsState(if (shown) 0f else 1f, tween(300), label = "ta")
            if (ta > 0.01f) Box(Modifier.fillMaxSize().alpha(ta).background(Color(0xFF0E0E0E))) { if (th.isNotBlank()) Img(th, Modifier.fillMaxSize()) }
            Box(Modifier.fillMaxSize().alpha(1f - p)) {
                Row(Modifier.padding(10.dp).background(Color(0xFFFF3D8B), RoundedCornerShape(99.dp)).padding(horizontal = 8.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(5.dp).background(Color.White, RoundedCornerShape(99.dp)))
                    Spacer(Modifier.width(5.dp))
                    Text(L("EN VIVO", "LIVE"), style = ts(9, FontWeight.Bold, Color.White).copy(letterSpacing = .7.sp))
                }
                Text(L("CANAL ", "CHANNEL ") + sel.ch.number, style = ts(10, FontWeight.Bold, Color.White), modifier = Modifier.align(Alignment.BottomEnd).padding(end = 11.dp, bottom = 12.dp))
                val c = sel.cur
                val pr = if (c != null && sel.cont.isBlank() && now in c.second until c.third) ((now - c.second).toFloat() / (c.third - c.second)).coerceIn(0f, 1f) else if (sel.cont.isNotBlank()) 1f else 0f
                Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .25f))) {
                    Box(Modifier.fillMaxWidth(pr).fillMaxHeight().background(Color(0xFFFF3D8B)))
                }
            }
        }
    }
}

private fun leftTxt(ms: Long): String {
    val m = ((ms + 59_999) / 60_000).coerceAtLeast(1)
    return if (m >= 60) "${m / 60} h %02d min".format(m % 60) else "$m min"
}

private fun epLabel(it: LiveItem): String {
    if (it.titleId.isBlank() || it.season <= 0) return itemSub(it).ifBlank { itemTitle(it) }
    val ep = Store.byId(it.titleId)?.seasons?.firstOrNull { s -> s.number == it.season }?.episodes?.firstOrNull { e -> e.number == it.episode }
    return ep?.title?.takeIf { x -> x.isNotBlank() } ?: "${L("T", "S")}${it.season} · E${it.episode}"
}

/** Una fila de la guía: el canal (con su color) y sus programas, cada uno tan ancho como lo que dura. */
@Composable
private fun GuideLine(r: RowData, on: Boolean, now: Long, axisStart: Long, axisEnd: Long, areaW: Dp, rowH: Dp, leftW: Dp, gap: Dp, modifier: Modifier) {
    val shape = RoundedCornerShape(10.dp)
    Row(modifier.height(rowH)) {
        Row(Modifier.width(leftW).fillMaxHeight().background(r.color, shape).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${r.ch.number}", style = ts(20, FontWeight.Bold, Color.White))
            Spacer(Modifier.width(9.dp))
            Text(r.ch.name, style = ts(10, FontWeight.Bold, Color.White).copy(lineHeight = 11.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(gap))
        Box(Modifier.width(areaW).fillMaxHeight()) {
            @Composable fun cell(x: Dp, w: Dp, title: String, sub: String, air: Boolean) {
                val focus = on && air
                val bg by animateColorAsState(if (focus) Color.White else if (air) Color(0xFF262628) else Color(0xFF161617), tween(200), label = "cb")
                val fg by animateColorAsState(if (focus) Color(0xFF111111) else if (air) Color(0xFFEDEDED) else Color(0xFFBDBDBD), tween(200), label = "cf")
                Column(Modifier.offset(x = x).width(w).fillMaxHeight().clip(shape).background(bg).padding(horizontal = 12.dp), verticalArrangement = Arrangement.Center) {
                    Text(title, style = ts(12, FontWeight.Bold, fg), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (w > 70.dp) Text(sub, style = ts(9.5f, color = fg.copy(alpha = .7f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (r.cont.isNotBlank() || r.cells.isEmpty()) {
                cell(0.dp, areaW, r.cont.ifBlank { L("Sin programación", "No schedule") }, if (r.cells.isEmpty()) "" else L("AHORA · todo el día", "NOW · all day"), r.cells.isNotEmpty())
            } else {
                val span = (axisEnd - axisStart).toFloat()
                // canal de una sola serie: en cada programa va el episodio, no el nombre repetido
                val same = r.cells.map { itemTitle(it.first.item) }.distinct().size == 1
                for (c in r.cells) {
                    if (c.second >= axisEnd) break
                    val a = maxOf(c.second, axisStart); val b = minOf(c.third, axisEnd)
                    val x = areaW * ((a - axisStart) / span)
                    val w = areaW * ((b - a) / span) - gap
                    if (w < 22.dp) continue
                    val air = now in c.second until c.third
                    cell(x, w, if (same) epLabel(c.first.item) else itemTitle(c.first.item),
                        if (air) L("AHORA · quedan ", "NOW · ") + leftTxt(c.third - now) + L("", " left") else hhmm(c.second), air)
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

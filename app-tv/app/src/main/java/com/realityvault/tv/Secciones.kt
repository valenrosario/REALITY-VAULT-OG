package com.realityvault.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ======================================================================
   Mi lista, colecciones, personas, buscar y en vivo.
   ====================================================================== */

/* ---------------- cuadrícula de pósters ---------------- */

@Composable
fun MiListaScreen(nav: Nav) {
    val pub = Store.published(); val l = remember(Store.myList, Store.titles) { Store.myList.mapNotNull { id -> pub.firstOrNull { it.id == id } }.map { poster(it, nav) } }
    Rejilla(nav, "lista", l, true, 158f, vacio = L("Todavía no guardaste nada. Entrá a una serie o película y elegí “Mi lista”.", "Nothing saved yet. Open a series or movie and choose “My List”.")) {
        Text(L("Mi lista", "My List"), style = td(40), modifier = Modifier.padding(start = PadX, top = 92.dp))
    }
}

@Composable
fun ColeccionScreen(id: String, nav: Nav) {
    val c = Store.colls.firstOrNull { it.id == id }; val pub = Store.published()
    val l = remember(c, Store.titles) { c?.items.orEmpty().mapNotNull { i -> pub.firstOrNull { it.id == i } } }
    if (c == null || l.isEmpty()) { Empty(L("Esta colección está vacía.", "This collection is empty.")); return }
    val foto = c.image.ifBlank { l.firstOrNull { it.tvBg.isNotBlank() }?.tvBg.orEmpty() }
    Rejilla(nav, "col-$id", l.map { poster(it, nav) }, false, 316f, foto) {
        Box(Modifier.padding(start = PadX).height(280.dp).width(460.dp), contentAlignment = Alignment.BottomStart) { Column {
            Logo(c.logo, c.name, 17_000f, 330f, 126f, 48)
            if (c.tagline.isNotBlank()) Text(c.tagline, style = ts(16, color = Color.White).copy(lineHeight = 22.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        } }
    }
}

@Composable
fun PersonaScreen(name: String, nav: Nav) {
    val l = remember(name, Store.titles) { Store.published().filter { t -> t.cast.any { it.name.equals(name, true) } } }
    val p = l.firstNotNullOfOrNull { t -> t.cast.firstOrNull { it.name.equals(name, true) && it.photo.isNotBlank() } } ?: CastMember(name, "", "")
    Rejilla(nav, "per-$name", l.map { poster(it, nav) }, false, 226f, tono = l.firstOrNull()?.tvBg.orEmpty()) {
        Row(Modifier.padding(start = PadX, top = 62.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(124.dp)) { CaraDe(p, 40) }
            Column(Modifier.padding(start = 26.dp)) {
                Text(name, style = td(42), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(L(if (l.size == 1) "1 título" else "${l.size} títulos", if (l.size == 1) "1 title" else "${l.size} titles"), style = ts(16, color = Tenue), modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** Pósters en cuadrícula debajo de un encabezado. [conMenu]: es una sección (el menú está arriba). */
@Composable
private fun Rejilla(nav: Nav, clave: String, l: List<Carta>, conMenu: Boolean, y: Float, foto: String = "", tono: String = "", vacio: String = "", cabeza: @Composable () -> Unit) {
    val menu = LocalMenu.current; val viva = LocalViva.current; val mem = nav.memory.focus
    var i by remember { mutableIntStateOf(mem["rej-$clave"]?.toIntOrNull() ?: 0) }; i = i.coerceIn(0, l.lastIndex.coerceAtLeast(0))
    val fila = i / 7; val req = remember { FocusRequester() }; AutoFocus(req, menu.foco)
    LaunchedEffect(fila > 0, viva) { if (viva) menu.oculto = fila > 0 }
    BackHandler(enabled = viva && !menu.abierto && fila > 0) { i = 0; mem["rej-$clave"] = "0" }
    val url = foto.ifBlank { tono.ifBlank { l.getOrNull(i)?.arte.orEmpty() } }
    var u by remember { mutableStateOf(url) }; LaunchedEffect(url) { delay(110); u = url }
    val base by animateColorAsState(rememberTono(u).color(), tween(600), label = "base")
    val sc by animateFloatAsState(if (fila == 0) 0f else y + fila * 184f - 118f, PaginaDp, label = "sc")
    LaunchedEffect(Unit) { Intro.lista = true }
    Box(Modifier.fillMaxSize().drawBehind { drawRect(base) }.focusRequester(req).onKeyEvent { e ->
        if (menu.abierto) return@onKeyEvent menu.tecla(e, nav)
        if (!e.baja) return@onKeyEvent false
        when (e.key) {
            Key.DirectionRight, Key.DirectionLeft, Key.DirectionDown, Key.DirectionUp -> { val d = if (l.isEmpty()) null else pasoCuadricula(i, l.size, 7, e.key)
                if (d != null) { i = d; mem["rej-$clave"] = "$d" } else if (e.key == Key.DirectionUp && conMenu && !e.repite) menu.abrir(nav); true }
            Key.Menu -> { if (conMenu) menu.abrir(nav); conMenu }
            else -> if (e.esOk) { if (!e.repite) l.getOrNull(i)?.ok?.invoke(); true } else false
        }
    }.focusable()) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationY = -sc.dp.toPx() }) {
            if (foto.isNotBlank()) FotoFundida(foto, { base })
            cabeza()
            if (l.isEmpty()) Text(vacio, style = ts(17, color = Color.White).copy(lineHeight = 25.sp), modifier = Modifier.padding(start = PadX, top = (y + 4f).dp).width(520.dp))
            Box(Modifier.offset(PadX, y.dp)) { Cuadricula(l.size, 7, 111.dp, 14.5.dp, 184.dp, fila) { k -> PosterQuieto(l[k], k == i && !menu.abierto, 111.dp, 166.5.dp) } }
        }
    }
}

/* ---------------- buscar ---------------- */

private val TECLAS = "abcdefghijklmnñopqrstuvwxyz1234567890".map { it.toString() }
private const val POR_FILA = 6

@Composable
fun BuscarScreen(nav: Nav) {
    val menu = LocalMenu.current; val viva = LocalViva.current; val mem = nav.memory.focus
    var q by remember { mutableStateOf(mem["esc-q"].orEmpty()) }
    var tec by remember { mutableIntStateOf(0) }                 // las letras y, al final, espacio y borrar
    var ver by remember { mutableStateOf(mem["esc-qv"] == "1") }  // el control está en los resultados
    val pub = Store.published()
    val l = remember(q, Store.titles, Store.top10) { (if (q.isBlank()) Store.top10.mapNotNull { id -> pub.firstOrNull { it.id == id } }.ifEmpty { pub.filter { it.featured }.take(12) } else searchTitles(q, pub).take(40)).map { poster(it, nav) } }
    var i by remember(q) { mutableIntStateOf(mem["esc-qi"]?.toIntOrNull() ?: 0) }; i = i.coerceIn(0, l.lastIndex.coerceAtLeast(0))
    if (l.isEmpty()) ver = false
    fun poner(v: String) { q = v.take(40); mem["esc-q"] = q; mem["esc-qi"] = "0" }
    fun mirar(v: Boolean) { ver = v; mem["esc-qv"] = if (v) "1" else "0" }
    val ultima = (TECLAS.size - 1) / POR_FILA + 1   // el renglón de espacio y borrar
    fun tocar() { when { tec < TECLAS.size -> poner(q + TECLAS[tec]); tec == TECLAS.size -> if (q.isNotBlank() && !q.endsWith(" ")) poner("$q "); else -> poner(q.dropLast(1)) } }
    val req = remember { FocusRequester() }; AutoFocus(req, menu.foco)
    LaunchedEffect(viva) { if (viva) menu.oculto = false }
    BackHandler(enabled = viva && !menu.abierto && (ver || q.isNotBlank())) { if (ver) mirar(false) else poner("") }
    val base by animateColorAsState(rememberTono(l.getOrNull(if (ver) i else 0)?.arte.orEmpty()).color(), tween(700), label = "base")
    val fila = i / 4; val sc by animateFloatAsState(if (fila == 0) 0f else fila * 209f - 24f, PaginaDp, label = "sc")
    Box(Modifier.fillMaxSize().drawBehind { drawRect(base) }.focusRequester(req).onKeyEvent { e ->
        if (menu.abierto) return@onKeyEvent menu.tecla(e, nav)
        if (!e.baja) return@onKeyEvent false
        val ch = e.utf16CodePoint; val r = if (tec < TECLAS.size) tec / POR_FILA else ultima; val k = if (tec < TECLAS.size) tec % POR_FILA else if (tec == TECLAS.size) 0 else 3
        when {
            e.key == Key.Backspace -> poner(q.dropLast(1))
            e.esOk -> if (ver) { if (!e.repite) l.getOrNull(i)?.ok?.invoke() } else tocar()
            ch in 33..0x24F && Character.isLetterOrDigit(ch) -> { poner(q + ch.toChar().lowercase()); mirar(false) }   // teclado de verdad o del celular
            ver -> when (e.key) {
                Key.DirectionRight, Key.DirectionLeft, Key.DirectionDown, Key.DirectionUp -> { val d = pasoCuadricula(i, l.size, 4, e.key); if (d != null) { i = d; mem["esc-qi"] = "$d" } else if (e.key == Key.DirectionLeft) mirar(false) else if (!e.repite) menu.abrir(nav) }
                else -> return@onKeyEvent false
            }
            e.key == Key.DirectionRight -> if (r == ultima) { if (tec == TECLAS.size) tec++ else if (l.isNotEmpty()) mirar(true) } else if (k < POR_FILA - 1 && tec < TECLAS.lastIndex) tec++ else if (l.isNotEmpty()) mirar(true)
            e.key == Key.DirectionLeft -> if (r == ultima) tec = TECLAS.size else if (k > 0) tec--
            e.key == Key.DirectionDown -> if (r < ultima) tec = if (tec + POR_FILA < TECLAS.size) tec + POR_FILA else TECLAS.size + if (k >= 3) 1 else 0
            e.key == Key.DirectionUp -> if (r == ultima) tec = ((ultima - 1) * POR_FILA + k).coerceAtMost(TECLAS.lastIndex) else if (r > 0) tec -= POR_FILA else if (!e.repite) menu.abrir(nav)
            else -> return@onKeyEvent false
        }
        true
    }.focusable()) {
        Column(Modifier.padding(start = PadX, top = 96.dp).width(300.dp)) {
            Text(q.ifBlank { L("¿Qué buscás?", "Search") }, style = td(30, if (q.isBlank()) Color.White.copy(alpha = .45f) else Color.White), maxLines = 1, softWrap = false, overflow = if (q.length > 14) TextOverflow.Clip else TextOverflow.Ellipsis, modifier = Modifier.height(40.dp))
            Box(Modifier.padding(top = 10.dp)) {
                TECLAS.forEachIndexed { j, s -> Tecla(s, j == tec && !ver && !menu.abierto, 45f, Modifier.offset((51 * (j % POR_FILA)).dp, (43 * (j / POR_FILA)).dp)) }
                Tecla(L("espacio", "space"), tec == TECLAS.size && !ver && !menu.abierto, 147f, Modifier.offset(y = (43 * ultima).dp)); Tecla(L("borrar", "delete"), tec == TECLAS.size + 1 && !ver && !menu.abierto, 147f, Modifier.offset(153.dp, (43 * ultima).dp))
            }
        }
        Box(Modifier.padding(start = 392.dp, top = 92.dp).fillMaxSize().drawBehind { }.graphicsLayer { clip = true }) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationY = -sc.dp.toPx() }) {
                Text(if (l.isEmpty()) L("No encontramos nada con “${q.trim()}”.", "Nothing found for “${q.trim()}”.") else if (q.isBlank()) L("Lo más visto", "Most watched") else L("Resultados", "Results"), style = ts(17, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 10.dp, top = 9.dp))
                Box(Modifier.offset(10.dp, 46.dp)) { key(q) { Cuadricula(l.size, 4, 118.dp, 13.dp, 209.dp, fila) { k -> Column {
                    PosterQuieto(l[k], ver && k == i && !menu.abierto, 118.dp, 177.dp)
                    Text(l[k].nombre, style = ts(13, color = Color.White.copy(alpha = if (ver && k == i) 1f else .72f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
                } } } }
            }
        }
    }
}

@Composable
private fun Tecla(s: String, foco: Boolean, w: Float, m: Modifier) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "t")
    Box(m.size(w.dp, 38.dp).drawBehind { drawRoundRect(lerp(Color.White.copy(alpha = .09f), Color.White, c1(f)), cornerRadius = CornerRadius(7.dp.toPx())) }, contentAlignment = Alignment.Center) {
        Text(s, style = ts(if (s.length > 1) 14.5f else 18f, FontWeight.Bold, if (foco) Color(0xFF0A0A0A) else Color.White), maxLines = 1)
    }
}

/* ---------------- en vivo: el canal que elegís ya está sonando de fondo ---------------- */

/** Para los canales que no tienen foto. */
private val ChCols = listOf(Color(0xFF5901D0), Color(0xFFD33E65), Color(0xFF1845E5), Color(0xFF1C8143), Color(0xFFFD4400))

@Composable
fun EnVivoScreen(nav: Nav) {
    val stage = LocalStage.current; val menu = LocalMenu.current; val viva = LocalViva.current
    val chans = liveChannels()
    var now by remember { mutableLongStateOf(Clock.now()) }
    LaunchedEffect(Unit) { Intro.lista = true; while (true) { delay(15_000); now = Clock.now() } }
    LaunchedEffect(Unit) { while (true) { Store.refreshLive(); delay(60_000) } }
    val rows = chans.map { ch -> key(ch.id) { liveNow(ch, now) } }
    var i by remember { mutableIntStateOf(rows.indexOfFirst { it.ch.id == LiveUi.lastId }.coerceAtLeast(0)) }; i = i.coerceIn(0, rows.lastIndex.coerceAtLeast(0))
    val sel = rows.getOrNull(i)
    val req = remember { FocusRequester() }; AutoFocus(req, menu.foco)
    val scope = rememberCoroutineScope(); val full = remember { Animatable(0f) }
    LaunchedEffect(viva) { if (viva) menu.oculto = false }
    LaunchedEffect(sel?.ch?.id) { if (sel != null) { stage.dim = if (sel.art.isBlank()) 1.2f else 0f; if (sel.art.isNotBlank()) stage.art = sel.art; LiveUi.lastId = sel.ch.id } }
    // la señal arranca cuando te quedás quieto en un canal
    var tuned by remember { mutableStateOf<LiveNow?>(null) }
    LaunchedEffect(sel?.ch?.id, viva) { tuned = null; if (viva) { delay(650); if (LiveUi.signal) tuned = sel } }
    val cartas = rows.map { r -> Carta(r.ch.id, r.thumb.ifBlank { r.art }, null, "${r.ch.number}. ${r.ch.name}", r.prog, r.frac, color = if (r.thumb.isBlank() && r.art.isBlank()) ChCols[r.ch.number % ChCols.size] else null) {} }
    StageBackdrop(stage, { full.value }) {
        tuned?.let { r -> key(r.ch.id) {
            var on by remember { mutableStateOf(false) }
            val a by animateFloatAsState(if (on) 1f else 0f, tween(500), label = "sig")
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = a }) { LiveSignal(r.ch, r.sc, CcFont, CcSans, Modifier.fillMaxSize(), onFirstFrame = { on = true; stage.dim = 0f }, texture = true) }
        } }
    }
    Box(Modifier.fillMaxSize().focusRequester(req).onKeyEvent { e ->
        if (menu.abierto) return@onKeyEvent menu.tecla(e, nav)
        if (!e.baja) return@onKeyEvent false
        when {
            e.key == Key.DirectionRight || e.key == Key.ChannelUp -> { if (i < rows.lastIndex) i++; true }
            e.key == Key.DirectionLeft || e.key == Key.ChannelDown -> { if (i > 0) i--; true }
            e.key == Key.DirectionUp || e.key == Key.Menu -> { if (!e.repite) menu.abrir(nav); true }
            e.key == Key.DirectionDown -> true
            e.esOk && sel != null -> {
                val to = Screen.LiveTv(sel.ch.id)
                if (Store.session == null) nav.go(Screen.Login(to)) else if (!full.isRunning && !e.repite) scope.launch { menu.oculto = true; full.animateTo(1f, tween(420, easing = FastOutSlowInEasing)); nav.go(to) }
                true
            }
            else -> false
        }
    }.focusable())
    if (rows.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(L("Todavía no hay canales al aire.", "No channels on air yet."), style = ts(20, color = Color.White)) }
    else Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = 1f - full.value; translationY = full.value * 90.dp.toPx() }) {
        AnimatedContent(sel, Modifier.align(Alignment.BottomStart).padding(start = PadX, bottom = 238.dp), transitionSpec = { fadeIn(tween(300, 60)) togetherWith fadeOut(tween(110)) }, contentAlignment = Alignment.BottomStart, contentKey = { it?.ch?.id }, label = "canal") { r ->
            if (r != null) Column(Modifier.width(470.dp)) {
                Text(r.left, style = ts(13.5f, FontWeight.Bold, Color.White), modifier = Modifier.background(Rosa, RoundedCornerShape(5.dp)).padding(horizontal = 9.dp, vertical = 4.dp))
                Text(r.ch.name, style = td(46), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 13.dp))
                if (r.prog.isNotBlank()) Text(r.prog, style = ts(17, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                if (r.next.isNotBlank()) Text(L("Después: ", "Next: ") + r.next, style = ts(15, color = Tenue), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
        }
        val on by animateFloatAsState(if (menu.abierto) 0f else 1f, Toque, label = "on")
        Box(Modifier.align(Alignment.BottomStart).padding(bottom = 6.dp).fillMaxWidth().height(217.dp)) { Fila(remember(cartas.map { it.id to it.abajo }, now) { Estante("live", L("Canales", "Channels"), Tipo.ANCHA, cartas) }, i) { on } }
    }
}

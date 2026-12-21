package com.realityvault.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ======================================================================
   La interfaz de la tele: menú al costado, inicio, catálogo, ficha y buscador.
   ====================================================================== */

/** Fondo de toda la app. */
val Night = Color(0xFF07080D)
/** Donde empieza el contenido: a la derecha del menú cerrado. */
val SideX = 96.dp
private val CardW = 192.dp
private val CardH = 108.dp
private val CardShape = RoundedCornerShape(6.dp)
private val BtnShape = RoundedCornerShape(5.dp)
private val Dim = Color.White.copy(alpha = .68f)
private val Smooth = CubicBezierEasing(.2f, .8f, .2f, 1f)

/* ---------------- menú del costado ---------------- */

/**
 * El menú del costado. Está cerrado (solo íconos) y no se puede "caer" en él sin querer: se abre únicamente
 * con ◀ cuando ya no hay nada a la izquierda. Con ▶ o Atrás volvés justo a donde estabas ([last]).
 */
class RailCtl {
    var open by mutableStateOf(false)
    var last: FocusRequester? = null
    val req = FocusRequester()
    fun show() { open = true; if (runCatching { req.requestFocus() }.isFailure) open = false }
}

val LocalRail = staticCompositionLocalOf<RailCtl?> { null }

private val IcLive by lazy { strokeIcon("M12 10a2 2 0 1 0 0 4a2 2 0 1 0 0 -4 M7.8 7.8a6 6 0 0 0 0 8.4 M16.2 7.8a6 6 0 0 1 0 8.4 M5 5a10 10 0 0 0 0 14 M19 5a10 10 0 0 1 0 14") }

/** Marco de las pantallas con menú: a la izquierda el menú, y el contenido ocupa toda la pantalla por debajo. */
@Composable
fun MainFrame(nav: Nav, content: @Composable () -> Unit) {
    val rail = remember { RailCtl() }
    val fm = LocalFocusManager.current
    Box(Modifier.fillMaxSize().background(Night)) {
        CompositionLocalProvider(LocalRail provides rail) {
            // el menú se cierra recién cuando el foco ya volvió al contenido
            Box(Modifier.fillMaxSize().onFocusChanged { if (it.hasFocus) rail.open = false }.onKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionLeft) {
                    if (!fm.moveFocus(FocusDirection.Left)) rail.show()
                    true
                } else false
            }) { content() }
        }
        SideRail(nav, rail)
    }
}

@Composable
private fun SideRail(nav: Nav, rail: RailCtl) {
    val items = listOf(
        Triple(Screen.Search, L("Buscar", "Search"), Ic.search),
        Triple(Screen.Home, L("Inicio", "Home"), Ic.home),
        Triple(Screen.Movies, L("Películas", "Movies"), Ic.film),
        Triple(Screen.Series, "Series", Ic.tv),
        Triple(Screen.MyList, L("Mi lista", "My List"), Ic.plus),
        Triple(Screen.Live, L("En vivo", "Live"), IcLive),
    )
    // 0 = perfil; las secciones van de 1 en adelante
    val here = when (nav.top) { Screen.Account -> 0; else -> items.indexOfFirst { it.first == nav.top }.let { if (it < 0) 2 else it + 1 } }
    val reqs = remember { List(items.size + 1) { FocusRequester() } }
    var at by remember { mutableIntStateOf(here) }
    val fm = LocalFocusManager.current
    fun leave() {
        if (rail.last?.let { r -> runCatching { r.requestFocus() }.isSuccess } != true) fm.moveFocus(FocusDirection.Right)
    }
    BackHandler(enabled = rail.open) { leave() }
    val a by animateFloatAsState(if (rail.open) 1f else 0f, tween(220, easing = Smooth), label = "rail")
    val itemW by animateDpAsState(if (rail.open) 195.dp else 39.dp, tween(240, easing = Smooth), label = "railw")

    // abierto: el contenido queda atrás, oscurecido; cerrado: apenas una sombra para que se lean los íconos
    Box(Modifier.fillMaxHeight().width(SideX).background(Brush.horizontalGradient(listOf(Night.copy(alpha = .8f), Color.Transparent))))
    if (a > 0f) Box(Modifier.fillMaxSize().alpha(a).background(Brush.horizontalGradient(0f to Night, .26f to Night, .5f to Night.copy(alpha = .8f), .85f to Color.Transparent)))

    Column(
        Modifier.fillMaxHeight().padding(start = 17.dp, top = 30.dp)
            .onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (e.key) {
                    Key.DirectionUp -> { if (at > 0) reqs[at - 1].requestFocus(); true }
                    Key.DirectionDown -> { if (at < reqs.lastIndex) reqs[at + 1].requestFocus(); true }
                    Key.DirectionRight -> { leave(); true }
                    Key.DirectionLeft -> true
                    else -> false
                }
            }
    ) {
        Box(Modifier.height(43.dp).padding(start = 10.dp)) {
            Row(Modifier.alpha(1f - a)) {
                Text("R", style = ts(16.5f, FontWeight.Bold, Color.White)); Text("V", style = ts(16.5f, FontWeight.Bold, C.accent))
            }
            if (a > 0f) Box(Modifier.alpha(a)) {
                if (Store.siteLogo.isNotBlank()) Img(Store.siteLogo, Modifier.height(20.dp).width(150.dp), scale = ContentScale.Fit, alignment = Alignment.CenterStart)
                else LocalLogo(Modifier.height(20.dp).width(150.dp))
            }
        }
        @Composable
        fun line(i: Int, label: String, onClick: () -> Unit, icon: @Composable (Color) -> Unit) {
            Box(Modifier.padding(bottom = 6.dp).focusProperties { canFocus = rail.open }) {
                Focusable(
                    onClick, Modifier.width(itemW).height(39.dp).then(if (i == here) Modifier.focusRequesterOf(rail.req) else Modifier),
                    shape = CardShape, scale = 1f, ring = false, requester = reqs[i], onFocus = { at = i }
                ) { f ->
                    val fg = if (f) Night else if (i == here) Color.White else Color.White.copy(alpha = .62f)
                    Row(Modifier.fillMaxSize().background(if (f) Color.White else Color.Transparent), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(39.dp), contentAlignment = Alignment.Center) { icon(fg) }
                        if (a > 0f) Text(label, style = ts(14.5f, FontWeight.Bold, fg), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 5.dp).alpha(a))
                    }
                }
            }
        }
        line(0, Store.profile?.name ?: L("Perfil", "Profile"), { if (Store.session == null) nav.section(Screen.Account) else PfUi.open = "pick" }) {
            ProfileAvatar(Store.profile, 23.dp, Modifier.clip(CircleShape))
        }
        items.forEachIndexed { k, (scr, label, ic) ->
            line(k + 1, label, {
                if (nav.top == scr) leave()
                else {
                    // al elegir una sección del menú se empieza de arriba, no donde habías quedado
                    val m = nav.memory
                    if (scr == Screen.Home) { m.focus.remove("home"); m.lists.remove("home") }
                    rail.last = null
                    nav.section(scr)
                }
            }) { c -> Icon(ic, null, tint = c, modifier = Modifier.size(18.dp)) }
        }
    }
}


/** Un segundo nombre para pedirle el foco al mismo elemento. */
private fun Modifier.focusRequesterOf(r: FocusRequester) = this.focusRequester(r)

/** Si una pantalla no tiene nada para elegir, el control queda en el menú. */
@Composable
fun FocusRail() {
    val rail = LocalRail.current ?: return
    LaunchedEffect(Unit) { delay(80); rail.show() }
}

/* ---------------- piezas ---------------- */

/** "2003, 5 temporadas, Reality" */
fun metaPlain(t: Title): String = listOfNotNull(
    t.year.takeIf { it.isNotBlank() }?.let { if (t.yearEnd.isNotBlank()) "$it – ${t.yearEnd}" else it },
    if (t.isSerie) t.seasons.size.takeIf { it > 0 }?.let { n -> L("$n temporada", "$n season") + if (n == 1) "" else "s" } else t.duration.ifBlank { null },
    t.genres.take(2).joinToString(", ").ifBlank { null }
).joinToString(", ")

@Composable
fun MetaRow(t: Title) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (t.rating.isNotBlank()) {
            Box(Modifier.border(1.dp, Color.White.copy(alpha = .55f), RoundedCornerShape(3.dp)).padding(horizontal = 4.dp)) { Text(t.rating, style = ts(10, FontWeight.Bold, Color.White)) }
            Spacer(Modifier.width(8.dp))
        }
        Text(metaPlain(t), style = ts(13.5f, color = Dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Botón: gris translúcido, blanco cuando está elegido. Sin texto es redondo. */
@Composable
fun Btn(text: String?, icon: ImageVector? = null, req: FocusRequester? = null, onFocus: (() -> Unit)? = null, content: (@Composable (Boolean) -> Unit)? = null, onClick: () -> Unit) {
    val sh = if (text == null) CircleShape else BtnShape
    Focusable(onClick, if (text == null) Modifier.size(40.dp) else Modifier.height(40.dp), shape = sh, scale = 1.05f, ring = false, requester = req, onFocus = onFocus) { f ->
        val fg = if (f) Night else Color.White
        Row(
            Modifier.height(40.dp).then(if (text == null) Modifier.width(40.dp) else Modifier).background(if (f) Color.White else Color.White.copy(alpha = .17f)).padding(horizontal = if (text == null) 0.dp else 19.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
        ) {
            if (content != null) content(f)
            else if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(if (text == null) 18.dp else 13.dp))
            if (text != null) { if (icon != null) Spacer(Modifier.width(9.dp)); Text(text, style = ts(14, FontWeight.Bold, fg), maxLines = 1) }
        }
    }
}

/** Botón de Mi lista. */
@Composable
fun ListBtn(t: Title, nav: Nav, onFocus: (() -> Unit)? = null) {
    val scope = rememberCoroutineScope()
    Btn(null, if (t.id in Store.myList) Ic.check else Ic.plus, onFocus = onFocus) {
        if (Store.session == null) nav.go(Screen.Login()) else scope.launch { Store.toggleList(t.id) }
    }
}

/** Texto y acción del botón principal de un título. */
class MainAction(val label: String, val play: Boolean, val run: () -> Unit)

fun mainAction(t: Title, nav: Nav, onNothing: () -> Unit): MainAction {
    val tg = Store.playTarget(t)
    return when {
        t.isSoon -> MainAction(L("Próximamente", "Coming soon") + if (t.releaseDate.isNotBlank()) ", ${t.releaseDate}" else "", false, onNothing)
        tg != null -> MainAction(tg.label, true) { nav.play(t, tg.url, tg.season, tg.episode) }
        else -> MainAction(L("No disponible por ahora", "Not available right now"), false, onNothing)
    }
}

@Composable
private fun SecTitle(text: String) = Text(text, style = ts(16, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = SideX))

/** Lo que se ve de un capítulo o película, de 0 a 1 (null si no lo empezaste). */
private fun seenFrac(t: Title, season: Int?, episode: Int?): Float? {
    val p = Store.getPos(t.id, season, episode) ?: return null
    return if (p.second > 0) (p.first.toFloat() / p.second).coerceIn(0f, 1f) else null
}

@Composable
fun SeenBar(frac: Float, modifier: Modifier = Modifier) {
    Box(modifier.height(3.dp).background(Color.White.copy(alpha = .32f), RoundedCornerShape(2.dp))) {
        Box(Modifier.fillMaxWidth(frac.coerceIn(.02f, 1f)).fillMaxHeight().background(Color.White, RoundedCornerShape(2.dp)))
    }
}

/** Tarjeta que se elige con el control: se agranda apenas y lleva un borde blanco. */
@Composable
fun Tile(onClick: () -> Unit, modifier: Modifier, req: FocusRequester? = null, scale: Float = 1.07f, onFocus: (() -> Unit)? = null, content: @Composable BoxScope.(Boolean) -> Unit) {
    Focusable(onClick, modifier, shape = CardShape, scale = scale, ring = false, requester = req, onFocus = onFocus) { f ->
        Box(Modifier.fillMaxSize().background(Color(0xFF16181F))) {
            content(f)
            if (f) Box(Modifier.fillMaxSize().border(3.dp, Color.White, CardShape))
        }
    }
}

/** Lo de adentro de una tarjeta horizontal: la miniatura del título, tal cual (sin logo ni nada encima). */
@Composable
fun BoxScope.WideArt(t: Title, focused: Boolean, label: String? = null, frac: Float? = null) {
    if (t.wide.isNotBlank()) Img(t.wide, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
    PreviewOverlay(t, focused)
    if (frac != null) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(alpha = .72f))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 11.dp, end = 11.dp, bottom = 9.dp).fillMaxWidth()) {
            if (label != null) Text(label, style = ts(11, FontWeight.Bold, Color.White))
            SeenBar(frac, Modifier.padding(top = 5.dp).fillMaxWidth())
        }
    }
    if (t.isSoon) Text(
        L("Próximamente", "Coming soon"), style = ts(9.5f, FontWeight.Bold, Color.White),
        modifier = Modifier.align(Alignment.TopStart).padding(8.dp).background(Color.Black.copy(alpha = .7f), RoundedCornerShape(3.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

/* ---------------- inicio ---------------- */

class RowSpec(val key: String, val title: String, val kind: String, val titles: List<Title>, val feat: List<Pair<Title, FeatItem>> = emptyList(), val coll: Coll? = null, val colls: List<Coll> = emptyList())

fun homeRows(): List<RowSpec> {
    val pub = Store.published()
    val rows = mutableListOf<RowSpec>()
    val cont = Store.progress.mapNotNull { p -> Store.byId(p.titleId)?.takeIf { it.status != "borrador" } }
    if (cont.isNotEmpty()) rows += RowSpec("cont", L("Seguir viendo", "Continue Watching"), "cont", cont)
    val colls = Store.colls.map { c -> c to c.items.mapNotNull { i -> pub.firstOrNull { it.id == i } } }.filter { it.second.isNotEmpty() }
    val tiles = colls.filter { !it.first.full }.map { it.first }
    val collRow = tiles.takeIf { it.isNotEmpty() }?.let { RowSpec("colls", L("Colecciones", "Collections"), "colls", emptyList(), colls = it) }
    if (collRow != null && tiles.size > 2) rows += collRow
    val top = Store.top10.mapNotNull { id -> pub.firstOrNull { it.id == id } }.take(10)
    if (top.isNotEmpty()) rows += RowSpec("top", L("Top 10 de la semana", "Top 10 this week"), "top", top)
    val rec = Store.recommendedTitles()
    if (rec.size >= 3) rows += RowSpec("rec", if (Store.profiles.size > 1) L("Recomendado para ${Store.profile?.name}", "Recommended for ${Store.profile?.name}") else L("Recomendado para vos", "Recommended for you"), "wide", rec)
    val list = Store.myList.mapNotNull { id -> pub.firstOrNull { it.id == id } }
    if (list.isNotEmpty()) rows += RowSpec("list", L("Mi lista", "My List"), "wide", list)
    if (collRow != null && tiles.size <= 2) rows += collRow   // con una o dos, la fila va más abajo
    val rest = mutableListOf<RowSpec>()
    val series = pub.filter { it.isSerie }; if (series.isNotEmpty()) rest += RowSpec("series", "Series", "wide", series)
    val movies = pub.filter { !it.isSerie }; if (movies.isNotEmpty()) rest += RowSpec("movies", L("Películas", "Movies"), "wide", movies)
    val newest = pub.sortedByDescending { it.createdAt }.take(20)
    if (newest.isNotEmpty()) rest += RowSpec("new", L("Novedades", "New releases"), "wide", newest)
    val feat = pub.filter { it.featured }
    if (feat.isNotEmpty()) rest += RowSpec("feat", L("Destacados", "Featured"), "wide", feat)
    pub.flatMap { t -> t.genres.map { it to t } }.groupBy({ it.first }, { it.second })
        .entries.sortedByDescending { it.value.size }.take(8)
        .forEach { (g, l) -> rest += RowSpec("g-$g", g, "wide", l) }
    // las filas destacadas y las colecciones "de borde a borde" del panel se reparten entre las demás, igual que en la web
    val specials = Store.featRows.mapNotNull { r ->
        val its = r.items.mapNotNull { i -> pub.firstOrNull { it.id == i.titleId }?.let { it to i } }
        if (its.isEmpty()) null else RowSpec("f-" + r.id, r.title, "feat", emptyList(), its)
    } + colls.filter { it.first.full }.map { (c, l) -> RowSpec("c-" + c.id, c.name, "coll", l, coll = c) }
    return rows + mixSpecials(rest, specials)
}

private val HeroH = 375.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(nav: Nav, heroReq: FocusRequester) {
    val all = slides()
    val rows = homeRows()
    val mem = nav.memory
    val listState = mem.list("home")
    var heroIdx by remember { mutableIntStateOf(0) }
    // arriba de todo = el destacado o la primera fila: las dos se ven juntas, sin mover la página
    var heroFocused by remember { mutableStateOf(mem.focus["home"] == null) }
    var firstRow by remember { mutableStateOf(false) }
    val atTop = heroFocused || firstRow
    val density = LocalDensity.current
    val defaultSpec = LocalBringIntoViewSpec.current
    val spec = remember { PivotSpec(with(density) { 84.dp.toPx() }) { heroFocused || firstRow } }
    var touched by remember { mutableIntStateOf(0) }

    LaunchedEffect(heroIdx, touched, all.size, atTop) {
        if (all.size > 1 && atTop) { delay(9000); heroIdx = (heroIdx + 1) % all.size }
    }
    LaunchedEffect(atTop) { if (atTop && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) listState.animateScrollToItem(0) }
    if (mem.focus["home"] == null) AutoFocus(heroReq, Store.loaded)
    val scope = rememberCoroutineScope()
    BackHandler(enabled = !heroFocused && LocalRail.current?.open != true) {
        scope.launch { listState.animateScrollToItem(0); AutoFocusOnce(heroReq) }
    }

    if (!Store.loaded) { Loading(); return }
    if (all.isEmpty() && rows.isEmpty()) { Empty(L("Todavía no hay títulos publicados.", "No titles published yet.")); FocusRail(); return }

    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().onPreviewKeyEvent { touched++; false }, contentPadding = PaddingValues(bottom = 60.dp)) {
            item(key = "hero") {
                if (all.isNotEmpty()) Hero(all, heroIdx % all.size, nav, heroReq, { heroIdx = (heroIdx + 1) % all.size }) { heroFocused = it }
                else Spacer(Modifier.height(40.dp))
            }
            itemsIndexed(rows, key = { _, r -> r.key }) { i, r ->
                Box(Modifier.zIndex(1f).then(if (i == 0) Modifier.onFocusChanged { firstRow = it.hasFocus } else Modifier)) {
                    CompositionLocalProvider(LocalBringIntoViewSpec provides defaultSpec) { HomeRow(r, nav, "home", mem.list("row-" + r.key)) }
                }
            }
        }
    }
}

@Composable
private fun Hero(all: List<Slide>, idx: Int, nav: Nav, req: FocusRequester, next: () -> Unit, onFocus: (Boolean) -> Unit) {
    val slide = all[idx]
    val t = slide.t
    var edge by remember { mutableIntStateOf(0) }
    Box(
        Modifier.fillMaxWidth().height(HeroH).onFocusChanged { onFocus(it.hasFocus) }
            // ▶ en el último botón: pasa al destacado siguiente
            .onPreviewKeyEvent { e ->
                if (e.type == KeyEventType.KeyDown && e.key == Key.DirectionRight && edge == 2) { if (all.size > 1) next(); true } else false
            }
    ) {
        // la imagen sigue un poco por debajo del destacado, detrás de la primera fila
        Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(HeroH + 50.dp)) {
            Crossfade(slide.image, animationSpec = tween(450), label = "hero") { u ->
                Box(Modifier.fillMaxSize()) { if (u.isNotBlank()) Img(u, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, crossfade = false) }
            }
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = .92f), .34f to Night.copy(alpha = .6f), .64f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .48f to Color.Transparent, .98f to Night)))
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = SideX, bottom = 36.dp).width(390.dp)) {
            if (slide.headline.isNotBlank()) Text(slide.headline, style = ts(42, FontWeight.Bold, Color.White).copy(lineHeight = 42.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            else BigMark(t, 300.dp, 120.dp, 50)
            Spacer(Modifier.height(14.dp))
            MetaRow(t)
            if (slide.text.isNotBlank()) Text(slide.text, style = ts(14.5f, color = Color.White).copy(lineHeight = 20.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp).width(360.dp))
            Spacer(Modifier.height(18.dp))
            // un solo botón que cambia de texto: así no se pierde el foco cuando el destacado pasa solo
            val act = mainAction(t, nav) { nav.go(Screen.Detail(t.id)) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Btn(act.label, if (act.play) Ic.play else null, req, onFocus = { edge = 0 }) { act.run() }
                ListBtn(t, nav) { edge = 1 }
                Btn(null, Ic.info, onFocus = { edge = 2 }) { nav.go(Screen.Detail(t.id)) }
            }
        }
        if (all.size > 1) Row(Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 46.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            all.indices.forEach { i ->
                val w by animateDpAsState(if (i == idx) 16.dp else 5.dp, tween(260), label = "dot")
                Box(Modifier.size(w, 5.dp).background(if (i == idx) Color.White else Color.White.copy(alpha = .38f), CircleShape))
            }
        }
    }
}

/** Logo grande del título, o su nombre. */
@Composable
fun BigMark(t: Title, maxW: Dp, maxH: Dp, size: Int) {
    if (t.logo.isNotBlank()) Img(t.logo, Modifier.width(maxW).height(maxH), scale = ContentScale.Fit, alignment = Alignment.BottomStart, crossfade = false)
    else Text(t.title, style = ts(size, FontWeight.Bold, Color.White).copy(lineHeight = size.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Colores lisos para las colecciones que no tienen uno elegido en el panel. */
private val CollCols = listOf(Color(0xFF5901D0), Color(0xFFD33E65), Color(0xFF1963C2), Color(0xFF1C8143), Color(0xFF9F0F19), Color(0xFFC44D29))

@OptIn(ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun HomeRow(r: RowSpec, nav: Nav, screenKey: String, state: LazyListState) {
    val restore = nav.memory.focus[screenKey]
    if (r.kind == "coll") { CollFullRow(r, nav, screenKey, state, restore); return }
    val density = LocalDensity.current
    // la tarjeta elegida queda siempre a la izquierda y la fila corre por debajo; en el Top 10 se deja lugar para su número
    val spec = remember { PivotSpec(with(density) { (if (r.kind == "top") SideX + 72.dp else SideX).toPx() }) { false } }
    // al entrar a una fila se cae en la primera tarjeta que se ve entera, no en la que quedó más cerca de la de arriba
    val entry = remember { FocusRequester() }
    val entryIdx by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.firstOrNull { it.offset >= -2 }?.index ?: 0 } }
    val entryOk by remember { derivedStateOf { state.layoutInfo.visibleItemsInfo.any { it.index == entryIdx } } }

    @Composable
    fun card(i: Int, k: String, m: Modifier, onClick: () -> Unit, content: @Composable BoxScope.(Boolean) -> Unit) {
        val key = "${r.key}/$k"
        val req = remember { FocusRequester() }
        if (key == restore) RestoreFocus(req, key, nav, screenKey)
        Tile(onClick, (if (i == entryIdx) Modifier.focusRequesterOf(entry) else Modifier).then(m), req, onFocus = { nav.memory.focus[screenKey] = key }, content = content)
    }
    Column(Modifier.padding(bottom = 17.dp)) {
        SecTitle(r.title)
        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
            LazyRow(
                state = state, verticalAlignment = Alignment.Bottom,
                modifier = Modifier.focusProperties { enter = { if (entryOk) entry else FocusRequester.Default } },
                contentPadding = PaddingValues(start = SideX, end = 48.dp, top = if (r.kind == "top") 15.dp else 11.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(if (r.kind == "top") 8.dp else 14.dp)
            ) {
                when (r.kind) {
                    "colls" -> itemsIndexed(r.colls, key = { _, c -> c.id }) { i, c ->
                        card(i, c.id, Modifier.size(156.dp, 88.dp), { nav.go(Screen.Collection(c.id)) }) {
                            Box(Modifier.fillMaxSize().background(c.colorArgb?.let { Color(it) } ?: CollCols[i % CollCols.size]).padding(12.dp), contentAlignment = Alignment.Center) {
                                if (c.logo.isNotBlank()) Img(c.logo, Modifier.fillMaxSize(), scale = ContentScale.Fit)
                                else Text(c.name, style = ts(17, FontWeight.Bold, Color.White).copy(lineHeight = 19.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    "feat" -> itemsIndexed(r.feat, key = { i, _ -> "f$i" }) { i, (t, item) ->
                        card(i, "$i", Modifier.size(124.dp, 186.dp), { nav.go(Screen.Detail(t.id)) }) { FeatCard(t, item) }
                    }
                    "top" -> itemsIndexed(r.titles, key = { _, t -> t.id }) { i, t ->
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("${i + 1}", style = ts(116, FontWeight.Bold, Color.White.copy(alpha = .62f)).copy(drawStyle = Stroke(width = with(density) { 2.2.dp.toPx() }), lineHeight = 116.sp, letterSpacing = if (i == 9) (-9).sp else 0.sp), softWrap = false, modifier = Modifier.offset(y = 12.dp).height(116.dp))
                            Box(Modifier.offset(x = (-12).dp)) { card(i, t.id, Modifier.size(112.dp, 168.dp), { nav.go(Screen.Detail(t.id)) }) { PosterArt(t) } }
                        }
                    }
                    else -> itemsIndexed(r.titles, key = { _, t -> t.id }) { i, t ->
                        val p = if (r.kind == "cont") Store.progress.firstOrNull { it.titleId == t.id } else null
                        card(i, t.id, Modifier.size(CardW, CardH), {
                            val tg = Store.playTarget(t)
                            if (p != null && tg != null) nav.play(t, tg.url, tg.season, tg.episode) else nav.go(Screen.Detail(t.id))
                        }) { f -> WideArt(t, f, if (p?.season != null) "${L("T", "S")}${p.season}:E${p.episode}" else null, if (p != null) seenFrac(t, p.season, p.episode) ?: 0f else null) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterArt(t: Title) {
    if (t.poster.isNotBlank()) Img(t.poster, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
}

/* ---------------- grillas: películas, series, mi lista, colecciones ---------------- */

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CardGrid(list: List<Title>, nav: Nav, key: String, gridKey: String = key, focusFirst: Boolean = true) {
    val density = LocalDensity.current
    val restore = nav.memory.focus[key]
    val spec = remember { PivotSpec(with(density) { 134.dp.toPx() }) { false } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(4), state = nav.memory.grid(gridKey), modifier = Modifier.width(SideX + CardW * 4 + 15.dp * 3 + 10.dp),
            contentPadding = PaddingValues(start = SideX, end = 10.dp, top = 12.dp, bottom = 50.dp),
            horizontalArrangement = Arrangement.spacedBy(15.dp), verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            items(list, key = { it.id }) { t ->
                val k = "$key/${t.id}"
                val req = remember { FocusRequester() }
                if (focusFirst && (k == restore || ((restore == null || list.none { "$key/${it.id}" == restore }) && t.id == list.first().id))) AutoFocus(req, k)
                Tile({ nav.go(Screen.Detail(t.id)) }, Modifier.aspectRatio(16f / 9f), req, onFocus = { nav.memory.focus[key] = k }) { f -> WideArt(t, f) }
            }
        }
    }
}

@Composable
fun GridScreen(nav: Nav, kind: String) {
    if (!Store.loaded) { Loading(); return }
    val pub = Store.published()
    var genre by remember(kind) { mutableStateOf("") }
    val base = when (kind) {
        "series" -> pub.filter { it.isSerie }
        "peliculas" -> pub.filter { !it.isSerie }
        else -> Store.myList.mapNotNull { id -> pub.firstOrNull { it.id == id } }
    }
    val genres = if (kind == "milista") emptyList() else base.flatMap { it.genres }.distinct().sorted()
    val list = if (genre.isBlank()) base else base.filter { genre in it.genres }
    val title = when (kind) { "series" -> "Series"; "peliculas" -> L("Películas", "Movies"); else -> L("Mi lista", "My List") }
    Column(Modifier.fillMaxSize().padding(top = 36.dp)) {
        Text(title, style = ts(30, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = SideX))
        if (kind == "milista" && Store.session == null) {
            val req = remember { FocusRequester() }
            Column(Modifier.padding(start = SideX, top = 20.dp)) {
                Text(L("Entrá con tu cuenta para guardar series en tu lista.", "Sign in to save series to your list."), style = ts(15, color = Dim))
                Spacer(Modifier.height(18.dp))
                Btn(L("Entrar", "Sign in"), req = req) { nav.go(Screen.Login()) }
            }
            AutoFocus(req, kind)
            return@Column
        }
        if (genres.size > 1) LazyRow(contentPadding = PaddingValues(start = SideX, end = 48.dp, top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Chip(L("Todo", "All"), genre.isBlank()) { genre = "" } }
            items(genres) { g -> Chip(g, genre == g) { genre = g } }
        }
        if (list.isEmpty()) {
            Text(if (kind == "milista") L("Todavía no agregaste nada. Con el + de cada título lo guardás acá.", "Nothing here yet. Use the + on any title to save it.") else L("No hay títulos.", "No titles."), style = ts(15, color = Dim), modifier = Modifier.padding(start = SideX, top = 18.dp))
            FocusRail()
            return@Column
        }
        CardGrid(list, nav, kind, kind + genre, focusFirst = genre.isBlank())
    }
}

@Composable
fun CollectionScreen(id: String, nav: Nav) {
    if (!Store.loaded) { Loading(); return }
    val pub = Store.published()
    val c = Store.colls.firstOrNull { it.id == id }
    val list = c?.items?.mapNotNull { i -> pub.firstOrNull { it.id == i } } ?: emptyList()
    if (c == null || list.isEmpty()) {
        val req = remember { FocusRequester() }
        Column(Modifier.padding(start = SideX, top = 36.dp)) {
            Text(L("Esta colección no está disponible.", "This collection isn't available."), style = ts(20, FontWeight.Bold, Color.White))
            Spacer(Modifier.height(18.dp))
            Btn(L("Volver", "Back"), req = req) { nav.back() }
        }
        AutoFocus(req, id)
        return
    }
    Box(Modifier.fillMaxSize()) {
        if (c.image.isNotBlank()) Box(Modifier.fillMaxWidth().height(300.dp)) {
            Img(c.image, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = .85f), .6f to Color.Transparent)))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, 1f to Night)))
        }
        Column(Modifier.fillMaxSize().padding(top = 36.dp)) {
            Column(Modifier.padding(start = SideX).width(480.dp)) {
                if (c.logo.isNotBlank()) Img(c.logo, Modifier.width(240.dp).height(62.dp), scale = ContentScale.Fit, alignment = Alignment.CenterStart)
                else Text(c.name, style = ts(30, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (c.tagline.isNotBlank()) Text(c.tagline, style = ts(14, color = Color.White.copy(alpha = .85f)), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
            }
            Spacer(Modifier.height(8.dp))
            CardGrid(list, nav, "coll-$id")
        }
    }
}

@Composable
fun PersonScreen(name: String, nav: Nav) {
    val pub = Store.published()
    val list = pub.filter { t -> t.cast.any { it.name.equals(name, true) } }
    val photo = pub.flatMap { it.cast }.firstOrNull { it.name.equals(name, true) && it.photo.isNotBlank() }?.photo ?: ""
    Column(Modifier.fillMaxSize().padding(top = 36.dp)) {
        Row(Modifier.padding(start = SideX), verticalAlignment = Alignment.CenterVertically) {
            if (photo.isNotBlank()) { Img(photo, Modifier.size(56.dp).clip(CircleShape)); Spacer(Modifier.width(16.dp)) }
            Text(name, style = ts(30, FontWeight.Bold, Color.White))
        }
        Spacer(Modifier.height(8.dp))
        if (list.isEmpty()) FocusRail() else CardGrid(list, nav, "person-$name")
    }
}

/* ---------------- buscar ---------------- */

private const val KEYS = "ABCDEFGHIJKLMNÑOPQRSTUVWXYZ0123456789"

@Composable
fun SearchScreen(nav: Nav) {
    var q by remember { mutableStateOf(nav.memory.focus["searchQ"] ?: "") }
    val req = remember { FocusRequester() }
    fun set(v: String) { q = v.trimStart().take(30); nav.memory.focus["searchQ"] = q }
    val pub = Store.published()
    val res = if (q.isBlank()) emptyList() else searchTitles(q, pub)
    // sin nada escrito se muestra lo más visto, así la pantalla nunca queda vacía
    val shown = if (q.isBlank()) (Store.top10.mapNotNull { id -> pub.firstOrNull { it.id == id } } + pub.sortedByDescending { it.createdAt }).distinctBy { it.id }.take(12) else res
    val restore = nav.memory.focus["search"]?.takeIf { r -> shown.any { it.id == r } }
    if (restore == null) AutoFocus(req)
    Row(Modifier.fillMaxSize().padding(start = SideX, top = 36.dp)) {
        Column(Modifier.width(291.dp)) {
            Row(Modifier.height(46.dp)) {
                Text(q.ifBlank { L("Buscar", "Search") }, style = ts(24, FontWeight.Bold, if (q.isBlank()) Dim else Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            KEYS.chunked(6).forEachIndexed { r, row ->
                Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEachIndexed { i, ch -> KeyBox(ch.toString(), Modifier.width(43.5.dp), if (r == 0 && i == 0) req else null) { nav.memory.focus.remove("search"); set(q + ch) } }
                    if (row.length < 6) {
                        KeyBox(L("Espacio", "Space"), Modifier.weight(1f)) { set("$q ") }
                        KeyBox(L("Borrar", "Delete"), Modifier.weight(1f)) { set(q.dropLast(1)) }
                    }
                }
            }
        }
        Column(Modifier.padding(start = 40.dp).width(460.dp)) {
            Text(if (q.isBlank()) L("Lo más buscado", "Popular searches") else if (res.isEmpty()) L("No encontramos nada con “${q.trim()}”", "Nothing found for “${q.trim()}”") else L("Resultados", "Results"), style = ts(16, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 8.dp, top = 6.dp))
            LazyVerticalGrid(
                columns = GridCells.Fixed(2), contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 50.dp),
                horizontalArrangement = Arrangement.spacedBy(15.dp), verticalArrangement = Arrangement.spacedBy(15.dp)
            ) {
                items(shown, key = { it.id }) { t ->
                    val r = remember { FocusRequester() }
                    if (t.id == restore) AutoFocus(r, t.id)
                    Tile({ nav.go(Screen.Detail(t.id)) }, Modifier.aspectRatio(16f / 9f), r, scale = 1.05f, onFocus = { nav.memory.focus["search"] = t.id }) { f -> WideArt(t, f) }
                }
            }
        }
    }
}

@Composable
private fun KeyBox(label: String, modifier: Modifier, req: FocusRequester? = null, onClick: () -> Unit) {
    Focusable(onClick, modifier.height(43.5.dp), shape = BtnShape, scale = 1f, ring = false, requester = req) { f ->
        Box(Modifier.fillMaxSize().background(if (f) Color.White else Color.White.copy(alpha = .1f)), contentAlignment = Alignment.Center) {
            Text(label, style = ts(if (label.length > 1) 13.5f else 16.5f, FontWeight.Bold, if (f) Night else Color.White), maxLines = 1)
        }
    }
}

/* ---------------- ficha de la serie / película ---------------- */

/** Un extra de la ficha: el tráiler o un video de la película / temporada. */
private class XItem(val title: String, val sub: String, val thumb: String, val run: () -> Unit)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DetailScreen(id: String, nav: Nav) {
    val t = Store.byId(id)
    if (t == null) { Empty(L("Este título ya no está disponible.", "This title is no longer available.")); return }
    LaunchedEffect(id) { Store.trackView(id) }
    val mem = nav.memory.focus
    val scope = rememberCoroutineScope()
    val prog = Store.progress.firstOrNull { it.titleId == id }
    val target = Store.playTarget(t)

    val hasEps = t.isSerie && t.seasons.any { it.episodes.isNotEmpty() }
    val extras = buildList {
        if (mediaFor(t.trailer) != null) add(XItem(L("Tráiler", "Trailer"), "", t.wide) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) })
        t.extras.forEach { x -> add(XItem(x.title.ifBlank { "Extra" }, x.duration, x.thumb.ifBlank { t.bg }) { nav.playExtra(t, x.url) }) }
        t.seasons.forEach { s -> s.extras.forEach { x -> add(XItem(x.title.ifBlank { "Extra" }, listOf(s.name.ifBlank { L("Temporada ${s.number}", "Season ${s.number}") }, x.duration).filter { it.isNotBlank() }.joinToString(", "), x.thumb.ifBlank { t.bg }) { nav.playExtra(t, x.url) }) } }
    }
    val related = remember(id, Store.titles) {
        Store.published().filter { o -> o.id != t.id && o.genres.any { it in t.genres } }.sortedByDescending { o -> o.genres.count { it in t.genres } }.take(14)
    }
    val tabs = buildList {
        if (hasEps) add("eps" to L("Episodios", "Episodes"))
        if (extras.isNotEmpty()) add("ext" to "Extras")
        if (related.isNotEmpty()) add("sim" to L("Parecidos", "More like this"))
        add("det" to L("Detalles", "Details"))
    }
    var tab by remember(id) { mutableStateOf(mem["dtab-$id"]?.takeIf { k -> tabs.any { it.first == k } } ?: tabs.first().first) }
    // zona donde está el control: 0 botones, 1 pestañas, 2 contenido
    var zone by remember(id) { mutableIntStateOf(if (mem["dzone-$id"] == "2" && tab == "eps") 2 else 0) }
    fun at(z: Int) { zone = z; mem["dzone-$id"] = "$z" }

    val playReq = remember { FocusRequester() }
    val tabReqs = remember(tabs.size) { List(tabs.size) { FocusRequester() } }
    val firstReq = remember { FocusRequester() }
    val seaReqs = remember(id) { List(t.seasons.size) { FocusRequester() } }

    // temporada y capítulo: arranca en la primera temporada; al volver del reproductor, en el capítulo que venías mirando
    val back2 = remember(id) { zone == 2 }
    var season by remember(id) {
        mutableIntStateOf((if (back2) t.seasons.indexOfFirst { it.number == prog?.season }.takeIf { it >= 0 } else null)
            ?: mem["season-$id"]?.toIntOrNull()?.takeIf { it in t.seasons.indices } ?: 0)
    }
    val s = t.seasons.getOrNull(season)
    val epReqs = remember(id, season) { List(s?.episodes?.size ?: 0) { FocusRequester() } }
    fun entryOf(se: Season?) = se?.episodes?.indexOfFirst { se.number == (target?.season ?: prog?.season) && it.number == (target?.episode ?: prog?.episode) }?.coerceAtLeast(0) ?: 0
    var epAt by remember(id, season) { mutableIntStateOf(if (back2 && s?.number == prog?.season) s?.episodes?.indexOfFirst { it.number == prog?.episode }?.coerceAtLeast(0) ?: 0 else entryOf(s)) }
    val epList = remember(id, season) { LazyListState((epAt - 1).coerceAtLeast(0)) }
    fun toEp(i: Int) {
        if (epReqs.isEmpty()) return
        scope.launch {
            if (epList.layoutInfo.visibleItemsInfo.none { it.index == i }) epList.scrollToItem((i - 1).coerceAtLeast(0))
            repeat(8) { if (runCatching { epReqs[i].requestFocus() }.isSuccess) return@launch; delay(40) }
        }
    }
    fun toTab() { tabReqs.getOrNull(tabs.indexOfFirst { it.first == tab })?.let { r -> runCatching { r.requestFocus() } } }
    LaunchedEffect(id) { if (zone == 2) toEp(epAt) }
    if (zone != 2 || !back2) AutoFocus(playReq, id)

    // la página sube para dejar lugar a lo que estás mirando
    val shift by animateDpAsState(when { zone == 2 && tab == "eps" -> 405.dp; tab == "eps" || zone == 0 -> 0.dp; tab == "det" -> 290.dp; else -> 150.dp }, tween(320, easing = Smooth), label = "shift")
    fun Modifier.keys(f: (Key) -> Boolean) = onPreviewKeyEvent { e -> e.type == KeyEventType.KeyDown && f(e.key) }

    Box(Modifier.fillMaxSize().background(Night).clipToBounds()) {
        Box(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(1000.dp).graphicsLayer { translationY = -shift.toPx() }) {
            Box(Modifier.fillMaxWidth().height(540.dp)) {
                if (t.tvBg.isNotBlank()) Img(t.tvBg, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = .95f), .38f to Night.copy(alpha = .76f), .72f to Color.Transparent)))
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .46f to Color.Transparent, .97f to Night)))
            }
            // título y botones
            Column(Modifier.padding(start = 72.dp, top = 30.dp).width(430.dp).height(378.dp), verticalArrangement = Arrangement.Bottom) {
                BigMark(t, 330.dp, 135.dp, 60)
                Spacer(Modifier.height(16.dp))
                MetaRow(t)
                if (t.description.isNotBlank()) Text(t.description, style = ts(15, color = Color.White).copy(lineHeight = 21.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp).width(390.dp))
                Spacer(Modifier.height(20.dp))
                Row(
                    Modifier.onFocusChanged { if (it.hasFocus) at(0) }.keys { k -> if (k == Key.DirectionDown) { toTab(); true } else false },
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically
                ) {
                    val act = mainAction(t, nav) {}
                    Btn(act.label, if (act.play) Ic.play else null, playReq) { act.run() }
                    if (!t.isSoon && Store.canRestart(t, target)) Btn(null, Ic.replay) { nav.play(t, target!!.url, target.season, target.episode, restart = true) }
                    ListBtn(t, nav)
                }
                val pos = if (target != null) Store.getPos(t.id, target.season, target.episode)?.takeIf { posResumable(it) } else null
                if (pos != null) Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    SeenBar(pos.first.toFloat() / pos.second, Modifier.width(98.dp))
                    val m = ((pos.second - pos.first + 59) / 60).coerceAtLeast(1)
                    val ep = t.seasons.firstOrNull { it.number == target?.season }?.episodes?.firstOrNull { it.number == target?.episode }?.title.orEmpty()
                    Text(L("Quedan $m min", "$m min left") + (if (ep.isNotBlank()) ", $ep" else ""), style = ts(13, color = Dim), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 11.dp))
                }
            }
            // pestañas
            Row(
                Modifier.offset(y = 438.dp).padding(start = 72.dp).onFocusChanged { if (it.hasFocus) at(1) }
                    .keys { k ->
                        when (k) {
                            Key.DirectionUp -> { playReq.requestFocus(); true }
                            Key.DirectionDown -> { if (tab == "eps") toEp(epAt) else runCatching { firstReq.requestFocus() }; true }
                            else -> false
                        }
                    },
                horizontalArrangement = Arrangement.spacedBy(28.dp)
            ) {
                tabs.forEachIndexed { i, (k, label) ->
                    Focusable({ if (k == "eps") toEp(epAt) else runCatching { firstReq.requestFocus() } }, scale = 1f, ring = false, shape = RoundedCornerShape(0.dp), requester = tabReqs[i], onFocus = { tab = k; mem["dtab-$id"] = k }) { f ->
                        val on = tab == k
                        Column(Modifier.width(IntrinsicSize.Max)) {
                            Text(label, style = ts(16, FontWeight.Bold, if (on) Color.White else Color.White.copy(alpha = .62f)), modifier = Modifier.padding(vertical = 7.dp))
                            Box(Modifier.fillMaxWidth().height(2.5.dp).background(if (f) Color.White else if (on) Color.White.copy(alpha = .45f) else Color.Transparent))
                        }
                    }
                }
            }
            // contenido de la pestaña
            Box(Modifier.offset(y = 490.dp).fillMaxWidth().height(455.dp)) {
                when (tab) {
                    "eps" -> Row(Modifier.padding(start = 72.dp).onFocusChanged { if (it.hasFocus) at(2) }) {
                        LazyColumn(Modifier.width(160.dp).fillMaxHeight(), contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp)) {
                            itemsIndexed(t.seasons) { i, ss ->
                                Box(Modifier.keys { k ->
                                    when (k) {
                                        Key.DirectionUp -> if (i == 0) { toTab(); true } else false
                                        Key.DirectionRight -> { toEp(epAt.coerceIn(0, epReqs.lastIndex.coerceAtLeast(0))); true }
                                        Key.DirectionLeft -> true
                                        Key.DirectionDown -> i == t.seasons.lastIndex
                                        else -> false
                                    }
                                }) {
                                    Focusable({ toEp(epAt) }, Modifier.fillMaxWidth().height(38.dp), shape = CardShape, scale = 1f, ring = false, requester = seaReqs[i], onFocus = { if (season != i) { season = i; mem["season-$id"] = "$i" } }) { f ->
                                        Box(Modifier.fillMaxSize().background(if (f) Color.White else if (i == season) Color.White.copy(alpha = .12f) else Color.Transparent).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                                            Text(ss.name.ifBlank { L("Temporada ${ss.number}", "Season ${ss.number}") }, style = ts(14.5f, FontWeight.Bold, if (f) Night else if (i == season) Color.White else Color.White.copy(alpha = .6f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }
                        val density = LocalDensity.current
                        val spec = remember { PivotSpec(with(density) { 132.dp.toPx() }) { false } }
                        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
                            LazyColumn(Modifier.padding(start = 16.dp, end = 48.dp).fillMaxSize(), state = epList, contentPadding = PaddingValues(top = 0.dp, bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                itemsIndexed(s?.episodes ?: emptyList()) { i, e ->
                                    Box(Modifier.keys { k ->
                                        when (k) {
                                            Key.DirectionUp -> if (i == 0) { toTab(); true } else false
                                            Key.DirectionLeft -> { runCatching { seaReqs[season].requestFocus() }; true }
                                            Key.DirectionRight -> true
                                            else -> false
                                        }
                                    }) { EpisodeRow(t, s!!, e, prog, epReqs[i], { epAt = i }) { if (!t.isSoon && e.ready && !s.soon) nav.play(t, e.url, s.number, e.number) } }
                                }
                            }
                        }
                    }
                    "ext" -> StripRow(::toTab, { at(2) }) {
                        itemsIndexed(extras) { i, x ->
                            Column(Modifier.width(214.dp)) {
                                Tile(x.run, Modifier.fillMaxWidth().aspectRatio(16f / 9f), if (i == 0) firstReq else null, scale = 1.05f) { _ -> if (x.thumb.isNotBlank()) Img(x.thumb, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize()) }
                                Text(x.title, style = ts(14, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
                                if (x.sub.isNotBlank()) Text(x.sub, style = ts(12.5f, color = Dim), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    "sim" -> StripRow(::toTab, { at(2) }) {
                        itemsIndexed(related, key = { _, o -> o.id }) { i, o ->
                            Tile({ nav.go(Screen.Detail(o.id)) }, Modifier.size(CardW, CardH), if (i == 0) firstReq else null) { f -> WideArt(o, f) }
                        }
                    }
                    else -> Column(Modifier.padding(top = 8.dp)) {
                        Column(Modifier.padding(start = 72.dp).width(560.dp)) {
                            if (t.description.isNotBlank()) Text(t.description, style = ts(14.5f, color = Color.White).copy(lineHeight = 21.sp), maxLines = 5, overflow = TextOverflow.Ellipsis)
                            val fm = listOfNotNull("4K".takeIf { t.formats.uhd4k }, "HD".takeIf { t.formats.hd && !t.formats.uhd4k }, "Dolby Vision".takeIf { t.formats.hdr }, "Dolby Atmos".takeIf { t.formats.atmos }, "5.1".takeIf { t.formats.surround51 }).joinToString(", ")
                            Text(listOf(metaPlain(t), fm).filter { it.isNotBlank() }.joinToString("\n"), style = ts(13.5f, color = Dim).copy(lineHeight = 20.sp), modifier = Modifier.padding(top = 10.dp))
                        }
                        if (t.cast.isNotEmpty()) {
                            Text(L("Reparto", "Cast"), style = ts(16, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 72.dp, top = 18.dp))
                            StripRow(::toTab, { at(2) }) {
                                itemsIndexed(t.cast) { i, c -> CastA(c, if (i == 0) firstReq else null) { nav.go(Screen.Person(c.name)) } }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Fila de la ficha: ▲ vuelve a las pestañas y ▼ no se va a ningún lado. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StripRow(up: () -> Unit, onFocus: () -> Unit, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val density = LocalDensity.current
    val spec = remember { PivotSpec(with(density) { 72.dp.toPx() }) { false } }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        LazyRow(
            Modifier.onFocusChanged { if (it.hasFocus) onFocus() }.onPreviewKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) false else when (e.key) { Key.DirectionUp -> { up(); true }; Key.DirectionDown -> true; else -> false }
            },
            contentPadding = PaddingValues(start = 72.dp, end = 48.dp, top = 10.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(15.dp), content = content
        )
    }
}

@Composable
private fun EpisodeRow(t: Title, s: Season, e: Episode, prog: Progress?, req: FocusRequester, onFocus: () -> Unit, onClick: () -> Unit) {
    val pos = Store.getPos(t.id, s.number, e.number)
    val seen = prog?.watched?.let { "${s.number}-${e.number}" in it || "${s.number}:${e.number}" in it } == true && !posResumable(pos)
    val soon = e.soon || s.soon || t.isSoon
    Focusable(onClick, Modifier.fillMaxWidth().height(117.dp), shape = RoundedCornerShape(8.dp), scale = 1f, ring = false, requester = req, onFocus = onFocus) { f ->
        Row(
            Modifier.fillMaxSize().background(if (f) Color.White.copy(alpha = .13f) else Color.Transparent).then(if (f) Modifier.border(3.dp, Color.White, RoundedCornerShape(8.dp)) else Modifier).padding(9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(175.dp).fillMaxHeight().clip(CardShape).background(Color(0xFF16181F))) {
                val img = e.thumb.ifBlank { t.wide }
                if (img.isNotBlank()) Img(img, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
                if (!e.ready || soon) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .45f)))
                val fr = if (seen) 1f else if (posResumable(pos)) pos!!.first.toFloat() / pos.second else null
                if (fr != null) SeenBar(fr, Modifier.align(Alignment.BottomCenter).padding(8.dp).fillMaxWidth())
            }
            Column(Modifier.padding(start = 18.dp).weight(1f)) {
                Text("${e.number}. ${e.title.ifBlank { L("Episodio ${e.number}", "Episode ${e.number}") }}", style = ts(16.5f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val st = listOfNotNull(
                    if (soon) L("Próximamente", "Coming soon") else if (!e.ready) L("Todavía sin video", "No video yet") else null,
                    e.duration.ifBlank { null }, if (seen) L("visto", "watched") else null
                ).joinToString(", ")
                if (st.isNotBlank()) Text(st, style = ts(13, color = Dim), modifier = Modifier.padding(top = 3.dp))
                if (e.description.isNotBlank()) Text(e.description, style = ts(13, color = Color.White.copy(alpha = .92f)).copy(lineHeight = 18.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
            }
        }
    }
}

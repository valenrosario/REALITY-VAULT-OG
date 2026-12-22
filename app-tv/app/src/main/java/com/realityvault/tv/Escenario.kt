package com.realityvault.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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

private val PadX = 48.dp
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
fun StageBackdrop(ctl: StageCtl) {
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
        // el texto se apoya en el color de la propia foto, no en un negro parejo
        Box(Modifier.fillMaxSize().drawBehind {
            drawRect(Brush.horizontalGradient(0f to base.copy(alpha = .95f), .28f to base.copy(alpha = .8f), .46f to base.copy(alpha = .46f), .7f to Color.Transparent))
            drawRect(Brush.verticalGradient(0f to base.copy(alpha = .35f), .2f to Color.Transparent, .5f to Color.Transparent, .8f to base.copy(alpha = .86f), 1f to base))
            if (dim > 0f) drawRect(base.copy(alpha = dim * .82f))
        })
    }
}

/* ---------------- estantes ---------------- */

enum class Kind(val fw: Dp, val fh: Dp, val r: Float, val gap: Dp, val lead: Dp = 0.dp) {
    WIDE(264.dp, 148.5.dp, .69f, 14.dp),
    RANK(136.dp, 204.dp, .76f, 74.dp, 62.dp),
    EP(328.dp, 184.5.dp, .62f, 16.dp),
    CAST(118.dp, 118.dp, .78f, 26.dp)
}

class Shot(
    val id: String, val img: String, val t: Title? = null, val rank: Int = 0, val badge: String = "", val frac: Float? = null,
    val head: String = "", val meta: String = "", val text: String = "", val color: Color? = null, val logo: String = "", val on: Boolean = true, val ok: () -> Unit = {}
)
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
                    Modifier.align(Alignment.BottomStart).padding(start = PadX).size(k.fw + k.lead, k.fh).graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        val d = i - pos.value; val w = k.fw.toPx() * k.r + k.gap.toPx(); val f = lit()
                        translationX = if (d >= 0) d * w + (k.fw.toPx() * (1 - k.r) + k.lead.toPx() * .4f) * minOf(d, 1f) * f else d * w * 1.05f
                        val z = k.r + (1f - k.r) * e(); scaleX = z; scaleY = z
                        translationY = -(1f - f) * k.fh.toPx() * (1f - k.r)   // sin ninguna agrandada, se apoyan bajo el nombre
                        transformOrigin = TransformOrigin(0f, 1f)
                        alpha = if (d < 0) cl(1f + d * .9f) else 1f
                    }
                ) {
                    if (c.rank > 0) Text(
                        "${c.rank}", style = ts(150, FontWeight.Bold, Color.White).copy(lineHeight = 150.sp, letterSpacing = (-10).sp), softWrap = false,
                        modifier = Modifier.align(Alignment.BottomStart).offset(x = (-4).dp, y = 22.dp).wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { alpha = .5f + .5f * e() }
                    )
                    ShotCard(c, k, e, Modifier.align(Alignment.BottomEnd).size(k.fw, k.fh))
                }
            }
        }
    }
}

@Composable
private fun ShotCard(c: Shot, k: Kind, e: () -> Float, m: Modifier) {
    val sh = if (k == Kind.CAST) CircleShape else RoundedCornerShape(CardR)
    Box(
        m.drawWithContent {
            drawContent()
            val f = e()
            if (f > .01f) {   // aro blanco separado de la foto, aparece con el resorte
                val g = 3.5.dp.toPx(); val w = 2.5.dp.toPx(); val r = if (k == Kind.CAST) size.width else CardR.toPx() + g
                drawRoundRect(Color.White.copy(alpha = f), Offset(-g, -g), Size(size.width + 2 * g, size.height + 2 * g), CornerRadius(r, r), Stroke(w))
            }
        }.clip(sh).background(c.color ?: Color.White.copy(alpha = .08f))
    ) {
        if (c.color != null) Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
            if (c.logo.isNotBlank()) Img(c.logo, Modifier.fillMaxSize(), scale = ContentScale.Fit)
            else Text(c.head, style = ts(28, FontWeight.Bold, Color.White).copy(lineHeight = 30.sp), maxLines = 3)
        } else if (c.img.isNotBlank()) Img(c.img, Modifier.fillMaxSize(), crossfade = false)
        else if (k == Kind.CAST) Text(c.head.split(" ").mapNotNull { it.firstOrNull() }.take(2).joinToString(""), style = ts(34, FontWeight.Bold, Color.White), modifier = Modifier.align(Alignment.Center))
        else Placeholder(c.t, Modifier.fillMaxSize())
        // las que no están elegidas quedan un paso atrás
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - e() }.background(Color.Black.copy(alpha = if (c.on) .22f else .5f)))
        if (c.badge.isNotBlank()) Text(c.badge, style = ts(14, FontWeight.Bold, Color.White), modifier = Modifier.align(Alignment.TopStart).padding(9.dp).background(Color.Black.copy(alpha = .62f), RoundedCornerShape(5.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
        if (c.frac != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(5.dp).background(Color.Black.copy(alpha = .45f))) {
            Box(Modifier.fillMaxWidth(c.frac.coerceIn(.02f, 1f)).fillMaxHeight().background(C.accent))
        }
    }
}

/* ---------------- lo que se cuenta del título ---------------- */

@Composable
private fun Marquee(t: Title, line: String, text: Boolean = true, maxLogo: Dp = 104.dp, lines: Int = 2) {
    Column(Modifier.width(450.dp)) {
        BigMark(t, 330.dp, maxLogo, 46)
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (line.isNotBlank()) Text(line, style = ts(14.5f, FontWeight.Bold, C.accent), maxLines = 1, modifier = Modifier.padding(end = 10.dp))
            Text(listOf(t.rating, metaPlain(t)).filter { it.isNotBlank() }.joinToString(", "), style = ts(14.5f, color = Soft), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (text && t.description.isNotBlank()) Text(t.description, style = ts(15.5f, color = Color.White).copy(lineHeight = 22.sp), maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp).width(430.dp))
    }
}

private fun <S> AnimatedContentTransitionScope<S>.swap() = (fadeIn(tween(340, 70, OutX)) + slideInVertically(tween(480, 70, OutX)) { it / 9 }) togetherWith fadeOut(tween(110)) using SizeTransform(clip = false)

/* ---------------- inicio y secciones ---------------- */

private fun Title.shot(nav: Nav, rank: Int = 0) = Shot(id, if (rank > 0) poster.ifBlank { wide } else wide, this, rank, if (isSoon) L("Próximamente", "Coming soon") else "", ok = { nav.go(Screen.Detail(id)) })

private fun shelvesFor(sec: Screen, nav: Nav): List<Shelf> {
    val pub = Store.published()
    if (sec == Screen.Home) {
        val sl = slides()
        val first = if (sl.isEmpty()) emptyList() else listOf(Shelf("hoy", L("Para ver hoy", "Watch today"), Kind.WIDE, sl.map { it.t }.distinctBy { it.id }.map { it.shot(nav) }))
        val rows = homeRows().mapNotNull { r ->
            when (r.kind) {
                "cont" -> Shelf(r.key, r.title, Kind.WIDE, r.titles.map { t ->
                    val p = Store.progress.firstOrNull { it.titleId == t.id }; val tg = Store.playTarget(t); val ps = Store.getPos(t.id, tg?.season, tg?.episode)
                    val left = if (ps != null && ps.second > 0) L("Quedan ${((ps.second - ps.first + 59) / 60).coerceAtLeast(1)} min", "${((ps.second - ps.first + 59) / 60).coerceAtLeast(1)} min left") else ""
                    Shot(t.id, t.wide, t, meta = listOf(if (tg?.season != null) "${L("T", "S")}${tg.season}:E${tg.episode}" else "", left).filter { it.isNotBlank() }.joinToString(", "),
                        frac = if (ps != null && ps.second > 0) ps.first.toFloat() / ps.second else 0f, ok = { if (p != null && tg != null) nav.play(t, tg.url, tg.season, tg.episode) else nav.go(Screen.Detail(t.id)) })
                })
                "top" -> Shelf(r.key, r.title, Kind.RANK, r.titles.mapIndexed { i, t -> t.shot(nav, i + 1) })
                "colls" -> Shelf(r.key, r.title, Kind.WIDE, r.colls.map { c -> Shot(c.id, "", null, head = c.name, text = c.tagline, color = c.colorArgb?.let { Color(it) } ?: Color(0xFF5901D0), logo = c.logo, ok = { nav.go(Screen.Collection(c.id)) }) })
                "feat" -> Shelf(r.key, r.title, Kind.WIDE, r.feat.map { it.first }.distinctBy { it.id }.map { it.shot(nav) })
                else -> Shelf(r.key, r.title, Kind.WIDE, r.titles.distinctBy { it.id }.map { it.shot(nav) })
            }
        }.filter { it.shots.isNotEmpty() }
        return first + rows
    }
    val l = when (sec) { Screen.Series -> pub.filter { it.isSerie }; Screen.Movies -> pub.filter { !it.isSerie }; else -> Store.myList.mapNotNull { id -> pub.firstOrNull { it.id == id } } }
    val name = when (sec) { Screen.Series -> L("Todas las series", "All series"); Screen.Movies -> L("Todas las películas", "All movies"); else -> L("Mi lista", "My List") }
    val gen = l.flatMap { t -> t.genres.map { it to t } }.groupBy({ it.first }, { it.second }).entries.filter { it.value.size >= 3 }.sortedByDescending { it.value.size }
    return (listOf(Shelf("all", name, Kind.WIDE, l.map { it.shot(nav) })) + (if (sec == Screen.MyList) emptyList() else gen.map { (g, x) -> Shelf("g-$g", g, Kind.WIDE, x.map { it.shot(nav) }) })).filter { it.shots.isNotEmpty() }
}

private fun artOf(s: Shot?): String = s?.t?.tvBg.orEmpty()

@Composable
fun EscenarioScreen(sec: Screen, nav: Nav) {
    val stage = LocalStage.current
    val shelves = remember(sec, Store.titles, Store.progress, Store.myList, Store.top10, Store.banners, Store.colls) { shelvesFor(sec, nav) }
    val mem = nav.memory.focus; val mk = "esc-$sec"
    var row by remember(sec) { mutableIntStateOf((mem["$mk-r"]?.toIntOrNull() ?: 0).coerceIn(0, shelves.lastIndex.coerceAtLeast(0))) }
    val col = remember(sec) { mutableStateMapOf<String, Int>().apply { shelves.forEach { s -> mem["$mk-${s.key}"]?.toIntOrNull()?.let { put(s.key, it.coerceIn(0, s.shots.lastIndex)) } } } }
    var menu by remember { mutableStateOf(false) }
    val cur = shelves.getOrNull(row); val shot = cur?.shots?.getOrNull(col[cur.key] ?: 0)
    // los textos esperan a que te quedes quieto; las tarjetas responden en el acto
    var shown by remember(sec) { mutableStateOf(shot) }
    LaunchedEffect(shot?.id, cur?.key) { if (shown !== shot) delay(120); shown = shot }
    LaunchedEffect(shot?.id, menu) { if (!menu) { stage.dim = 0f; artOf(shot).takeIf { it.isNotBlank() }?.let { stage.art = it } } }
    val req = remember { FocusRequester() }
    AutoFocus(req, sec to menu)
    val open by animateFloatAsState(if (menu) 1f else 0f, spring(.9f, 210f), label = "menu")
    val infoUp by animateDpAsState((cur?.h ?: 150.dp) + 18.dp, glide(), label = "up")
    BackHandler(enabled = row > 0 && !menu) { row = 0; cur?.let { }; mem["$mk-r"] = "0" }

    Box(Modifier.fillMaxSize()) {
        Curtain(nav, sec, menu, { open }) { menu = false }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                val p = open
                translationX = p * 330.dp.toPx(); scaleX = 1f - .2f * p; scaleY = 1f - .2f * p
                transformOrigin = TransformOrigin(0f, .5f)
                shape = RoundedCornerShape((30 * p).dp); clip = p > .001f
            }
        ) {
            StageBackdrop(stage)
            Box(
                Modifier.fillMaxSize().focusRequester(req).onKeyEvent { e ->
                    if (e.type != KeyEventType.KeyDown || cur == null || menu) return@onKeyEvent false
                    val c = col[cur.key] ?: 0
                    fun go(i: Int) { col[cur.key] = i; mem["$mk-${cur.key}"] = "$i" }
                    when (e.key) {
                        Key.DirectionRight -> { if (c < cur.shots.lastIndex) go(c + 1); true }
                        Key.DirectionLeft -> { if (c > 0) go(c - 1) else menu = true; true }
                        Key.DirectionDown -> { if (row < shelves.lastIndex) row++; mem["$mk-r"] = "$row"; true }
                        Key.DirectionUp -> { if (row > 0) row--; mem["$mk-r"] = "$row"; true }
                        Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { shot?.ok?.invoke(); true }
                        else -> false
                    }
                }.focusable()
            )
            Box(Modifier.align(Alignment.BottomStart).padding(start = PadX).offset(y = 0.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = -(infoUp + 52.dp).toPx(); alpha = 1f - open }) {
                AnimatedContent(shown, transitionSpec = { swap() }, contentAlignment = Alignment.BottomStart, contentKey = { it?.id }, label = "info") { s ->
                    val t = s?.t
                    if (t != null) Marquee(t, if (s.rank > 0) L("N.º ${s.rank} de la semana", "No. ${s.rank} this week") else s.meta)
                    else if (s != null) Column(Modifier.width(450.dp)) {
                        Text(s.head, style = ts(46, FontWeight.Bold, Color.White).copy(lineHeight = 48.sp))
                        if (s.text.isNotBlank()) Text(s.text, style = ts(15.5f, color = Color.White), modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - open }) { Shelves(shelves, row, col, !menu, 488.dp, peek = 14.dp) }
            if (Store.siteLogo.isNotBlank()) Img(Store.siteLogo, Modifier.padding(start = PadX, top = 30.dp).height(19.dp).width(130.dp), scale = ContentScale.Fit, alignment = Alignment.CenterStart)
        }
    }
}

/* ---------------- menú: la pantalla se corre y quedan las secciones en grande ---------------- */

@Composable
private fun Curtain(nav: Nav, here: Screen, open: Boolean, p: () -> Float, close: () -> Unit) {
    val stage = LocalStage.current
    val items = listOf(Screen.Search to L("Buscar", "Search"), Screen.Home to L("Inicio", "Home"), Screen.Series to "Series", Screen.Movies to L("Películas", "Movies"), Screen.Live to L("En vivo", "Live"), Screen.MyList to L("Mi lista", "My List"), Screen.Account to (Store.profile?.name?.ifBlank { null } ?: L("Cuenta", "Account")))
    var at by remember(here, open) { mutableIntStateOf(items.indexOfFirst { it.first == here }.coerceAtLeast(0)) }
    val req = remember { FocusRequester() }
    if (open) AutoFocus(req, open)
    BackHandler(enabled = open) { close() }
    // la foto de al lado va mostrando la sección que estás por elegir
    LaunchedEffect(at, open) {
        if (!open) return@LaunchedEffect
        val pub = Store.published()
        val t = when (items[at].first) { Screen.Series -> pub.firstOrNull { it.isSerie && it.featured }; Screen.Movies -> pub.firstOrNull { !it.isSerie && it.featured }; Screen.MyList -> Store.myList.firstNotNullOfOrNull { Store.byId(it) }; else -> null }
        if (t != null) stage.art = t.tvBg
    }
    if (!open && p() < .01f) return
    val tint = rememberTint(stage.art); val base by animateColorAsState(lerp(tint, Color.Black, .74f), tween(700), label = "cb")
    Box(
        Modifier.fillMaxSize().drawBehind { drawRect(base) }.focusRequester(req).onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || !open) return@onKeyEvent false
            when (e.key) {
                Key.DirectionDown -> { if (at < items.lastIndex) at++; true }
                Key.DirectionUp -> { if (at > 0) at--; true }
                Key.DirectionRight -> { close(); true }
                Key.DirectionLeft -> true
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { val s = items[at].first; close(); if (s != here) { if (s == Screen.Account) PfUi.open = "pick" else nav.section(s) }; true }
                else -> false
            }
        }.focusable()
    ) {
        Column(Modifier.align(Alignment.CenterStart).padding(start = PadX)) {
            items.forEachIndexed { i, (_, name) ->
                val f by animateFloatAsState(if (i == at) 1f else 0f, glide(), label = "w")
                Box(Modifier.height(56.dp).graphicsLayer { val q = cl(p() * 1.5f - i * .07f); alpha = q * (.42f + .58f * f); translationX = (1 - q) * -60.dp.toPx() + f * 8.dp.toPx(); val z = .74f + .26f * f; scaleX = z; scaleY = z; transformOrigin = TransformOrigin(0f, .5f) }, contentAlignment = Alignment.CenterStart) {
                    Text(name, style = ts(42, FontWeight.Bold, Color.White).copy(letterSpacing = (-.6).sp), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/* ---------------- ficha: la misma foto, sin corte ---------------- */

@Composable
fun FichaScreen(id: String, nav: Nav) {
    val t = Store.byId(id)
    if (t == null) { Empty(L("Este título ya no está disponible.", "This title is no longer available.")); return }
    val stage = LocalStage.current
    LaunchedEffect(id) { stage.art = t.tvBg; Store.trackView(id) }
    val scope = rememberCoroutineScope()
    val mem = nav.memory.focus
    val prog = Store.progress.firstOrNull { it.titleId == id }; val target = Store.playTarget(t)
    val eps = remember(t) { t.seasons.sortedBy { it.number }.flatMap { s -> s.episodes.sortedBy { it.number }.map { s to it } } }
    val shelves = remember(t, prog) {
        buildList {
            if (eps.isNotEmpty()) add(Shelf("eps", L("Episodios", "Episodes"), Kind.EP, eps.map { (s, e) ->
                val pos = Store.getPos(t.id, s.number, e.number); val seen = prog?.watched?.contains("${s.number}-${e.number}") == true && !posResumable(pos)
                val soon = e.soon || s.soon || t.isSoon
                Shot("${s.number}-${e.number}", e.thumb.ifBlank { t.wide }, t, badge = if (soon) L("Próximamente", "Coming soon") else if (!e.ready) L("Todavía sin video", "No video yet") else "",
                    frac = if (seen) 1f else if (posResumable(pos)) pos!!.first.toFloat() / pos.second else null, head = "${e.number}. ${e.title.ifBlank { L("Episodio ${e.number}", "Episode ${e.number}") }}",
                    meta = listOf(L("Temporada ${s.number}", "Season ${s.number}"), e.duration).filter { it.isNotBlank() }.joinToString(", "), text = e.description, on = e.ready && !soon, ok = { if (e.ready && !soon) nav.play(t, e.url, s.number, e.number) })
            }))
            val xs = t.extras + t.seasons.flatMap { it.extras }
            if (xs.isNotEmpty()) add(Shelf("ext", "Extras", Kind.EP, xs.mapIndexed { i, x -> Shot("x$i", x.thumb.ifBlank { t.bg }, t, head = x.title.ifBlank { "Extra" }, meta = x.duration, text = x.description, ok = { nav.playExtra(t, x.url) }) }))
            val sim = Store.published().filter { o -> o.id != t.id && o.genres.any { it in t.genres } }.sortedByDescending { o -> o.genres.count { it in t.genres } }.take(14)
            if (sim.isNotEmpty()) add(Shelf("sim", L("Parecidos", "More like this"), Kind.EP, sim.map { o -> Shot(o.id, o.wide, o, head = o.title, meta = metaPlain(o), text = o.description, ok = { nav.go(Screen.Detail(o.id)) }) }))
            if (t.cast.isNotEmpty()) add(Shelf("cast", L("Reparto", "Cast"), Kind.CAST, t.cast.mapIndexed { i, c -> Shot("c$i", c.photo, null, head = c.name, meta = c.role, ok = { nav.go(Screen.Person(c.name)) }) }))
        }
    }
    // -1 = botones, 0 en adelante = estantes
    var lv by remember(id) { mutableIntStateOf(mem["fi-$id"]?.toIntOrNull() ?: -1) }
    val col = remember(id) { mutableStateMapOf<String, Int>().apply { val i = eps.indexOfFirst { it.first.number == (target?.season ?: prog?.season) && it.second.number == (target?.episode ?: prog?.episode) }; put("eps", i.coerceAtLeast(0)) } }
    var bi by remember(id) { mutableIntStateOf(0) }
    val act = mainAction(t, nav) {}
    val btns = buildList {
        add(Triple(act.label, if (act.play) Ic.play else null) { act.run() })
        if (!t.isSoon && Store.canRestart(t, target)) add(Triple(L("Desde el principio", "Start over"), Ic.replay as ImageVector?) { nav.play(t, target!!.url, target.season, target.episode, restart = true) })
        add(Triple(if (t.id in Store.myList) L("En mi lista", "In my list") else L("Mi lista", "My List"), (if (t.id in Store.myList) Ic.check else Ic.plus) as ImageVector?) { if (Store.session == null) nav.go(Screen.Login()) else { scope.launch { Store.toggleList(t.id) }; Unit } })
        if (mediaFor(t.trailer) != null) add(Triple(L("Tráiler", "Trailer"), null as ImageVector?) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) })
    }
    val req = remember { FocusRequester() }
    AutoFocus(req, id)
    fun lvl(i: Int) { lv = i; mem["fi-$id"] = "$i" }
    BackHandler(enabled = lv >= 0) { lvl(-1) }
    LaunchedEffect(lv >= 0) { stage.dim = if (lv >= 0) .78f else 0f }
    val p by animateFloatAsState(if (lv >= 0) 1f else 0f, spring(.92f, 190f), label = "p")
    val enter = remember(id) { Animatable(0f) }
    LaunchedEffect(id) { enter.animateTo(1f, tween(760, 60, OutX)) }
    val cur = shelves.getOrNull(lv.coerceAtLeast(0)); val shot = cur?.shots?.getOrNull(col[cur.key] ?: 0)
    var shown by remember(id) { mutableStateOf(shot) }
    LaunchedEffect(shot?.id, cur?.key) { delay(90); shown = shot }

    Box(
        Modifier.fillMaxSize().onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
            if (lv < 0) when (e.key) {
                Key.DirectionRight -> { if (bi < btns.lastIndex) bi++; true }
                Key.DirectionLeft -> { if (bi > 0) bi--; true }
                Key.DirectionDown -> { if (shelves.isNotEmpty()) lvl(0); true }
                Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { btns[bi.coerceAtMost(btns.lastIndex)].third(); true }
                else -> false
            } else { val s = shelves[lv]; val c = col[s.key] ?: 0
                when (e.key) {
                    Key.DirectionRight -> { if (c < s.shots.lastIndex) col[s.key] = c + 1; true }
                    Key.DirectionLeft -> { if (c > 0) col[s.key] = c - 1; true }
                    Key.DirectionDown -> { if (lv < shelves.lastIndex) lvl(lv + 1); true }
                    Key.DirectionUp -> { lvl(lv - 1); true }
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> { s.shots[c].ok(); true }
                    else -> false
                }
            }
        }
    ) {
        StageBackdrop(stage)
        Box(Modifier.size(1.dp).focusRequester(req).focusable())
        // logo: grande en la portada, chico arriba cuando mirás los capítulos
        Box(Modifier.padding(start = PadX, top = 66.dp).size(400.dp, 150.dp).graphicsLayer { val z = 1f - .6f * p; scaleX = z; scaleY = z; transformOrigin = TransformOrigin(0f, 0f); translationY = -p * 40.dp.toPx() + (1 - enter.value) * 30.dp.toPx(); alpha = enter.value }, contentAlignment = Alignment.BottomStart) { BigMark(t, 400.dp, 150.dp, 54) }
        Column(Modifier.padding(start = PadX, top = 232.dp).width(520.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = cl(1f - p * 1.8f) * cl(enter.value * 1.3f - .2f); translationY = -p * 70.dp.toPx() + (1 - enter.value) * 46.dp.toPx() }) {
            Text(listOf(t.rating, metaPlain(t), if (t.formats.uhd4k) "4K" else "", if (t.formats.atmos) "Dolby Atmos" else "").filter { it.isNotBlank() }.joinToString(", "), style = ts(15, color = Soft), maxLines = 1)
            if (t.description.isNotBlank()) Text(t.description, style = ts(16, color = Color.White).copy(lineHeight = 23.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp).width(480.dp))
            Spacer(Modifier.height(20.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { btns.forEachIndexed { i, (l, ic, _) -> BigBtn(l, ic, lv < 0 && i == bi) } }
        }
        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = (1f - p) * 268.dp.toPx() + (1 - enter.value) * 90.dp.toPx(); alpha = enter.value }) { Shelves(shelves, lv.coerceAtLeast(0), col, lv >= 0, 372.dp, peek = 150.dp) }
        Box(Modifier.padding(start = PadX, top = 390.dp).graphicsLayer { alpha = cl(p * 2f - 1f) }) {
            AnimatedContent(shown, transitionSpec = { swap() }, contentKey = { it?.id }, label = "ep") { s ->
                if (s != null) Column(Modifier.width(620.dp)) {
                    Text(s.head, style = ts(24, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (s.meta.isNotBlank()) Text(s.meta, style = ts(14.5f, color = Soft), modifier = Modifier.padding(top = 3.dp))
                    if (s.text.isNotBlank()) Text(s.text, style = ts(15.5f, color = Color.White).copy(lineHeight = 22.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
                }
            }
        }
    }
}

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
    val jp by animateFloatAsState(if (jump != 0) 1f else 0f, glide(), label = "jp")
    val tint = lerp(rememberTint(t.tvBg), Color.Black, .7f)
    Box(Modifier.fillMaxSize().drawBehind {
        drawRect(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Transparent, 1f to tint), alpha = v)
        if (tr > 0f) drawRect(Brush.verticalGradient(0f to tint.copy(alpha = .1f), .34f to tint.copy(alpha = .7f), .7f to tint), alpha = tr)
        if (pz > 0f) drawRect(Brush.horizontalGradient(0f to tint.copy(alpha = .92f), .7f to Color.Transparent), alpha = pz)
    }) {
        // en pausa: qué estás viendo
        Column(Modifier.align(Alignment.CenterStart).padding(start = PadX, bottom = 60.dp).width(430.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = pz; translationX = (1 - pz) * -24.dp.toPx() }) {
            BigMark(t, 300.dp, 110.dp, 42)
            Text(line, style = ts(19, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp))
            if (desc.isNotBlank()) Text(desc, style = ts(15.5f, color = Color.White).copy(lineHeight = 22.sp), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = PadX).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = (1 - v) * 46.dp.toPx() - tr * 262.dp.toPx(); alpha = v }.padding(bottom = 34.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 13.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f).graphicsLayer { alpha = 1 - pz }) {
                    Text(t.title, style = ts(22, FontWeight.Bold, Color.White), maxLines = 1)
                    Text(line, style = ts(15, color = Color.White), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
                }
                Text(L("Termina a las ", "Ends at ") + java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() + durMs - posMs)), style = ts(14, color = Soft))
            }
            Box(Modifier.fillMaxWidth().height(26.dp).drawBehind {
                val f = if (durMs > 0) posMs.toFloat() / durMs else 0f
                val h = (6 + 5 * jp).dp.toPx(); val y = size.height / 2 - h / 2; val r = CornerRadius(h)
                drawRoundRect(Color.White.copy(alpha = .26f), Offset(0f, y), Size(size.width, h), r)
                drawRoundRect(Color.White, Offset(0f, y), Size(size.width * f, h), r)
                drawCircle(Color.White, (7 + 5 * jp).dp.toPx(), Offset(size.width * f, size.height / 2))
            })
            Row(Modifier.fillMaxWidth().padding(top = 3.dp)) {
                Text(clock(posMs), style = ts(15, FontWeight.Bold, Color.White)); Spacer(Modifier.weight(1f)); Text("-" + clock(durMs - posMs), style = ts(15, color = Color.White))
            }
        }
        // el salto se cuenta en grande, donde estás mirando
        Text((if (jump < 0) "−" else "+") + abs(jump) + " s", style = ts(64, FontWeight.Bold, Color.White), modifier = Modifier.align(if (jump < 0) Alignment.CenterStart else Alignment.CenterEnd).padding(horizontal = 90.dp).graphicsLayer { alpha = jp; val z = .8f + .2f * jp; scaleX = z; scaleY = z })
        // bandeja: capítulos y opciones, sin salir del video
        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = (1 - tr) * 300.dp.toPx(); alpha = tr }) {
            Row(Modifier.padding(start = PadX, top = 262.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { opts.forEachIndexed { i, o -> BigBtn(o, null, tray == 0 && i == opt) } }
            if (eps != null) Shelves(listOf(eps), 0, mapOf(eps.key to epCol), tray == 1, 508.dp)
        }
    }
}

private fun clock(ms: Long): String { val s = (ms / 1000).coerceAtLeast(0); val h = s / 3600; return if (h > 0) "%d:%02d:%02d".format(h, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60) }

package com.realityvault.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.realityvault.tv.*
import com.realityvault.tv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/* ======================================================================
   La app del celular con el mismo diseño que la de la tele, pensada para el dedo:
   la pantalla es el título elegido y todo sigue a la mano (se puede agarrar y dar vuelta en cualquier momento).
   ====================================================================== */

val Sans = FontFamily(Font(R.font.is_bold, FontWeight.Bold), Font(R.font.is_book, FontWeight.Normal), Font(R.font.is_light, FontWeight.Light))
fun ns(size: Number, weight: FontWeight = FontWeight.Normal, color: Color = Color.White) = TextStyle(fontFamily = Sans, fontWeight = weight, fontSize = size.toFloat().sp, color = color)
fun nd(size: Number, color: Color = Color.White) = TextStyle(fontFamily = Grotesk, fontWeight = FontWeight.Bold, fontSize = size.toFloat().sp, lineHeight = (size.toFloat() * 1.05f).sp, color = color)
internal val Pad = 20.dp
internal val Soft = Color.White.copy(alpha = .74f)
private fun cl(x: Float) = x.coerceIn(0f, 1f)
private fun <T> glide() = spring<T>(dampingRatio = .86f, stiffness = 300f)
internal val topPad @Composable get() = maxOf(WindowInsets.statusBars.asPaddingValues().calculateTopPadding(), 34.dp)

fun datos(t: Title): String = listOfNotNull(
    t.rating.ifBlank { null }, t.year.takeIf { it.isNotBlank() }?.let { if (t.yearEnd.isNotBlank()) "$it – ${t.yearEnd}" else it },
    if (t.isSerie) t.seasons.size.takeIf { it > 0 }?.let { n -> L("$n temporada", "$n season") + if (n == 1) "" else "s" } else t.duration.ifBlank { null },
    t.genres.firstOrNull()
).joinToString(", ")

/* ---------------- fondo ---------------- */

class Escena {
    var art by mutableStateOf(""); var dim by mutableFloatStateOf(0f)
    internal val capas = mutableStateListOf<Capa>(); internal var n = 0
}
internal class Capa(val url: String, val n: Int) { val a = Animatable(0f); val pan = Animatable(.86f); var lista by mutableStateOf(false) }

/** La foto ocupa la parte de arriba y se corre despacio: así una foto apaisada se ve entera en una pantalla vertical. */
@Composable
fun Fondo(c: Escena, corrido: () -> Float = { 0f }) {
    val cfg = LocalConfiguration.current; val alto = (cfg.screenHeightDp * .64f).dp
    LaunchedEffect(c.art) { if (c.art.isBlank()) return@LaunchedEffect; if (c.capas.isNotEmpty()) delay(90); if (c.capas.lastOrNull()?.url != c.art) c.capas.add(Capa(c.art, c.n++)) }
    val tint = rememberTint(c.capas.lastOrNull { it.lista }?.url.orEmpty())
    val base by animateColorAsState(lerp(tint, Color.Black, .58f), tween(700), label = "base")
    val dim by animateFloatAsState(c.dim, tween(350), label = "dim")
    val ctx = LocalContext.current
    Box(Modifier.fillMaxSize().drawBehind { drawRect(base) }) {
        c.capas.forEach { l -> key(l.n) {
            LaunchedEffect(l.lista) {
                if (!l.lista) return@LaunchedEffect
                launch { l.pan.animateTo(.58f, tween(1500, easing = CubicBezierEasing(.16f, 1f, .3f, 1f))); l.pan.animateTo(.36f, tween(15000, easing = LinearEasing)); l.pan.animateTo(.7f, tween(18000, easing = FastOutSlowInEasing)) }
                l.a.animateTo(1f, tween(480, easing = FastOutSlowInEasing))
                while (c.capas.isNotEmpty() && c.capas.first() !== l) c.capas.removeAt(0)
            }
            Box(Modifier.fillMaxWidth().height(alto).clipToBounds()) {
                AsyncImage(remember { ImageRequest.Builder(ctx).data(l.url).crossfade(false).build() }, null, onSuccess = { l.lista = true }, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxHeight().wrapContentWidth(Alignment.Start, unbounded = true).widthIn(min = cfg.screenWidthDp.dp).graphicsLayer {
                        alpha = l.a.value; val sobra = (size.width - cfg.screenWidthDp.dp.toPx()).coerceAtLeast(0f); translationX = -sobra * (l.pan.value + corrido()).coerceIn(0f, 1f)
                    })
            }
        } }
        Box(Modifier.fillMaxSize().drawBehind {
            val h = alto.toPx()
            drawRect(Brush.verticalGradient(0f to base.copy(alpha = .55f), 1f to Color.Transparent, startY = 0f, endY = h * .24f), size = Size(size.width, h * .24f))
            drawRect(Brush.verticalGradient(0f to Color.Transparent, .55f to base.copy(alpha = .72f), 1f to base, startY = h * .42f, endY = h), topLeft = Offset(0f, h * .42f), size = Size(size.width, h * .58f + 2f))
            if (dim > 0f) drawRect(base.copy(alpha = cl(dim)))
        })
    }
}

/* ---------------- estantes ---------------- */

enum class Tipo(val w: Dp, val h: Dp, val r: Float, val gap: Dp, val lead: Dp = 0.dp) { ANCHA(214.dp, 120.dp, .68f, 11.dp), TOP(104.dp, 156.dp, .77f, 50.dp, 42.dp), EP(292.dp, 164.dp, .66f, 12.dp), CARA(96.dp, 96.dp, .8f, 20.dp) }
class Item(val id: String, val img: String, val t: Title? = null, val rank: Int = 0, val badge: String = "", val vivo: Boolean = false, val frac: Float? = null, val head: String = "", val meta: String = "", val text: String = "", val color: Color? = null, val logo: String = "", val art: String = "", val ok: () -> Unit = {})
class Fila(val key: String, val title: String, val tipo: Tipo, val items: List<Item>) { val pos = Animatable(0f); val sel get() = pos.value.roundToInt().coerceIn(0, items.lastIndex.coerceAtLeast(0)) }
private val Rosa = Color(0xFFFF2E93)
private val Rot = 32.dp

/** Arrastre de un estante: sigue al dedo, ofrece resistencia en las puntas y al soltar sigue de largo según el envión. */
private suspend fun Fila.mover(dx: Float, paso: Float) {
    val p = pos.value; val fuera = p < 0f && dx > 0 || p > items.lastIndex && dx < 0
    pos.snapTo((p - dx / paso * if (fuera) .35f else 1f).coerceIn(-.6f, items.lastIndex + .6f))
}
private suspend fun Fila.soltar(v: Float, paso: Float) {
    val va = -v / paso; val hasta = (pos.value + va * .22f).roundToInt().coerceIn(0, items.lastIndex)
    pos.animateTo(hasta.toFloat(), glide(), initialVelocity = va)
}

@Composable
private fun Estante(f: Fila, lit: () -> Float = { 1f }, rotulo: Boolean = true) {
    val k = f.tipo; val scope = rememberCoroutineScope(); val c0 by remember(f) { derivedStateOf { f.sel } }
    Column {
        if (rotulo) Text(f.title, style = ns(17, FontWeight.Bold), maxLines = 1, modifier = Modifier.height(Rot).padding(start = Pad).graphicsLayer { alpha = .6f + .4f * lit() })
        Box(Modifier.fillMaxWidth().height(k.h)) {
            for (i in (c0 - 3).coerceAtLeast(0)..(c0 + 5).coerceAtMost(f.items.lastIndex)) {
                val c = f.items[i]
                key(c.id) {
                    val e = { cl(1f - abs(i - f.pos.value)) * lit() }
                    Box(Modifier.padding(start = Pad).size(k.w + k.lead, k.h).graphicsLayer {
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                        val d = i - f.pos.value; val w = k.w.toPx() * k.r + k.gap.toPx(); val l = lit()
                        translationX = if (d >= 0) d * w + (k.w.toPx() * (1 - k.r) + k.lead.toPx() * .35f) * minOf(d, 1f) * l else d * w * 1.05f
                        val z = k.r + (1f - k.r) * e(); scaleX = z; scaleY = z; translationY = -(1f - l) * k.h.toPx() * (1f - k.r)
                        transformOrigin = TransformOrigin(0f, 1f); alpha = if (d < 0) cl(1f + d * .75f) else 1f
                    }.tap({ scope.launch { f.pos.animateTo(i.toFloat(), glide()) }; c.ok() }, .97f)) {
                        if (c.rank > 0) Text("${c.rank}", style = nd(112).copy(letterSpacing = (-7).sp), softWrap = false, modifier = Modifier.align(Alignment.BottomStart).offset(x = (-3).dp, y = 15.dp).wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { alpha = .5f + .5f * e() })
                        Tarjeta(c, k, e, Modifier.align(Alignment.BottomEnd).size(k.w, k.h))
                    }
                }
            }
        }
    }
}

@Composable
private fun Tarjeta(c: Item, k: Tipo, e: () -> Float, m: Modifier) {
    val sh = if (k == Tipo.CARA) CircleShape else RoundedCornerShape(10.dp)
    Box(m.drawWithContent {
        drawContent(); val f = e()
        if (f > .01f) { val g = 3.dp.toPx(); val r = if (k == Tipo.CARA) size.width else 13.dp.toPx(); drawRoundRect(Color.White.copy(alpha = f), Offset(-g, -g), Size(size.width + 2 * g, size.height + 2 * g), CornerRadius(r, r), Stroke(2.dp.toPx())) }
    }.clip(sh).background(c.color ?: Color.White.copy(alpha = .1f))) {
        if (c.color != null) Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) { if (c.logo.isNotBlank()) Img(c.logo, Modifier.fillMaxSize(), scale = ContentScale.Fit) else Text(c.head, style = nd(22), maxLines = 3) }
        else if (k == Tipo.CARA) { Text(c.head.split(" ").mapNotNull { it.firstOrNull() }.take(2).joinToString(""), style = ns(26, FontWeight.Bold), modifier = Modifier.align(Alignment.Center)); if (c.img.isNotBlank()) Img(c.img, Modifier.fillMaxSize(), crossfade = false) }
        else if (c.img.isNotBlank()) Img(c.img, Modifier.fillMaxSize(), crossfade = false) else Placeholder(c.t, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - e() }.background(Color.Black.copy(alpha = .2f)))
        if (c.badge.isNotBlank()) Text(c.badge, style = ns(11.5f, FontWeight.Bold), modifier = Modifier.padding(7.dp).background(if (c.vivo) Rosa else Color.Black.copy(alpha = .62f), RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 3.dp))
        if (c.frac != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color.Black.copy(alpha = .45f))) { Box(Modifier.fillMaxWidth(c.frac.coerceIn(.02f, 1f)).fillMaxHeight().background(C.accent)) }
    }
}

/* ---------------- botones ---------------- */

@Composable
internal fun Boton(text: String, icon: ImageVector?, fuerte: Boolean, m: Modifier = Modifier, ok: () -> Unit) {
    val c = if (fuerte) Color.Black else Color.White
    Row(m.tap(ok, .95f).clip(RoundedCornerShape(12.dp)).background(if (fuerte) Color.White else Color.White.copy(alpha = .16f)).height(48.dp).padding(horizontal = if (text.isBlank()) 14.dp else 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) Icon(icon, null, tint = c, modifier = Modifier.size(if (text.isBlank()) 20.dp else 15.dp))
        if (icon != null && text.isNotBlank()) Spacer(Modifier.width(9.dp))
        if (text.isNotBlank()) Text(text, style = ns(16, FontWeight.Bold, c), maxLines = 1)
    }
}

@Composable
internal fun Marca(t: Title, w: Dp, h: Dp, size: Int = 34) {
    var mal by remember(t.logo) { mutableStateOf(false) }
    if (t.logo.isNotBlank() && !mal) AsyncImage(t.logo.let { if ("image.tmdb.org" in it && it.endsWith(".svg")) it.dropLast(3) + "png" else it }, t.title, Modifier.width(w).height(h), contentScale = ContentScale.Fit, alignment = Alignment.BottomStart, onError = { mal = true })
    else Text(t.title, style = nd(size), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(w + 40.dp))
}

@Composable
private fun Principal(t: Title, nav: Nav, m: Modifier = Modifier) {
    val tg = Store.playTarget(t)
    if (tg != null) Boton(tg.label, Ic.play, true, m) { nav.play(t, tg.url, tg.season, tg.episode) }
    else Boton(L("Próximamente", "Coming soon"), null, false, m) { nav.go(Screen.Detail(t.id)) }
}

/* ---------------- inicio, series, películas, mi lista y en vivo ---------------- */

private fun Title.item(nav: Nav, rank: Int = 0, frac: Float? = null) = Item(id, if (rank > 0) poster.ifBlank { wide } else wide, this, rank, if (isSoon) L("Próximamente", "Coming soon") else "", frac = frac, art = backdropMobile.ifBlank { bg }, ok = { nav.go(Screen.Detail(id)) })

private fun filasDe(sec: Screen, nav: Nav): List<Fila> {
    val tab = when (sec) { Screen.Series -> "Series"; Screen.Movies -> L("Películas", "Movies"); else -> L("Para vos", "For you") }
    if (sec == Screen.MyList) return listOf(Fila("ml", L("Mi lista", "My List"), Tipo.ANCHA, Store.myList.mapNotNull { Store.byId(it) }.map { it.item(nav) }))
    val out = mutableListOf<Fila>()
    if (sec == Screen.Home) slides().mapNotNull { s -> s.t?.item(nav) ?: s.live?.let { c -> Item("v" + c.ch.id, c.ch.guideImage.ifBlank { s.image }, badge = L("EN VIVO", "LIVE"), vivo = true, head = s.headline.ifBlank { c.ch.name }, text = s.text, art = s.image, ok = { nav.go(Screen.LiveTv(c.ch.id)) }) } }.distinctBy { it.id }.takeIf { it.isNotEmpty() }?.let { out += Fila("hoy", L("Para ver hoy", "Watch today"), Tipo.ANCHA, it) }
    homeRows(tab).forEach { r -> when (r.kind) {
        "coll" -> {}
        "feat" -> out += Fila(r.key, r.title, Tipo.ANCHA, r.feat.map { it.first.item(nav) }.distinctBy { it.id })
        "top" -> out += Fila(r.key, r.title, Tipo.TOP, r.titles.mapIndexed { i, t -> t.item(nav, i + 1) })
        else -> out += Fila(r.key, r.title, Tipo.ANCHA, r.titles.distinctBy { it.id }.map { t -> t.item(nav, frac = if (r.key == "cont") Store.progress.firstOrNull { it.titleId == t.id }?.positions?.values?.maxByOrNull { it.first }?.let { it.first.toFloat() / it.second } else null) })
    } }
    val cs = Store.colls.map { c -> Item(c.id, "", color = c.colorArgb?.let { Color(it) } ?: Color(0xFF7E149A), head = c.name, text = c.tagline, logo = c.logo, art = c.items.firstNotNullOfOrNull { Store.byId(it)?.bg?.ifBlank { null } }.orEmpty(), ok = { nav.go(Screen.Collection(c.id)) }) }
    if (sec == Screen.Home && cs.isNotEmpty()) out.add(minOf(3, out.size), Fila("cs", L("Colecciones", "Collections"), Tipo.ANCHA, cs))
    return out.filter { it.items.isNotEmpty() }
}

private fun canales(nav: Nav): List<Fila> = listOf(Fila("cn", L("Canales", "Channels"), Tipo.ANCHA, liveChannels().mapIndexedNotNull { i, ch -> liveCard(ch.id)?.let { c ->
    val solo = c.art.isBlank() && ch.guideImage.isBlank()
    Item(ch.id, ch.guideImage.ifBlank { c.art }, badge = L("Canal ", "Channel ") + ch.number, head = ch.name, meta = L("En vivo", "Live"), text = c.prog, color = if (solo) listOf(Color(0xFF1C8143), Color(0xFF5901D0), Color(0xFFD33E65))[i % 3] else null, art = c.art, ok = { nav.go(Screen.LiveTv(ch.id)) })
} }))

@Composable
fun EscenaInicio(sec: Screen, nav: Nav, esc: Escena, menu: Animatable<Float, AnimationVector1D>) {
    val filas = remember(sec, Store.titles, Store.progress, Store.myList, Store.top10) { if (sec == Screen.Live) canales(nav) else filasDe(sec, nav) }
    if (filas.isEmpty() || filas[0].items.isEmpty()) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(L("Todavía no hay nada acá.", "Nothing here yet."), style = ns(17)) }; return }
    val scope = rememberCoroutineScope(); val d = LocalDensity.current
    val rp = remember(sec) { Animatable(0f) }
    val row by remember(filas) { derivedStateOf { rp.value.roundToInt().coerceIn(0, filas.lastIndex) } }
    val f = filas[row]; val sel by remember(f) { derivedStateOf { f.sel } }; val it = f.items[sel]
    LaunchedEffect(it.id, sec) { esc.dim = if (it.art.isBlank()) .98f else 0f; if (it.art.isNotBlank()) esc.art = it.art }
    BackHandler(row > 0) { scope.launch { rp.animateTo(0f, glide()) } }
    val abajo = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 92.dp
    val pasoV = with(d) { 250.dp.toPx() }; val ancho = with(d) { LocalConfiguration.current.screenWidthDp.dp.toPx() } * .62f
    val pasoH = with(d) { (f.tipo.w * f.tipo.r + f.tipo.gap).toPx() } * 1.15f
    Box(
        Modifier.fillMaxSize()
            .draggable(rememberDraggableState { dy -> scope.launch { val p = rp.value; val fuera = p < 0 && dy > 0 || p > filas.lastIndex && dy < 0; rp.snapTo((p - dy / pasoV * if (fuera) .3f else 1f).coerceIn(-.3f, filas.lastIndex + .3f)) } }, Orientation.Vertical, onDragStopped = { v ->
                val va = -v / pasoV; val base = rp.value; val to = (base + va * .16f).roundToInt().coerceIn((base - 1f).roundToInt(), (base + 1f).roundToInt()).coerceIn(0, filas.lastIndex); scope.launch { rp.animateTo(to.toFloat(), glide(), va) } })
            .draggable(rememberDraggableState { dx -> scope.launch { if (menu.value > 0f || f.pos.value <= 0f && dx > 0) menu.snapTo(cl(menu.value + dx / ancho)) else f.mover(dx, pasoH) } }, Orientation.Horizontal, onDragStopped = { v ->
                scope.launch { if (menu.value > 0f) menu.animateTo(if (menu.value + v / ancho * .2f > .4f) 1f else 0f, glide(), v / ancho) else f.soltar(v, pasoH) } })
            .tap({ it.ok() }, 1f)
    ) {
        // lo que se cuenta del título: se va y vuelve pegado al dedo
        Column(Modifier.align(Alignment.BottomStart).padding(start = Pad, end = Pad, bottom = abajo + f.tipo.h + Rot + 20.dp).fillMaxWidth().graphicsLayer {
            compositingStrategy = CompositingStrategy.ModulateAlpha
            val dx = f.pos.value - f.pos.value.roundToInt(); val dy = rp.value - rp.value.roundToInt(); val a = maxOf(abs(dx), abs(dy))
            alpha = cl(1f - a * 2.3f); translationX = -dx * 90.dp.toPx(); translationY = -dy * 60.dp.toPx()
        }) {
            val t = it.t
            if (t != null) {
                Marca(t, 250.dp, 92.dp)
                Text((if (it.rank > 0) L("N.º ${it.rank} de la semana. ", "No. ${it.rank} this week. ") else "") + datos(t), style = ns(14, color = Soft), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
                if (t.description.isNotBlank()) Text(t.description, style = ns(15).copy(lineHeight = 20.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { Principal(t, nav); Lista(t, nav) }
            } else {
                if (it.meta.isNotBlank()) Text(it.meta, style = ns(14, FontWeight.Bold, C.accent))
                Text(it.head, style = nd(34), maxLines = 3, modifier = Modifier.padding(top = 4.dp))
                if (it.text.isNotBlank()) Text(it.text, style = ns(15).copy(lineHeight = 20.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                Row(Modifier.padding(top = 14.dp)) { Boton(if (it.vivo || sec == Screen.Live) L("Ver canal", "Watch channel") else L("Ver colección", "See collection"), if (it.vivo || sec == Screen.Live) Ic.play else null, true, ok = it.ok) }
            }
        }
        for (i in (row - 1).coerceAtLeast(0)..(row + 2).coerceAtMost(filas.lastIndex)) key(filas[i].key) {
            val s = filas[i]
            Box(Modifier.align(Alignment.BottomStart).padding(bottom = abajo).graphicsLayer {
                compositingStrategy = CompositingStrategy.ModulateAlpha
                val q = i - rp.value; val hh = (s.tipo.h + Rot + 22.dp).toPx()
                translationY = if (q >= 0) q * hh else q * 90.dp.toPx(); alpha = if (q < 0) cl(1f + q * 1.8f) else 1f
            }) { Estante(s, { cl(1f - abs(i - rp.value)) }) }
        }
    }
}

@Composable
private fun Lista(t: Title, nav: Nav) {
    val scope = rememberCoroutineScope(); val si = t.id in Store.myList
    Boton("", if (si) Ic.check else Ic.plus, false) { if (Store.session == null) nav.go(Screen.Login()) else scope.launch { Store.toggleList(t.id) } }
}

/* ---------------- ficha ---------------- */

@Composable
private fun Carrusel(f: Fila, conTexto: Boolean = false) {
    val scope = rememberCoroutineScope(); val paso = with(LocalDensity.current) { (f.tipo.w * f.tipo.r + f.tipo.gap).toPx() } * 1.12f
    Column(Modifier.padding(top = 26.dp).fillMaxWidth().draggable(rememberDraggableState { dx -> scope.launch { f.mover(dx, paso) } }, Orientation.Horizontal, onDragStopped = { v -> scope.launch { f.soltar(v, paso) } })) {
        Estante(f, rotulo = f.title.isNotBlank())
        if (conTexto) {
            val s by remember(f) { derivedStateOf { f.sel } }; val it = f.items[s]
            Column(Modifier.padding(start = Pad, end = Pad, top = 14.dp).height(if (f.tipo == Tipo.EP) 106.dp else 44.dp).graphicsLayer { val dx = f.pos.value - f.pos.value.roundToInt(); compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = cl(1f - abs(dx) * 2.3f); translationX = -dx * 80.dp.toPx() }) {
                Text(it.head, style = ns(17.5f, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (it.meta.isNotBlank()) Text(it.meta, style = ns(13.5f, color = Soft), maxLines = 1, modifier = Modifier.padding(top = 2.dp))
                if (it.text.isNotBlank()) Text(it.text, style = ns(14.5f, color = Color.White.copy(alpha = .88f)).copy(lineHeight = 19.5.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp))
            }
        }
    }
}

@Composable
fun EscenaFicha(id: String, nav: Nav, esc: Escena) {
    val t = Store.byId(id) ?: return; val cfg = LocalConfiguration.current
    val prog = Store.progress.firstOrNull { it.titleId == id }
    var temp by remember(id) { mutableIntStateOf(t.seasons.indexOfFirst { it.number == prog?.season }.coerceAtLeast(0)) }
    val st = nav.memory.list("esc-$id")
    val off by remember { derivedStateOf { if (st.firstVisibleItemIndex > 0) 1f else (st.firstVisibleItemScrollOffset / 620f).coerceIn(0f, 1f) } }
    LaunchedEffect(id) { esc.art = t.backdropMobile.ifBlank { t.bg } }
    LaunchedEffect(Unit) { snapshotFlow { off }.collect { esc.dim = it * .8f } }
    val s = t.seasons.getOrNull(temp)
    val eps = remember(id, temp) { s?.let { se -> Fila("e$temp", "", Tipo.EP, se.episodes.map { e ->
        val p = prog?.positions?.get(posKey(se.number, e.number))
        Item("${e.number}", e.thumb.ifBlank { t.wide }, t, frac = p?.let { it.first.toFloat() / it.second.coerceAtLeast(1) }, badge = if (e.ready && !se.soon) "" else L("Próximamente", "Coming soon"), head = "${e.number}. " + e.title.ifBlank { L("Episodio", "Episode") }, meta = e.duration, text = e.description, ok = { if (e.ready && !se.soon && !t.isSoon) nav.play(t, e.url, se.number, e.number) })
    }) } }
    LaunchedEffect(eps) { if (eps != null && prog?.season == s?.number) s?.episodes?.indexOfFirst { it.number == prog?.episode }?.takeIf { it > 0 }?.let { eps.pos.snapTo(it.toFloat()) } }
    val ext = remember(id, temp) { (s?.extras?.ifEmpty { null } ?: t.extras).takeIf { it.isNotEmpty() }?.let { x -> Fila("x", "Extras", Tipo.ANCHA, x.map { e -> Item("x${e.number}", e.thumb.ifBlank { t.wide }, t, head = e.title.ifBlank { "Extra" }, meta = e.duration, ok = { nav.playExtra(t, e.url) }) }) } }
    val par = remember(id) { Fila("p", L("Parecidos", "More like this"), Tipo.ANCHA, Store.published().filter { o -> o.id != id && !o.isSoon }.sortedByDescending { o -> o.genres.count { it in t.genres } * 2 + if (o.isSerie == t.isSerie) 1 else 0 }.take(12).map { it.item(nav) }) }
    val rep = remember(id) { t.cast.takeIf { it.isNotEmpty() }?.let { l -> Fila("r", L("Reparto", "Cast"), Tipo.CARA, l.map { Item(it.name, it.photo, head = it.name, meta = it.role, ok = { nav.go(Screen.Person(it.name)) }) }) } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = 60.dp)) {
            item { Column(Modifier.padding(start = Pad, end = Pad, top = (cfg.screenHeightDp * .40f).dp)) {
                Marca(t, 300.dp, 122.dp, 42)
                Text(datos(t), style = ns(14.5f, color = Soft), modifier = Modifier.padding(top = 14.dp))
                if (t.description.isNotBlank()) Text(t.description, style = ns(15.5f).copy(lineHeight = 21.5.sp), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Principal(t, nav, Modifier.weight(1f)); val tg = Store.playTarget(t)
                    if (Store.canRestart(t, tg)) Boton("", Ic.replay, false) { nav.play(t, tg!!.url, tg.season, tg.episode, restart = true) }
                    Lista(t, nav); if (mediaFor(t.trailer) != null) Boton("", Ic.clapper, false) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) }
                }
            } }
            if (eps != null && eps.items.isNotEmpty()) item {
                LazyRow(Modifier.padding(top = 30.dp), contentPadding = PaddingValues(horizontal = Pad), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    itemsIndexed(t.seasons) { i, x -> val a by animateFloatAsState(if (i == temp) 1f else .5f, label = "t"); Text(x.name.ifBlank { L("Temporada ${x.number}", "Season ${x.number}") }, style = ns(17, FontWeight.Bold), modifier = Modifier.graphicsLayer { alpha = a }.tap({ temp = i })) }
                }
                Box(Modifier.offset(y = (-10).dp)) { key(temp) { Carrusel(eps, true) } }
            }
            if (ext != null) item { Carrusel(ext, true) }
            item { Carrusel(par) }
            if (rep != null) item { Carrusel(rep, true) }
        }
        // al bajar, el texto se pierde arriba y la flecha queda siempre limpia
        Box(Modifier.fillMaxWidth().height(topPad + 84.dp).graphicsLayer { alpha = cl(off * 2.5f) }.background(Brush.verticalGradient(0f to Color(0xFF0C0406), .62f to Color(0xF00C0406), 1f to Color.Transparent)))
        Box(Modifier.padding(start = 10.dp, top = topPad).size(44.dp).tap({ nav.back() }, .85f), contentAlignment = Alignment.Center) { Icon(Ic.back, L("Volver", "Back"), tint = Color.White, modifier = Modifier.size(24.dp)) }
    }
}

/* ---------------- buscar ---------------- */

@Composable
fun EscenaBuscar(nav: Nav, esc: Escena, menu: Animatable<Float, AnimationVector1D>) {
    var q by remember { mutableStateOf(nav.memory.text["q"].orEmpty()) }; val pub = Store.published()
    val res = remember(q) { if (q.isBlank()) Store.top10.mapNotNull { Store.byId(it) } else searchTitles(q, pub).take(30) }
    LaunchedEffect(res.firstOrNull()?.id) { esc.dim = .55f; res.firstOrNull()?.bg?.takeIf { it.isNotBlank() }?.let { esc.art = it } }
    Column(Modifier.fillMaxSize().padding(top = topPad + 62.dp)) {
        BasicTextField(q, { q = it; nav.memory.text["q"] = it }, textStyle = nd(34), singleLine = true, cursorBrush = SolidColor(C.accent), modifier = Modifier.fillMaxWidth().padding(horizontal = Pad)) { inner ->
            Box { if (q.isEmpty()) Text(L("¿Qué querés ver?", "What do you want to watch?"), style = nd(34, Color.White.copy(alpha = .5f)), maxLines = 1); inner() }
        }
        Text(if (q.isBlank()) L("Lo más visto", "Most watched") else if (res.isEmpty()) L("No encontramos nada con “$q”.", "Nothing found for “$q”.") else L("Resultados", "Results"), style = ns(17, FontWeight.Bold), modifier = Modifier.padding(start = Pad, top = 26.dp, bottom = 12.dp))
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(start = Pad, end = Pad, bottom = 60.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            items(res, key = { it.id }) { t -> Column(Modifier.tap({ nav.go(Screen.Detail(t.id)) })) {
                Tarjeta(t.item(nav), Tipo.ANCHA, { 0f }, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Text(t.title, style = ns(14, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp)); Text(datos(t), style = ns(12.5f, color = Soft), maxLines = 1, overflow = TextOverflow.Ellipsis)
            } }
        }
    }
}

/* ---------------- el menú y el marco ---------------- */

@Composable
fun EscenaApp(nav: Nav) {
    val esc = remember { Escena() }; val menu = remember { Animatable(0f) }; val scope = rememberCoroutineScope()
    val cfg = LocalConfiguration.current; val w = cfg.screenWidthDp.dp
    BackHandler { if (menu.value > 0f) scope.launch { menu.animateTo(0f, glide()) } else if (!nav.back() && nav.top != Screen.Home) nav.section(Screen.Home) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val ops = listOf(L("Buscar", "Search") to Screen.Search, L("Inicio", "Home") to Screen.Home, "Series" to Screen.Series, L("Películas", "Movies") to Screen.Movies, L("En vivo", "Live") to Screen.Live, L("Mi lista", "My List") to Screen.MyList, (Store.profile?.name ?: L("Mi cuenta", "My account")) to Screen.Mine)
        Column(Modifier.align(Alignment.CenterStart).padding(start = 24.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            ops.forEachIndexed { i, (n, s) -> val on = nav.top == s
                Text(n, style = nd(33, if (on) Color.White else Color.White.copy(alpha = .5f)), modifier = Modifier.graphicsLayer { val p = cl(menu.value * 1.5f - i * .07f); alpha = p; translationX = (1f - p) * -46.dp.toPx() }.tap({ if (!on) nav.section(s); scope.launch { menu.animateTo(0f, glide()) } }))
            }
        }
        Box(Modifier.fillMaxSize().graphicsLayer {
            val p = menu.value; translationX = p * w.toPx() * .64f; scaleX = 1f - .2f * p; scaleY = scaleX; transformOrigin = TransformOrigin(0f, .5f); shape = RoundedCornerShape((44 * cl(p)).dp); clip = p > .001f
        }) {
            Fondo(esc)
            AnimatedContent(nav.top, transitionSpec = {
                val v = if (nav.dir < 0) -1 else 1
                (fadeIn(tween(300, 90)) + slideInVertically(glide()) { v * it / 9 }) togetherWith (fadeOut(tween(170)) + slideOutVertically(tween(260)) { -v * it / 14 }) using SizeTransform(false)
            }, label = "pant") { s ->
                when (s) { is Screen.Detail -> EscenaFicha(s.id, nav, esc); Screen.Search -> EscenaBuscar(nav, esc, menu); else -> key(s) { EscenaInicio(s, nav, esc, menu) } }
            }
            val arriba by animateFloatAsState(if (nav.top is Screen.Detail) 0f else 1f, label = "ar")
            Row(Modifier.fillMaxWidth().padding(start = Pad, end = 8.dp, top = topPad).graphicsLayer { alpha = arriba }, verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.site_logo_w), null, Modifier.height(18.dp), contentScale = ContentScale.FillHeight)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(44.dp).tap({ scope.launch { menu.animateTo(if (menu.value > .5f) 0f else 1f, glide()) } }, .85f).drawBehind { for (y in listOf(-3.8f, 3.8f)) drawLine(Color.White, Offset(center.x - 11.dp.toPx(), center.y + y.dp.toPx()), Offset(center.x + 11.dp.toPx(), center.y + y.dp.toPx()), 2.4.dp.toPx(), StrokeCap.Round) })
            }
            // con el menú abierto, tocar o arrastrar la pantalla la trae de vuelta
            val abierto by remember { derivedStateOf { menu.value > .98f } }
            if (abierto) Box(Modifier.fillMaxSize().draggable(rememberDraggableState { dx -> scope.launch { menu.snapTo(cl(menu.value + dx / (w.value * 1.6f))) } }, Orientation.Horizontal, onDragStopped = { v -> scope.launch { menu.animateTo(if (menu.value + v / 4000f > .6f) 1f else 0f, glide()) } }).tap({ scope.launch { menu.animateTo(0f, glide()) } }, 1f))
        }
    }
}

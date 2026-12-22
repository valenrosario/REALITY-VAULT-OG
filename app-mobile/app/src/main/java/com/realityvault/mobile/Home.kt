package com.realityvault.mobile

import com.realityvault.tv.L
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.realityvault.tv.Banner
import com.realityvault.tv.Coll
import com.realityvault.tv.FeatItem
import com.realityvault.tv.LiveCard
import com.realityvault.tv.liveCard
import com.realityvault.tv.Store
import com.realityvault.tv.Title
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ---------------- datos del inicio (mismo criterio que la TV y la web) ---------------- */

data class Slide(val t: Title?, val image: String, val headline: String, val text: String, val live: LiveCard? = null)

fun slides(live: Boolean = true, match: (Title) -> Boolean = { true }): List<Slide> {
    // Mismo orden "al azar pero fijo durante la sesión" que usa el sitio web (ver Store.bannerSeed).
    val seededRandom = kotlin.random.Random(Store.bannerSeed)
    val fromBanners = Store.banners.shuffled(seededRandom).mapNotNull { b: Banner ->
        // un canal en vivo: solo en "Para vos" (no es ni serie ni película)
        if (b.channelId.isNotBlank()) return@mapNotNull if (!live) null else liveCard(b.channelId)?.let { c -> Slide(null, b.imageMobile.ifBlank { b.image.ifBlank { c.art } }, b.headline, b.text.ifBlank { L("Ahora: ", "Now: ") + c.prog }, c) }
        val t = Store.byId(b.titleId)?.takeIf { it.status != "borrador" && match(it) } ?: return@mapNotNull null
        // en el celular: primero la imagen vertical pensada para celular (como la web)
        val img = b.imageMobile.ifBlank { t.bannerMobile.ifBlank { b.image.ifBlank { t.bannerImage.ifBlank { t.backdrop.ifBlank { t.poster } } } } }
        Slide(t, img, b.headline, b.text.ifBlank { t.tagline.ifBlank { t.description } })
    }
    if (fromBanners.isNotEmpty()) return fromBanners
    val pool = Store.published().filter(match)
    return pool.filter { it.featured }.ifEmpty { pool.sortedByDescending { it.createdAt } }.shuffled(seededRandom).take(6).map {
        Slide(it, it.bannerMobile.ifBlank { it.bannerImage.ifBlank { it.backdrop.ifBlank { it.poster } } }, "", it.tagline.ifBlank { it.description })
    }
}

class RowSpec(val key: String, val title: String, val kind: String, val titles: List<Title>, val feat: List<Pair<Title, FeatItem>> = emptyList(), val coll: Coll? = null)

/** Recomendados según tus gustos: géneros de Mi lista (los favoritos que elegiste) y de lo que viste. */
fun recommended(): List<Title> = Store.recommendedTitles()

private fun tabMatch(tab: String): (Title) -> Boolean = when (tab) {
    "Series" -> { t -> t.isSerie }
    L("Películas", "Movies") -> { t -> !t.isSerie }
    L("Para vos", "For you") -> { _ -> true }
    else -> { t -> tab in t.genres }
}

fun homeRows(tab: String = L("Para vos", "For you")): List<RowSpec> {
    if (tab != L("Para vos", "For you")) return tabRows(tab)
    val pub = Store.published()
    val rows = mutableListOf<RowSpec>()
    val cont = Store.progress.mapNotNull { p -> Store.byId(p.titleId)?.takeIf { it.status != "borrador" } }
    if (cont.isNotEmpty()) rows += RowSpec("cont", L("Seguir viendo", "Continue Watching"), "wide", cont)
    val rec = recommended()
    if (rec.isNotEmpty()) rows += RowSpec("rec", (if (Store.profiles.size > 1) L("Recomendado para ${Store.profile?.name}", "Recommended for ${Store.profile?.name}") else L("Recomendado para vos", "Recommended for you")), "poster", rec)
    val top = Store.top10.mapNotNull { id -> pub.firstOrNull { it.id == id } }.take(10)
    if (top.isNotEmpty()) rows += RowSpec("top", L("Top 10 de la semana", "Top 10 this week"), "top", top)
    val list = Store.myList.mapNotNull { id -> pub.firstOrNull { it.id == id } }
    if (list.isNotEmpty()) rows += RowSpec("list", L("Mi lista", "My List"), "wide", list)
    val rest = mutableListOf<RowSpec>()
    val feat = pub.filter { it.featured }
    if (feat.isNotEmpty()) rest += RowSpec("feat", L("Destacados", "Featured"), "poster", feat)
    val newest = pub.sortedByDescending { it.createdAt }.take(20)
    if (newest.isNotEmpty()) rest += RowSpec("new", L("Novedades", "New releases"), "poster", newest)
    val series = pub.filter { it.isSerie }; if (series.isNotEmpty()) rest += RowSpec("series", "Series", "poster", series)
    val movies = pub.filter { !it.isSerie }; if (movies.isNotEmpty()) rest += RowSpec("movies", L("Películas", "Movies"), "poster", movies)
    pub.flatMap { t -> t.genres.map { it to t } }.groupBy({ it.first }, { it.second })
        .entries.sortedByDescending { it.value.size }.take(8)
        .forEach { (g, l) -> rest += RowSpec("g-$g", g, "poster", l) }
    // las filas destacadas y las colecciones se reparten al azar entre las filas, igual que en la web
    val specials = featSpecials(pub) + Store.colls.mapNotNull { c ->
        val ts = c.items.mapNotNull { i -> pub.firstOrNull { it.id == i } }
        if (ts.isEmpty()) null else RowSpec("c-" + c.id, c.name, "coll", ts, coll = c)
    }
    return rows + com.realityvault.tv.mixSpecials(rest, specials)
}

private fun featSpecials(pub: List<Title>): List<RowSpec> = Store.featRows.mapNotNull { r ->
    val items = r.items.mapNotNull { i -> pub.firstOrNull { it.id == i.titleId }?.let { it to i } }
    if (items.isEmpty()) null else RowSpec("f-" + r.id, r.title, "feat", emptyList(), items)
}

/**
 * Reparte las colecciones entre las filas comunes: nunca dos colecciones seguidas.
 * Si hay más colecciones que lugares, las que sobran no se muestran en esa pestaña.
 */
private fun spread(rows: List<RowSpec>, colls: List<RowSpec>): List<RowSpec> {
    if (colls.isEmpty()) return rows
    if (rows.isEmpty()) return colls.take(1)
    val gap = maxOf(2, (rows.size + 1) / (colls.size + 1))
    val out = mutableListOf<RowSpec>(); var ci = 0
    rows.forEachIndexed { i, r -> out += r; if (ci < colls.size && (i + 1) % gap == 0 && i < rows.lastIndex) out += colls[ci++] }
    if (ci < colls.size && out.lastOrNull()?.kind != "coll") out += colls[ci]
    return out
}

/** Filas de una pestaña (Series, Películas o un género): todo se arma ahí mismo, sin salir del inicio. */
private fun tabRows(tab: String): List<RowSpec> {
    val match = tabMatch(tab)
    val pub = Store.published().filter(match)
    val rows = mutableListOf<RowSpec>()
    val cont = Store.progress.mapNotNull { p -> Store.byId(p.titleId)?.takeIf { it.status != "borrador" && match(it) } }
    if (cont.isNotEmpty()) rows += RowSpec("cont", L("Seguir viendo", "Continue Watching"), "wide", cont)
    val rec = recommended().filter(match)
    if (rec.size >= 3) rows += RowSpec("rec", (if (Store.profiles.size > 1) L("Recomendado para ${Store.profile?.name}", "Recommended for ${Store.profile?.name}") else L("Recomendado para vos", "Recommended for you")), "poster", rec)
    val top = Store.top10.mapNotNull { id -> pub.firstOrNull { it.id == id } }.take(10)
    if (top.size >= 3) rows += RowSpec("top", L("Top 10 de la semana", "Top 10 this week"), "top", top)
    val newest = pub.sortedByDescending { it.createdAt }.take(20)
    if (newest.isNotEmpty()) rows += RowSpec("new", L("Novedades", "New releases"), "poster", newest)
    val feat = pub.filter { it.featured }
    if (feat.isNotEmpty()) rows += RowSpec("feat", L("Destacados", "Featured"), "poster", feat)
    pub.flatMap { t -> t.genres.filter { it != tab }.map { it to t } }.groupBy({ it.first }, { it.second })
        .entries.filter { it.value.size >= 2 }.sortedByDescending { it.value.size }.take(8)
        .forEach { (g, l) -> rows += RowSpec("g-$g", g, "poster", l) }
    val colls = Store.colls.mapNotNull { c ->
        val ts = c.items.mapNotNull { i -> pub.firstOrNull { it.id == i } }
        if (ts.size >= 2) RowSpec("c-" + c.id, c.name, "coll", ts, coll = c) else null
    }
    if (rows.none { it.key == "new" } && pub.isNotEmpty()) rows += RowSpec("all", tab, "poster", pub)
    // "Seguir viendo" y "Recomendado" van arriba; las colecciones se reparten en el resto
    val head = rows.takeWhile { it.key == "cont" || it.key == "rec" }
    return head + spread(rows.drop(head.size), colls)
}

/* ---------------- pantalla de inicio (diseño tipo discovery+) ---------------- */

/** Pestañas de arriba: "Para vos" + Series, Películas y los géneros con más títulos. */
private fun homeTabs(): List<String> =
    listOf(L("Para vos", "For you"), "Series", L("Películas", "Movies")) + Store.published().flatMap { it.genres }.groupingBy { it }.eachCount()
        .entries.sortedByDescending { it.value }.take(8).map { it.key }

/** Logo a la izquierda; transmitir, novedades y perfil a la derecha. */
@Composable
private fun TopIcons(nav: Nav) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        LocalLogo(Modifier.height(28.dp).width(150.dp))
        Box(Modifier.padding(start = 8.dp).background(Color.White.copy(alpha = .16f), androidx.compose.foundation.shape.RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)) {
            Text("BETA", style = ts(9, FontWeight.Bold, Color.White.copy(alpha = .85f)).copy(letterSpacing = 1.sp))
        }
        Spacer(Modifier.weight(1f))
        CastButton(42.dp, 25.dp)
        Spacer(Modifier.width(6.dp))
        BellButton(nav, 42.dp, 25.dp)
        Spacer(Modifier.width(10.dp))
        AvatarButton(nav)
    }
}

/**
 * Categorías de arriba: barra translúcida con un óvalo amarillo que se desliza hasta la activa
 * (transición "Tabs sliding" de transitions.dev: 250 ms, cubic-bezier(.22, 1, .36, 1); el óvalo toma
 * posición y ancho de la pestaña elegida).
 */
private val springLead = androidx.compose.animation.core.spring<Float>(dampingRatio = .72f, stiffness = 520f)
private val springTrail = androidx.compose.animation.core.spring<Float>(dampingRatio = .82f, stiffness = 250f)

/* El inicio se vuelve a armar entero al cambiar de categoría (y la barra fija de arriba es otra copia),
   así que el óvalo no puede vivir adentro de Tabs: se reiniciaba y saltaba sin animarse. Vive en el inicio
   y todas las copias de la barra lo comparten. */
class TabsPill {
    val pl = androidx.compose.animation.core.Animatable(0f)
    val pr = androidx.compose.animation.core.Animatable(0f)
    var placed by mutableStateOf(false)
    var at: Pair<Int, Int>? = null
    val scroll = androidx.compose.foundation.ScrollState(0)
}
val LocalTabsPill = androidx.compose.runtime.staticCompositionLocalOf { TabsPill() }

/** El inicio grabado en vivo (lo que se ve a través del vidrio de las categorías). */
val LocalHomeGlass = androidx.compose.runtime.staticCompositionLocalOf<GlassBackdrop?> { null }

@Composable
private fun Tabs(tabs: List<String>, selected: String, onSelect: (String) -> Unit) {
    val st = LocalTabsPill.current
    val scroll = st.scroll
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pos = remember { androidx.compose.runtime.mutableStateMapOf<String, Pair<Int, Int>>() }   // izquierda y ancho en px
    val sel = pos[selected]
    val ease = androidx.compose.animation.core.CubicBezierEasing(.22f, 1f, .36f, 1f)
    // movimiento tipo Apple: cada borde del óvalo es un resorte; el de adelante sale firme y el de atrás lo
    // sigue más blando, así se estira en el camino, rebota apenas y se vuelve a cerrar (como el toggle de iOS)
    val pl = st.pl
    val pr = st.pr
    val placed = st.placed
    LaunchedEffect(sel) {
        val (l, w) = sel ?: return@LaunchedEffect
        if (st.at == sel) return@LaunchedEffect   // otra copia de la barra ya lo está moviendo ahí
        st.at = sel
        if (!st.placed) { pl.snapTo(l.toFloat()); pr.snapTo((l + w).toFloat()); st.placed = true }   // primera vez: sin animación
        else {
            val right = l > pl.value
            launch { pl.animateTo(l.toFloat(), if (right) springTrail else springLead) }
            launch { pr.animateTo((l + w).toFloat(), if (right) springLead else springTrail) }
        }
        scroll.animateScrollTo((l - with(density) { 56.dp.toPx() }).toInt().coerceAtLeast(0), tween(300, easing = ease))
    }
    val glass = LocalHomeGlass.current
    val liquid = GLASS_OK && glass != null
    var contentW by remember { mutableStateOf(0) }   // ancho de la barra entera (px), aunque se salga de la pantalla
    Box(Modifier.fillMaxWidth().height(42.dp), contentAlignment = Alignment.Center) {
    if (liquid) {
        // vidrio líquido: la barra es una lente sobre la portada y la categoría elegida, una gota de vidrio amarillo
        val m = 18f
        LiquidGlass(
            glass!!, Modifier.fillMaxWidth().requiredHeight((42 + m * 2).dp), margin = m.dp, radius = 21.dp,
            thumb = {
                val d = density.density; val x0 = 20f - scroll.value / d + 3f
                val l = if (placed) pl.value else (sel?.first ?: 0).toFloat(); val r = if (placed) pr.value else ((sel?.first ?: 0) + (sel?.second ?: 0)).toFloat()
                androidx.compose.ui.geometry.Rect(x0 + l / d, m + 3f, x0 + r / d, m + 39f)
            },
            thumbRadius = 18.dp, thumbAlpha = { if (sel != null) 1f else 0f },
            bar = { val d = density.density; val x0 = 20f - scroll.value / d; androidx.compose.ui.geometry.Rect(x0, m, x0 + contentW / d, m + 42f) },
            scale = .62f, thumbTint = Color(0xFFEDEE3B).copy(alpha = .93f), blur = 5.dp
        )
    }
    Box(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 20.dp)) {
        Box(Modifier.onGloballyPositioned { contentW = it.size.width }.clip(RoundedCornerShape(99.dp)).then(if (liquid) Modifier else Modifier.background(Color.White.copy(alpha = .12f))).padding(3.dp)) {
            // hasta que arranque la animación, el óvalo se dibuja directo sobre la pestaña activa
            if (sel != null && !liquid) Box(
                Modifier.offset { androidx.compose.ui.unit.IntOffset((if (placed) pl.value else sel.first.toFloat()).toInt(), 0) }.width(with(density) { (if (placed) (pr.value - pl.value).coerceAtLeast(0f) else sel.second.toFloat()).toDp() }).height(36.dp)
                    .background(Color(0xFFEDEE3B), RoundedCornerShape(99.dp))
            )
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                tabs.forEach { tab ->
                    val on = tab == selected
                    val c by androidx.compose.animation.animateColorAsState(if (on) Color(0xFF0C0C0C) else Color.White.copy(alpha = if (liquid) .9f else .78f), tween(250, easing = ease), label = "tabC")
                    Box(
                        Modifier.height(36.dp).onGloballyPositioned { pos[tab] = it.positionInParent().x.toInt() to it.size.width }
                            .clip(RoundedCornerShape(99.dp)).tap({ onSelect(tab) }, .95f).padding(horizontal = 16.dp),
                        contentAlignment = Alignment.Center
                    ) { Text(tab, style = ts(15, FontWeight.Bold, c), maxLines = 1) }
                }
            }
        }
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(nav: Nav) {
    if (!Store.loaded) { Loading(); return }
    val tabs = homeTabs()
    var tab by remember { mutableStateOf(nav.memory.text["homeTab"]?.takeIf { it in tabs } ?: L("Para vos", "For you")) }
    // con un canal en la portada, cada minuto se actualiza lo que está al aire
    var tick by remember { mutableStateOf(0) }
    val hasLive = Store.banners.any { it.channelId.isNotBlank() }
    LaunchedEffect(hasLive) { while (hasLive) { delay(60_000); tick++ } }
    val all = remember(tab, Store.titles, Store.banners, Store.live, tick) { slides(tab == L("Para vos", "For you"), tabMatch(tab)) }
    val rows = remember(tab, Store.titles, Store.myList, Store.progress, Store.colls, Store.top10, Store.featRows) { homeRows(tab) }
    if (Store.published().isEmpty()) { Empty(L("Todavía no hay títulos publicados.", "No titles published yet.")); return }
    val pillState = remember { TabsPill() }
    val listState = nav.memory.list("home")
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val scope = rememberCoroutineScope()
    val pick: (String) -> Unit = { tb -> if (tb != tab) { tab = tb; nav.memory.text["homeTab"] = tb; scope.launch { listState.scrollToItem(0) } } }

    val homeGlass = rememberGlassBackdrop()
    val topInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    androidx.compose.runtime.CompositionLocalProvider(LocalTabsPill provides pillState, LocalHomeGlass provides homeGlass) {
    Box(Modifier.fillMaxSize()) {
        // la lista se "graba" para que el vidrio de las categorías la muestre por detrás
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().then(if (GLASS_OK) Modifier.glassSource(homeGlass) else Modifier), contentPadding = PaddingValues(bottom = bottom + 96.dp)) {
            item(key = "hero-$tab") {
                if (all.isNotEmpty()) Hero(all, nav)
                else Spacer(Modifier.height(topInset + 112.dp))
            }
            items(rows, key = { "$tab-" + it.key }) { r -> RowSection(r, nav, tab) }
        }
        // al bajar, un velo oscuro arriba para que el logo, los íconos y las categorías se sigan leyendo
        val pinned by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 120 } }
        AnimatedVisibility(pinned, enter = fadeIn(tween(220)), exit = fadeOut(tween(180))) {
            Box(Modifier.fillMaxWidth().height(topInset + 150.dp).background(Brush.verticalGradient(
                0f to C.bg.copy(alpha = .96f), .55f to C.bg.copy(alpha = if (GLASS_OK) .78f else .94f), .82f to C.bg.copy(alpha = if (GLASS_OK) .3f else .6f), 1f to Color.Transparent
            )))
        }
        // logo, íconos y categorías: siempre arriba, fijos (las categorías son de vidrio y dejan ver lo que pasa por detrás)
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(top = 10.dp)) {
            TopIcons(nav); Spacer(Modifier.height(10.dp)); Tabs(tabs, tab, pick)
        }
    }
    }
}

/** Un canal en vivo en la portada: la foto de lo que está al aire, la etiqueta EN VIVO y el logo del canal. */
@Composable
private fun LiveSlide(slide: Slide, c: LiveCard, nav: Nav, logoW: androidx.compose.ui.unit.Dp) {
    val plain = c.plain && slide.image == c.ch.guideImage   // la miniatura ya trae el logo: se muestra entera
    Box(Modifier.fillMaxSize().background(Color.Black).tap({ val to = Screen.LiveTv(c.ch.id); if (Store.session == null) nav.go(Screen.Login(to)) else nav.go(to) }, 1f)) {
        if (plain) Img(slide.image, Modifier.align(androidx.compose.ui.BiasAlignment(0f, -.05f)).fillMaxWidth().aspectRatio(16f / 9f), crossfade = false)
        else if (slide.image.isNotBlank()) Img(slide.image, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, crossfade = false)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .55f), .2f to Color.Transparent, .5f to Color.Transparent, .74f to C.bg.copy(alpha = .55f), .9f to C.bg.copy(alpha = .94f), 1f to C.bg)))
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 26.dp, end = 26.dp, bottom = 50.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(L("●  EN VIVO", "●  LIVE"), style = ts(12, FontWeight.Bold, Color.White), modifier = Modifier.padding(bottom = 14.dp).background(Color(0xFFFF2E93), RoundedCornerShape(99.dp)).padding(horizontal = 12.dp, vertical = 5.dp))
            if (slide.headline.isNotBlank() || (!plain && c.ch.logo.isBlank())) Text(slide.headline.ifBlank { c.ch.name }, style = ts(34, FontWeight.Bold, Color.White).copy(textAlign = TextAlign.Center, lineHeight = 36.sp), maxLines = 2)
            else if (!plain) Img(c.ch.logo, Modifier.width(logoW).height(104.dp), scale = androidx.compose.ui.layout.ContentScale.Fit, alignment = Alignment.BottomCenter)
            if (slide.text.isNotBlank()) Text(slide.text, style = ts(16, color = Color.White.copy(alpha = .93f)).copy(textAlign = TextAlign.Center, lineHeight = 22.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Hero(all: List<Slide>, nav: Nav) {
    val cfg = LocalConfiguration.current
    val h = minOf(cfg.screenWidthDp * 1.78f, cfg.screenHeightDp * 0.82f).dp
    val pager = rememberPagerState { all.size }
    // pasa solo cada 7 s; si la persona lo está arrastrando, espera
    LaunchedEffect(pager.currentPage, pager.isScrollInProgress, all.size) {
        if (all.size > 1 && !pager.isScrollInProgress) { delay(7000); pager.animateScrollToPage((pager.currentPage + 1) % all.size) }
    }
    Box(Modifier.fillMaxWidth().height(h)) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { it }) { i ->
            val slide = all.getOrNull(i) ?: return@HorizontalPager
            slide.live?.let { c -> LiveSlide(slide, c, nav, (cfg.screenWidthDp * .74f).dp); return@HorizontalPager }
            val t = slide.t ?: return@HorizontalPager
            Box(Modifier.fillMaxSize().tap({ nav.go(Screen.Detail(t.id)) }, 1f)) {
                if (slide.image.isNotBlank()) Img(slide.image, Modifier.fillMaxSize(), alignment = Alignment.TopCenter, crossfade = false) else Placeholder(t, Modifier.fillMaxSize(), big = true)
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = .55f), .2f to Color.Transparent, .5f to Color.Transparent, .74f to C.bg.copy(alpha = .55f), .9f to C.bg.copy(alpha = .94f), 1f to C.bg
                )))
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 26.dp, end = 26.dp, bottom = 50.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (slide.headline.isNotBlank()) Text(slide.headline, style = ts(34, FontWeight.Bold, Color.White).copy(textAlign = TextAlign.Center, lineHeight = 36.sp), maxLines = 2)
                    else TitleLogo(t, (cfg.screenWidthDp * .74f).dp, 118.dp, 40)
                    val meta = listOfNotNull(
                        t.rating.ifBlank { null },
                        if (t.isSerie) t.seasons.size.takeIf { it > 0 }?.let { "$it ${L("temporada", "season")}${if (it == 1) "" else "s"}" } else t.duration.ifBlank { t.year.ifBlank { null } }
                    )
                    if (meta.isNotEmpty()) Text(meta.joinToString("     "), style = ts(14, color = Color.White.copy(alpha = .8f)), modifier = Modifier.padding(top = 18.dp))
                    if (slide.text.isNotBlank()) Text(
                        slide.text, style = ts(16, color = Color.White.copy(alpha = .93f)).copy(textAlign = TextAlign.Center, lineHeight = 22.sp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp)
                    )
                }
            }
        }
        // difuminado oscuro desde arriba para que se lean el logo, los íconos y las pestañas
        Box(Modifier.fillMaxWidth().height(230.dp).background(Brush.verticalGradient(
            0f to Color.Black.copy(alpha = .82f), .45f to Color.Black.copy(alpha = .5f), .75f to Color.Black.copy(alpha = .18f), 1f to Color.Transparent
        )))
        if (all.size > 1) Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            all.indices.forEach { i ->
                val on = i == pager.currentPage
                Box(Modifier.size(9.dp).background(if (on) Color.White else Color(0xFF5B5F78), CircleShape))
            }
        }
    }
}

/** Botón redondo de agregar / sacar de Mi lista (pide cuenta si no entró). */
@Composable
fun ListToggle(t: Title, nav: Nav, size: androidx.compose.ui.unit.Dp = 46.dp) {
    val scope = rememberCoroutineScope()
    val liked = t.id in Store.myList
    androidx.compose.foundation.layout.Box(
        Modifier.size(size).tap({ if (Store.session == null) nav.go(Screen.Login()) else scope.launch { Store.toggleList(t.id) } }, .9f)
            .clip(androidx.compose.foundation.shape.CircleShape).background(Color(0x9C3C3C42))
            .semantics { this.contentDescription = if (liked) L("Quitar de Mi lista", "Remove from My List") else L("Agregar a Mi lista", "Add to My List") },
        contentAlignment = Alignment.Center
    ) { com.realityvault.tv.LikeHeart(liked, size * .46f) }
}

/* ---------------- filas ---------------- */

@Composable
private fun RowSection(r: RowSpec, nav: Nav, tab: String) {
    if (r.kind == "coll") { if (r.coll?.full == true) CollFull(r, nav, tab) else CollBanner(r, nav); return }
    val cardW = (LocalConfiguration.current.screenWidthDp * .4f).coerceAtMost(220f).dp
    Column(Modifier.padding(top = 26.dp)) {
        Text(r.title, style = ts(19, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 20.dp, bottom = 12.dp))
        LazyRow(
            // cada pestaña tiene su propio scroll por fila (compartirlo trababa las filas al cambiar de género)
            state = nav.memory.list("row-$tab-" + r.key),
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(if (r.kind == "top") 6.dp else 12.dp)
        ) {
            if (r.kind == "feat") {
                itemsIndexed(r.feat, key = { i, _ -> "f$i" }) { _, (t, item) ->
                    FeatCard(t, item, Modifier.width(124.dp).aspectRatio(3f / 4.45f).tap({ nav.go(Screen.Detail(t.id)) }))
                }
            } else itemsIndexed(r.titles.distinctBy { it.id }, key = { _, t -> t.id }) { i, t ->
                when (r.kind) {
                    "wide" -> {
                        val p = if (r.key == "cont") Store.progress.firstOrNull { it.titleId == t.id } else null
                        WideCard(t, p, Modifier.width(212.dp).aspectRatio(16f / 9f).tap({
                            val tg = Store.playTarget(t)
                            if (r.key == "cont" && tg != null) nav.play(t, tg.url, tg.season, tg.episode) else nav.go(Screen.Detail(t.id))
                        }))
                    }
                    "top" -> Row(verticalAlignment = Alignment.Bottom) {
                        Text("${i + 1}", modifier = Modifier.offset(x = 10.dp, y = 8.dp), style = ts(92, FontWeight.Bold, C.accent).copy(drawStyle = Stroke(width = 4f)))
                        PosterCard(t, Modifier.width(112.dp).aspectRatio(2f / 3f).tap({ nav.go(Screen.Detail(t.id)) }).clip(RoundedCornerShape(9.dp)))
                    }
                    else -> PosterCard(t, Modifier.width(cardW).aspectRatio(2f / 3f).tap({ nav.go(Screen.Detail(t.id)) }).clip(RoundedCornerShape(5.dp)))
                }
            }
        }
    }
}

@Composable
fun WideCard(t: Title, p: com.realityvault.tv.Progress?, modifier: Modifier = Modifier) {
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(C.surface)) {
        if (t.wide.isNotBlank()) Img(t.wide, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
        if (p != null) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .55f to Color.Transparent, 1f to Color.Black.copy(alpha = .75f))))
            if (p.season != null) Text("${L("T", "S")}${p.season}:E${p.episode}", style = ts(10.5f, FontWeight.Bold, Color.White), modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 16.dp))
            val frac = p.positions[com.realityvault.tv.posKey(p.season, p.episode)]?.let { (tt, d) -> if (d > 0) (tt.toFloat() / d).coerceIn(0f, 1f) else null } ?: .45f
            Box(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 10.dp, bottom = 8.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .35f), RoundedCornerShape(9.dp))) {
                Box(Modifier.fillMaxWidth(frac).height(3.dp).background(Color.White, RoundedCornerShape(9.dp)))
            }
        }
    }
}

@Composable
fun FeatCard(t: Title, item: FeatItem, modifier: Modifier = Modifier) {
    val img = item.image.ifBlank { t.wide }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(C.surface)) {
        if (img.isNotBlank()) Img(img, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Transparent, .45f to Color.Transparent, 1f to Color.Black)))
        Column(Modifier.align(Alignment.BottomCenter).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (t.logo.isNotBlank()) Img(t.logo, Modifier.fillMaxWidth(.8f).height(32.dp), scale = ContentScale.Fit, alignment = Alignment.BottomCenter)
            else Text(t.title, style = ts(12, FontWeight.Bold, Color.White), maxLines = 2)
            if (item.label.isNotBlank()) { Spacer(Modifier.height(4.dp)); Text(item.label, style = ts(9, FontWeight.Bold, C.fg2), maxLines = 1) }
        }
    }
}

/* ---------------- colección "de borde a borde" con su fila (opcional, se elige en el panel) ---------------- */

@Composable
fun CollFull(r: RowSpec, nav: Nav, tab: String) {
    val c = r.coll ?: return
    val rowTs = c.rowItems.mapNotNull { id -> r.titles.firstOrNull { it.id == id } }.ifEmpty { r.titles }
    val col = c.colorArgb?.let { Color(it) } ?: Color(0xFF3A1230)
    // franja tipo HBO Max: color de fondo con un resplandor detrás del texto, y los pósters chicos en fila
    Box(Modifier.padding(top = 28.dp).fillMaxWidth().background(col)) {
        if (c.image.isNotBlank()) Img(c.image, Modifier.matchParentSize().graphicsLayer { alpha = .3f })
        Box(Modifier.matchParentSize().background(Brush.radialGradient(listOf(Color.White.copy(alpha = .26f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(160f, 140f), radius = 900f)))
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to Color.Black.copy(alpha = .4f))))
        Column(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().tap({ nav.go(Screen.Collection(c.id)) }, 1f).padding(start = 20.dp, end = 20.dp, top = 24.dp)) {
                Text(L("COLECCIÓN", "COLLECTION"), style = ts(10.5f, FontWeight.Bold, Color.White.copy(alpha = .8f)).copy(letterSpacing = 2.5.sp))
                if (c.logo.isNotBlank()) Img(c.logo, Modifier.padding(top = 8.dp).fillMaxWidth(.65f).height(64.dp), scale = ContentScale.Fit, alignment = Alignment.CenterStart)
                else Text(c.name, style = ts(26, FontWeight.Bold, Color.White).copy(lineHeight = 29.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                if (c.tagline.isNotBlank()) Text(c.tagline, style = ts(13.5f, color = Color.White.copy(alpha = .88f)).copy(lineHeight = 19.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                Text(L("Ver colección", "See collection"), style = ts(13, FontWeight.Bold, Color.Black),
                    modifier = Modifier.padding(top = 14.dp).background(Color.White, RoundedCornerShape(99.dp)).padding(horizontal = 18.dp, vertical = 9.dp))
            }
            LazyRow(
                state = nav.memory.list("row-$tab-" + r.key),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 22.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(rowTs, key = { _, t -> t.id }) { _, t ->
                    Column(Modifier.width(112.dp).tap({ nav.go(Screen.Detail(t.id)) })) {
                        PosterCard(t, Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                        Text(t.title, style = ts(12, FontWeight.Bold, Color.White.copy(alpha = .9f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
    }
}

/* ---------------- banner de colección (igual al de la web y la TV) ---------------- */

@Composable
private fun CollBanner(r: RowSpec, nav: Nav) {
    val c = r.coll ?: return
    val ps = r.titles.filter { it.poster.isNotBlank() }
    val bg = Color(0xFF15100F)
    val shape = RoundedCornerShape(14.dp)
    Box(Modifier.padding(top = 24.dp, start = 18.dp, end = 18.dp).fillMaxWidth().height(158.dp).tap({ nav.go(Screen.Collection(c.id)) }, .98f).clip(shape)) {
        // resplandor de color sacado de la imagen (como el desenfoque de color de la web)
        val tint = rememberTint(c.image.ifBlank { ps.firstOrNull()?.poster ?: "" })
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg, .45f to bg, 1f to tint.copy(alpha = .75f)))) {
            if (c.image.isNotBlank()) {
                Img(c.image, Modifier.fillMaxSize(), alignment = Alignment.CenterEnd)
            } else if (ps.isNotEmpty()) {
                // muro de pósters inclinado a la derecha; las filas se deslizan solas, una para cada lado
                val k = if (ps.size >= 4) (ps.size + 1) / 2 else ps.size
                val r1 = ps.take(k); val r2 = if (ps.size >= 4) ps.drop(k) else ps
                fun fill(a: List<Title>): List<Title> { val o = mutableListOf<Title>(); while (o.size < 7) o += a; return o.take(7) }
                val setPx = with(LocalDensity.current) { (7 * (70 + 10)).dp.toPx() }
                val inf = rememberInfiniteTransition(label = "coll")
                val f1 by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(70000, easing = LinearEasing)), label = "c1")
                val f2 by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(85000, easing = LinearEasing)), label = "c2")
                Column(
                    Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.7f).graphicsLayer { rotationZ = -9f; scaleX = 1.3f; scaleY = 1.3f; translationX = 40f }
                        .wrapContentSize(Alignment.CenterStart, unbounded = true),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(Modifier.graphicsLayer { translationX = -f1 * setPx }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val l = fill(r1); (l + l).forEach { t -> Img(t.poster, Modifier.width(70.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(7.dp)), crossfade = false) }
                    }
                    Row(Modifier.padding(start = 36.dp).graphicsLayer { translationX = -(1f - f2) * setPx }, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val l = fill(r2); (l + l).forEach { t -> Img(t.poster, Modifier.width(70.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(7.dp)), crossfade = false) }
                    }
                }
            }
            // difuminado del lado izquierdo, donde va el texto
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to bg, .30f to bg.copy(alpha = .96f), .46f to bg.copy(alpha = .78f), .62f to bg.copy(alpha = .38f), .80f to bg.copy(alpha = .08f), 1f to Color.Transparent)))
            Column(Modifier.align(Alignment.CenterStart).padding(start = 20.dp).fillMaxWidth(.56f)) {
                Text(L("COLECCIÓN", "COLLECTION"), style = ts(9.5f, FontWeight.Bold, C.accent).copy(letterSpacing = 2.sp))
                Text(c.name, style = ts(21, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                if (c.tagline.isNotBlank()) Text(c.tagline, style = ts(11, color = Color.White.copy(alpha = .75f)), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
                Text(
                    L("Ver colección", "See collection"), style = ts(11.5f, FontWeight.Bold, Color.Black),
                    modifier = Modifier.padding(top = 10.dp).background(Color.White, RoundedCornerShape(99.dp)).padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}

/* ---------------- estados vacíos ---------------- */

@Composable
fun Loading() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LocalLogo(Modifier.width(240.dp).height(40.dp)) }
}

@Composable
fun Empty(msg: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Text(if (Store.offline) L("Sin conexión a internet. Revisá tu red.", "No internet connection. Check your network.") else msg, style = ts(17, color = C.fg2).copy(textAlign = TextAlign.Center))
    }
}

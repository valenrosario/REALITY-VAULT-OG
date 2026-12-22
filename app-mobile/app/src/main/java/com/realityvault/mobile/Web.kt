package com.realityvault.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.*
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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.realityvault.tv.*
import com.realityvault.tv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* La app del celular con el diseño de la web: barra de vidrio arriba, pestañas, portada en tarjeta y filas de pósters. */

private val Lima = Color(0xFFE6F03C)
private val Vidrio = Color(0xFF17131A)

@Composable
private fun Modifier.vidrio(r: Dp) = clip(RoundedCornerShape(r)).background(Vidrio.copy(alpha = .8f)).border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = .28f), Color.White.copy(alpha = .1f))), RoundedCornerShape(r))

@Composable
private fun Poster(t: Title, w: Dp, nav: Nav) {
    Box(Modifier.width(w).aspectRatio(2f / 3f).tap({ nav.go(Screen.Detail(t.id)) }).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = .08f))) {
        if (t.poster.isNotBlank()) Img(t.poster, Modifier.fillMaxSize(), crossfade = false) else Placeholder(t, Modifier.fillMaxSize())
        if (t.isSoon) Text(L("Próximamente", "Coming soon"), style = ts(11, FontWeight.Bold, Color.White), modifier = Modifier.background(Color(0xE6120D10), RoundedCornerShape(bottomEnd = 8.dp)).padding(horizontal = 9.dp, vertical = 6.dp))
    }
}

@Composable
private fun Cabeza(t: String, n: Int, mas: Boolean, ok: () -> Unit = {}) = Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 34.dp, bottom = 13.dp), verticalAlignment = Alignment.Bottom) {
    Text(t, style = ts(18.5f, FontWeight.Bold, Color.White)); if (n > 0) Text("$n", style = ts(13, color = C.faint), modifier = Modifier.padding(start = 10.dp, bottom = 1.dp)); Spacer(Modifier.weight(1f))
    if (mas) Text(L("Ver todo", "See all"), style = ts(14, FontWeight.Bold, C.muted), modifier = Modifier.tap(ok))
}

@Composable
private fun WebInicio(nav: Nav) {
    val tabs = listOf(L("Todo", "All"), "Series", L("Películas", "Movies"), L("En vivo", "Live"), L("Próximamente", "Coming soon"))
    var tab by remember { mutableIntStateOf(0) }
    val ss = remember(tab) { slides(tab == 0) { t -> when (tab) { 1 -> t.isSerie; 2 -> !t.isSerie; else -> true } } }
    val rows = remember(tab) { homeRows(when (tab) { 1 -> "Series"; 2 -> L("Películas", "Movies"); else -> L("Para vos", "For you") }) }
    val pg = rememberPagerState { ss.size }
    val tints = ss.map { rememberTint(it.image) }
    // el fondo toma el color de cada banner, mezclado según por dónde vas arrastrando
    val fondo = { val p = pg.currentPage; val o = pg.currentPageOffsetFraction; val a = tints.getOrElse(p) { Color.Black }; val b = tints.getOrElse(p + if (o >= 0) 1 else -1) { a }; lerp(a, b, kotlin.math.abs(o)) }
    LaunchedEffect(pg.currentPage, pg.isScrollInProgress) { if (!pg.isScrollInProgress && ss.size > 1) { delay(7000); pg.animateScrollToPage((pg.currentPage + 1) % ss.size) } }
    val st = nav.memory.list("web-home"); val cfg = LocalConfiguration.current
    Box(Modifier.fillMaxSize().background(Color.Black).drawBehind { val y = if (st.firstVisibleItemIndex > 0) 2000f else st.firstVisibleItemScrollOffset.toFloat(); translate(top = -y) { drawRect(Brush.verticalGradient(0f to lerp(fondo(), Color.Black, .25f), 1f to Color.Black, endY = 720.dp.toPx())) } }) {
        LazyColumn(state = st, contentPadding = PaddingValues(top = topPad + 66.dp, bottom = 50.dp)) {
            item(key = "tabs") { LazyRow(contentPadding = PaddingValues(horizontal = 16.dp)) { itemsIndexed(tabs) { i, x ->
                val on by animateFloatAsState(if (i == tab) 1f else 0f, tween(220), label = "tb")
                Box(Modifier.tap({ tab = i }).drawBehind { drawRoundRect(Lima.copy(alpha = on), cornerRadius = CornerRadius(size.height)) }.padding(horizontal = 18.dp).height(40.dp), contentAlignment = Alignment.Center) { Text(x, style = ts(15.5f, FontWeight.Bold, lerp(Color.White.copy(alpha = .72f), Color.Black, on))) }
            } } }
            item(key = "hero") {
                HorizontalPager(pg, Modifier.padding(top = 14.dp).fillMaxWidth().height((cfg.screenWidthDp * 1.3f).dp), contentPadding = PaddingValues(horizontal = 16.dp), pageSpacing = 10.dp) { i ->
                    val s = ss[i]; val t = s.t
                    Box(Modifier.fillMaxSize().tap({ if (t != null) nav.go(Screen.Detail(t.id)) else s.live?.let { nav.go(Screen.LiveTv(it.ch.id)) } }, .98f).clip(RoundedCornerShape(26.dp)).background(Color(0xFF17131A))) {
                        Img(s.image, Modifier.fillMaxSize().graphicsLayer { val o = (pg.currentPage - i) + pg.currentPageOffsetFraction; translationX = o * size.width * .22f; scaleX = 1.08f; scaleY = 1.08f }, crossfade = false)
                        Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(.42f to Color.Transparent, .78f to Color.Black.copy(alpha = .72f), 1f to Color.Black.copy(alpha = .94f))) })
                        Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                            if (s.live != null) Text(L("EN VIVO", "LIVE"), style = ts(12, FontWeight.Bold, Color.White), modifier = Modifier.padding(bottom = 10.dp).background(Color(0xFFFF2E93), RoundedCornerShape(99.dp)).padding(horizontal = 11.dp, vertical = 5.dp))
                            if (t != null && s.headline.isBlank()) TitleLogo(t, 220.dp, 92.dp, 32, Alignment.BottomStart) else Text(s.headline.ifBlank { s.live?.ch?.name.orEmpty() }, style = ts(32, FontWeight.Bold, Color.White).copy(lineHeight = 34.sp))
                            if (s.text.isNotBlank()) Text(s.text, style = ts(15, color = Color.White.copy(alpha = .9f)).copy(lineHeight = 20.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
                            Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Pastilla(if (s.live != null) L("Ver canal", "Watch channel") else if (t?.isSoon == true) L("Ver más", "More") else L("Ver ahora", "Watch now"), Ic.play) { if (t != null) nav.go(Screen.Detail(t.id)) }
                                Spacer(Modifier.weight(1f)); Text("${i + 1} · ${ss.size}", style = ts(15, FontWeight.Bold, C.accent))
                            }
                        }
                    }
                }
            }
            items(rows, key = { it.key }) { r ->
                if (r.kind == "coll") Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 36.dp).fillMaxWidth().height(340.dp).tap({ nav.go(Screen.Collection(r.coll!!.id)) }, .98f).clip(RoundedCornerShape(22.dp)).background(r.coll?.colorArgb?.let { Color(it) } ?: Color(0xFF3A1016))) {
                    if (r.coll?.image?.isNotBlank() == true) Img(r.coll.image, Modifier.fillMaxSize()) else PosterWall(r.titles, Modifier.fillMaxSize())
                    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.2f to Color.Transparent, 1f to Color.Black.copy(alpha = .88f))))
                    Column(Modifier.align(Alignment.BottomStart).padding(22.dp)) { Text(L("Colección", "Collection"), style = ts(13.5f, color = Color.White.copy(alpha = .8f))); Text(r.title, style = ts(25, FontWeight.Bold, Color.White), modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)); Pastilla(L("Ver colección", "See collection"), null) { nav.go(Screen.Collection(r.coll!!.id)) } }
                } else Column {
                    val l = if (r.kind == "feat") r.feat.map { it.first } else r.titles
                    Cabeza(r.title, if (r.kind == "poster") l.size else 0, r.kind == "poster")
                    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(if (r.kind == "top") 4.dp else 10.dp)) { itemsIndexed(l.distinctBy { it.id }, key = { _, t -> t.id }) { i, t -> when (r.kind) {
                        "wide" -> WideCard(t, Store.progress.firstOrNull { it.titleId == t.id && r.key == "cont" }, Modifier.width(236.dp).aspectRatio(16f / 9f).tap({ nav.go(Screen.Detail(t.id)) }))
                        "top" -> Row(verticalAlignment = Alignment.Bottom) { Text("${i + 1}", style = ts(96, FontWeight.Bold, C.accent), modifier = Modifier.offset(x = 10.dp, y = 10.dp)); Poster(t, 122.dp, nav) }
                        else -> Poster(t, 156.dp, nav)
                    } } }
                }
            }
        }
    }
}

@Composable
private fun Pastilla(text: String, icon: ImageVector?, m: Modifier = Modifier, ok: () -> Unit) = Row(m.tap(ok, .95f).background(Color.White, RoundedCornerShape(99.dp)).height(46.dp).padding(horizontal = 21.dp), verticalAlignment = Alignment.CenterVertically) {
    if (icon != null) { Icon(icon, null, tint = Color.Black, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(9.dp)) }; Text(text, style = ts(15, FontWeight.Bold, Color.Black))
}

@Composable
private fun WebFicha(id: String, nav: Nav) {
    val t = Store.byId(id) ?: return; val cfg = LocalConfiguration.current; val scope = rememberCoroutineScope()
    val prog = Store.progress.firstOrNull { it.titleId == id }; val foto = t.backdropMobile.ifBlank { t.bg }; val tint = lerp(rememberTint(foto), Color.Black, .55f)
    var temp by remember(id) { mutableIntStateOf(t.seasons.indexOfFirst { it.number == prog?.season }.coerceAtLeast(0)) }; var abre by remember { mutableStateOf(false) }
    val st = nav.memory.list("web-$id"); val alto = (cfg.screenHeightDp * .74f).dp
    Box(Modifier.fillMaxSize().background(tint)) {
        Box(Modifier.fillMaxWidth().height(alto).graphicsLayer { translationY = if (st.firstVisibleItemIndex > 0) -size.height else -st.firstVisibleItemScrollOffset * .55f }) {
            Img(foto, Modifier.fillMaxSize(), alignment = BiasAlignment(.35f, 0f), crossfade = false)
            Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(0f to tint.copy(alpha = .5f), .2f to Color.Transparent, .36f to Color.Transparent, .72f to tint.copy(alpha = .84f), 1f to tint)) })
        }
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = 60.dp)) {
            item { Column(Modifier.padding(start = 16.dp, end = 16.dp, top = (cfg.screenHeightDp * .37f).dp)) {
                TitleLogo(t, 340.dp, 118.dp, 40, Alignment.BottomStart)
                Text(datos(t), style = ts(14, FontWeight.Bold, Color.White), modifier = Modifier.padding(top = 18.dp))
                Text(t.description, style = ts(16, color = Color.White.copy(alpha = .92f)).copy(lineHeight = 23.sp), maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val tg = Store.playTarget(t); if (tg != null) Pastilla(tg.label, Ic.play) { nav.play(t, tg.url, tg.season, tg.episode) } else Pastilla(L("Avisame", "Notify me"), null) {}
                    Row(Modifier.vidrio(99.dp).height(46.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).tap({ scope.launch { Store.toggleList(t.id) } }), contentAlignment = Alignment.Center) { LikeHeart(t.id in Store.myList, 21.dp) }
                        Box(Modifier.width(1.dp).height(20.dp).background(Color.White.copy(alpha = .25f)))
                        Box(Modifier.size(44.dp).tap({ nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) }), contentAlignment = Alignment.Center) { Icon(Ic.film, L("Tráiler", "Trailer"), tint = Color.White, modifier = Modifier.size(20.dp)) }
                    }
                }
            } }
            val s = t.seasons.getOrNull(temp)
            if (s != null) {
                item { Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 34.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(L("Episodios", "Episodes"), style = ts(20, FontWeight.Bold, Color.White), modifier = Modifier.weight(1f))
                    Row(Modifier.tap({ abre = !abre }).vidrio(12.dp).height(42.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) { Text(L("Temporada ${s.number}", "Season ${s.number}"), style = ts(14, FontWeight.Bold, Color.White)); Icon(Ic.chevron, null, tint = Color.White, modifier = Modifier.padding(start = 8.dp).size(12.dp).rotate(90f)) } }
                    AnimatedVisibility(abre) { LazyRow(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { itemsIndexed(t.seasons) { i, x -> Chip("${x.number}", i == temp) { temp = i; abre = false } } } } }
                itemsIndexed(s.episodes, key = { _, e -> "$temp-${e.number}" }) { _, e -> Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).tap({ if (e.ready) nav.play(t, e.url, s.number, e.number) }, .98f)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = .08f))) { Img(e.thumb.ifBlank { t.wide }, Modifier.fillMaxSize())
                        Box(Modifier.align(Alignment.Center).size(46.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) { Icon(Ic.play, null, tint = Color.Black, modifier = Modifier.size(16.dp)) }
                        prog?.positions?.get(posKey(s.number, e.number))?.let { p -> Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(p.first.toFloat() / p.second.coerceAtLeast(1)).height(4.dp).background(C.accent)) } }
                    Text(L("Episodio ${e.number}", "Episode ${e.number}") + if (e.duration.isNotBlank()) ", ${e.duration}" else "", style = ts(13, color = Color.White.copy(alpha = .65f)), modifier = Modifier.padding(top = 10.dp))
                    Text(e.title.ifBlank { L("Episodio ${e.number}", "Episode ${e.number}") }, style = ts(16, FontWeight.Bold, Color.White), modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
                } }
            }
            if (t.cast.isNotEmpty()) item { Cabeza(L("Reparto", "Cast"), 0, false); LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(t.cast) { c -> Column(Modifier.width(112.dp).tap({ nav.go(Screen.Person(c.name)) }), horizontalAlignment = Alignment.CenterHorizontally) { Box(Modifier.size(112.dp).clip(CircleShape).background(Color.White.copy(alpha = .12f)), contentAlignment = Alignment.Center) { Text(c.name.take(1), style = ts(30, FontWeight.Bold)); if (c.photo.isNotBlank()) Img(c.photo, Modifier.fillMaxSize()) }; Text(c.name, style = ts(13.5f, FontWeight.Bold, Color.White), maxLines = 1, modifier = Modifier.padding(top = 8.dp)) } } } }
            item { Cabeza(L("Más como esto", "More like this"), 0, false); LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(Store.published().filter { o -> o.id != id }.sortedByDescending { o -> o.genres.count { it in t.genres } }.take(10)) { Poster(it, 128.dp, nav) } } }
        }
    }
}

@Composable
private fun WebBuscar(nav: Nav) {
    var q by remember { mutableStateOf("") }; val pub = Store.published(); val res = remember(q) { if (q.isBlank()) Store.top10.mapNotNull { Store.byId(it) } else searchTitles(q, pub).take(30) }
    Column(Modifier.fillMaxSize().background(Color.Black).padding(top = topPad + 96.dp)) {
        BasicTextField(q, { q = it }, textStyle = ts(27, FontWeight.Bold, Color.White), singleLine = true, cursorBrush = SolidColor(Lima), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { inner -> Column { Box { if (q.isEmpty()) Text(L("Buscá por título o persona", "Search titles or people"), style = ts(27, FontWeight.Bold, Color.White.copy(alpha = .3f)), maxLines = 1); inner() }; Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .5f))) } }
        Text(if (q.isBlank()) L("Búsquedas populares", "Popular searches") else L("Resultados", "Results"), style = ts(23, FontWeight.Bold, Color.White), modifier = Modifier.padding(start = 16.dp, top = 34.dp, bottom = 14.dp))
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 50.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { items(res, key = { it.id }) { t -> WideCard(t, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f).tap({ nav.go(Screen.Detail(t.id)) })) } }
    }
}

@Composable
fun WebApp(nav: Nav) {
    BackHandler { if (!nav.back() && nav.top != Screen.Home) nav.section(Screen.Home) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(nav.top, transitionSpec = {
            // la ficha sube desde abajo y la pantalla anterior queda un paso atrás; al volver, el mismo camino al revés
            when { nav.dir > 0 -> slideInVertically(spring(1f, 260f)) { it } togetherWith (scaleOut(spring(1f, 260f), .92f) + fadeOut(tween(420), .3f)); nav.dir < 0 -> (scaleIn(spring(1f, 260f), .92f) + fadeIn(tween(300), .3f)) togetherWith slideOutVertically(spring(1f, 260f)) { it }; else -> fadeIn(tween(240)) togetherWith fadeOut(tween(180)) }.apply { targetContentZIndex = if (nav.dir < 0) -1f else 1f }
        }, label = "web") { s -> when (s) { is Screen.Detail -> WebFicha(s.id, nav); Screen.Search -> WebBuscar(nav); else -> WebInicio(nav) } }
        Row(Modifier.padding(start = 12.dp, end = 12.dp, top = topPad).fillMaxWidth().vidrio(20.dp).height(54.dp).padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.site_logo_w), null, Modifier.tap({ nav.section(Screen.Home) }).height(19.dp), contentScale = ContentScale.FillHeight); Spacer(Modifier.weight(1f))
            Box(Modifier.size(44.dp).tap({ nav.section(Screen.Search) }), contentAlignment = Alignment.Center) { Icon(Ic.search, L("Buscar", "Search"), tint = Color.White, modifier = Modifier.size(21.dp)) }
            Box(Modifier.size(44.dp).tap({ nav.section(Screen.MyList) }), contentAlignment = Alignment.Center) { Icon(Ic.heart, L("Mi lista", "My List"), tint = Color.White, modifier = Modifier.size(23.dp)) }
            AvatarButton(nav, Modifier.padding(start = 4.dp))
        }
    }
}

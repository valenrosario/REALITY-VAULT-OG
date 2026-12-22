package com.realityvault.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.realityvault.tv.*
import com.realityvault.tv.R
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/* Cuatro diseños para el celular. En todos queda igual la barra de vidrio de abajo. */

private fun cl(x: Float) = x.coerceIn(0f, 1f)
private val BarraAlto = 110.dp

@Composable
fun OpcionApp(nav: Nav, n: Int) {
    val haze = remember { dev.chrisbanes.haze.HazeState() }; val glass = rememberGlassBackdrop()
    BackHandler { if (!nav.back() && nav.top != Screen.Home) nav.section(Screen.Home) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AnimatedContent(nav.top, Modifier.fillMaxSize().glassSource(glass), transitionSpec = {
            (when { nav.dir > 0 -> (slideInVertically(spring(.95f, 300f)) { it / 5 } + fadeIn(tween(240))) togetherWith (fadeOut(tween(260)) + scaleOut(spring(1f, 300f), .95f))
                nav.dir < 0 -> (fadeIn(tween(260)) + scaleIn(spring(1f, 300f), .95f)) togetherWith (slideOutVertically(spring(1f, 300f)) { it / 5 } + fadeOut(tween(200)))
                else -> fadeIn(tween(240)) togetherWith fadeOut(tween(180)) }).apply { targetContentZIndex = if (nav.dir < 0) -1f else 1f } using SizeTransform(false)
        }, label = "op") { s ->
            val id = (s as? Screen.Detail)?.id
            when (n) { 1 -> if (id != null) Vitrina2(id, nav) else Vitrina(nav); 2 -> if (id != null) Mosaico2(id, nav) else Mosaico(nav); 3 -> if (id != null) Bloques2(id, nav) else Bloques(nav); else -> if (id != null) Cine2(id, nav) else Cine(nav) }
        }
        Box(Modifier.align(Alignment.BottomCenter)) { BottomBar(nav, haze, glass) }
    }
}

/* ---------------- piezas ---------------- */

@Composable
private fun Foto(url: String, m: Modifier, al: Alignment = Alignment.Center) = Img(url, m, alignment = al, crossfade = false)

/** Color de ambiente: la misma foto en chiquito, estirada. Desenfoca en cualquier celular sin costo. */
@Composable
private fun Niebla(url: String, m: Modifier) {
    val ctx = LocalContext.current
    AsyncImage(remember(url) { ImageRequest.Builder(ctx).data(url).size(20).memoryCacheKey("n:$url").precision(coil.size.Precision.EXACT).crossfade(false).build() }, null, m.graphicsLayer { scaleX = 1.25f; scaleY = 1.25f }, contentScale = ContentScale.Crop, filterQuality = FilterQuality.High)
}

@Composable
private fun Logo(m: Modifier = Modifier, h: Dp = 19.dp, tint: Color = Color.White) = Image(androidx.compose.ui.res.painterResource(R.drawable.site_logo_w), "Reality Vault", m.height(h), contentScale = ContentScale.FillHeight, colorFilter = ColorFilter.tint(tint))

@Composable
private fun Redondo(icon: ImageVector, fondo: Color = Color.White.copy(alpha = .16f), tint: Color = Color.White, s: Dp = 50.dp, ok: () -> Unit) = Box(Modifier.size(s).tap(ok, .9f).background(fondo, CircleShape), contentAlignment = Alignment.Center) { Icon(icon, null, tint = tint, modifier = Modifier.size(s * .42f)) }

@Composable
private fun Ver(t: Title, nav: Nav, m: Modifier = Modifier, fondo: Color = Color.White, tinta: Color = Color.Black, r: Dp = 99.dp, h: Dp = 50.dp) {
    val tg = Store.playTarget(t)
    Row(m.tap({ if (tg != null) nav.play(t, tg.url, tg.season, tg.episode) }, .96f).height(h).background(if (tg != null) fondo else fondo.copy(alpha = .25f), RoundedCornerShape(r)).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (tg != null) { Icon(Ic.play, null, tint = tinta, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(9.dp)) }
        Text(tg?.label ?: L("Próximamente", "Coming soon"), style = ns(16.5f, FontWeight.Bold, if (tg != null) tinta else Color.White), maxLines = 1)
    }
}
@Composable
private fun MasLista(t: Title, fondo: Color = Color.White.copy(alpha = .16f), tint: Color = Color.White, s: Dp = 50.dp) { val sc = rememberCoroutineScope(); Redondo(if (t.id in Store.myList) Ic.check else Ic.plus, fondo, tint, s) { sc.launch { Store.toggleList(t.id) } } }

@Composable private fun MarcaC(t: Title, w: Dp, h: Dp, z: Int) { var mal by remember(t.id) { mutableStateOf(false) }
    if (t.logo.isNotBlank() && !mal) AsyncImage(t.logo.let { if ("image.tmdb.org" in it && it.endsWith(".svg")) it.dropLast(3) + "png" else it }, t.title, Modifier.size(w, h), contentScale = ContentScale.Fit, alignment = Alignment.BottomCenter, onError = { mal = true })
    else Text(t.title, style = nd(z).copy(textAlign = TextAlign.Center), maxLines = 3) }

private fun Title.foto() = backdropMobile.ifBlank { bg }
private fun hoy(): List<Title> = slides(false).mapNotNull { it.t }.distinctBy { it.id }.ifEmpty { Store.published().take(8) }
private fun Title.queda(): Pair<Float, String>? = Store.progress.firstOrNull { it.titleId == id }?.let { p -> p.positions.values.maxByOrNull { it.first }?.let { (a, b) -> a.toFloat() / b.coerceAtLeast(1) to (if (p.season != null) "T${p.season}:E${p.episode}. " else "") + L("Quedan ${((b - a) / 60).coerceAtLeast(1)} min", "${((b - a) / 60).coerceAtLeast(1)} min left") } }
private fun parecidos(t: Title) = Store.published().filter { it.id != t.id && !it.isSoon }.sortedByDescending { o -> o.genres.count { it in t.genres } * 2 + if (o.isSerie == t.isSerie) 1 else 0 }.take(12)
@Composable private fun arranque(t: Title) = remember(t.id) { mutableIntStateOf(t.seasons.indexOfFirst { s -> s.number == Store.progress.firstOrNull { it.titleId == t.id }?.season }.coerceAtLeast(0)) }

@Composable
private fun Afiche(t: Title, m: Modifier, r: Dp, nav: Nav) = Box(m.tap({ nav.go(Screen.Detail(t.id)) }).clip(RoundedCornerShape(r)).background(Color.White.copy(alpha = .08f))) { if (t.poster.isNotBlank()) Foto(t.poster, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize()) }

@Composable
private fun Seguir(t: Title, w: Dp, r: Dp, nav: Nav, tinta: Color = Color.White) = Column(Modifier.width(w).tap({ nav.go(Screen.Detail(t.id)) })) {
    val q = t.queda()
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(r)).background(Color.White.copy(alpha = .08f))) {
        Foto(t.wide, Modifier.fillMaxSize())
        if (q != null) Box(Modifier.align(Alignment.BottomCenter).padding(10.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = .35f))) { Box(Modifier.fillMaxWidth(q.first).fillMaxHeight().background(Color.White)) }
    }
    Text(t.title, style = ns(14.5f, FontWeight.Bold, tinta), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp)); if (q != null) Text(q.second, style = ns(13, color = tinta.copy(alpha = .65f)), maxLines = 1)
}

/* ======================================================================
   1. Vitrina: afiches grandes que giran al pasarlos; el color del afiche tiñe toda la pantalla
   ====================================================================== */

@Composable
private fun Vitrina(nav: Nav) {
    val l = remember { hoy() }; val rows = remember { homeRows() }
    val pg = rememberPagerState(nav.memory.text["vit"]?.toIntOrNull() ?: 1) { l.size }; val st = nav.memory.list("vit"); val w = LocalConfiguration.current.screenWidthDp.dp
    LaunchedEffect(pg.currentPage) { nav.memory.text["vit"] = "${pg.currentPage}" }
    Box(Modifier.fillMaxSize()) {
        for (i in l.indices) if (abs(i - pg.currentPage) <= 1) key(l[i].id) { Niebla(l[i].poster, Modifier.fillMaxSize().graphicsLayer { alpha = cl(1f - abs((pg.currentPage - i) + pg.currentPageOffsetFraction)) }) }
        Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = .30f)); drawRect(Brush.verticalGradient(.35f to Color.Transparent, 1f to Color.Black.copy(alpha = .72f))) })
        LazyColumn(state = st, contentPadding = PaddingValues(top = topPad + 6.dp, bottom = BarraAlto)) {
            item { Box(Modifier.fillMaxWidth().height(34.dp), contentAlignment = Alignment.Center) { Logo() } }
            item {
                val pw = 268.dp
                HorizontalPager(pg, Modifier.padding(top = 20.dp).fillMaxWidth().height(pw * 1.5f + 10.dp), contentPadding = PaddingValues(horizontal = (w - pw) / 2), pageSize = PageSize.Fixed(pw), beyondViewportPageCount = 2) { i ->
                    Box(Modifier.fillMaxSize().zIndex(-abs(i - pg.currentPage).toFloat()).graphicsLayer {
                        val o = (pg.currentPage - i) + pg.currentPageOffsetFraction; val a = abs(o).coerceAtMost(1.6f)
                        cameraDistance = 11f * density; rotationY = (o * 42f).coerceIn(-52f, 52f); val z = 1f - .17f * a; scaleX = z; scaleY = z; translationX = o * size.width * .30f; shadowElevation = 0f
                    }.drawWithContent { drawContent(); val o = abs((pg.currentPage - i) + pg.currentPageOffsetFraction); if (o > 0f) drawRoundRect(Color.Black.copy(alpha = cl(o) * .38f), cornerRadius = CornerRadius(20.dp.toPx())) }) { Afiche(l[i], Modifier.fillMaxWidth().aspectRatio(2f / 3f), 20.dp, nav) }
                }
            }
            item {
                val t = l[pg.currentPage]
                Column(Modifier.fillMaxWidth().padding(horizontal = 30.dp, vertical = 16.dp).graphicsLayer { alpha = cl(1f - abs(pg.currentPageOffsetFraction) * 2.2f) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(datos(t), style = ns(14.5f, color = Color.White.copy(alpha = .8f)), maxLines = 1)
                    Text(t.tagline.ifBlank { t.description }, style = ns(16).copy(lineHeight = 21.sp, textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp).heightIn(min = 42.dp))
                    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { MasLista(t); Ver(t, nav, Modifier.widthIn(min = 176.dp)); Redondo(Ic.info) { nav.go(Screen.Detail(t.id)) } }
                }
            }
            items(rows.filter { it.kind != "coll" }, key = { it.key }) { r ->
                Text(r.title, style = ns(21, FontWeight.Bold), modifier = Modifier.padding(start = 22.dp, top = 26.dp, bottom = 13.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) { items(r.titles.ifEmpty { r.feat.map { it.first } }.distinctBy { it.id }, key = { it.id }) { t -> if (r.key == "cont") Seguir(t, 250.dp, 16.dp, nav) else Afiche(t, Modifier.width(138.dp).aspectRatio(2f / 3f), 14.dp, nav) } }
            }
        }
    }
}

@Composable
private fun Vitrina2(id: String, nav: Nav) {
    val t = Store.byId(id) ?: return; val st = nav.memory.list("v2$id"); var temp by arranque(t); val s = t.seasons.getOrNull(temp)
    val off = { if (st.firstVisibleItemIndex > 0) 700f else st.firstVisibleItemScrollOffset.toFloat() }
    Box(Modifier.fillMaxSize()) {
        Niebla(t.poster, Modifier.fillMaxSize()); Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = .36f + .3f * cl(off() / 700f))) })
        LazyColumn(state = st, contentPadding = PaddingValues(top = topPad + 14.dp, bottom = BarraAlto)) {
            item { Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.graphicsLayer { val p = cl(off() / 700f); cameraDistance = 11f * density; rotationX = p * 38f; val z = 1f - .2f * p; scaleX = z; scaleY = z; alpha = 1f - .6f * p; translationY = off() * .35f; transformOrigin = TransformOrigin(.5f, 1f) }) { Foto(t.poster, Modifier.width(226.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(20.dp))) }
                Text(datos(t), style = ns(14.5f, color = Color.White.copy(alpha = .8f)), modifier = Modifier.padding(top = 22.dp))
                Text(t.description, style = ns(16).copy(lineHeight = 22.sp, textAlign = TextAlign.Center), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { MasLista(t); Ver(t, nav, Modifier.widthIn(min = 176.dp)); Redondo(Ic.clapper) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) } }
            } }
            if (s != null) {
                item { LazyRow(Modifier.padding(top = 32.dp, bottom = 6.dp), contentPadding = PaddingValues(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) { itemsIndexed(t.seasons) { i, x -> Text(L("Temporada ${x.number}", "Season ${x.number}"), style = ns(19, FontWeight.Bold, Color.White.copy(alpha = if (i == temp) 1f else .45f)), modifier = Modifier.tap({ temp = i })) } } }
                items(s.episodes, key = { "$temp-${it.number}" }) { e -> Row(Modifier.fillMaxWidth().tap({ if (e.ready) nav.play(t, e.url, s.number, e.number) }, .98f).padding(horizontal = 22.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    Foto(e.thumb.ifBlank { t.wide }, Modifier.width(150.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(13.dp)))
                    Column(Modifier.padding(start = 14.dp)) { Text("${e.number}. ${e.title}", style = ns(15.5f, FontWeight.Bold).copy(lineHeight = 19.sp), maxLines = 2, overflow = TextOverflow.Ellipsis); Text(e.duration, style = ns(13.5f, color = Color.White.copy(alpha = .65f)), modifier = Modifier.padding(top = 3.dp)) }
                } }
            }
            item { Text(L("Parecidos", "More like this"), style = ns(21, FontWeight.Bold), modifier = Modifier.padding(start = 22.dp, top = 26.dp, bottom = 13.dp)); LazyRow(contentPadding = PaddingValues(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(13.dp)) { items(parecidos(t)) { Afiche(it, Modifier.width(138.dp).aspectRatio(2f / 3f), 14.dp, nav) } } }
        }
        Box(Modifier.padding(start = 14.dp, top = topPad)) { Redondo(Ic.back, Color.Black.copy(alpha = .28f), s = 42.dp) { nav.back() } }
    }
}

/* ======================================================================
   2. Mosaico: todo el catálogo como una pared de fotos, de borde a borde
   ====================================================================== */

private val Hueco = 3.dp

@Composable
private fun Pieza(t: Title, m: Modifier, afiche: Boolean, nav: Nav, logo: Boolean = false) {
    val a = remember { Animatable(0f) }; LaunchedEffect(Unit) { a.animateTo(1f, tween(420)) }
    Box(m.graphicsLayer { alpha = a.value; val z = .96f + .04f * a.value; scaleX = z; scaleY = z }.tap({ nav.go(Screen.Detail(t.id)) }, .98f).clipToBounds().background(Color(0xFF121014))) {
        Foto(if (afiche) t.poster else if (logo) t.foto() else t.wide, Modifier.fillMaxSize())
        if (logo) { Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.45f to Color.Transparent, 1f to Color.Black.copy(alpha = .8f)))); Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) { Marca(t, 220.dp, 84.dp, 34); Text(datos(t), style = ns(14, color = Color.White.copy(alpha = .8f)), maxLines = 1, modifier = Modifier.padding(top = 10.dp)) } }
    }
}

@Composable
private fun Mosaico(nav: Nav) {
    val gs = remember { listOf(L("Todo", "All"), "Series", L("Películas", "Movies")) + Store.published().flatMap { it.genres }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5).map { it.key } }
    var g by remember { mutableIntStateOf(0) }; val st = nav.memory.list("mos$g"); val w = LocalConfiguration.current.screenWidthDp.dp
    val l = remember(g) { val p = Store.published().filter { t -> when (g) { 0 -> true; 1 -> t.isSerie; 2 -> !t.isSerie; else -> gs[g] in t.genres } }; (hoy().filter { it in p } + p.filter { !it.isSoon } + p).distinctBy { it.id } }
    // el dibujo de la pared se repite: una foto grande, un afiche con dos apaisadas, tres afiches, dos afiches grandes…
    val filas = remember(l) { val r = mutableListOf<Pair<Int, List<Title>>>(); var i = 0; var k = 0; val c = listOf(1, 3, 3, 2, 1, 3, 3, 2); while (i < l.size) { val n = c[k % 8]; r += (k % 8) to l.subList(i, minOf(i + n, l.size)); i += n; k++ }; r }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LazyColumn(state = st, verticalArrangement = Arrangement.spacedBy(Hueco), contentPadding = PaddingValues(bottom = BarraAlto)) {
            itemsIndexed(filas) { n, (k, x) -> val c = (w - Hueco) / 2; when {
                x.size == 1 -> Pieza(x[0], Modifier.fillMaxWidth().height(if (n == 0) 560.dp else if (k == 4) 300.dp else 460.dp), false, nav, true)
                x.size == 2 -> Row(horizontalArrangement = Arrangement.spacedBy(Hueco)) { x.forEach { Pieza(it, Modifier.width(c).aspectRatio(2f / 3f), true, nav) } }
                k == 1 || k == 5 -> { val a = w * .43f; val h = a * 1.5f; val f = @Composable { Pieza(x[0], Modifier.width(a).height(h), true, nav) }; val d = @Composable { Column(verticalArrangement = Arrangement.spacedBy(Hueco)) { listOf(x[1], x[2]).forEach { Pieza(it, Modifier.width(w - a - Hueco).height((h - Hueco) / 2), false, nav) } } }
                    Row(horizontalArrangement = Arrangement.spacedBy(Hueco)) { if (k == 1) { f(); d() } else { d(); f() } } }
                else -> { val q = (w - Hueco * 2) / 3; Row(horizontalArrangement = Arrangement.spacedBy(Hueco)) { x.forEach { Pieza(it, Modifier.width(q).aspectRatio(2f / 3f), true, nav) } } }
            } }
        }
        Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .78f), .6f to Color.Black.copy(alpha = .4f), 1f to Color.Transparent)).padding(top = topPad + 4.dp, bottom = 34.dp)) {
            LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) { itemsIndexed(gs) { i, x -> val a by animateFloatAsState(if (i == g) 1f else .55f, label = "g"); Text(x, style = nd(23), modifier = Modifier.graphicsLayer { alpha = a }.tap({ g = i })) } }
        }
    }
}

@Composable
private fun Mosaico2(id: String, nav: Nav) {
    val t = Store.byId(id) ?: return; val st = nav.memory.list("m2$id"); var temp by arranque(t); val s = t.seasons.getOrNull(temp); val w = LocalConfiguration.current.screenWidthDp.dp; val c = (w - Hueco) / 2
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = BarraAlto)) {
            item { Box(Modifier.fillMaxWidth().height(560.dp).clipToBounds()) {
                Foto(t.foto(), Modifier.fillMaxSize().graphicsLayer { translationY = st.firstVisibleItemScrollOffset * .4f })
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .4f), .2f to Color.Transparent, .5f to Color.Transparent, 1f to Color.Black)))
                Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) { Marca(t, 270.dp, 104.dp, 40); Text(datos(t), style = ns(14.5f, color = Color.White.copy(alpha = .8f)), modifier = Modifier.padding(top = 12.dp)) }
            } }
            item { Column(Modifier.padding(horizontal = 18.dp)) { Text(t.description, style = ns(16).copy(lineHeight = 22.sp), maxLines = 4, overflow = TextOverflow.Ellipsis); Row(Modifier.padding(top = 18.dp, bottom = 30.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Ver(t, nav, Modifier.weight(1f)); MasLista(t); Redondo(Ic.clapper) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) } } } }
            if (s != null) {
                item { LazyRow(Modifier.padding(bottom = 16.dp), contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) { itemsIndexed(t.seasons) { i, x -> Text(L("Temporada ${x.number}", "Season ${x.number}"), style = nd(23, Color.White.copy(alpha = if (i == temp) 1f else .5f)), modifier = Modifier.tap({ temp = i })) } } }
                items(s.episodes.chunked(2)) { p -> Row(Modifier.padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(Hueco)) { p.forEach { e -> Column(Modifier.width(c).tap({ if (e.ready) nav.play(t, e.url, s.number, e.number) }, .98f)) {
                    Foto(e.thumb.ifBlank { t.wide }, Modifier.fillMaxWidth().aspectRatio(4f / 3f)); Text("${e.number}. ${e.title}", style = ns(14.5f, FontWeight.Bold).copy(lineHeight = 18.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp, end = 10.dp, top = 9.dp)); Text(e.duration, style = ns(13, color = Color.White.copy(alpha = .6f)), modifier = Modifier.padding(start = 12.dp, top = 2.dp)) } } } }
            }
            item { Text(L("Parecidos", "More like this"), style = nd(23), modifier = Modifier.padding(start = 18.dp, top = 16.dp, bottom = 14.dp)) }
            items(parecidos(t).chunked(3)) { p -> Row(Modifier.padding(bottom = Hueco), horizontalArrangement = Arrangement.spacedBy(Hueco)) { p.forEach { Pieza(it, Modifier.width((w - Hueco * 2) / 3).aspectRatio(2f / 3f), true, nav) } } }
        }
        Box(Modifier.padding(start = 14.dp, top = topPad)) { Redondo(Ic.back, Color.Black.copy(alpha = .35f), s = 42.dp) { nav.back() } }
    }
}

/* ======================================================================
   3. Bloques: cada sección es una placa de color que se apila sobre la anterior
   ====================================================================== */

private class Placa(val nombre: String, val c: Color, val tinta: Color, val l: List<Title>, val tipo: Int = 0)
private val Colores = listOf(Color(0xFFD4EF34) to Color.Black, Color(0xFFF692C4) to Color.Black, Color(0xFF1845E5) to Color.White, Color(0xFFFD380B) to Color.White, Color(0xFF9C74EC) to Color.Black, Color(0xFF1C8143) to Color.White)

@Composable
private fun Bloques(nav: Nav) {
    val cfg = LocalConfiguration.current; val d = LocalDensity.current; val dest = remember { hoy() }
    val ps = remember { homeRows().filter { it.kind != "coll" }.map { it.title to it.titles.ifEmpty { it.feat.map { f -> f.first } }.distinctBy { t -> t.id } }.filter { it.second.size > 1 }.mapIndexed { i, (n, l) -> Colores[i % 6].let { (c, k) -> Placa(n, c, k, l, if (n.contains("Seguir")) 1 else if (n.startsWith("Top")) 2 else 0) } } }
    val alto = with(d) { (cfg.screenHeightDp * .66f).dp.toPx() }; val primero = with(d) { (cfg.screenHeightDp * .70f).dp.toPx() }
    var y by remember { mutableFloatStateOf(nav.memory.text["blo"]?.toFloatOrNull() ?: 0f) }; val fin = primero + alto * (ps.size - 1)
    val st = rememberScrollableState { dy -> val n = (y - dy).coerceIn(0f, fin); val u = y - n; y = n; nav.memory.text["blo"] = "$n"; u }
    val techo = with(d) { topPad.toPx() }; val solapa = with(d) { 62.dp.toPx() }
    Box(Modifier.fillMaxSize().background(Color.Black).scrollable(st, Orientation.Vertical)) {
        // la primera es la foto del día
        val t = dest.getOrNull(1) ?: dest[0]
        Box(Modifier.fillMaxWidth().height((cfg.screenHeightDp * .78f).dp).graphicsLayer { translationY = -y * .28f; alpha = cl(1.25f - y / primero) }.tap({ nav.go(Screen.Detail(t.id)) }, 1f)) {
            Foto(t.foto(), Modifier.fillMaxSize()); Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .5f), .2f to Color.Transparent, .45f to Color.Transparent, .86f to Color.Black.copy(alpha = .82f))))
            Logo(Modifier.padding(start = 22.dp, top = topPad + 8.dp))
            Column(Modifier.align(Alignment.BottomStart).padding(start = 22.dp, end = 22.dp, bottom = 88.dp)) { Marca(t, 280.dp, 108.dp, 40); Text(datos(t), style = ns(14.5f, color = Color.White.copy(alpha = .8f)), modifier = Modifier.padding(top = 12.dp)); Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Ver(t, nav); MasLista(t) } }
        }
        val act = ((y - primero) / alto + 1f)
        ps.forEachIndexed { i, p -> if (i > act - 3 && i < act + 2.2f) key(p.nombre) {
            Column(Modifier.fillMaxWidth().height(cfg.screenHeightDp.dp).graphicsLayer {
                val nat = primero + i * alto - y; val tope = techo + 10.dp.toPx()
                val pasado = cl((tope - nat) / alto)                          // cuánto la tapó la siguiente
                translationY = maxOf(nat, tope - pasado * 14.dp.toPx()); val z = 1f - .06f * pasado; scaleX = z; scaleY = z; transformOrigin = TransformOrigin(.5f, 0f)
            }.clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(p.c)) {
                Text(p.nombre, style = nd(33, p.tinta).copy(letterSpacing = (-.6).sp), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 22.dp, end = 22.dp, top = 17.dp, bottom = 18.dp))
                val e = nav.memory.list("blo-${p.nombre}")
                LazyRow(state = e, contentPadding = PaddingValues(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { itemsIndexed(p.l.take(20), key = { _, t -> t.id }) { k, x ->
                    if (p.tipo == 1) Seguir(x, 318.dp, 18.dp, nav, p.tinta)
                    else Column(Modifier.width(262.dp)) { Afiche(x, Modifier.fillMaxWidth().aspectRatio(2f / 3f), 18.dp, nav); Text(if (p.tipo == 2) "${k + 1}. ${x.title}" else x.title, style = ns(17, FontWeight.Bold, p.tinta), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 11.dp)); Text(datos(x), style = ns(14, color = p.tinta.copy(alpha = .7f)), maxLines = 1) }
                } }
                if (p.tipo == 1) Column(Modifier.padding(horizontal = 22.dp, vertical = 22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) { p.l.drop(1).take(3).forEach { x -> Row(Modifier.tap({ nav.go(Screen.Detail(x.id)) }, .98f), verticalAlignment = Alignment.CenterVertically) { Foto(x.wide, Modifier.width(116.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))); Column(Modifier.padding(start = 13.dp)) { Text(x.title, style = ns(16, FontWeight.Bold, p.tinta), maxLines = 1, overflow = TextOverflow.Ellipsis); x.queda()?.let { q -> Text(q.second, style = ns(13.5f, color = p.tinta.copy(alpha = .7f))) } } } } }
            }
        } }
    }
}

@Composable
private fun Bloques2(id: String, nav: Nav) {
    val t = Store.byId(id) ?: return; val st = nav.memory.list("b2$id"); var temp by arranque(t); val s = t.seasons.getOrNull(temp)
    val (c, k) = Colores[Math.floorMod(t.title.hashCode(), 6)]
    Box(Modifier.fillMaxSize().background(c)) {
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = BarraAlto)) {
            item { Box(Modifier.fillMaxWidth().height(470.dp).clipToBounds()) { Box(Modifier.fillMaxSize().graphicsLayer { translationY = st.firstVisibleItemScrollOffset * .45f }) { Foto(t.foto(), Modifier.fillMaxSize()); Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .4f), .22f to Color.Transparent, .45f to Color.Transparent, 1f to Color.Black.copy(alpha = .75f)))); Box(Modifier.align(Alignment.BottomStart).padding(start = 22.dp, bottom = 52.dp)) { Marca(t, 290.dp, 112.dp, 42) } }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(30.dp).background(c, RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))) } }
            item { Column(Modifier.fillMaxWidth().padding(start = 22.dp, end = 22.dp, bottom = 26.dp)) {
                Text(datos(t), style = ns(15, FontWeight.Bold, k)); Text(t.description, style = ns(17, color = k).copy(lineHeight = 23.sp), maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                val inv = if (k == Color.Black) Color.White else Color.Black
                Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Ver(t, nav, Modifier.weight(1f), k, inv); MasLista(t, k.copy(alpha = .13f), k); Redondo(Ic.clapper, k.copy(alpha = .13f), k) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) } }
            } }
            if (s != null) {
                item { LazyRow(Modifier.padding(bottom = 8.dp), contentPadding = PaddingValues(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) { itemsIndexed(t.seasons) { i, x -> Text(L("Temporada ${x.number}", "Season ${x.number}"), style = nd(25, k.copy(alpha = if (i == temp) 1f else .4f)), modifier = Modifier.tap({ temp = i })) } } }
                items(s.episodes, key = { "$temp-${it.number}" }) { e -> Column(Modifier.fillMaxWidth().tap({ if (e.ready) nav.play(t, e.url, s.number, e.number) }, .98f).padding(horizontal = 22.dp, vertical = 10.dp)) {
                    Foto(e.thumb.ifBlank { t.wide }, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(18.dp)))
                    Row(Modifier.padding(top = 10.dp)) { Text("${e.number}. ${e.title}", style = ns(17, FontWeight.Bold, k), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)); Text(e.duration, style = ns(14.5f, color = k.copy(alpha = .7f)), modifier = Modifier.padding(start = 10.dp, top = 2.dp)) }
                } }
            }
            item { Text(L("Parecidos", "More like this"), style = nd(25, k), modifier = Modifier.padding(start = 22.dp, top = 22.dp, bottom = 14.dp)); LazyRow(contentPadding = PaddingValues(horizontal = 22.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) { items(parecidos(t)) { Afiche(it, Modifier.width(160.dp).aspectRatio(2f / 3f), 16.dp, nav) } } }
        }
        Box(Modifier.padding(start = 14.dp, top = topPad)) { Redondo(Ic.back, Color.Black.copy(alpha = .35f), s = 42.dp) { nav.back() } }
    }
}

/* ======================================================================
   4. Cine: la clásica de Disney+ y HBO Max, prolija y con fotos grandes
   ====================================================================== */

private val Noche = Color(0xFF0A0B12)

@Composable
private fun Cine(nav: Nav) {
    val l = remember { hoy() }; val rows = remember { homeRows() }; val st = nav.memory.list("cine"); val cfg = LocalConfiguration.current
    val pg = rememberPagerState(nav.memory.text["cine"]?.toIntOrNull() ?: 0) { l.size }; LaunchedEffect(pg.currentPage) { nav.memory.text["cine"] = "${pg.currentPage}" }
    val gen = remember { Store.colls.map { Triple(it.name, it.items.firstNotNullOfOrNull { i -> Store.byId(i)?.bg }.orEmpty()) { nav.go(Screen.Collection(it.id)) } } + Store.published().flatMap { t -> t.genres.map { it to t } }.groupBy({ it.first }, { it.second }).entries.sortedByDescending { it.value.size }.take(5).map { (g, x) -> Triple(g, x[(g.length * 3) % x.size].bg) { nav.go(Screen.Genre(g)) } } }
    Box(Modifier.fillMaxSize().background(Noche)) {
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = BarraAlto)) {
            item { Box(Modifier.fillMaxWidth().height((cfg.screenHeightDp * .70f).dp)) {
                HorizontalPager(pg, Modifier.fillMaxSize()) { i -> val t = l[i]; Box(Modifier.fillMaxSize().clipToBounds().tap({ nav.go(Screen.Detail(t.id)) }, 1f)) {
                    Foto(t.foto(), Modifier.fillMaxSize().graphicsLayer { translationX = ((pg.currentPage - i) + pg.currentPageOffsetFraction) * size.width * .35f; translationY = (if (st.firstVisibleItemIndex == 0) st.firstVisibleItemScrollOffset else 0) * .35f })
                    Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(0f to Noche.copy(alpha = .55f), .2f to Color.Transparent, .42f to Color.Transparent, .8f to Noche.copy(alpha = .88f), 1f to Noche)) })
                    Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp).fillMaxWidth().padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) { MarcaC(t, 270.dp, 104.dp, 36); Text(datos(t), style = ns(14.5f, color = Color.White.copy(alpha = .8f)), modifier = Modifier.padding(top = 14.dp)) }
                } }
                val t = l[pg.currentPage]
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 32.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { Ver(t, nav, Modifier.width(210.dp), r = 12.dp); Box(Modifier.size(50.dp).background(Color.White.copy(alpha = .16f), RoundedCornerShape(12.dp))) { MasLista(t, Color.Transparent) } }
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { l.indices.forEach { i -> Box(Modifier.height(4.dp).width(4.dp + 16.dp * cl(1f - abs(pg.currentPage + pg.currentPageOffsetFraction - i))).background(Color.White.copy(alpha = .3f + .7f * cl(1f - abs(pg.currentPage + pg.currentPageOffsetFraction - i))), CircleShape)) } }
                Box(Modifier.fillMaxWidth().padding(top = topPad + 6.dp), contentAlignment = Alignment.Center) { Logo() }
            } }
            item { LazyRow(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(gen) { (n, f, ok) -> Box(Modifier.size(132.dp, 76.dp).tap(ok).clip(RoundedCornerShape(12.dp)).border(1.dp, Color.White.copy(alpha = .16f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) { Foto(f, Modifier.fillMaxSize()); Box(Modifier.fillMaxSize().background(Noche.copy(alpha = .56f))); Text(n, style = nd(16.5f).copy(textAlign = TextAlign.Center), maxLines = 2, modifier = Modifier.padding(8.dp)) } } } }
            items(rows.filter { it.kind != "coll" }, key = { it.key }) { r ->
                Text(r.title, style = ns(18.5f, FontWeight.Bold), modifier = Modifier.padding(start = 18.dp, top = 28.dp, bottom = 11.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { itemsIndexed(r.titles.ifEmpty { r.feat.map { it.first } }.distinctBy { it.id }, key = { _, t -> t.id }) { i, t -> when {
                    r.key == "cont" -> Seguir(t, 272.dp, 12.dp, nav)
                    r.kind == "top" -> Row(verticalAlignment = Alignment.Bottom) { Text("${i + 1}", style = nd(118).copy(letterSpacing = (-8).sp), modifier = Modifier.offset(y = 18.dp)); Afiche(t, Modifier.width(128.dp).aspectRatio(2f / 3f), 12.dp, nav) }
                    r.key == "rec" || r.key == "new" -> Afiche(t, Modifier.width(156.dp).aspectRatio(2f / 3f), 12.dp, nav)
                    else -> Box(Modifier.width(214.dp).aspectRatio(16f / 9f).tap({ nav.go(Screen.Detail(t.id)) }).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = .08f))) { Foto(t.wide, Modifier.fillMaxSize()) }
                } } }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Cine2(id: String, nav: Nav) {
    val t = Store.byId(id) ?: return; val st = nav.memory.list("c2$id"); var temp by arranque(t); val s = t.seasons.getOrNull(temp); val sc = rememberCoroutineScope()
    val tabs = listOfNotNull(if (t.isSerie) L("Episodios", "Episodes") else null, L("Parecidos", "More like this"), if (s?.extras?.isNotEmpty() == true || t.extras.isNotEmpty()) "Extras" else null, if (t.cast.isNotEmpty()) L("Reparto", "Cast") else null); var tab by remember { mutableIntStateOf(0) }
    val tint = lerp(rememberTint(t.foto()), Noche, .62f)
    Box(Modifier.fillMaxSize().background(tint)) {
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = BarraAlto)) {
            item { Box(Modifier.fillMaxWidth().height(490.dp)) {
                Foto(t.foto(), Modifier.fillMaxSize().graphicsLayer { translationY = st.firstVisibleItemScrollOffset * .4f; alpha = 1f - cl(st.firstVisibleItemScrollOffset / 1100f) })
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = .35f), .2f to Color.Transparent, .48f to Color.Transparent, .86f to tint.copy(alpha = .9f), 1f to tint)))
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { MarcaC(t, 290.dp, 112.dp, 38); Text(datos(t), style = ns(14.5f, color = Color.White.copy(alpha = .8f)), modifier = Modifier.padding(top = 14.dp)) }
            } }
            item { Column(Modifier.padding(horizontal = 20.dp)) {
                Ver(t, nav, Modifier.padding(top = 20.dp).fillMaxWidth(), r = 12.dp, h = 52.dp)
                t.queda()?.let { q -> Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.weight(1f).height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = .25f))) { Box(Modifier.fillMaxWidth(q.first).fillMaxHeight().background(Color.White)) }; Text(q.second, style = ns(13, color = Color.White.copy(alpha = .75f)), modifier = Modifier.padding(start = 12.dp)) } }
                Text(t.description, style = ns(15.5f).copy(lineHeight = 21.5.sp), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp))
                Row(Modifier.padding(top = 18.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(34.dp)) { listOf(Triple(if (t.id in Store.myList) Ic.check else Ic.plus, L("Mi lista", "My List")) { sc.launch { Store.toggleList(t.id) }; Unit }, Triple(Ic.clapper, L("Tráiler", "Trailer")) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) }, Triple(Ic.replay, L("Desde el principio", "Start over")) { }).forEach { (i, x, ok) -> Column(Modifier.tap(ok, .92f), horizontalAlignment = Alignment.CenterHorizontally) { Icon(i, null, tint = Color.White, modifier = Modifier.size(25.dp)); Text(x, style = ns(13, color = Color.White.copy(alpha = .8f)), modifier = Modifier.padding(top = 7.dp)) } } }
            } }
            stickyHeader { val pega by remember { derivedStateOf { st.firstVisibleItemIndex >= 2 } }
                Column(Modifier.fillMaxWidth().background(if (pega) tint else Color.Transparent).padding(top = if (pega) topPad + 50.dp else 0.dp)) { LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(26.dp)) { itemsIndexed(tabs) { i, x -> val a by animateFloatAsState(if (i == tab) 1f else 0f, spring(.85f, 400f), label = "tb"); Text(x, style = ns(17, FontWeight.Bold, Color.White.copy(alpha = .55f + .45f * cl(a))), modifier = Modifier.tap({ tab = i }).drawBehind { drawRect(Color.White, Offset(size.width * (1 - a) / 2, size.height - 3.dp.toPx()), Size(size.width * a, 3.dp.toPx())) }.padding(vertical = 13.dp)) } }; Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = .14f))) } }
            when (tabs[tab]) {
                L("Episodios", "Episodes") -> { item { LazyRow(Modifier.padding(top = 14.dp, bottom = 6.dp), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { itemsIndexed(t.seasons) { i, x -> Text(L("Temporada ${x.number}", "Season ${x.number}"), style = ns(14.5f, FontWeight.Bold, if (i == temp) Color.Black else Color.White), modifier = Modifier.tap({ temp = i }).background(if (i == temp) Color.White else Color.White.copy(alpha = .13f), RoundedCornerShape(99.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) } } }
                    items(s!!.episodes, key = { "$temp-${it.number}" }) { e -> Column(Modifier.fillMaxWidth().tap({ if (e.ready) nav.play(t, e.url, s.number, e.number) }, .98f).padding(horizontal = 20.dp, vertical = 11.dp)) { Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.width(158.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))) { Foto(e.thumb.ifBlank { t.wide }, Modifier.fillMaxSize()); Box(Modifier.align(Alignment.BottomStart).padding(8.dp).size(26.dp).background(Color.Black.copy(alpha = .55f), CircleShape), contentAlignment = Alignment.Center) { Icon(Ic.play, null, tint = Color.White, modifier = Modifier.size(10.dp)) } }; Column(Modifier.padding(start = 14.dp)) { Text("${e.number}. ${e.title}", style = ns(15.5f, FontWeight.Bold).copy(lineHeight = 19.sp), maxLines = 2, overflow = TextOverflow.Ellipsis); Text(e.duration, style = ns(13.5f, color = Color.White.copy(alpha = .65f)), modifier = Modifier.padding(top = 3.dp)) } }
                        if (e.description.isNotBlank()) Text(e.description, style = ns(14, color = Color.White.copy(alpha = .75f)).copy(lineHeight = 19.sp), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp)) } } }
                "Extras" -> items(s?.extras?.ifEmpty { null } ?: t.extras) { e -> Row(Modifier.tap({ nav.playExtra(t, e.url) }, .98f).padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) { Foto(e.thumb.ifBlank { t.wide }, Modifier.width(158.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp))); Column(Modifier.padding(start = 14.dp)) { Text(e.title, style = ns(15.5f, FontWeight.Bold)); Text(e.duration, style = ns(13.5f, color = Color.White.copy(alpha = .65f))) } } }
                L("Reparto", "Cast") -> items(t.cast) { c -> Row(Modifier.tap({ nav.go(Screen.Person(c.name)) }, .98f).padding(horizontal = 20.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(58.dp).clip(CircleShape).background(Color.White.copy(alpha = .13f)), contentAlignment = Alignment.Center) { Text(c.name.take(1), style = ns(20, FontWeight.Bold)); if (c.photo.isNotBlank()) Foto(c.photo, Modifier.fillMaxSize()) }; Text(c.name, style = ns(16, FontWeight.Bold), modifier = Modifier.padding(start = 14.dp)) } }
                else -> items(parecidos(t).chunked(3)) { p -> Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) { p.forEach { Afiche(it, Modifier.weight(1f).aspectRatio(2f / 3f), 10.dp, nav) } } }
            }
        }
        Box(Modifier.padding(start = 14.dp, top = topPad)) { Redondo(Ic.back, Color.Black.copy(alpha = .3f), s = 42.dp) { nav.back() } }
    }
}

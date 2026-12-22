package com.realityvault.mobile

import androidx.compose.foundation.*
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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.realityvault.tv.*
import com.realityvault.tv.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/* ---------------- piezas del diseño ---------------- */

internal fun cl(x: Float) = x.coerceIn(0f, 1f)
val Lado = 18.dp

/** Botón principal: blanco, ancho, con lo que toca ver ahora. */
@Composable
fun BotonVer(text: String, m: Modifier = Modifier, icon: ImageVector? = Ic.play, fuerte: Boolean = true, alto: Dp = 50.dp, ok: () -> Unit) {
    val tinta = if (fuerte) Color.Black else Color.White
    Row(m.tap(ok, .97f).height(alto).background(if (fuerte) Color.White else Color.White.copy(alpha = .15f), RoundedCornerShape(12.dp)).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) { Icon(icon, null, tint = tinta, modifier = Modifier.size(15.dp)); Spacer(Modifier.width(9.dp)) }
        Text(text, style = ts(16.5f, FontWeight.Bold, tinta), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Agregar o sacar de Mi lista (pide cuenta si no entró). */
@Composable
fun BotonLista(t: Title, nav: Nav, s: Dp = 50.dp) {
    val scope = rememberCoroutineScope(); val si = t.id in Store.myList
    Box(Modifier.size(s).tap({ if (Store.session == null) nav.go(Screen.Login()) else scope.launch { Store.toggleList(t.id) } }, .92f).background(Color.White.copy(alpha = .15f), RoundedCornerShape(12.dp))
        .semantics { contentDescription = if (si) L("Quitar de Mi lista", "Remove from My List") else L("Agregar a Mi lista", "Add to My List") }, contentAlignment = Alignment.Center) { Icon(if (si) Ic.check else Ic.plus, null, tint = Color.White, modifier = Modifier.size(22.dp)) }
}

@Composable
fun Rotulo(t: String, top: Dp = 28.dp) = Text(t, style = ts(18.5f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = Lado, end = Lado, top = top, bottom = 11.dp))

/** Cuánto viste y cuánto falta. */
fun queda(t: Title): Pair<Float, String>? {
    val p = Store.progress.firstOrNull { it.titleId == t.id } ?: return null
    val (a, b) = p.positions[posKey(p.season, p.episode)] ?: return null
    if (b <= 0) return null
    val m = ((b - a) / 60).coerceAtLeast(1)
    return cl(a.toFloat() / b) to (if (p.season != null) "${L("T", "S")}${p.season}:E${p.episode}. " else "") + if (m >= 60) L("Quedan ${m / 60} h ${m % 60} min", "${m / 60} h ${m % 60} min left") else L("Quedan $m min", "$m min left")
}

/** "Seguir viendo": la imagen reproduce, el nombre abre la ficha. */
@Composable
fun Seguir(t: Title, w: Dp, nav: Nav) = Column(Modifier.width(w)) {
    val q = queda(t); val tg = Store.playTarget(t)
    Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).tap({ if (tg != null) nav.play(t, tg.url, tg.season, tg.episode) else nav.go(Screen.Detail(t.id)) }).clip(RoundedCornerShape(12.dp)).background(C.surface)) {
        if (t.wide.isNotBlank()) Img(t.wide, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
        if (q != null) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .5f)))).padding(start = 11.dp, end = 11.dp, top = 24.dp, bottom = 10.dp)) { Barrita(q.first) }
    }
    Column(Modifier.fillMaxWidth().tap({ nav.go(Screen.Detail(t.id)) }, .99f).padding(top = 9.dp)) {
        Text(t.title, style = ts(14.5f, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(q?.second ?: datos(t), style = ts(13, color = Color.White.copy(alpha = .6f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun Barrita(v: Float, m: Modifier = Modifier) = Box(m.fillMaxWidth().height(4.dp).clip(CircleShape).background(Color.White.copy(alpha = .32f))) { Box(Modifier.fillMaxWidth(cl(v)).fillMaxHeight().background(Color.White)) }

@Composable
fun Afiche(t: Title, m: Modifier, nav: Nav) = Box(m.aspectRatio(2f / 3f).tap({ nav.go(Screen.Detail(t.id)) }).clip(RoundedCornerShape(12.dp))) { PosterCard(t, Modifier.fillMaxSize()) }

@Composable
fun Apaisada(t: Title, m: Modifier, nav: Nav) = Box(m.aspectRatio(16f / 9f).tap({ nav.go(Screen.Detail(t.id)) }).clip(RoundedCornerShape(12.dp)).background(C.surface)) {
    if (t.wide.isNotBlank()) Img(t.wide, Modifier.fillMaxSize()) else Placeholder(t, Modifier.fillMaxSize())
    if (t.isSoon) Pronto(Modifier.align(Alignment.TopStart))
}

@Composable
fun Pronto(m: Modifier = Modifier) = Text(L("Próximamente", "Coming soon"), style = ts(11, FontWeight.Bold, Color.White), modifier = m.padding(7.dp).background(Color.Black.copy(alpha = .68f), RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 3.dp))

/** Acceso con foto y nombre: series, películas, colecciones y géneros. */
class Acceso(val nombre: String, val foto: String, val ok: () -> Unit)

fun accesos(nav: Nav, colecciones: Boolean = true): List<Acceso> {
    val pub = Store.published()
    fun foto(l: List<Title>, k: Int) = l.filter { it.bg.isNotBlank() }.let { if (it.isEmpty()) "" else it[k % it.size].bg }
    val out = mutableListOf<Acceso>()
    if (pub.any { it.isSerie }) out += Acceso("Series", foto(pub.filter { it.isSerie && !it.isSoon }, 1)) { nav.go(Screen.Series) }
    if (pub.any { !it.isSerie }) out += Acceso(L("Películas", "Movies"), foto(pub.filter { !it.isSerie && !it.isSoon }, 2)) { nav.go(Screen.Movies) }
    if (colecciones) Store.colls.forEach { c -> val ts = c.items.mapNotNull { i -> pub.firstOrNull { it.id == i } }; if (ts.isNotEmpty()) out += Acceso(c.name, c.image.ifBlank { foto(ts, 0) }) { nav.go(Screen.Collection(c.id)) } }
    pub.flatMap { t -> t.genres.map { it to t } }.groupBy({ it.first }, { it.second }).entries.filter { it.value.size > 1 }.sortedByDescending { it.value.size }.take(if (colecciones) 7 else 12)
        .forEachIndexed { i, (g, l) -> out += Acceso(g, foto(l, i + 3)) { nav.go(Screen.Genre(g)) } }
    return out
}

@Composable
fun Placa(a: Acceso, m: Modifier) = Box(m.tap(a.ok).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1B1B21)), contentAlignment = Alignment.Center) {
    if (a.foto.isNotBlank()) Img(a.foto, Modifier.fillMaxSize())
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .58f)))
    Text(a.nombre, style = nd(16.5f).copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(8.dp))
}

/** Flecha para volver, siempre en el mismo lugar. */
@Composable
fun Volver(nav: Nav) = Box(Modifier.padding(start = 12.dp, top = topPad)) { Box(Modifier.size(42.dp).tap({ nav.back() }, .88f).background(Color.Black.copy(alpha = .34f), CircleShape), contentAlignment = Alignment.Center) { Icon(Ic.back, L("Volver", "Back"), tint = Color.White, modifier = Modifier.size(20.dp)) } }

/** Al bajar, un velo arriba para que lo que queda fijo se siga leyendo. */
@Composable
fun Velo(v: () -> Float, c: Color = Noche, alto: Dp = 62.dp) = Box(Modifier.fillMaxWidth().height(topPad + alto).graphicsLayer { alpha = cl(v()) }.background(Brush.verticalGradient(0f to c.copy(alpha = .96f), .55f to c.copy(alpha = .82f), 1f to Color.Transparent)))

/* ---------------- inicio ---------------- */

@Composable
fun HomeScreen(nav: Nav) {
    if (!Store.loaded) { Loading(); return }
    if (Store.published().isEmpty()) { Empty(L("Todavía no hay títulos publicados.", "No titles published yet.")); return }
    // con un canal en la portada, cada minuto se actualiza lo que está al aire
    var tick by remember { mutableIntStateOf(0) }; val hasLive = Store.banners.any { it.channelId.isNotBlank() }
    LaunchedEffect(hasLive) { while (hasLive) { delay(60_000); tick++ } }
    val all = remember(Store.titles, Store.banners, Store.live, tick) { slides() }
    val rows = remember(Store.titles, Store.myList, Store.progress, Store.colls, Store.top10, Store.featRows) { homeRows() }
    val acc = remember(Store.titles, Store.colls) { accesos(nav) }
    val st = nav.memory.list("home"); val cfg = LocalConfiguration.current
    Box(Modifier.fillMaxSize().background(Noche)) {
        LazyColumn(state = st, contentPadding = PaddingValues(bottom = barPad)) {
            item(key = "hero") { if (all.isNotEmpty()) Portada(all, nav, (cfg.screenHeightDp * .70f).coerceAtMost(cfg.screenWidthDp * 1.62f).dp, st) else Spacer(Modifier.height(topPad + 60.dp)) }
            item(key = "acc") { LazyRow(Modifier.padding(top = 12.dp), state = nav.memory.fila("acc", acc.map { it.nombre }), contentPadding = PaddingValues(horizontal = Lado), horizontalArrangement = Arrangement.spacedBy(10.dp)) { items(acc, key = { it.nombre }) { Placa(it, Modifier.size(132.dp, 76.dp)) } } }
            items(rows, key = { it.key }) { r -> FilaInicio(r, nav) }
        }
        Velo({ if (st.firstVisibleItemIndex > 0) 1f else (st.firstVisibleItemScrollOffset - 500) / 400f })
        Box(Modifier.fillMaxWidth().padding(top = topPad).height(42.dp).padding(horizontal = 8.dp)) {
            Box(Modifier.align(Alignment.CenterStart)) { CastButton(42.dp, 22.dp) }
            Image(androidx.compose.ui.res.painterResource(R.drawable.site_logo_w), "Reality Vault", Modifier.align(Alignment.Center).height(19.dp).graphicsLayer { alpha = if (Intro.done) 1f else 0f }, contentScale = ContentScale.FillHeight)
            Text("BETA", style = ts(9.5f, FontWeight.Bold, Color.White.copy(alpha = .75f)), modifier = Modifier.align(Alignment.Center).offset(x = 88.dp).graphicsLayer { alpha = if (Intro.done) 1f else 0f })
            Box(Modifier.align(Alignment.CenterEnd)) { BellButton(nav, 42.dp, 22.dp) }
        }
    }
}

@Composable
private fun Portada(all: List<Slide>, nav: Nav, alto: Dp, st: LazyListState) {
    val pg = rememberPagerState(nav.memory.text["hero"]?.toIntOrNull()?.takeIf { it in all.indices } ?: 0) { all.size }
    LaunchedEffect(pg.currentPage) { nav.memory.text["hero"] = "${pg.currentPage}" }
    // pasa solo cada 7 s; si la estás arrastrando o bajaste, espera
    LaunchedEffect(pg.currentPage, pg.isScrollInProgress, all.size, Intro.done) { if (all.size > 1 && Intro.done && !pg.isScrollInProgress) while (true) { delay(7000); if (st.firstVisibleItemIndex == 0 && !st.isScrollInProgress) { pg.animateScrollToPage((pg.currentPage + 1) % all.size); break } } }
    fun abrir(s: Slide) { if (s.t != null) nav.go(Screen.Detail(s.t.id)) else s.live?.let { c -> val to = Screen.LiveTv(c.ch.id); if (Store.session == null) nav.go(Screen.Login(to)) else nav.go(to) } }
    Box(Modifier.fillMaxWidth().height(alto)) {
        HorizontalPager(pg, Modifier.fillMaxSize(), key = { it }, beyondViewportPageCount = 1) { i ->
            val s = all.getOrNull(i) ?: return@HorizontalPager; val t = s.t; val c = s.live
            val entera = c != null && c.plain && s.image == c.ch.guideImage      // la miniatura del canal ya trae el logo: va sin recortar
            Box(Modifier.fillMaxSize().clipToBounds().tap({ abrir(s) }, 1f)) {
                val m = Modifier.graphicsLayer { translationX = ((pg.currentPage - i) + pg.currentPageOffsetFraction) * size.width * .35f; translationY = (if (st.firstVisibleItemIndex == 0) st.firstVisibleItemScrollOffset else 0) * .35f }
                if (s.image.isBlank()) Placeholder(t, m.fillMaxSize(), big = true)
                else if (entera) Img(s.image, m.align(BiasAlignment(0f, -.2f)).fillMaxWidth().aspectRatio(16f / 9f), crossfade = false, onReady = { Intro.lista = true })
                else Img(s.image, m.fillMaxSize(), alignment = Alignment.TopCenter, crossfade = false, onReady = { Intro.lista = true }, onError = { Intro.lista = true })
                Box(Modifier.fillMaxSize().drawBehind { drawRect(Brush.verticalGradient(0f to Noche.copy(alpha = .55f), .2f to Color.Transparent, .42f to Color.Transparent, .8f to Noche.copy(alpha = .88f), 1f to Noche)) })
                Column(Modifier.align(Alignment.BottomCenter).padding(bottom = 98.dp).fillMaxWidth().padding(horizontal = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (c != null) Text(L("EN VIVO", "LIVE"), style = ts(12, FontWeight.Bold, Color.White), modifier = Modifier.padding(bottom = 12.dp).background(Color(0xFFFF2E93), RoundedCornerShape(5.dp)).padding(horizontal = 9.dp, vertical = 4.dp))
                    if (s.headline.isNotBlank()) Text(s.headline, style = nd(32).copy(textAlign = TextAlign.Center), maxLines = 3)
                    else if (t != null) TitleLogo(t, 270.dp, 104.dp, 36)
                    else if (c != null && !entera) { if (c.ch.logo.isNotBlank()) Img(c.ch.logo, Modifier.size(240.dp, 92.dp), scale = ContentScale.Fit, alignment = Alignment.BottomCenter) else Text(c.ch.name, style = nd(32).copy(textAlign = TextAlign.Center)) }
                    Text(if (t != null) datos(t) else s.text, style = ts(14.5f, color = Color.White.copy(alpha = .8f)).copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 14.dp))
                }
            }
        }
        val s = all.getOrNull(pg.currentPage) ?: return@Box
        Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 34.dp).graphicsLayer { alpha = cl(1f - abs(pg.currentPageOffsetFraction) * 1.4f) }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val t = s.t; val tg = t?.let { Store.playTarget(it) }
            when { t == null -> BotonVer(L("Ver canal", "Watch channel"), Modifier.width(222.dp)) { abrir(s) }
                tg != null -> { BotonVer(tg.label, Modifier.width(210.dp)) { nav.play(t, tg.url, tg.season, tg.episode) }; BotonLista(t, nav) }
                else -> { BotonVer(if (t.isSoon) L("Próximamente", "Coming soon") else L("Ver más", "More"), Modifier.width(210.dp), null, false) { abrir(s) }; BotonLista(t, nav) } }
        }
        if (all.size > 1) Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) { all.indices.forEach { i -> val a = { cl(1f - abs(pg.currentPage + pg.currentPageOffsetFraction - i)) }; Box(Modifier.height(4.dp).width(4.dp + 16.dp * a()).background(Color.White.copy(alpha = .3f + .7f * a()), CircleShape)) } }
    }
}

@Composable
private fun FilaInicio(r: RowSpec, nav: Nav) {
    if (r.kind == "coll") { if (r.coll?.full == true) CollFull(r, nav, "home") else CollBanner(r, nav); return }
    val lista = remember(r) { r.titles.distinctBy { it.id } }
    Column {
        Rotulo(r.title)
        LazyRow(state = nav.memory.fila(r.key, if (r.kind == "feat") r.feat.map { it.first.id } else lista.map { it.id }), contentPadding = PaddingValues(horizontal = Lado), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (r.kind == "feat") itemsIndexed(r.feat, key = { i, _ -> "f$i" }) { _, (t, x) -> FeatCard(t, x, Modifier.width(150.dp).aspectRatio(3f / 4.45f).tap({ nav.go(Screen.Detail(t.id)) })) }
            else itemsIndexed(lista, key = { _, t -> t.id }) { i, t -> when {
                r.key == "cont" -> Seguir(t, 272.dp, nav)
                r.kind == "top" -> Row(verticalAlignment = Alignment.Bottom) { Text("${i + 1}", style = nd(118).copy(letterSpacing = (-8).sp), softWrap = false, modifier = Modifier.offset(y = 18.dp)); Afiche(t, Modifier.width(128.dp), nav) }
                r.key == "rec" || r.key == "new" -> Afiche(t, Modifier.width(152.dp), nav)
                r.key == "feat" || r.kind == "wide" -> Apaisada(t, Modifier.width(214.dp), nav)
                else -> Afiche(t, Modifier.width(124.dp), nav)
            } }
        }
    }
}

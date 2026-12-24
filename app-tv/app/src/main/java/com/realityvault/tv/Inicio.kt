package com.realityvault.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/* ======================================================================
   Inicio, Series y Películas: arriba los banners del panel, que pasan solos (o con ◀ ▶);
   al bajar, la página sube y quedan las filas, con dos a la vista.
   ====================================================================== */

/* ---------------- qué se muestra ---------------- */

/** Un banner, con la foto, el encuadre, el logo y los textos que se cargaron en Panel → Banners. Lo que falte sale del título. */
class Lamina(val id: String, val t: Title?, val foto: String, val marco: Marco?, val logo: String, val nombre: String, val datos: String, val texto: String, val video: String, val vivo: Boolean, val boton: String, val play: Boolean, val ok: () -> Unit)

private fun lamina(b: Banner?, t: Title, nav: Nav): Lamina {
    val tg = Store.playTarget(t); val sigue = tg != null && tg.cont
    val foto = t.bannerTv.ifBlank { b?.image.orEmpty().ifBlank { t.bannerImage.ifBlank { t.backdrop.ifBlank { t.thumbWide.ifBlank { t.poster } } } } }
    val logo = if (b?.logoOff == true) "" else b?.logo.orEmpty().ifBlank { if (b?.headline.isNullOrBlank()) t.logo else "" }
    val ficha = { nav.go(Screen.Detail(t.id)) }
    return Lamina(t.id, t, foto, if (t.bannerTv.isBlank()) b?.frame else null, logo, b?.headline.orEmpty().ifBlank { t.title }, listOf(t.rating, metaPlain(t)).filter { it.isNotBlank() }.joinToString(", "),
        b?.text.orEmpty().ifBlank { t.description.ifBlank { t.tagline } }, b?.video.orEmpty().ifBlank { t.previewVideo }, false,
        if (sigue) tg!!.label else if (t.isSerie && !t.isSoon) L("Ver episodios", "See episodes") else L("Más información", "More info"), sigue,
        if (sigue) ({ nav.play(t, tg!!.url, tg.season, tg.episode) }) else ficha)
}

/** Los banners de una sección. El orden se sortea una vez por apertura de la app, igual que en la web. */
fun laminas(sec: Screen, nav: Nav): List<Lamina> {
    val azar = kotlin.random.Random(Store.bannerSeed); val pub = Store.published()
    val va = { t: Title -> when (sec) { Screen.Series -> t.isSerie; Screen.Movies -> !t.isSerie; else -> true } }
    val l = Store.banners.shuffled(azar).mapNotNull { b ->
        if (b.channelId.isNotBlank()) return@mapNotNull if (sec != Screen.Home) null else liveCard(b.channelId)?.let { c ->
            Lamina("live-" + c.ch.id, null, b.image.ifBlank { c.art }, if (b.image.isNotBlank()) b.frame else null, if (b.logoOff) "" else b.logo.ifBlank { if (b.headline.isBlank()) c.ch.logo else "" }, b.headline.ifBlank { c.ch.name }, "", b.text.ifBlank { L("Ahora: ", "Now: ") + c.prog }, "", true, L("Ver en vivo", "Watch live"), true,
                { val to = Screen.LiveTv(c.ch.id); if (Store.session == null) nav.go(Screen.Login(to)) else nav.go(to) })
        }
        pub.firstOrNull { it.id == b.titleId }?.takeIf(va)?.let { lamina(b, it, nav) }
    }.distinctBy { it.id }
    if (l.size > 2 || sec == Screen.Home && l.isNotEmpty()) return l
    val ya = l.map { it.id }.toSet(); val con = pub.filter { va(it) && it.id !in ya && it.backdrop.isNotBlank() && !it.isSoon }
    return (l + (con.filter { it.featured }.shuffled(azar) + con.sortedByDescending { it.createdAt }).distinct().take(5 - l.size.coerceAtMost(4)).map { lamina(null, it, nav) })
}

/** Cómo es cada fila: apaisada con el nombre abajo, pósters que se abren, el Top 10 con los números, o colecciones. */
enum class Tipo(val w: Float, val h: Float, val paso: Float, val alto: Float) {
    ANCHA(202f, 113.5f, 214f, 217f), POSTER(118f, 177f, 129f, 243f), TOP(165f, 177f, 178f, 248f), COLECCION(202f, 113.5f, 214f, 178f),
    CAPITULO(168f, 94.5f, 180f, 150f), CARA(96f, 98f, 108f, 150f)   // las de la ficha
}
class Carta(val id: String, val foto: String, val t: Title? = null, val nombre: String = "", val abajo: String = "", val frac: Float? = null, val sello: String = "", val vivo: Boolean = false, val puesto: Int = 0, val color: Color? = null, val logo: String = "", val arte: String = "",
    /** En la ficha: de qué se trata, el logo para leer en grande, la foto si no tiene una propia, lo que se escribe encima y si todavía no se puede ver. */
    val texto: String = "", val marca: String = "", val repuesto: String = "", val rotulo: String = "", val apagada: Boolean = false, val ok: () -> Unit)
class Estante(val key: String, val titulo: String, val tipo: Tipo, val cartas: List<Carta>)

private fun pronto(t: Title) = if (t.isSoon) L("Próximamente", "Coming soon") else ""
internal fun datosDe(t: Title) = if (t.isSoon) L("Próximamente", "Coming soon") + (if (t.releaseDate.isNotBlank()) ", ${t.releaseDate}" else "") else listOf(t.rating, metaPlain(t)).filter { it.isNotBlank() }.joinToString(", ")
internal fun poster(t: Title, nav: Nav, puesto: Int = 0) = Carta(t.id, t.poster, t, t.title, datosDe(t), sello = pronto(t), puesto = puesto, logo = t.logo, arte = t.tvBg) { nav.go(Screen.Detail(t.id)) }
/** Apaisada: la miniatura del título. Si no tiene, va la foto de fondo con el logo encima. */
internal fun ancha(t: Title, nav: Nav, foto: String = "") = Carta(t.id, foto.ifBlank { t.wide }, t, t.title, datosDe(t), sello = pronto(t), logo = if (foto.isBlank() && t.thumbWide.isBlank()) t.logo.ifBlank { "-" } else "", arte = t.tvBg) { nav.go(Screen.Detail(t.id)) }

fun estantes(sec: Screen, nav: Nav): List<Estante> {
    val pub = Store.published()
    fun List<Title>.enOrden() = distinctBy { it.id }.sortedBy { it.isSoon }
    if (sec == Screen.Home) return homeRows().map { r ->
        when (r.kind) {
            "cont" -> Estante(r.key, r.title, Tipo.ANCHA, r.titles.map { t ->
                val p = Store.progress.firstOrNull { it.titleId == t.id }; val tg = Store.playTarget(t); val ps = Store.getPos(t.id, tg?.season, tg?.episode)
                val min = if (ps != null && ps.second > 0) ((ps.second - ps.first + 59) / 60).coerceAtLeast(1) else 0
                val c = ancha(t, nav)
                Carta(t.id, c.foto, t, t.title, listOf(if (tg?.season != null) "${L("T", "S")}${tg.season}:E${tg.episode}" else "", if (min > 0) L(if (min == 1L) "Queda 1 min" else "Quedan $min min", "$min min left") else "").filter { it.isNotBlank() }.joinToString(". "),
                    if (ps != null && ps.second > 0) ps.first.toFloat() / ps.second else 0f, logo = c.logo, arte = t.tvBg) {
                    // lo que mirás pasa al primer lugar: al volver, el foco lo espera ahí
                    nav.memory.focus["esc-$sec-cont"] = "0"
                    if (p != null && tg != null) nav.play(t, tg.url, tg.season, tg.episode) else nav.go(Screen.Detail(t.id))
                }
            })
            "top" -> Estante(r.key, r.title, Tipo.TOP, r.titles.mapIndexed { i, t -> poster(t, nav, i + 1) })
            "colls" -> Estante(r.key, r.title, Tipo.COLECCION, r.colls.map { c -> Carta(c.id, if (c.colorArgb == null) c.image else "", null, c.name, color = c.colorArgb?.let { Color(it) } ?: Color(0xFF5901D0), logo = c.logo, arte = c.image.ifBlank { c.items.firstNotNullOfOrNull { i -> pub.firstOrNull { it.id == i }?.tvBg?.ifBlank { null } }.orEmpty() }) { nav.go(Screen.Collection(c.id)) } })
            "feat" -> Estante(r.key, r.title, Tipo.ANCHA, r.feat.distinctBy { it.first.id }.map { (t, f) -> ancha(t, nav, f.image) })
            "coll" -> Estante(r.key, r.title, Tipo.POSTER, r.titles.enOrden().map { poster(it, nav) })
            else -> if (r.key == "new" || r.key == "feat") Estante(r.key, r.title, Tipo.ANCHA, r.titles.enOrden().map { ancha(it, nav) }) else Estante(r.key, r.title, Tipo.POSTER, (if (r.key == "list" || r.key == "rec") r.titles.distinctBy { it.id } else r.titles.enOrden()).map { poster(it, nav) })
        }
    }.filter { it.cartas.isNotEmpty() }
    val l = pub.filter { it.isSerie == (sec == Screen.Series) }
    val gen = l.flatMap { t -> t.genres.map { it to t } }.groupBy({ it.first }, { it.second }).entries.filter { it.value.size >= 3 }.sortedByDescending { it.value.size }
    return (listOf(Estante("all", if (sec == Screen.Series) L("Todas las series", "All series") else L("Todas las películas", "All movies"), Tipo.POSTER, l.sortedByDescending { it.createdAt }.enOrden().map { poster(it, nav) })) +
        gen.map { (g, x) -> Estante("g-$g", g, Tipo.POSTER, x.enOrden().map { poster(it, nav) }) }).filter { it.cartas.isNotEmpty() }
}

/** Las fotos de todo el inicio, en el orden en que se van a ver: se dejan listas con la tele quieta. */
internal fun porVenir(ctx: android.content.Context, nav: Nav): List<Triple<String, Int, Int>> {
    val den = ctx.resources.displayMetrics.density; fun px(v: Float) = (v * den).roundToInt()
    fun de(c: Carta, k: Tipo) = if (k == Tipo.POSTER || k == Tipo.TOP) listOfNotNull(Triple(c.foto, px(118f), px(177f)), if (k == Tipo.POSTER) Triple(c.arte, px(118f + ABRE), px(177f)) else null) else listOf(Triple(c.foto, px(k.w), px(k.h)))
    val l = estantes(Screen.Home, nav)
    return (l.flatMap { e -> e.cartas.take(8).flatMap { de(it, e.tipo) } } + l.flatMap { e -> e.cartas.drop(8).flatMap { de(it, e.tipo) } }).distinct()
}

/* ---------------- la pantalla ---------------- */

private const val ESPERA = 8_000f      // lo que dura cada banner
private const val CON_VIDEO = 18_000f  // y si tiene video de vista previa

@Composable
fun InicioScreen(sec: Screen, nav: Nav) {
    if (!Store.loaded) { Loading(); return }
    val menu = LocalMenu.current; val viva = LocalViva.current
    val mem = nav.memory.focus; val mk = "esc-$sec"
    // con un canal en los banners, cada minuto se actualiza lo que está al aire
    var tick by remember { mutableIntStateOf(0) }
    val hayVivo = sec == Screen.Home && Store.banners.any { it.channelId.isNotBlank() }
    LaunchedEffect(hayVivo) { while (hayVivo) { delay(60_000); tick++ } }
    val ls = remember(sec, Store.titles, Store.banners, Store.progress, Store.live, tick) { laminas(sec, nav) }
    val es = remember(sec, Store.titles, Store.progress, Store.myList, Store.top10, Store.colls, Store.featRows, Store.profile) { estantes(sec, nav) }
    if (ls.isEmpty() && es.isEmpty()) { Empty(L("Todavía no hay nada acá.", "Nothing here yet.")); LaunchedEffect(Unit) { Intro.lista = true; menu.oculto = false }; SoloMenu(nav); return }

    // 0 = banners, de 1 en adelante las filas
    val piso = if (ls.isEmpty()) 1 else 0
    var zona by remember(sec) { mutableIntStateOf(mem["$mk-r"]?.toIntOrNull() ?: piso) }
    // si aparece o se va una fila (por ejemplo "Seguir viendo" recién cargada), el foco se queda en la misma
    var clave by remember(sec) { mutableStateOf("") }
    if (zona > 0 && clave.isNotBlank()) { val k = es.indexOfFirst { it.key == clave } + 1; if (k > 0 && k != zona) zona = k }
    zona = zona.coerceIn(piso, es.size)
    if (zona > 0) es[zona - 1].key.let { if (it != clave) clave = it }
    val col = remember(sec) { mutableStateMapOf<String, Int>().apply { es.forEach { e -> mem["$mk-${e.key}"]?.toIntOrNull()?.let { put(e.key, it) } } } }
    val fila = es.getOrNull(zona - 1); val c = (fila?.let { col[it.key] } ?: 0).coerceIn(0, fila?.cartas?.lastIndex ?: 0); val carta = fila?.cartas?.getOrNull(c)
    // los banners dan la vuelta: el número sigue de largo y se busca el resto
    var bi by remember(sec) { mutableIntStateOf(mem["$mk-b"]?.toIntOrNull() ?: 0) }
    val n = ls.size; val ba = if (n > 0) ls[bi.mod(n)] else null
    // al volver a los banners, las filas arrancan otra vez desde la primera
    fun irA(z: Int) { zona = z; clave = es.getOrNull(z - 1)?.key.orEmpty(); mem["$mk-r"] = "$z"; if (z == 0) { col.keys.toList().forEach { col[it] = 0 }; es.forEach { mem.remove("$mk-${it.key}") } } }

    val req = remember { FocusRequester() }; AutoFocus(req, menu.foco)
    LaunchedEffect(zona > piso, viva) { if (viva) menu.oculto = zona > piso }
    BackHandler(enabled = viva && !menu.abierto && zona > piso) { irA(piso) }

    // toda la pantalla se tiñe con el color de la foto elegida
    val meta = if (zona == 0) ba?.foto.orEmpty() else carta?.arte.orEmpty()
    var foto by remember { mutableStateOf(meta) }
    LaunchedEffect(meta) { delay(110); foto = meta }
    val fondo by animateColorAsState(rememberTono(foto).color(), tween(650), label = "fondo")
    val sube by animateFloatAsState(if (zona == 0) 0f else 1f, Pagina, label = "sube")
    // si te quedás un momento en algo, su foto grande se va preparando: al entrar, la ficha ya la tiene
    val ctx = LocalContext.current; val grande = (if (zona == 0) ba?.t?.tvBg else carta?.t?.tvBg).orEmpty()
    LaunchedEffect(grande, viva, Intro.done) { if (viva && Intro.done) { delay(if (zona == 0) 1600 else 450); Fotos.prepara(ctx, grande) } }

    Box(
        Modifier.fillMaxSize().drawBehind { if (n == 0 || sube > .001f) drawRect(fondo) }.focusRequester(req).onKeyEvent { e ->   // con el banner a la vista no hace falta pintar abajo
            if (menu.abierto) return@onKeyEvent menu.tecla(e, nav)
            if (!e.baja) return@onKeyEvent false
            when {
                e.key == Key.DirectionRight || e.key == Key.DirectionLeft -> {
                    val d = if (e.key == Key.DirectionRight) 1 else -1
                    if (zona == 0) { if (n > 1 && !e.repite) { bi += d; mem["$mk-b"] = "$bi" } }
                    else if (fila != null && c + d in fila.cartas.indices) { col[fila.key] = c + d; mem["$mk-${fila.key}"] = "${c + d}" }
                }
                e.key == Key.DirectionDown -> if (zona < es.size) irA(zona + 1)
                e.key == Key.DirectionUp -> if (zona > piso) irA(zona - 1) else if (!e.repite) menu.abrir(nav)
                e.key == Key.Menu -> { irA(piso); menu.abrir(nav) }
                e.esOk -> if (!e.repite) { if (zona == 0) ba?.ok?.invoke() else carta?.ok?.invoke() }
                else -> return@onKeyEvent false
            }
            true
        }.focusable()
    ) {
        if (n > 0) Banners(ls, bi, zona == 0 && !menu.abierto, viva && zona == 0 && !menu.abierto && Intro.done, { sube }) { bi++; mem["$mk-b"] = "$bi" }
        else LaunchedEffect(Unit) { Intro.lista = true; menu.vidrio = null }
        Filas(es, zona - 1, col, { sube }, zona > 0 && !menu.abierto, if (n > 0) 474f else 96f, if (n > 0) 48f else 96f)
    }
}

/** Una sección vacía: igual se puede ir a otra con el menú. */
@Composable
internal fun SoloMenu(nav: Nav) {
    val menu = LocalMenu.current; val req = remember { FocusRequester() }; AutoFocus(req, menu.foco)
    Box(Modifier.fillMaxSize().focusRequester(req).onKeyEvent { e -> if (menu.abierto) menu.tecla(e, nav) else if (e.baja && (e.key == Key.DirectionUp || e.key == Key.Menu)) { menu.abrir(nav); true } else false }.focusable())
}

/* ---------------- banners ---------------- */

@Composable
private fun Banners(ls: List<Lamina>, bi: Int, foco: Boolean, corre: Boolean, sube: () -> Float, sigue: () -> Unit) {
    val n = ls.size; val menu = LocalMenu.current
    val pos = remember { Animatable(bi.toFloat()) }
    // el que sigue se arma cuando este ya se quedó quieto, no en medio del movimiento
    var quieto by remember { mutableIntStateOf(bi) }
    LaunchedEffect(bi) { pos.animateTo(bi.toFloat(), spring(1f, 78f, .0003f)); quieto = bi }
    // pasan solos: suma tiempo mientras nadie está en otra cosa; con video, espera a que se vea un rato
    val lleva = remember(bi) { mutableFloatStateOf(0f) }
    var suena by remember(bi) { mutableStateOf(false) }; var video by remember { mutableIntStateOf(Int.MIN_VALUE) }   // el banner que está pasando su video
    val avanza by rememberUpdatedState(sigue)
    LaunchedEffect(bi, corre) {
        if (!corre) { video = Int.MIN_VALUE; return@LaunchedEffect }
        var ms = 0
        while (true) { delay(125); ms += 125; if (ms == 2500) video = bi; if (n > 1) { lleva.floatValue += 125f / (if (suena) CON_VIDEO else ESPERA); if (lleva.floatValue >= 1f) { avanza(); break } } }
    }
    LaunchedEffect(corre) { if (!corre) suena = false }
    // los colores de cada uno, para el vidrio del menú: de un banner a otro se mezclan
    val luces = remember { mutableStateMapOf<String, List<Color>>() }
    DisposableEffect(ls) {
        val mio = { k: Int -> val p = pos.value; val a = floor(p).toInt(); val u = luces[ls[a.mod(n)].id]?.get(k); val v = if (p - a < .001f) u else luces[ls[(a + 1).mod(n)].id]?.get(k) ?: u; lerp(u ?: v ?: Hueco, v ?: Hueco, p - a) }
        menu.vidrio = mio
        onDispose { if (menu.vidrio === mio) menu.vidrio = null }   // la pantalla que entra ya puso el suyo: ese no se toca
    }
    Box(Modifier.fillMaxSize().graphicsLayer { val s = sube(); translationY = -s * size.height; alpha = 1f - c1(s * 1.5f - .1f) }) {
        val desde by remember { derivedStateOf { floor(pos.value + .0001f).toInt() } }
        for (i in minOf(desde, bi, quieto - 1).coerceAtLeast(bi - 3)..maxOf(desde + 1, bi, quieto + 1).coerceAtMost(bi + 3)) if (i == bi || Intro.lista) key(i) {   // al abrir la app, primero el que se ve
            val l = ls[i.mod(n)]
            val v = rememberVidrio(l.foto, l.marco); SideEffect { if (v != null && luces[l.id] !== v) luces[l.id] = v }
            LaminaTv(l, { i - pos.value }, foco && i == bi, i == video, { if (i == bi) Intro.lista = true }) { suena = true }
        }
        if (n > 1) Puntos(n, { pos.value }, { lleva.floatValue }, Modifier.align(Alignment.BottomEnd).padding(end = PadX, bottom = 134.dp))
    }
}

/** Cuántos hay y por cuál va; el del momento se va llenando. */
@Composable
private fun Puntos(n: Int, pos: () -> Float, lleva: () -> Float, m: Modifier) = Canvas(m.size((n * 11.5f + 26f).dp, 6.dp).graphicsLayer {}) {
    val p = pos(); val d = 5.5.dp.toPx(); val sep = 6.dp.toPx(); val largo = 24.dp.toPx(); val y = (size.height - d) / 2; var x = size.width
    for (k in n - 1 downTo 0) {
        val q = abs((k - p).mod(n.toFloat()).let { if (it > n / 2f) it - n else it }); val t = c1(1f - q); val w = d + largo * t; x -= w
        drawRoundRect(Color.White, Offset(x, y), Size(w, d), CornerRadius(d), alpha = .36f)
        if (t > .9f) drawRoundRect(Color.White, Offset(x, y), Size(d + (w - d) * c1(lleva()), d), CornerRadius(d))
        x -= sep
    }
}

@Composable
private fun LaminaTv(l: Lamina, d: () -> Float, foco: Boolean, video: Boolean, lista: () -> Unit, suena: () -> Unit) {
    val tono = rememberTono(l.foto); val base by animateColorAsState(tono.color(), tween(300), label = "base")
    var puesta by remember { mutableStateOf(false) }; LaunchedEffect(puesta) { if (puesta) lista() }
    var tapa by remember { mutableStateOf(true) }; LaunchedEffect(puesta) { if (puesta) { delay(600); tapa = false } }   // con la foto puesta, el color de abajo no se pinta más
    Box(Modifier.fillMaxSize().graphicsLayer { val q = d(); translationX = q * size.width; clip = true; alpha = if (abs(q) >= .9995f) 0f else 1f }) {
        // la foto va más lento que el resto: así se siente la profundidad
        Box(Modifier.fillMaxSize().drawBehind { if (tapa) drawRect(base) }.graphicsLayer { translationX = -d() * size.width * .36f }) {
            FotoBanner(l.foto, l.marco) { if (it) puesta = true else lista() }
            if (l.video.isNotBlank()) VideoPrevio(l.video, video, suena)
        }
        val cl = tono.clara
        Box(Modifier.fillMaxSize().drawWithCache {
            val b = base; val a = { x: Float -> b.copy(alpha = x) }; val w = size.width * .68f; val h = size.height * .46f; val t = 95.dp.toPx()
            val izq = if (cl) Brush.horizontalGradient(0f to a(1f), .26f to a(.92f), .52f to a(.76f), .74f to a(.4f), .9f to a(.1f), 1f to a(0f), endX = w)
                else Brush.horizontalGradient(0f to a(1f), .24f to a(.88f), .5f to a(.6f), .74f to a(.2f), .92f to a(0f), 1f to a(0f), endX = w)
            val abajo = Brush.verticalGradient(0f to a(0f), .2f to a(.12f), .43f to a(.4f), .76f to a(.9f), 1f to a(1f), startY = size.height - h, endY = size.height)
            val arriba = Brush.verticalGradient(0f to Color.Black.copy(alpha = .42f), 1f to Color.Transparent, endY = t)
            onDrawBehind { drawRect(izq, size = Size(w, size.height)); drawRect(abajo, Offset(0f, size.height - h), Size(size.width, h)); drawRect(arriba, size = Size(size.width, t)) }
        })
        Column(Modifier.align(Alignment.BottomStart).padding(start = PadX, bottom = 118.dp).width(420.dp).graphicsLayer { sube(46.dp) }) {
            if (l.vivo) Text(L("En vivo", "Live"), style = ts(13.5f, FontWeight.Bold, Color.White), modifier = Modifier.padding(bottom = 12.dp).background(Rosa, RoundedCornerShape(5.dp)).padding(horizontal = 9.dp, vertical = 4.dp))
            Logo(l.logo, l.nombre, 17_000f, 330f, 132f, 46, l.marco?.logo ?: 1f)
            if (l.datos.isNotBlank()) Text(l.datos, style = ts(14.5f, color = Tenue), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 12.dp))
            if (l.texto.isNotBlank()) Text(l.texto, style = ts(15, color = Color.White).copy(lineHeight = 21.5.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
            Spacer(Modifier.height(18.dp))
            Boton(l.boton, if (l.play) Ic.play else null, foco)
        }
    }
}

@Composable
private fun FotoBanner(url: String, m: Marco?, lista: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    AsyncImage(
        remember(url) { ImageRequest.Builder(ctx).data(imgUrl(url)).crossfade(260).build() }, null, onSuccess = { lista(true) }, onError = { lista(false) },
        contentScale = ContentScale.Crop, alignment = Alignment.TopCenter,
        modifier = if (m == null) Modifier.fillMaxSize() else Modifier.layout { me, k ->
            val r = encuadre(m, k.maxWidth.toFloat(), k.maxHeight.toFloat()); val p = me.measure(Constraints.fixed(r[2].roundToInt(), r[3].roundToInt()))
            layout(k.maxWidth, k.maxHeight) { p.place(r[0].roundToInt(), r[1].roundToInt()) }
        }
    )
}

/* ---------------- filas ---------------- */

private const val ABRE = 196.5f   // lo que se ensancha un póster cuando se abre

/** Las filas, una abajo de la otra. [desde]: a qué altura asoma la primera con los banners a la vista; [arriba]: a qué altura queda la elegida. */
@Composable
private fun Filas(es: List<Estante>, fila: Int, col: Map<String, Int>, sube: () -> Float, activa: Boolean, desde: Float, arriba: Float) {
    if (es.isEmpty()) return
    val f = fila.coerceAtLeast(0); val rp = remember { Animatable(f.toFloat()) }
    // las filas de más abajo se arman cuando la página ya se quedó quieta, no en medio del movimiento
    var quieta by remember { mutableIntStateOf(f) }
    LaunchedEffect(f) {
        if (sube() < .02f) rp.snapTo(f.toFloat())
        else { if (abs(rp.value - f) > 2.2f) rp.snapTo(f + if (rp.value > f) 1.6f else -1.6f); rp.animateTo(f.toFloat(), Pagina) }
        quieta = f
    }
    val ys = remember(es) { es.runningFold(0f) { a, e -> a + e.tipo.alto } }
    fun y(p: Float): Float { val i = floor(p).toInt().coerceIn(0, es.lastIndex); return mez(ys[i], ys[i + 1], c1(p - i)) }
    val on by animateFloatAsState(if (activa) 1f else 0f, Toque, label = "on")
    val cerca by remember { derivedStateOf { rp.value.roundToInt() } }
    Box(Modifier.fillMaxSize().graphicsLayer { translationY = mez(desde, arriba - y(rp.value), sube()).dp.toPx(); sube(70.dp) }) {
        for (i in (minOf(f, cerca) - 1).coerceAtLeast(0)..maxOf(f + 1, cerca + 1, if (abs(quieta - f) < 3) quieta + 2 else 0).coerceAtMost(es.lastIndex)) key(es[i].key) {
            val e = es[i]
            Box(Modifier.offset(y = ys[i].dp).fillMaxWidth().height(e.tipo.alto.dp).graphicsLayer {
                // en el Top 10 los números pasan por detrás de los pósters: esa fila se apaga entera, las demás tarjeta por tarjeta
                compositingStrategy = if (e.tipo == Tipo.TOP) CompositingStrategy.Auto else CompositingStrategy.ModulateAlpha
                val d = i - rp.value; alpha = mez(1f, if (d < 0) c1(1f + d * 1.6f) else mez(.55f, 1f, c1(1f - d)), sube())
            }) { Fila(e, (col[e.key] ?: 0).coerceIn(0, e.cartas.lastIndex)) { c1(1f - abs(i - rp.value)) * on } }
        }
    }
}

/** Una fila. El elegido queda en el segundo lugar y lo demás corre; [luz] va de 0 a 1 cuando la fila tiene el control. */
@Composable
internal fun Fila(e: Estante, col: Int, textos: Boolean = true, luz: () -> Float) {
    val k = e.tipo; val n = e.cartas.size; val pos = remember(e.key) { Animatable(col.toFloat()) }
    LaunchedEffect(col) { pos.animateTo(col.toFloat(), Corre) }
    val abre = if (k == Tipo.POSTER) ABRE else 0f
    val tope = ((n * k.paso - (k.paso - k.w) + abre - 864f) / k.paso).coerceAtLeast(0f)
    fun corrida(p: Float) = (p - 1f).coerceIn(0f, tope)
    if (textos) Text(e.titulo, style = ts(17, FontWeight.Bold, Color.White), maxLines = 1, modifier = Modifier.padding(start = PadX))
    val ya by remember(e.key, n) { derivedStateOf { floor(corrida(pos.value)).toInt() } }
    val va = floor(corrida(col.toFloat())).toInt(); val entran = ceil(912f / k.paso).toInt()
    Box(Modifier.padding(top = if (textos) 33.dp else 0.dp)) {
        for (i in (minOf(ya, va) - 1).coerceAtLeast(0)..(maxOf(ya, va) + entran + 1).coerceAtMost(n - 1)) {
            val c = e.cartas[i]
            key(c.id) {
                val f = { c1(1f - abs(i - pos.value)) * luz() }
                Box(Modifier.zIndex(if (i == col) 1f else 0f).graphicsLayer { translationX = (48f + (i - corrida(pos.value)) * k.paso + abre * luz() * c1(i - pos.value)).dp.toPx() }) {
                    when (k) {
                        Tipo.POSTER -> Poster(c, abs(i - col) <= 1, f)
                        Tipo.TOP -> Puesto(c, f)
                        Tipo.CAPITULO -> Miniatura(c, f)
                        Tipo.CARA -> Cara(c, f)
                        else -> Apaisada(c, k == Tipo.COLECCION, textos, f)
                    }
                }
            }
        }
    }
}

@Composable
private fun Apaisada(c: Carta, coleccion: Boolean, textos: Boolean, f: () -> Float) = Column(Modifier.width(202.dp)) {
    Box(Modifier.size(202.dp, 113.5.dp).aro(8.dp) { c1(f() * 1.8f - .5f) }) { FotoAncha(c, coleccion) }
    if (!coleccion && textos) {
        Text(c.nombre, style = ts(14, FontWeight.Bold, Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
        if (c.abajo.isNotBlank()) Text(c.abajo, style = ts(12.5f, color = Color.White.copy(alpha = .64f)), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
    }
}

/** La miniatura de un título (o de una colección); si no tiene, su foto con el logo encima. */
@Composable
internal fun FotoAncha(c: Carta, coleccion: Boolean) = Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(c.color ?: Hueco)) {
    if (c.foto.isNotBlank()) Img(c.foto, Modifier.fillMaxSize()) else if (!coleccion) Placeholder(c.t, Modifier.fillMaxSize())
    if (coleccion) { if (c.foto.isBlank() || c.logo.isNotBlank()) Box(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp), contentAlignment = Alignment.Center) {
        if (c.logo.isNotBlank()) Img(c.logo, Modifier.fillMaxSize(), scale = ContentScale.Fit) else Text(c.nombre, style = td(24).copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), maxLines = 3)
    } } else if (c.logo.isNotBlank()) {
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.35f to Color.Transparent, 1f to Color.Black.copy(alpha = .66f))))
        Box(Modifier.align(Alignment.BottomStart).padding(start = 11.dp, bottom = 12.dp)) { Logo(if (c.logo == "-") "" else c.logo, c.nombre, 2_700f, 128f, 46f, 17) }
    }
    if (c.sello.isNotBlank()) Sello(c.sello, c.vivo)
    if (c.frac != null) Avance(c.frac)
}

@Composable
internal fun FotoPoster(c: Carta, m: Modifier) = Box(m.clip(RoundedCornerShape(8.dp)).background(Hueco)) {
    if (c.foto.isNotBlank()) Img(c.foto, Modifier.fillMaxSize())
    else {
        if (c.arte.isNotBlank()) Img(c.arte, Modifier.fillMaxSize())
        Text(c.nombre, style = ts(13.5f, FontWeight.Bold, Color.White), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .8f)))).padding(start = 9.dp, end = 9.dp, top = 30.dp, bottom = 10.dp))
    }
    if (c.sello.isNotBlank()) Sello(c.sello)
}

/** Póster que, al elegirlo, se abre a lo ancho y muestra la foto con el logo. [cerca]: es el elegido o uno de al lado (se deja la foto lista). */
@Composable
private fun Poster(c: Carta, cerca: Boolean, f: () -> Float) = Box(Modifier.size(118.dp, 177.dp).aro(8.dp, { (118f + ABRE * f()).dp.toPx() }) { c1(f() * 1.8f - .5f) }) {
    FotoPoster(c, Modifier.fillMaxSize())
    if (cerca && c.arte.isNotBlank()) Box(
        Modifier.wrapContentWidth(Alignment.Start, unbounded = true).size((118f + ABRE).dp, 177.dp).graphicsLayer {
            val q = f(); alpha = c1(q * 5f); clip = true; shape = Recorte((118f + ABRE * q).dp.toPx(), 8.dp.toPx())
        }.background(Hueco)
    ) {
        Img(c.arte, Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.5f))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(.3f to Color.Transparent, 1f to Color.Black.copy(alpha = .82f))))
        Column(Modifier.align(Alignment.BottomStart).padding(start = 15.dp, end = 15.dp, bottom = 13.dp).graphicsLayer { alpha = c1(f() * 2.6f - 1.6f) }) {
            Logo(c.logo, c.nombre, 4_700f, 180f, 66f, 22)
            Text(c.abajo, style = ts(12.5f, color = Color.White), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

private class Recorte(val w: Float, val r: Float) : Shape { override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Rounded(RoundRect(0f, 0f, w, size.height, CornerRadius(r))) }

@Composable
private fun Puesto(c: Carta, f: () -> Float) = Box(Modifier.size(165.dp, 177.dp)) {
    Text("${c.puesto}", style = td(if (c.puesto > 9) 134 else 168).copy(letterSpacing = (if (c.puesto > 9) (-.1f) else (-.06f)).em, lineHeight = 168.sp), softWrap = false,
        modifier = Modifier.align(Alignment.BottomStart).offset(x = 0.dp, y = 33.dp).wrapContentWidth(Alignment.Start, unbounded = true))
    Box(Modifier.align(Alignment.BottomEnd).size(118.dp, 177.dp).aro(8.dp) { c1(f() * 1.8f - .5f) }) { FotoPoster(c, Modifier.fillMaxSize()) }
}

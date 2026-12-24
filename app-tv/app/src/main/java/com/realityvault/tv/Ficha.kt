package com.realityvault.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlin.math.abs
import kotlin.math.floor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/* ======================================================================
   La ficha de un título, y las piezas que comparte con las colecciones y las personas.
   ====================================================================== */

/** Foto que se funde con el fondo por la izquierda y por abajo. */
@Composable
internal fun BoxScope.FotoFundida(url: String, base: () -> Color, m: Modifier = Modifier, encima: @Composable BoxScope.() -> Unit = {}) = Box(m.align(Alignment.TopEnd).size(830.dp, 467.dp)) {
    if (url.isNotBlank()) Img(url, Modifier.fillMaxSize(), alignment = BiasAlignment(0f, -.56f))
    encima()
    Box(Modifier.fillMaxSize().drawWithCache {
        val b = base(); fun a(x: Float) = b.copy(alpha = x)
        val izq = Brush.horizontalGradient(0f to a(1f), .03f to a(1f), .2f to a(.78f), .4f to a(.24f), .56f to a(0f), 1f to a(0f))
        val abajo = Brush.verticalGradient(.42f to a(0f), .6f to a(.16f), .78f to a(.56f), .92f to a(.92f), 1f to a(1f))
        onDrawBehind { drawRect(izq, size = Size(size.width * .57f, size.height)); drawRect(abajo) }
    })
}

/** Cuadrícula que arma solo los renglones que están cerca de [fila]. */
@Composable
internal fun Cuadricula(n: Int, cols: Int, ancho: Dp, sep: Dp, paso: Dp, fila: Int, celda: @Composable (Int) -> Unit) {
    if (n <= 0) return
    for (r in (fila - 2).coerceAtLeast(0)..(fila + 3).coerceAtMost((n - 1) / cols)) for (k in 0 until cols) { val i = r * cols + k; if (i < n) key(i) { Box(Modifier.offset((ancho + sep) * k, paso * r).width(ancho)) { celda(i) } } }
}

/** Mueve el elegido dentro de una cuadrícula. Devuelve null si se sale por arriba o por la izquierda, y el mismo número si no hay a dónde ir. */
internal fun pasoCuadricula(i: Int, n: Int, cols: Int, k: Key): Int? = when (k) {
    Key.DirectionRight -> if (i % cols < cols - 1 && i < n - 1) i + 1 else i
    Key.DirectionLeft -> if (i % cols > 0) i - 1 else null
    Key.DirectionDown -> if (i / cols < (n - 1) / cols) (i + cols).coerceAtMost(n - 1) else i
    Key.DirectionUp -> if (i >= cols) i - cols else null
    else -> i
}

/** Póster de cuadrícula: crece apenas y lleva el aro. */
@Composable
internal fun PosterQuieto(c: Carta, foco: Boolean, w: Dp, h: Dp) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "pq")
    Box(Modifier.size(w, h).graphicsLayer { val z = 1f + .045f * f; scaleX = z; scaleY = z }.aro(8.dp) { f }) { FotoPoster(c, Modifier.fillMaxSize()) }
}

/* ---------------- la pantalla ---------------- */

private const val ASOMA = 474f    // con la portada a la vista, a qué altura asoma la primera fila (igual que en el inicio)
private const val Y_FILA = 352f   // y a cuál queda la elegida
private const val PASO = 150f     // de una fila a la que sigue
private val Tinta = Color(0xFF0A0A0A)

/** Lo que hay debajo de la portada: una fila por vez. De cada cosa queda solo la foto; lo demás se lee en grande cuando la elegís. */
private fun filasDe(t: Title, temp: Season?, prog: Progress?, nav: Nav): List<Estante> = buildList {
    if (temp != null) add(Estante("ep${temp.number}", L("Episodios", "Episodes"), Tipo.CAPITULO, temp.episodes.sortedBy { it.number }.mapIndexed { i, e ->
        val pos = Store.getPos(t.id, temp.number, e.number); val medio = posResumable(pos); val visto = prog?.watched?.contains("${temp.number}-${e.number}") == true && !medio
        val pronto = e.soon || temp.soon || t.isSoon; val cual = L("Episodio ${e.number}", "Episode ${e.number}")
        val como = if (pronto) L("próximamente", "coming soon") else if (!e.ready) L("todavía sin video", "no video yet") else if (medio) quedan(pos!!).replaceFirstChar { it.lowercase() } else if (visto) L("visto", "watched") else ""
        Carta("$i", e.thumb, null, e.title.ifBlank { cual }, listOf(if (e.title.isBlank()) "" else cual, e.duration, como).filter { it.isNotBlank() }.joinToString(", "), if (medio) pos!!.first.toFloat() / pos.second else null,
            puesto = e.number, arte = e.thumb, texto = e.description, repuesto = t.wide, rotulo = "${e.number}", apagada = pronto || !e.ready) { if (e.ready && !pronto) nav.play(t, e.url, temp.number, e.number) }
    }))
    val extras = t.extras + t.seasons.flatMap { it.extras }
    if (extras.isNotEmpty()) add(Estante("ex", "Extras", Tipo.CAPITULO, extras.mapIndexed { i, x -> Carta("$i", x.thumb, null, x.title.ifBlank { "Extra" }, x.duration, arte = x.thumb, texto = x.description, repuesto = t.wide, rotulo = if (x.thumb.isBlank()) x.title else "") { nav.playExtra(t, x.url) } }))
    val sug = Store.published().filter { o -> o.id != t.id && o.genres.any { it in t.genres } }.sortedWith(compareByDescending<Title> { o -> o.genres.count { it in t.genres } }.thenBy { it.isSoon }).take(20)
    if (sug.isNotEmpty()) add(Estante("su", L("Sugeridos", "Suggested"), Tipo.CAPITULO, sug.map { o -> val c = ancha(o, nav); Carta(o.id, c.foto, o, o.title, c.abajo, sello = c.sello, logo = c.logo, arte = o.tvBg, texto = o.description.ifBlank { o.tagline }, marca = o.logo, ok = c.ok) }))
    if (t.cast.isNotEmpty()) add(Estante("re", L("Reparto", "Cast"), Tipo.CARA, t.cast.mapIndexed { i, p -> Carta("$i", p.photo, null, p.name, p.role) { nav.go(Screen.Person(p.name)) } }))
}
private fun quedan(p: Pair<Long, Long>): String { val m = ((p.second - p.first + 59) / 60).coerceAtLeast(1); return L(if (m == 1L) "Queda 1 min" else "Quedan $m min", "$m min left") }

/**
 * Al entrar, la portada: la foto a pantalla entera, un solo botón y lo demás en dibujos. Al bajar, las filas suben y lo que
 * elegís (un capítulo, un extra, un título sugerido) llena la pantalla con su foto y se lee en grande.
 */
@Composable
fun FichaScreen(id: String, nav: Nav) {
    val t = Store.byId(id)
    if (t == null) { Empty(L("Este título ya no está disponible.", "This title is no longer available.")); return }
    val viva = LocalViva.current; val scope = rememberCoroutineScope(); val mem = nav.memory.focus; val mk = "ficha-$id-"
    LaunchedEffect(id) { Store.trackView(id) }
    val tono = rememberTono(t.tvBg); val base by animateColorAsState(tono.color(), tween(420), label = "base")

    val prog = Store.progress.firstOrNull { it.titleId == id }; val tg = Store.playTarget(t); val nTemp = tg?.season ?: prog?.season
    val temps = remember(t) { t.seasons.filter { it.episodes.isNotEmpty() }.sortedBy { it.number } }
    var ti by remember { mutableIntStateOf(mem[mk + "t"]?.toIntOrNull() ?: temps.indexOfFirst { it.number == nTemp }.coerceAtLeast(0)) }; ti = ti.coerceIn(0, temps.lastIndex.coerceAtLeast(0))
    val temp = temps.getOrNull(ti)
    val filas = remember(t, temp, prog, Store.titles, I18n.en) { filasDe(t, temp, prog, nav) }

    // 0 = los botones, 1 = las temporadas, 2 = las fotos de la fila
    var zona by remember { mutableIntStateOf(mem[mk + "z"]?.toIntOrNull() ?: 0) }; if (filas.isEmpty()) zona = 0
    var fi by remember { mutableIntStateOf(mem[mk + "f"]?.toIntOrNull() ?: 0) }; fi = fi.coerceIn(0, filas.lastIndex.coerceAtLeast(0))
    val col = remember { mutableStateMapOf<String, Int>() }
    // en los capítulos se arranca por el que toca
    fun en(e: Estante): Int = (col[e.key] ?: mem[mk + e.key]?.toIntOrNull() ?: if (temp != null && e.key == "ep$nTemp") e.cartas.indexOfFirst { it.puesto == (tg?.episode ?: prog?.episode) }.coerceAtLeast(0) else 0).coerceIn(0, e.cartas.lastIndex)
    val fila = filas.getOrNull(fi); val carta = fila?.let { it.cartas[en(it)] }; val hayTemps = temps.size > 1
    fun aFila(i: Int) { fi = i; mem[mk + "f"] = "$i" }
    fun ir(z: Int) { zona = z; mem[mk + "z"] = "$z"; if (z == 0) aFila(0) }   // la portada muestra siempre la primera fila

    var bi by remember { mutableIntStateOf(0) }
    val act = mainAction(t, nav) {}; val enLista = t.id in Store.myList; val pos = tg?.let { Store.getPos(t.id, it.season, it.episode) }
    val iconos = buildList {
        add(Control(if (enLista) L("En mi lista", "In my list") else L("Mi lista", "My List"), if (enLista) Ic.heartOn else Ic.heart) { if (Store.session == null) nav.go(Screen.Login()) else scope.launch { Store.toggleList(t.id) } })
        if (!t.isSoon && Store.canRestart(t, tg)) add(Control(L("Desde el principio", "Start over"), Ic.replay) { nav.play(t, tg!!.url, tg.season, tg.episode, restart = true) })
        if (mediaFor(t.trailer) != null) add(Control(L("Tráiler", "Trailer"), Ic.clapper) { nav.go(Screen.Player(t.id, t.trailer, null, null, trailer = true)) })
    }
    bi = bi.coerceIn(0, iconos.size)

    val menu = LocalMenu.current; val req = remember { FocusRequester() }; AutoFocus(req, menu.foco)
    BackHandler(enabled = viva && zona > 0) { ir(0) }
    val b by animateFloatAsState(if (zona == 0) 0f else 1f, Pagina, label = "b")   // 0: la portada, 1: las filas
    // al volver a la portada desde una fila lejana no pasan todas las del medio: se funden y aparece la primera
    val lugar = remember { Animatable(fi.toFloat()) }; val pasa by remember { derivedStateOf { floor(lugar.value).toInt() } }; val quieto by remember { derivedStateOf { lugar.value == floor(lugar.value) } }
    val velo = remember { Animatable(1f) }
    LaunchedEffect(fi) {
        if (abs(lugar.value - fi) > if (zona == 0) 1.3f else 2.3f) { velo.animateTo(0f, tween(90)); lugar.snapTo(fi.toFloat()) }
        launch { velo.animateTo(1f, tween(260)) }; lugar.animateTo(fi.toFloat(), Pagina)
    }
    val on by animateFloatAsState(if (zona == 2) 1f else 0f, Toque, label = "on")
    val entra = remember { Animatable(0f) }; LaunchedEffect(Unit) { entra.animateTo(1f, tween(900, 40, Suave)) }
    // la fila que sigue se arma cuando la pantalla ya se quedó quieta, no en medio del movimiento
    var quieta by remember { mutableIntStateOf(-1) }; LaunchedEffect(fi) { delay(520); quieta = fi }
    // las fotos grandes de los de al lado se van preparando: al pasar, ya están
    val ctx = LocalContext.current
    LaunchedEffect(fila?.key, carta?.id, zona, viva) { if (viva && zona > 0 && fila != null) { delay(650); val i = en(fila); listOf(i + 1, i - 1).forEach { k -> fila.cartas.getOrNull(k)?.let { Fotos.prepara(ctx, it.arte) } } } }
    // el video de vista previa arranca si te quedás en la portada
    var video by remember { mutableStateOf(false) }
    LaunchedEffect(zona == 0, viva) { video = false; if (zona == 0 && viva) { delay(1800); video = true } }

    Box(
        Modifier.fillMaxSize().drawBehind { drawRect(base) }.focusRequester(req).onKeyEvent { e ->
            if (!e.baja) return@onKeyEvent false
            val dx = if (e.key == Key.DirectionRight) 1 else if (e.key == Key.DirectionLeft) -1 else 0
            when {
                dx != 0 -> when (zona) {
                    0 -> bi = (bi + dx).coerceIn(0, iconos.size)
                    1 -> if (ti + dx in temps.indices) { ti += dx; mem[mk + "t"] = "$ti" }
                    else -> if (fila != null) { val c = (en(fila) + dx).coerceIn(0, fila.cartas.lastIndex); col[fila.key] = c; mem[mk + fila.key] = "$c" }
                }
                e.key == Key.DirectionDown -> when (zona) { 0 -> if (fila != null) { aFila(0); ir(2) }; 1 -> ir(2); else -> if (fi < filas.lastIndex) aFila(fi + 1) }
                e.key == Key.DirectionUp -> when { zona == 2 && fi > 0 -> aFila(fi - 1); zona == 2 && hayTemps -> ir(1); else -> ir(0) }
                e.esOk -> if (!e.repite) when (zona) { 0 -> if (bi == 0) act.run() else iconos[bi - 1].ok(); 1 -> ir(2); else -> carta?.ok?.invoke() }
                else -> return@onKeyEvent false
            }
            true
        }.focusable()
    ) {
        FotoDeFondo(if (zona == 0) t.tvBg else carta?.arte.orEmpty(), t.tvBg, Modifier.graphicsLayer {
            // lo que elegís queda corrido hacia la derecha, para que el texto no lo tape
            translationX = b * 54.dp.toPx(); val z = 1.05f - .05f * entra.value; scaleX = z; scaleY = z; transformOrigin = TransformOrigin(1f, 0f)
        })
        if (t.previewVideo.isNotBlank()) VideoPrevio(t.previewVideo, video)
        Box(Modifier.fillMaxSize().drawWithCache {
            val c = base; val a = { x: Float -> c.copy(alpha = x) }; val w = size.width * .68f; val h = size.height * .46f; val y1 = 176.dp.toPx()
            val izq = if (tono.clara) Brush.horizontalGradient(0f to a(1f), .26f to a(.92f), .52f to a(.76f), .74f to a(.4f), .9f to a(.1f), 1f to a(0f), endX = w)
                else Brush.horizontalGradient(0f to a(1f), .24f to a(.88f), .5f to a(.6f), .74f to a(.2f), .92f to a(0f), 1f to a(0f), endX = w)
            val abajo = Brush.verticalGradient(0f to a(0f), .2f to a(.12f), .43f to a(.4f), .76f to a(.9f), 1f to a(1f), startY = size.height - h, endY = size.height)
            // con las filas arriba, el color sube con ellas y el texto se apoya en más superficie
            val izq2 = Brush.horizontalGradient(0f to a(.9f), .5f to a(.62f), .78f to a(.24f), 1f to a(0f), endX = w)
            val sube = Brush.verticalGradient(0f to a(0f), .26f to a(.26f), .5f to a(.78f), .68f to a(.96f), 1f to a(1f), startY = y1, endY = size.height)
            onDrawBehind {
                drawRect(izq, size = Size(w, size.height)); if (b < 1f) drawRect(abajo, Offset(0f, size.height - h), Size(size.width, h))
                if (b > 0f) { drawRect(izq2, size = Size(w, size.height), alpha = c1(b)); drawRect(sube, Offset(0f, y1), Size(size.width, size.height - y1), alpha = c1(b)) }
            }
        })
        // al mirar los sugeridos el logo de esta ficha se va: el que se lee es el del título elegido
        val propio by animateFloatAsState(if (fila?.key == "su" && zona > 0) 0f else 1f, Toque, label = "propio")
        Portada(t, { b }, { entra.value }, { propio }) {
            Text(listOf(t.rating, metaPlain(t), if (t.formats.uhd4k) "4K" else "", if (t.formats.atmos) "Dolby Atmos" else "").filter { it.isNotBlank() }.joinToString(", "), style = ts(14.5f, color = Tenue), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (t.description.isNotBlank()) Text(t.description, style = ts(15, color = Color.White).copy(lineHeight = 21.5.sp), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
            Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Boton(act.label, if (act.play) Ic.play else null, zona == 0 && bi == 0); Spacer(Modifier.width(11.dp))
                Botonera(iconos, if (zona == 0) bi - 1 else -1, Modifier.wrapContentWidth(Alignment.Start, unbounded = true), ALTO_BOTON, 6f, .79f)
            }
            if (posResumable(pos)) Row(Modifier.padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(190.dp, 3.5.dp).drawBehind { val r = CornerRadius(size.height); drawRoundRect(Color.White, cornerRadius = r, alpha = .3f); drawRoundRect(Color.White, size = Size(size.width * (pos!!.first.toFloat() / pos.second).coerceIn(.02f, 1f), size.height), cornerRadius = r) })
                Text(quedan(pos!!), style = ts(13.5f, color = Tenue), maxLines = 1, modifier = Modifier.padding(start = 12.dp))
            }
        }
        // lo elegido, en grande: se lee una sola cosa por vez
        val corre = with(LocalDensity.current) { 12.dp.roundToPx() }
        if (carta != null) AnimatedContent(carta, Modifier.padding(start = PadX, top = 112.dp).graphicsLayer { alpha = c1(b * 2.2f - 1.2f); translationY = (1f - b) * 46.dp.toPx() },
            transitionSpec = { (fadeIn(tween(240, 60)) + slideInVertically(tween(320, 60, Suave)) { corre }) togetherWith fadeOut(tween(80)) using null }, contentKey = { "${fila.key}-${it.id}" }, label = "elegida") { Elegida(it) }

        Box(Modifier.fillMaxSize().graphicsLayer { translationY = mez(ASOMA, Y_FILA, b).dp.toPx(); sube(40.dp); alpha *= velo.value }) {
            filas.forEachIndexed { i, e -> if (i in fi - 1..fi + 1 || i in pasa..pasa + 1) key(i) {
                Box(Modifier.fillMaxWidth().height(PASO.dp).graphicsLayer { translationY = (i - lugar.value) * PASO.dp.toPx() }) {
                    // el nombre de la fila que sigue asoma abajo de todo
                    val luzNombre: GraphicsLayerScope.() -> Unit = { val d = i - lugar.value; alpha = if (d < 0f) c1(1f + d * 2f) else mez(1f, .5f * b, c1(d)) * c1(2f - d) }
                    if (i == 0 && hayTemps) Temporadas(temps, ti, zona == 1, Modifier.graphicsLayer(luzNombre)) else Text(e.titulo, style = ts(17, FontWeight.Bold, Color.White), maxLines = 1, modifier = Modifier.padding(start = PadX, top = 3.dp).graphicsLayer(luzNombre))
                    if (i == fi || i == pasa || !quieto && i == pasa + 1 || quieta == fi && i == fi + 1) Box(Modifier.padding(top = 36.dp).fillMaxWidth().height((PASO - 36f).dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = c1(1f - abs(i - lugar.value) * 1.6f) }) {
                        // de una temporada a otra, los capítulos se funden: la fila nunca queda vacía
                        AnimatedContent(e, Modifier.fillMaxSize(), transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(200)) using null }, contentKey = { it.key }, label = "fila") { x -> Box(Modifier.fillMaxSize()) { Fila(x, en(x), false) { on * c1(1f - abs(i - lugar.value)) } } }
                    }
                }
            } }
        }
    }
}

/** El logo y lo que va debajo. Cuando suben las filas, el logo se achica hasta la esquina y lo demás se va. */
@Composable
private fun Portada(t: Title, b: () -> Float, entra: () -> Float, propio: () -> Float, resto: @Composable ColumnScope.() -> Unit) = Layout({
    Box { Logo(t.logo, t.title, 17_000f, 330f, 112f, 46) }
    Column(content = resto)
}, Modifier.fillMaxSize().graphicsLayer { sube(46.dp) }) { ms, c ->
    val lo = ms[0].measure(Constraints(maxWidth = 440.dp.roundToPx())); val re = ms[1].measure(Constraints(maxWidth = 440.dp.roundToPx()))
    val x = PadX.roundToPx(); val yR = c.maxHeight - 118.dp.roundToPx() - re.height; val yL = yR - 12.dp.roundToPx() - lo.height
    val k = minOf(44.dp.toPx() / lo.height.coerceAtLeast(1), 176.dp.toPx() / lo.width.coerceAtLeast(1)).coerceIn(.45f, .9f)
    layout(c.maxWidth, c.maxHeight) {
        re.placeWithLayer(x, yR) { val q = b(); compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = c1(1f - q * 2.4f) * entra(); translationY = -q * 64.dp.toPx() + (1f - entra()) * 26.dp.toPx() }
        lo.placeWithLayer(x, yL) { val q = b(); val z = mez(1f, k, q); transformOrigin = TransformOrigin(0f, 0f); scaleX = z; scaleY = z; alpha = entra() * propio(); translationY = (32.dp.toPx() - yL) * q + (1f - entra()) * 18.dp.toPx() }
    }
}

@Composable
private fun Elegida(c: Carta) = Column(Modifier.width(456.dp)) {
    if (c.marca.isNotBlank()) Logo(c.marca, c.nombre, 9_500f, 290f, 84f, 32) else Text(c.nombre, style = ts(if (c.nombre.length > 54) 24 else 28, FontWeight.Bold, Color.White).let { it.copy(lineHeight = it.fontSize * 1.14f, lineBreak = LineBreak.Heading) }, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (c.abajo.isNotBlank()) Text(c.abajo, style = ts(15, color = Tenue), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
    if (c.texto.isNotBlank()) Text(c.texto, style = ts(15.5f, color = Color.White).copy(lineHeight = 22.5.sp), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp))
}

/* ---------------- la foto de fondo ---------------- */

private class Capa(val url: String, val n: Int, ya: Boolean) { val a = Animatable(if (ya) 1f else 0f); var llego by mutableStateOf(ya) }

/** Cuando cambia, la foto nueva aparece encima recién cuando ya llegó: nunca queda un hueco. Si no hay o no se puede cargar, va [repuesto]. */
@Composable
private fun FotoDeFondo(pedida: String, repuesto: String, m: Modifier) {
    val ctx = LocalContext.current; val malas = remember { mutableStateMapOf<String, Boolean>() }; val url = if (pedida.isBlank() || pedida in malas) repuesto else pedida
    val capas = remember { mutableStateListOf(Capa(url, 0, Fotos.vista(ctx, url) != null)) }
    LaunchedEffect(url) { if (capas.lastOrNull()?.url != url) { delay(170); capas.add(Capa(url, (capas.lastOrNull()?.n ?: 0) + 1, false)) } }   // al pasar rápido por la fila no se cargan todas
    Box(m.fillMaxSize()) {
        capas.forEach { c -> key(c.n) {
            LaunchedEffect(c.llego) {
                if (!c.llego) return@LaunchedEffect
                c.a.animateTo(1f, tween(if (c.n == 0) 240 else 460))
                while (capas.isNotEmpty() && capas.first() !== c && c in capas) capas.removeAt(0)
            }
            if (c.url.isNotBlank()) AsyncImage(
                // mientras llega la grande se ve la que ya estaba en pantalla (la del póster o la del banner)
                remember { ImageRequest.Builder(ctx).data(c.url).apply { Fotos.vista(ctx, c.url)?.let { placeholderMemoryCacheKey(it) } }.crossfade(200).build() }, null,
                onLoading = { if (it.painter != null) c.llego = true }, onSuccess = { c.llego = true }, onError = { if (capas.size > 1) capas.remove(c); malas[c.url] = true },
                contentScale = ContentScale.Crop, alignment = BiasAlignment(0f, -.56f), modifier = Modifier.fillMaxSize().graphicsLayer { alpha = c.a.value }
            )
        } }
    }
}

/* ---------------- lo que va en las filas ---------------- */

/** Las temporadas: la elegida lleva la palabra y las demás son solo el número. Con el control encima, va en una caja blanca. */
@Composable
private fun Temporadas(temps: List<Season>, at: Int, foco: Boolean, m: Modifier) {
    val n = temps.size; val tm = rememberTextMeasurer(); val den = LocalDensity.current; val letra = ts(17, FontWeight.Bold)
    val nombres = remember(temps, I18n.en) { temps.map { it.name.ifBlank { L("Temporada ${it.number}", "Season ${it.number}") } } }
    val cortos = remember(temps, den) { temps.map { tm.measure("${it.number}", letra) } }; val largos = remember(nombres, den) { nombres.map { tm.measure(it, letra, maxLines = 1, softWrap = false) } }
    // "Temporada": lo que va adelante del número cuando el nombre termina en él
    val palabras = remember(nombres, den) { nombres.mapIndexed { i, x -> x.removeSuffix("${temps[i].number}").takeIf { it != x }?.trim()?.let { tm.measure(it, letra, maxLines = 1, softWrap = false) } } }
    val lugar = remember { Animatable(at.toFloat()) }; LaunchedEffect(at, n) { lugar.animateTo(at.toFloat(), Corre) }
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "t")
    val pad = with(den) { 11.dp.toPx() }
    val izq = remember(cortos, pad) { cortos.runningFold(0f) { x, c -> x + 2 * pad + c.size.width } }   // dónde empieza cada una con las de antes cerradas
    // si son tantas que no entran, la elegida queda siempre a la vista
    val corre by animateFloatAsState((izq[at] + 2 * pad + largos[at].size.width - with(den) { 800.dp.toPx() }).coerceAtLeast(0f), Pagina, label = "corre")
    Canvas(m.fillMaxWidth().height(29.dp)) {
        val q = lugar.value.coerceIn(0f, n - 1f); val k = q.toInt(); val s = (k + 1).coerceAtMost(n - 1); val t = q - k
        val x0 = PadX.toPx() - pad - corre; fun abre(i: Int) = (largos[i].size.width - cortos[i].size.width).toFloat()
        val bl = x0 + mez(izq[k], izq[s], t); val br = bl + 2 * pad + mez(largos[k].size.width.toFloat(), largos[s].size.width.toFloat(), t)
        val mas = mez(abre(k), abre(s), t); val y = (size.height - largos[k].size.height) / 2f
        val igual = palabras[k] != null && palabras[s]?.layoutInput?.text == palabras[k]!!.layoutInput.text
        fun DrawScope.letras(c: Color, dentro: Float) {
            for (i in 0 until n) {
                val x = x0 + izq[i] + pad
                if (i < k || i == k && t > 0f) drawText(cortos[i], c, Offset(x, y), alpha = if (i < k) .6f else .6f * c1(t * 2f - 1f))   // la que quedó atrás
                if (i > k && (i != s || igual)) drawText(cortos[i], c, Offset(x + mas, y), alpha = if (i == s) mez(mez(.6f, 1f, t), 1f, dentro) else .6f)
            }
            // la palabra viaja de un número al otro; el que se deja se apaga y el que sigue ya está en su lugar
            if (igual) { drawText(palabras[k]!!, c, Offset(bl + pad, y)); drawText(cortos[k], c, Offset(bl + pad + abre(k), y), alpha = c1(1f - t * 2.2f)) }
            else { drawText(largos[k], c, Offset(bl + pad, y), alpha = c1(1f - t * 1.6f)); if (s != k) { drawText(largos[s], c, Offset(bl + pad, y), alpha = c1(t * 1.6f - .6f)); drawText(cortos[s], c, Offset(x0 + izq[s] + pad + mas, y), alpha = .6f * c1(1f - t * 2f)) } }
        }
        if (f > .01f) drawRoundRect(Color.White, Offset(bl, 0f), Size(br - bl, size.height), CornerRadius(8.dp.toPx()), alpha = c1(f))
        clipRect(left = bl, right = br, clipOp = ClipOp.Difference) { letras(Color.White, 0f) }
        clipRect(left = bl, right = br) { letras(lerp(Color.White, Tinta, c1(f * 4f - 2f)), c1(f)) }
    }
}

/** Una foto apaisada de la ficha: sola, con el número del capítulo. */
@Composable
internal fun Miniatura(c: Carta, f: () -> Float) = Box(Modifier.size(Tipo.CAPITULO.w.dp, Tipo.CAPITULO.h.dp).aro(8.dp) { c1(f() * 1.8f - .5f) }) {
    if (c.t != null) FotoAncha(c, false)
    else Box(Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)).background(Hueco)) {
        var mal by remember(c.foto) { mutableStateOf(false) }   // sin miniatura, la del título
        val foto = if (mal || c.foto.isBlank()) c.repuesto else c.foto
        if (foto.isNotBlank()) Img(foto, Modifier.fillMaxSize().graphicsLayer { alpha = if (c.apagada) .45f else 1f }) { mal = true }
        if (c.rotulo.isNotBlank()) Text(c.rotulo, style = ts(if (c.rotulo.length > 3) 12.5f else 15f, FontWeight.Bold, Color.White).copy(lineHeight = 15.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .7f)))).padding(start = 9.dp, end = 9.dp, top = 22.dp, bottom = if (c.frac != null) 14.dp else 6.dp))
        if (c.sello.isNotBlank()) Sello(c.sello)
        if (c.frac != null) Avance(c.frac)
    }
}

@Composable
internal fun Cara(c: Carta, f: () -> Float) = Column(Modifier.width(Tipo.CARA.w.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    Box(Modifier.size(74.dp).aro(37.dp) { c1(f() * 1.8f - .5f) }) { CaraDe(CastMember(c.nombre, c.abajo, c.foto), 24) }
    Text(c.nombre, style = ts(12.5f, FontWeight.Bold, Color.White).copy(textAlign = TextAlign.Center), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 9.dp).graphicsLayer { alpha = .72f + .28f * f() })
}

@Composable
internal fun CaraDe(c: CastMember, letra: Int) = Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.White.copy(alpha = .12f)), contentAlignment = Alignment.Center) {
    Text(c.name.split(" ").mapNotNull { it.firstOrNull() }.take(2).joinToString(""), style = ts(letra, FontWeight.Bold, Color.White))
    if (c.photo.isNotBlank()) Img(c.photo, Modifier.fillMaxSize(), alignment = Alignment.TopCenter)
}

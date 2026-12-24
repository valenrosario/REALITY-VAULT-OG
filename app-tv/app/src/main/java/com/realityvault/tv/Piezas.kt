package com.realityvault.tv

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/* ======================================================================
   Piezas de la interfaz: cómo se mueve todo, el color que sale de cada foto, los logos,
   el aro del elegido y el menú de arriba.
   Solo se animan posición, tamaño dibujado y transparencia: nada se vuelve a medir
   mientras se mueve, así corre parejo en cualquier tele.
   ====================================================================== */

/** De una parte de la pantalla a otra. El último número es cuándo se da por quieto: chico, para que no pegue un saltito al llegar. */
internal val Pagina: AnimationSpec<Float> = spring(1f, 130f, .0004f)
internal val PaginaDp: AnimationSpec<Float> = spring(1f, 130f, .2f)
/** De una tarjeta a la de al lado. */
internal val Corre: AnimationSpec<Float> = spring(1f, 230f, .0015f)
/** Lo que se prende y se apaga al pasar. */
internal val Toque: AnimationSpec<Float> = spring(1f, 700f, .004f)
internal val Suave = CubicBezierEasing(.16f, 1f, .3f, 1f)
internal val Tenue = Color.White.copy(alpha = .74f)
internal val Hueco = Color(0xFF1B1B20)
internal fun c1(x: Float) = x.coerceIn(0f, 1f)
internal fun mez(a: Float, b: Float, k: Float) = a + (b - a) * k

internal val KeyEvent.baja get() = type == KeyEventType.KeyDown
internal val KeyEvent.esOk get() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
/** Se está manteniendo apretada. */
internal val KeyEvent.repite get() = nativeKeyEvent.repeatCount > 0

/** false mientras una pantalla se está yendo: ya no tiene que atender el botón Atrás ni tocar el menú. */
val LocalViva = compositionLocalOf { true }

/** Entra junto con la estrella de la intro (y después no molesta). */
internal fun GraphicsLayerScope.sube(por: Dp) { val q = 1f - Suave.transform(c1(Intro.open * 1.9f - .9f)); if (q > 0f && !Intro.done) translationY += q * por.toPx() }

/* ---------------- el color de cada foto ---------------- */

/** Tono, fuerza y si es una foto clara del lado donde va el texto. */
class Tono(val h: Float, val s: Float, val clara: Boolean) {
    fun color(l: Float = .085f) = if (s <= 0f) Color.hsl(240f, .05f, l) else Color.hsl(h, s, l)
}
private val SinTono = Tono(0f, 0f, false)
private val tonos = HashMap<String, Tono>()

/** El color que manda en la foto. La piel pesa menos: si no, todo termina marrón. */
private fun calcula(b: Bitmap): Tono {
    val n = 48; val px = IntArray(n * n)
    Bitmap.createScaledBitmap(b, n, n, true).getPixels(px, 0, n, 0, 0, n, n)
    val w = FloatArray(24); val hh = FloatArray(24); val ss = FloatArray(24); val hsv = FloatArray(3); var luz = 0f; var cant = 0
    px.forEachIndexed { i, p ->
        android.graphics.Color.colorToHSV(p, hsv)
        val x = i % n; val y = i / n
        if (x < n / 2 && y in n * 3 / 10..n * 8 / 10) { luz += ((p shr 16) and 255) * .3f + ((p shr 8) and 255) * .59f + (p and 255) * .11f; cant++ }
        val dl = hsv[1] * hsv[2]
        if (dl >= .1f) { val k = (hsv[0] / 15f).toInt() % 24; val q = dl * dl * if (hsv[0] in 8f..45f && hsv[1] < .62f) .35f else 1f; w[k] += q; hh[k] += hsv[0] * q; ss[k] += hsv[1] * q }
    }
    val clara = luz / cant > 150f
    val k = (0 until 24).maxByOrNull { w[it] + (w[(it + 23) % 24] + w[(it + 1) % 24]) / 2 } ?: 0
    if (w[k] <= 0f) return Tono(0f, 0f, clara)
    val h = hh[k] / w[k]
    return Tono(if (h > 44f && h < 68f) 44f else h, (ss[k] / w[k] * .9f).coerceIn(.4f, .58f), clara)
}

/** El que ya se conoce, sin esperar nada. */
private fun tonoYa(url: String): Tono? = tonos[url] ?: Fotos.lee("t", url)?.split(' ')?.let { Tono(it[0].toFloat(), it[1].toFloat(), it[2] == "1") }?.also { tonos[url] = it }

suspend fun tonoDe(ctx: Context, url: String): Tono? {
    if (url.isBlank()) return SinTono
    tonoYa(url)?.let { return it }
    val b = Fotos.chica(ctx, url) ?: return null
    return withContext(Dispatchers.Default) { calcula(b) }.also { tonos[url] = it; Fotos.anota("t", url, "${it.h} ${it.s} ${if (it.clara) 1 else 0}") }
}

@Composable
fun rememberTono(url: String): Tono {
    val ctx = LocalContext.current
    var t by remember(url) { mutableStateOf(tonoYa(url)) }
    LaunchedEffect(url) { if (t == null) tonoDe(ctx, url)?.let { t = it } }
    return t ?: SinTono
}

/** Versión más viva del mismo color, para el reproductor y los canales. */
@Composable
fun rememberTint(url: String): Color = rememberTono(url).let { if (it.s <= 0f) Color.hsl(240f, .12f, .3f) else Color.hsl(it.h, it.s, .3f) }

/* ---------------- logos ---------------- */

private val razones = HashMap<String, Float>()

/**
 * Logo del título, o su nombre. Todos ocupan más o menos la misma superficie ([area], en dp²): uno alargado y uno
 * cuadrado pesan igual a la vista. [fino]: con cuánto detalle se carga (1 si después se va a dibujar más chico).
 */
@Composable
fun Logo(url: String, nombre: String, area: Float, maxW: Float, maxH: Float, letra: Int, k: Float = 1f, abajo: Alignment = Alignment.BottomStart, fino: Float = 1.3f) {
    var mal by remember(url) { mutableStateOf(false) }
    if (url.isBlank() || mal) {
        Text(nombre, style = td(letra * (if (nombre.length > 34) .72f else if (nombre.length > 20) .86f else 1f) * k), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = (maxW * 1.3f).dp))
        return
    }
    val ctx = LocalContext.current; val den = LocalDensity.current.density
    var ar by remember(url) { mutableFloatStateOf(razones[url] ?: 2.4f) }
    var w = sqrt(area * ar) * k; var h = w / ar
    if (w > maxW * k) { h *= maxW * k / w; w = maxW * k }
    if (h > maxH * k) { w *= maxH * k / h; h = maxH * k }
    AsyncImage(
        remember(url) { ImageRequest.Builder(ctx).data(imgUrl(url)).size((maxW * den * fino).toInt(), (maxH * den * fino).toInt()).crossfade(160).build() }, null,
        Modifier.size(w.dp, h.dp), contentScale = ContentScale.Fit, alignment = abajo, onError = { mal = true },
        onSuccess = { val s = it.painter.intrinsicSize; if (s.width > 0f && s.height > 0f) { val q = s.width / s.height; razones[url] = q; ar = q } }
    )
}

/* ---------------- botones y foco ---------------- */

/** Aro blanco del elegido, separado de la foto. [ancho] (en píxeles) si la tarjeta se está abriendo. */
internal fun Modifier.aro(r: Dp, ancho: (DrawScope.() -> Float)? = null, f: () -> Float) = drawWithContent {
    drawContent()
    val a = f(); if (a <= .01f) return@drawWithContent
    val w = 2.5.dp.toPx(); val g = 4.5.dp.toPx() - w / 2
    drawRoundRect(Color.White, Offset(-g, -g), Size((ancho?.invoke(this) ?: size.width) + 2 * g, size.height + 2 * g), CornerRadius(r.toPx() + g), Stroke(w), alpha = c1(a))
}

internal const val ALTO_BOTON = 32f
@Composable
internal fun Boton(texto: String, icono: ImageVector?, foco: Boolean) {
    val f by animateFloatAsState(if (foco) 1f else 0f, Toque, label = "b")
    val letra = lerp(Color.White, Color(0xFF0A0A0A), c1(f))
    Row(
        Modifier.height(ALTO_BOTON.dp).graphicsLayer { val z = 1f + .04f * f; scaleX = z; scaleY = z }
            .drawBehind { drawRoundRect(lerp(Color.White.copy(alpha = .17f), Color.White, c1(f)), cornerRadius = CornerRadius(8.dp.toPx())) }.padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icono != null) { Icon(icono, null, tint = letra, modifier = Modifier.size(12.dp)); Spacer(Modifier.width(6.5.dp)) }
        Text(texto, style = ts(13, FontWeight.Bold, letra), maxLines = 1)
    }
}

/** Etiqueta chica sobre una foto. */
@Composable
internal fun BoxScope.Sello(texto: String, vivo: Boolean = false) = Text(
    texto, style = ts(11.5f, FontWeight.Bold, Color.White), maxLines = 1,
    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(if (vivo) Rosa else Color.Black.copy(alpha = .72f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
)
internal val Rosa = Color(0xFFFF2E93)

@Composable
internal fun BoxScope.Avance(frac: Float) = Box(Modifier.align(Alignment.BottomCenter).padding(7.dp).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = .34f), CircleShape)) {
    Box(Modifier.fillMaxWidth(frac.coerceIn(.02f, 1f)).fillMaxHeight().background(Color.White, CircleShape))
}

/* ---------------- menú de arriba ---------------- */

fun secciones(): List<Pair<Screen, String>> = listOf(Screen.Home to L("Inicio", "Home"), Screen.Series to "Series", Screen.Movies to L("Películas", "Movies"), Screen.Live to L("En vivo", "Live"), Screen.MyList to L("Mi lista", "My List"), Screen.Search to L("Buscar", "Search"), Screen.Account to "")

/** El menú está siempre en el mismo lugar, por encima de las pantallas; cada una le dice cuándo esconderse y le pasa las teclas mientras está abierto. */
class Menu {
    var abierto by mutableStateOf(false)
    var at by mutableIntStateOf(0)
    var oculto by mutableStateOf(false)
    /** Los colores que se ven a través del vidrio, de izquierda a derecha ([FRANJAS]). */
    var vidrio by mutableStateOf<((Int) -> Color)?>(null)
    /** Cambia cuando una ventana de encima se cierra: la pantalla vuelve a tomar el control. */
    var foco by mutableIntStateOf(0)

    fun abrir(nav: Nav) { at = secciones().indexOfFirst { it.first == nav.top }.coerceAtLeast(0); oculto = false; abierto = true }
    fun tecla(e: KeyEvent, nav: Nav): Boolean {
        if (!e.baja) return false
        when {
            e.key == Key.DirectionRight -> if (at < 6) at++
            e.key == Key.DirectionLeft -> if (at > 0) at--
            e.key == Key.DirectionDown || e.key == Key.Menu -> abierto = false
            e.key == Key.DirectionUp -> {}
            e.esOk -> if (!e.repite) { val s = secciones()[at].first; abierto = false; if (s != nav.top) nav.section(s) }
            else -> return false
        }
        return true
    }
}
val LocalMenu = staticCompositionLocalOf { Menu() }

/** En cuántos colores se parte lo que hay detrás del menú. */
internal const val FRANJAS = 8
private val SinVidrio = Color.White.copy(alpha = .1f)
private val Humo = Color(0xFF0C0C10)

@Composable
fun MenuArriba(nav: Nav) {
    val m = LocalMenu.current; val items = secciones(); val aqui = items.indexOfFirst { it.first == nav.top }
    val ve by animateFloatAsState(if (aqui >= 0 && !m.oculto) 1f else 0f, Pagina, label = "ve")
    val ab by animateFloatAsState(if (m.abierto && m.at < 6) 1f else 0f, Toque, label = "ab")
    BackHandler(enabled = m.abierto) { m.abierto = false }
    val tm = rememberTextMeasurer(); val den = LocalDensity.current
    val letras = remember(I18n.en, den) { items.dropLast(1).map { tm.measure(it.second, ts(13.5f, FontWeight.Bold), maxLines = 1, softWrap = false) } }
    val xs = remember(letras) { letras.runningFold(0f) { a, l -> a + l.size.width + with(den) { 32.dp.toPx() } } }
    // la marca se desliza de una sección a otra
    val marca = if (m.abierto && m.at < 6) m.at else aqui.takeIf { it in 0..5 } ?: -1
    val mx = remember { Animatable(-1f) }; val mw = remember { Animatable(0f) }
    LaunchedEffect(marca, xs) {
        if (marca < 0) return@LaunchedEffect
        val x = xs[marca]; val w = xs[marca + 1] - x
        if (mx.value < 0f) { mx.snapTo(x); mw.snapTo(w) } else { launch { mw.animateTo(w, spring(1f, 420f, .5f)) }; mx.animateTo(x, spring(1f, 420f, .5f)) }
    }
    val hay by animateFloatAsState(if (marca >= 0) 1f else 0f, Toque, label = "hay")
    // el vidrio toma los colores de la foto que tiene atrás; de una pantalla a otra pasa de unos a otros, sin apagarse
    val vidrio = if (aqui in 0..2) m.vidrio else null
    val puesto = remember { Array(FRANJAS) { SinVidrio } }
    val antes = remember(vidrio) { puesto.copyOf() }; val pasa = remember(vidrio) { Animatable(0f) }
    LaunchedEffect(vidrio) { pasa.animateTo(1f, tween(320)) }
    Box(Modifier.fillMaxWidth().height(82.dp).graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; translationY = -(1f - ve) * 76.dp.toPx(); alpha = c1(ve * 1.4f - .4f); sube((-30).dp) }) {
        // durante la intro el logo todavía está viajando hasta acá; el del panel puede tardar un instante: mientras, va el de la app
        val lm = Modifier.padding(start = PadX, top = 30.dp).height(19.dp).width(130.dp).graphicsLayer { alpha = if (Intro.done) 1f else 0f }
        val ctx = LocalContext.current; val propio = Store.siteLogo
        if (propio.isNotBlank()) AsyncImage(remember(propio) { ImageRequest.Builder(ctx).data(propio).placeholder(R.drawable.site_logo_w).error(R.drawable.site_logo_w).build() }, null, lm, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart)
        else androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.site_logo_w), null, lm, contentScale = ContentScale.Fit, alignment = Alignment.CenterStart)
        Spacer(
            Modifier.align(Alignment.TopCenter).padding(top = 20.5.dp).size(with(den) { xs.last().toDp() } + 6.dp, 38.dp).clip(CircleShape).drawBehind {
                val k = pasa.value
                for (i in 0 until FRANJAS) { val c = vidrio?.invoke(i)?.let { lerp(it, Humo, .4f) } ?: SinVidrio; puesto[i] = if (k >= 1f) c else lerp(antes[i], c, k) }
                drawRect(Brush.horizontalGradient(puesto.asList()))
                val alto = 32.dp.toPx(); val x = mx.value; val w = mw.value; val hayMarca = hay > .01f && x >= 0f
                translate(3.dp.toPx(), 3.dp.toPx()) {
                    if (hayMarca) drawRoundRect(lerp(Color.White.copy(alpha = .2f), Color.White, c1(ab)), Offset(x, 0f), Size(w, alto), CornerRadius(alto), alpha = hay)
                    // la letra se vuelve negra justo donde la tapa la marca, mientras pasa: el nombre nunca desaparece
                    val borde = if (hayMarca && ab > .01f) Path().apply { addRoundRect(RoundRect(x, 0f, x + w, alto, CornerRadius(alto))) } else null
                    letras.forEachIndexed { i, l ->
                        val o = Offset(xs[i] + 16.dp.toPx(), (alto - l.size.height) / 2f); val tapa = if (hayMarca) c1((minOf(x + w, xs[i + 1]) - maxOf(x, xs[i])) / (xs[i + 1] - xs[i])) else 0f
                        val fuera = { drawText(l, Color.White, o, if (i == aqui) 1f else mez(.84f, 1f, tapa)) }; val dentro = { drawText(l, lerp(Color.White, Color(0xFF0A0A0A), c1(ab * 5f - 2f)), o) }
                        if (borde == null || tapa <= 0f) fuera() else if (tapa >= .999f) dentro() else { clipPath(borde, ClipOp.Difference) { fuera() }; clipPath(borde) { dentro() } }
                    }
                }
            }.border(.75.dp, Color.White.copy(alpha = .16f), CircleShape)
        )
        val yo by animateFloatAsState(if (m.abierto && m.at == 6) 1f else 0f, Toque, label = "yo")
        Box(Modifier.align(Alignment.TopEnd).padding(end = PadX, top = 24.5.dp).graphicsLayer { val z = 1f + .16f * yo; scaleX = z; scaleY = z }.aro(15.dp) { maxOf(yo, if (aqui == 6 && !m.abierto) .5f else 0f) }) { ProfileAvatar(Store.profile, 30.dp) }
    }
}

/* ---------------- vidrio ---------------- */

/** Dónde va una foto encuadrada desde el panel dentro de un cuadro de w×h: x, y, ancho y alto. Igual que en la web. */
internal fun encuadre(m: Marco, w: Float, h: Float): FloatArray { val bw = maxOf(w, h * m.ar) * m.z; val bh = bw / m.ar; return floatArrayOf((w - bw) * m.x / 100f, (h - bh) * m.y / 100f, bw, bh) }

private val vidrios = HashMap<String, List<Color>>()

/** Los colores de la foto que quedan detrás del menú, de izquierda a derecha, con la foto puesta como en el banner. */
private fun franjas(b: Bitmap, m: Marco?): List<Color> {
    val r = encuadre(m ?: Marco(50f, 0f, 1f, b.width / b.height.toFloat()), 960f, 540f); val k = b.width / r[2]; val paso = 480f / FRANJAS
    val y0 = ((2f - r[1]) * k).toInt().coerceIn(0, b.height - 1); val y1 = ((78f - r[1]) * k).toInt().coerceIn(y0 + 1, b.height); val fila = IntArray(b.width)
    var l = List(FRANJAS) { i ->
        val x0 = ((240f + i * paso - r[0]) * k).toInt().coerceIn(0, b.width - 1); val x1 = ((240f + (i + 1) * paso - r[0]) * k).toInt().coerceIn(x0 + 1, b.width)
        val s = FloatArray(3); var n = 0
        for (y in y0 until y1 step 2) { b.getPixels(fila, 0, b.width, 0, y, b.width, 1); for (x in x0 until x1 step 2) { val p = fila[x]; s[0] += ((p shr 16) and 255) / 255f; s[1] += ((p shr 8) and 255) / 255f; s[2] += (p and 255) / 255f; n++ } }
        FloatArray(3) { s[it] / n }
    }
    // parejo, como un vidrio esmerilado: cada color se mezcla con los de al lado
    repeat(3) { l = l.mapIndexed { i, c -> val a = l[maxOf(i - 1, 0)]; val d = l[minOf(i + 1, FRANJAS - 1)]; FloatArray(3) { (a[it] + 2 * c[it] + d[it]) / 4 } } }
    return l.map { c -> val g = c[0] * .3f + c[1] * .59f + c[2] * .11f; Color(c1(mez(g, c[0], 1.35f)), c1(mez(g, c[1], 1.35f)), c1(mez(g, c[2], 1.35f))) }
}

@Composable
internal fun rememberVidrio(url: String, m: Marco?): List<Color>? {
    val ctx = LocalContext.current; val de = "$url|$m"
    var v by remember(de) { mutableStateOf(vidrios[de] ?: Fotos.lee("v", de)?.split(' ')?.map { Color(it.toLong(16)) }?.also { vidrios[de] = it }) }
    LaunchedEffect(de) {
        if (v != null || url.isBlank()) return@LaunchedEffect
        val b = Fotos.chica(ctx, url) ?: return@LaunchedEffect
        val l = withContext(Dispatchers.Default) { franjas(b, m) }
        vidrios[de] = l; Fotos.anota("v", de, l.joinToString(" ") { "%08x".format(it.toArgb()) }); v = l
    }
    return v
}

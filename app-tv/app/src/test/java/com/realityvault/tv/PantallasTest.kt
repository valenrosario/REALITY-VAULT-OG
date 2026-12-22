package com.realityvault.tv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import coil.Coil
import coil.ImageLoader
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.*
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/**
 * Dibuja las pantallas de la tele en la compu, manejándolas con las teclas del control, y guarda un PNG de cada paso.
 * Uso: RV_FOTOS=/carpeta/con/fotos RV_SALIDA=/tmp/tele gradle :app:testDebugUnitTest
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-w960dp-h540dp-land-television-xhdpi")
class PantallasTest {
    // modo control remoto, antes de abrir la app (en modo táctil nada toma el foco)
    @get:Rule(order = 0) val control = object : org.junit.rules.ExternalResource() {
        override fun before() { androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false) }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()
    private val fotos = System.getProperty("rv.fotos").orEmpty()
    private val out = File(System.getProperty("rv.salida").orEmpty().ifBlank { "build/pantallas" }).apply { mkdirs() }
    private lateinit var nav: Nav
    private var n = 0
    private var video by mutableStateOf(false)
    private var ff: java.io.OutputStream? = null
    private var buf: Bitmap? = null

    /** Avanza el reloj cuadro a cuadro y manda cada cuadro a ffmpeg (30 por segundo). */
    private fun roll(ms: Int) {
        repeat(ms * 30 / 1000) {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofNanos(33_333_333)); rule.mainClock.advanceTimeBy(33); 
            rule.runOnUiThread {
                val v = rule.activity.window.decorView; val b = buf ?: Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).also { buf = it }
                val c = Canvas(b); c.scale(1280f / v.width, 720f / v.height); c.drawColor(android.graphics.Color.BLACK); v.draw(c)
                b.compress(Bitmap.CompressFormat.JPEG, 94, ff!!)
            }
        }
    }
    private fun press(k: Char, ms: Int = 620) {
        rule.runOnUiThread { rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, codes[k]!!)); rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, codes[k]!!)) }
        roll(ms)
    }
    private fun grabar(name: String, f: () -> Unit) {
        video = true
        val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "image2pipe", "-framerate", "30", "-c:v", "mjpeg", "-i", "-", "-c:v", "libx264", "-crf", "18", "-preset", "veryfast", "-pix_fmt", "yuv420p", "$out/$name.mp4").redirectErrorStream(true).start()
        ff = java.io.BufferedOutputStream(p.outputStream, 1 shl 20); f(); ff!!.close(); println(p.inputStream.bufferedReader().readText()); p.waitFor()
    }
    @Test fun video1() = grabar("inicio") {
        Assume.assumeTrue(real)
        roll(1500); press('R', 1300); press('R', 1300); press('R', 420); press('R', 420); press('R', 1300)
        press('D', 1300); press('R', 1100); press('D', 1100); press('R', 500); press('R', 1100); press('D', 1000)
        press('U', 500); press('U', 500); press('U', 900); repeat(5) { press('L', 200) }; roll(500); press('L', 1100); press('D', 800); press('D', 900); press('O', 1700)
    }
    @Test fun video2() = grabar("ficha") {
        Assume.assumeTrue(real)
        val k = slides().map { it.t.title }.distinct().indexOf("The Simple Life")
        roll(500); repeat(k) { press('R', if (it == k - 1) 1300 else 230) }; press('O', 200); roll(2200); press('R', 500); press('R', 500); press('L', 400); press('L', 600); press('D', 1500); press('R', 450); press('R', 450); press('R', 1300); press('D', 1300); press('R', 1100); press('U', 700); press('U', 900); press('O', 2600)
        press('R', 260); press('R', 260); press('R', 900); press('O', 2300); press('O', 900); press('D', 900); press('R', 500); press('D', 900); press('R', 500); press('R', 1200); press('B', 1200)
    }
    private fun f(k: String) = if (k.isBlank()) "" else "file://$fotos/$k.jpg"

    private fun title(id: String, name: String, serie: Boolean, year: String, seasons: Int, bg: String, genres: List<String>, thumb: String = bg, soon: String = "", desc: String) = parseTitle(JSONObject().apply {
        put("id", id); put("type", if (serie) "serie" else "pelicula"); put("title", name); put("year", year); put("description", desc)
        put("rating", "13+"); put("genres", JSONArray(genres)); put("poster", f(if (bg == "sl") "slp" else bg)); put("backdrop", f(bg)); put("thumbWide", f(thumb)); put("featured", true)
        put("url", if (serie) "" else "https://x.com/$id.mp4"); put("duration", if (serie) "" else "1 h 52 min"); put("createdAt", year.toLong())
        if (soon.isNotBlank()) { put("availability", "proximamente"); put("releaseDate", soon) }
        put("trailer", "https://x.com/t.mp4")
        put("cast", JSONArray(listOf("Paris Hilton", "Nicole Richie", "Kathy Hilton").map { JSONObject().put("name", it).put("role", "Ella misma") }))
        put("formats", JSONObject().put("uhd4k", true).put("atmos", true))
        if (serie) put("seasons", JSONArray((1..seasons).map { s -> JSONObject().put("number", s).put("episodes", JSONArray((1..8).map { e ->
            JSONObject().put("number", e).put("title", if (e % 4 == 0) "" else "Capítulo $s-$e").put("duration", "${20 + e} min").put("description", "Lo que pasa en este capítulo contado en una o dos líneas, para ver cómo queda cuando el texto es más largo que el renglón y sigue abajo.")
                .put("url", if (e == 7) "" else "https://x.com/$id-$s-$e.mp4").put("thumb", f("e${(e + s) % 6 + 1}")).put("subs", "https://x.com/a.vtt")
        })).put("extras", if (s == 1) JSONArray((1..3).map { JSONObject().put("title", "Extra $it").put("duration", "4 min").put("url", "https://x.com/x$it.mp4").put("thumb", f("e$it")) }) else JSONArray()) }))
    })

    /** RV_FOTOS puede ser una carpeta con un catalog.json de verdad (el mismo que guarda la app); si no está, se usan títulos de prueba. */
    private val real get() = File(fotos, "catalog.json").exists()
    private fun id(t: String) = Store.titles.first { it.title.equals(t, true) }.id

    @Before fun datos() {
        Assume.assumeTrue("falta RV_FOTOS", fotos.isNotBlank())
        if (real) File(fotos, "catalog.json").copyTo(File(rule.activity.filesDir, "catalog.json"), true)
        val ctx = rule.activity
        Coil.setImageLoader(ImageLoader.Builder(ctx).allowHardware(false).interceptorDispatcher(Dispatchers.Main.immediate).fetcherDispatcher(Dispatchers.Unconfined).decoderDispatcher(Dispatchers.Unconfined).eventListener(object : coil.EventListener { override fun onError(request: coil.request.ImageRequest, result: coil.request.ErrorResult) { println("IMG ERROR ${request.data} ${result.throwable}") } }).build())
        Store.init(ctx)
        I18n.en = false
        Store.session = Session("a", "b", "u", "a@a.com", Long.MAX_VALUE)
        Store.profile = Profile("main", "Valen", "", emptyList()); Store.profiles = listOf(Store.profile!!)
        if (real) {
            Store.closed = false
            val p = Store.published()
            Store.top10 = p.shuffled(kotlin.random.Random(4)).take(10).map { it.id }
            Store.myList = p.shuffled(kotlin.random.Random(9)).take(6).map { it.id }
            Store.progress = listOf(id("The Simple Life")).map { Progress(it, 1, 3, listOf("1-1", "1-2"), "", mapOf("1-3" to (600L to 1330L))) } + p.filter { !it.isSerie }.shuffled(kotlin.random.Random(2)).take(5).map { Progress(it.id, null, null, emptyList(), "", mapOf("m" to (1500L to 5000L))) }
        } else prueba()
        Store.loaded = true; Store.askProfile = false
        nav = Nav(); nav.section(Screen.Home)
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme()) { if (video && nav.top is Screen.Player) DemoPlayer(nav.top as Screen.Player, nav) else App(nav) {} } }
        tick(1200)
    }

    private fun prueba() {
        val g1 = listOf("Reality", "Comedia"); val g2 = listOf("Música")
        Store.titles = listOf(
            title("sl", "The Simple Life", true, "2003", 5, "sl", g1, desc = "Paris Hilton y Nicole Richie dejan Beverly Hills para vivir con una familia de granjeros en Arkansas, sin plata ni tarjetas."),
            title("lux", "LUX Tour 2026", false, "2026", 0, "lux", g2, soon = "25 de diciembre", desc = "La película del concierto de Rosalía grabado en Miami, donde lleva al escenario el universo de LUX en un espectáculo que fusiona ballet, ópera, pop y música electrónica."),
            title("pil", "Paris in Love", true, "2021", 2, "pil", g1, desc = "Los preparativos del casamiento."),
            title("cwp", "Cooking with Paris", true, "2021", 1, "cwp", listOf("Cocina", "Reality"), thumb = "", desc = "Paris cocina con invitados."),
            title("how", "House of Wax", false, "2005", 0, "how", listOf("Terror"), desc = "Un pueblo con un museo de cera."),
            title("vma", "2021 MTV Video Music Awards", false, "2021", 0, "vma", g2, desc = "La ceremonia completa."),
            title("jb", "Jingle Ball", false, "2026", 0, "jb", g2, desc = "El show de fin de año."),
            title("lb", "Laguna Beach", true, "2004", 3, "lb", g1, desc = "El último año de secundaria."),
            title("th", "The Hills", true, "2006", 6, "th", g1, desc = "Lauren se muda a Los Ángeles."),
        )
        Store.top10 = listOf("sl", "pil", "lux", "jb", "how", "th", "vma", "lb", "cwp", "xx")
        Store.myList = listOf("th", "how")
        Store.progress = listOf(
            Progress("sl", 1, 3, listOf("1-1", "1-2"), "", mapOf("1-3" to (600L to 1330L))),
            Progress("pil", 1, 2, listOf("1-1"), "", mapOf("1-2" to (300L to 1330L))),
            Progress("jb", null, null, emptyList(), "", mapOf("m" to (3000L to 5000L))),
            Progress("cwp", 1, 1, emptyList(), "", mapOf("1-1" to (900L to 1330L))),
        )
        Store.colls = listOf(Coll("c1", "MTV", "", "", listOf("vma", "th", "lb")), Coll("c2", "Paris Hilton", "Todo Paris", "", listOf("sl", "pil", "cwp", "how"), color = "#d33e65"), Coll("c3", "Navidad", "", "", listOf("jb")), Coll("c4", "Conciertos", "Lo mejor en vivo", f("lux"), listOf("lux", "jb", "vma")),
            Coll("c5", "Realities de los 2000", "De borde a borde", "", listOf("sl", "th", "lb", "pil"), style = "full", color = "#1c5a33"))
        fun item(t: String, s: Int, e: Int, d: Int) = JSONObject().put("id", "$t$s$e").put("titleId", t).put("season", s).put("episode", e).put("dur", d).put("url", "https://x.com/$t$s$e.mp4")
        fun ch(id: String, name: String, num: Int, items: List<JSONObject>, gt: String = "") = JSONObject().put("id", id).put("name", name).put("number", num).put("epoch", System.currentTimeMillis() - 600_000).put("items", JSONArray(items)).put("guideTitle", gt)
        Store.live = parseLive(JSONObject().put("channels", JSONArray(listOf(
            ch("a", "The Simple Life", 1, (1..8).map { item("sl", 1, it, 1320) }), ch("b", "2021 MTV VMA", 2, listOf(item("vma", 0, 0, 8000))),
            ch("c", "Todo de Paris", 3, listOf(item("pil", 1, 1, 2600), item("cwp", 1, 1, 2700))), ch("d", "Música en vivo", 4, listOf(item("jb", 0, 0, 5000)), "Las mejores performances"), ch("e", "Realities", 5, listOf(item("th", 1, 1, 1500), item("lb", 1, 1, 1500)))))))
    }

    private fun tick(ms: Long) { repeat((ms / 100).toInt()) { org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(100)); rule.mainClock.advanceTimeBy(100) }; rule.waitForIdle() }
    private val codes = mapOf('L' to KeyEvent.KEYCODE_DPAD_LEFT, 'R' to KeyEvent.KEYCODE_DPAD_RIGHT, 'U' to KeyEvent.KEYCODE_DPAD_UP, 'D' to KeyEvent.KEYCODE_DPAD_DOWN, 'O' to KeyEvent.KEYCODE_DPAD_CENTER, 'B' to KeyEvent.KEYCODE_BACK)
    /** Aprieta las teclas y saca una foto. Con esperar = false no saca. */
    private fun go(keys: String, foto: String = "") {
        for (k in keys) {
            rule.runOnUiThread {
                rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, codes[k]!!)); rule.activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, codes[k]!!))
            }
            tick(420)
        }
        tick(600)
        if (foto.isNotBlank()) {
            val v = rule.activity.window.decorView
            val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            rule.runOnUiThread { v.draw(Canvas(b)) }
            File(out, "%02d_%s.png".format(++n, foto)).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        println("$keys $foto → ${nav.top} foco=${nav.memory.focus}")
    }

    @Test fun inicio() {
        go("", "inicio"); go("RR", "inicio-info"); go("D", "seguir"); go("RR", "seguir3"); go("D", "colecciones"); go("D", "top"); go("RR", "top3")
        go("D", "fila"); go("DDDDD", "mas-abajo"); go("B", "volver-arriba"); go("L", "menu"); go("R", "cierra-menu"); go("LD", "menu-baja"); go("O", "peliculas")
    }
    @Test fun catalogo() {
        go("LDDO", "series"); go("RD", "series2"); go("O", "ficha"); go("B", "vuelve"); go("LLL", "menu"); go("DO", "milista"); go("LUUUUO", "buscar"); go("DROR", "tecla"); go("RRRRRR", "resultado"); go("L", "vuelve-teclado")
    }
    @Test fun ficha() {
        go("DO"); nav.section(Screen.Home); go(""); nav.go(Screen.Detail("sl")); go("", "ficha"); go("D", "pestanas"); go("D", "episodios"); go("DD", "episodios3"); go("L", "temporadas"); go("DD", "temporada3"); go("R", "ep-t3"); go("DDDDDDDD", "ultimo")
        go("UUUUUUUU", "sube"); go("R", "extras"); go("DR", "extras2"); go("UR", "parecidos"); go("D", "parecidos2"); go("UR", "detalles"); go("D", "reparto"); go("O", "persona"); go("B", "vuelve-ficha"); go("B")
        nav.section(Screen.Home); go(""); nav.go(Screen.Detail("lux")); go("", "pelicula"); go("B")
        nav.go(Screen.Collection("c4")); go("", "coleccion"); go("B"); nav.go(Screen.Collection("c2")); go("", "coleccion2")
    }
    /** La señal en vivo no se puede dibujar acá: se saca la foto antes de que arranque. */
    @Test fun envivo() { go("LDDDDO", "envivo") }
    @Test fun video() { nav.go(Screen.Player(Store.titles.first { it.isSerie }.id, "https://x.com/sl-1-3.mp4", 1, 3)); go("D", "video"); go("R", "botones"); go("RR", "botones2") }
    @Test fun recorrido() {
        Assume.assumeTrue(real)
        go("R", "r-inicio"); tick(9200); go("D", "r-seguir"); go("D", "r-colecciones"); go("D", "r-top"); go("DD", "r-abajo"); go("DD", "r-abajo2"); go("DDD", "r-abajo3")
        nav.section(Screen.Movies); tick(800); go("D", "r-peliculas"); go("DDD", "r-peliculas2")
        nav.section(Screen.Search); tick(800); go("R", "r-buscar")
        for (t in listOf("The Simple Life", "The Osbournes", "LUX Tour 2026")) Store.titles.firstOrNull { it.title.contains(t, true) }?.let { x -> nav.go(Screen.Detail(x.id)); tick(800); go("", "r-ficha-" + x.id.take(8)); go("DD", "r-ficha2-" + x.id.take(8)) }
    }
}

/** El reproductor sin video de verdad (acá no se puede decodificar): cuadros de /tmp/vf detrás de los controles reales. */
@androidx.compose.runtime.Composable
private fun DemoPlayer(s: Screen.Player, nav: Nav) {
    val t = Store.byId(s.titleId)!!; val se = t.seasons.firstOrNull { it.number == s.season }; val ep = se?.episodes?.firstOrNull { it.number == s.episode }
    var pos by remember { mutableLongStateOf(612_000L) }; val dur = 1_330_000L
    var paused by remember { mutableStateOf(false) }; var bar by remember { mutableStateOf(true) }; var tray by remember { mutableIntStateOf(-1) }
    var opt by remember { mutableIntStateOf(0) }; var ec by remember { mutableIntStateOf((s.episode ?: 1) - 1) }; var jump by remember { mutableIntStateOf(0) }; var touch by remember { mutableIntStateOf(0) }
    var frame by remember { mutableIntStateOf(1) }
    LaunchedEffect(paused) { var last = withFrameMillis { it }; while (!paused) withFrameMillis { pos += it - last; last = it; frame++ } }
    LaunchedEffect(touch) { delay(700); jump = 0; delay(2200); if (!paused && tray < 0) bar = false }
    val req = remember { FocusRequester() }; AutoFocus(req)
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().onKeyEvent { e ->
        if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
        touch++; bar = true
        when (e.key) {
            Key.DirectionRight -> if (tray == 1) ec++ else if (tray == 0) opt++ else { jump += 10; pos += 10_000 }
            Key.DirectionLeft -> if (tray == 1) ec-- else if (tray == 0) opt-- else { jump -= 10; pos -= 10_000 }
            Key.DirectionDown -> tray = (tray + 1).coerceAtMost(1)
            Key.DirectionUp -> tray = (tray - 1).coerceAtLeast(-1)
            Key.DirectionCenter -> if (tray < 0) paused = !paused
            Key.Back -> if (tray >= 0) tray = -1 else return@onKeyEvent false
            else -> return@onKeyEvent false
        }
        true
    }) {
        val n = File("/tmp/vf").list()?.size ?: 1
        val bmp = remember(frame) { android.graphics.BitmapFactory.decodeFile("/tmp/vf/%04d.jpg".format((frame - 1) % n + 1)) }
        if (bmp != null) androidx.compose.foundation.Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        androidx.compose.foundation.layout.Box(Modifier.size(1.dp).focusRequester(req).focusable())
        val sh = remember { Shelf("e", se?.name?.ifBlank { null } ?: "Temporada ${s.season}", Kind.WIDE, se!!.episodes.map { Shot("${it.number}", it.thumb.ifBlank { t.wide }, t, badge = if (it.number == s.episode) "Estás viendo" else "Episodio ${it.number}") }) }
        PlayerChrome(t, "T${s.season}:E${s.episode}. ${ep?.title}", pos, dur, paused, bar, tray, listOf("Subtítulos: Español", "Audio", "Desde el principio", "Siguiente episodio"), opt, sh, ec, jump, ep?.description.orEmpty())
    }
}

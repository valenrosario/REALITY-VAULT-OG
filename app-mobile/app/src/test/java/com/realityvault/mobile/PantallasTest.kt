package com.realityvault.mobile

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.asImageBitmap
import coil.Coil
import coil.ImageLoader
import com.realityvault.tv.*
import kotlinx.coroutines.Dispatchers
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.random.Random

/** Dibuja la app del celular en la compu, manejada con un dedo de mentira, y guarda un video. Uso: RV_FOTOS=… RV_SALIDA=… */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "es-w412dp-h892dp-port-xhdpi", application = android.app.Application::class)
class PantallasTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val fotos = System.getProperty("rv.fotos").orEmpty()
    private val out = File(System.getProperty("rv.salida").orEmpty().ifBlank { "build/pantallas" }).apply { mkdirs() }
    private val nav = Nav()
    private var ff: java.io.OutputStream? = null
    private var buf: Bitmap? = null
    private var dedo: Pair<Float, Float>? = null; private var fx = 0f; private var fy = 0f; private var fa = 0f

    private fun cuadro() {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofNanos(33_333_333)); rule.mainClock.advanceTimeBy(33)
        rule.runOnUiThread {
            val v = rule.activity.window.decorView; val b = buf ?: Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { buf = it }
            val c = Canvas(b); c.drawColor(android.graphics.Color.BLACK); v.draw(c)
            dedo?.let { fx = it.first; fy = it.second }; fa = if (dedo != null) 1f else (fa - .2f).coerceAtLeast(0f)
            if (fa > 0f) { c.drawCircle(fx, fy, 38f, Paint(1).apply { color = android.graphics.Color.WHITE; alpha = (105 * fa).toInt() }); c.drawCircle(fx, fy, 38f, Paint(1).apply { style = Paint.Style.STROKE; strokeWidth = 3f; color = android.graphics.Color.BLACK; alpha = (70 * fa).toInt() }) }
            b.compress(Bitmap.CompressFormat.JPEG, 93, ff!!)
        }
    }
    /** El vidrio: toma lo que ya está dibujado abajo, lo desenfoca y le pasa el mismo shader que usa la app. */
    private fun vidrio(c: Canvas, u: Map<String, FloatArray>, p: androidx.compose.ui.geometry.Offset, s: androidx.compose.ui.geometry.Size, blur: Float) {
        val b = buf!!; val w = s.width.toInt(); val h = s.height.toInt(); val x = p.x.toInt(); val y = p.y.toInt()
        val a = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Canvas(a).drawBitmap(b, -x.toFloat(), -y.toFloat(), null)
        var src = IntArray(w * h); a.getPixels(src, 0, w, 0, 0, w, h); repeat(3) { src = Vidrio.caja(src, w, h, (blur * .85f).toInt().coerceAtLeast(1)) }
        val o = IntArray(w * h); Vidrio.pintar(src, o, w, h, u)
        val r = Bitmap.createBitmap(o, w, h, Bitmap.Config.ARGB_8888)
        c.save(); val m = android.graphics.Matrix(); @Suppress("DEPRECATION") c.getMatrix(m); val inv = android.graphics.Matrix(); m.invert(inv); c.concat(inv); c.drawBitmap(r, x.toFloat(), y.toFloat(), null); c.restore()
    }
    private fun foto2(n: String) { foto(n); pasar(300); foto(n) }
    private fun foto(n: String) { val b = Bitmap.createBitmap(824, 1784, Bitmap.Config.ARGB_8888); buf = b; rule.runOnUiThread { rule.activity.window.decorView.draw(Canvas(b)) }; File(out, "$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 90, it) } }
    private fun pasar(ms: Int) = repeat(ms / 33) { org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(33)); rule.mainClock.advanceTimeBy(33) }
    private fun abrir(intro: Boolean = false) {
        rule.mainClock.autoAdvance = false; Intro.open = if (intro) 0f else 1f; Intro.done = !intro
        if (intro) { nav.stack.clear(); nav.stack.add(Screen.Splash) }
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme()) { App(nav) {} } }
    }
    private val sl get() = Store.published().first { it.title == "The Simple Life" }
    @Test fun fotos() {
        abrir(); pasar(1500); foto("1-inicio")
        fun ver(s: Screen, n: String) { rule.runOnUiThread { nav.section(s) }; pasar(900); buf = null; foto(n); pasar(300); foto(n) }
        ver(Screen.Search, "2-buscar"); ver(Screen.Live, "3-vivo"); ver(Screen.Mine, "4-vault"); ver(Screen.Detail(sl.id), "5-ficha"); ver(Screen.Series, "6-series"); ver(Screen.Genre("Reality"), "7-genero")
        Store.colls.firstOrNull()?.let { ver(Screen.Collection(it.id), "8-coleccion") }; ver(Screen.Person("Paris Hilton"), "9-persona"); ver(Screen.Account, "a-cuenta"); ver(Screen.Notifications, "b-avisos")
    }
    @Config(sdk = [34], qualifiers = "es-w892dp-h412dp-land-xhdpi", application = android.app.Application::class)
    @Test fun repro() {
        videoDemo = { ms -> androidx.compose.foundation.Image(androidx.compose.runtime.remember(ms / 66) { android.graphics.BitmapFactory.decodeFile("/tmp/vf/%04d.jpg".format(1 + (ms / 66 % 420).toInt())) }.asImageBitmap(), null, androidx.compose.ui.Modifier.fillMaxSize()) }
        val s = sl.seasons[0]; val e = s.episodes[2]
        nav.go(Screen.Player(sl.id, e.url, 1, e.number)); abrir()
        grabar("repro") {
            roll(1700); toque(446, 206, 700); toque(446, 206, 700)
            toque(270, 382, 1000); swipe(700, 330, 420, 332, 230, 900); toque(446, 60, 700); toque(440, 382, 1200); toque(850, 36, 700)
        }
        videoDemo = null
    }
    /** Que el shader compile (acá el dialecto es más viejo: sample() en vez de eval()). */
    @Test fun shader() { android.graphics.RuntimeShader(GLASS_SRC.replace("content.eval(", "sample(content, ")) }
    /** El vidrio sobre fondos distintos, quieto, apretado y a mitad de camino. */
    @Test fun barra() {
        abrir(); pasar(1500); foto("b1"); t0 = SystemClock.uptimeMillis(); ev(MotionEvent.ACTION_DOWN, 160f, 1640f); pasar(400); foto("b2")
        for (i in 1..12) { ev(MotionEvent.ACTION_MOVE, 160f + i * 24, 1640f); pasar(33) }; foto("b3"); pasar(500); foto("b4"); ev(MotionEvent.ACTION_UP, 448f, 1640f); pasar(1500); foto("b5")
    }
    @Test fun video() {
        abrir(true)
        grabar("celu") {
            roll(3100); swipe(330, 330, 80, 332, 230, 1200)
            swipe(210, 600, 212, 230, 300, 800); swipe(210, 600, 212, 200, 280, 900); swipe(210, 600, 212, 220, 280, 900); repeat(3) { swipe(210, 240, 212, 760, 150, 260) }; roll(700)
            toque(206, 300, 1500); swipe(210, 640, 212, 260, 330, 900); swipe(210, 640, 212, 300, 330, 900); swipe(210, 300, 212, 560, 260, 700); roll(300)
            rule.runOnUiThread { nav.back() }; roll(900)
            // la barra, arrastrando la lente de punta a punta
            t0 = SystemClock.uptimeMillis(); fun p(x: Float) { dedo = x to 1650f }
            p(160f); ev(MotionEvent.ACTION_DOWN, 160f, 1650f); roll(300)
            for (i in 1..34) { val x = 160f + 500f * (1 - kotlin.math.cos(i / 34f * Math.PI).toFloat()) / 2; p(x); ev(MotionEvent.ACTION_MOVE, x, 1650f); cuadro() }
            roll(250); for (i in 1..22) { val x = 660f - 170f * (1 - kotlin.math.cos(i / 22f * Math.PI).toFloat()) / 2; p(x); ev(MotionEvent.ACTION_MOVE, x, 1650f); cuadro() }
            ev(MotionEvent.ACTION_UP, 490f, 1650f); dedo = null; roll(1500); swipe(210, 640, 212, 330, 300, 1000)
            toque(164, 822, 1400); swipe(210, 640, 212, 330, 300, 700); swipe(210, 300, 212, 640, 200, 500); escribir("paris")
            swipe(210, 330, 212, 500, 150, 300); toque(332, 822, 1600)
        }
    }
    /** Las filas arrancan en el primero aunque el catálogo llegue después (antes quedaban corridas). */
    @Test fun filas() {
        val todo = Store.titles; Store.titles = todo.sortedByDescending { it.createdAt }.drop(5); val prog = Store.progress; Store.progress = prog.drop(1)
        abrir(); pasar(900); val l = nav.memory.list("home"); val claves = homeRows().map { it.key }
        fun recorrer() { for (i in 0..l.layoutInfo.totalItemsCount) { rule.runOnUiThread { l.requestScrollToItem(i) }; pasar(100) } }
        recorrer(); rule.runOnUiThread { Store.titles = todo; Store.progress = prog }; pasar(400); recorrer()
        val mal = claves.filter { nav.memory.list("row-$it").let { s -> s.firstVisibleItemIndex != 0 || s.firstVisibleItemScrollOffset != 0 } }
        println("FILAS ${claves.size} corridas=$mal"); check(mal.isEmpty())
        rule.runOnUiThread { l.requestScrollToItem(2) }; pasar(600); foto("filas")
    }
    @Test fun ficha() {
        abrir(); pasar(900); Store.profiles = Store.profiles + Profile("p2", "Paris", "https://reality-vault.vercel.app/avatars/a1.jpg", emptyList()); rule.runOnUiThread { nav.section(Screen.Mine) }; pasar(1200); foto2("c-vault")
        rule.runOnUiThread { PfUi.open = "edit" }; pasar(900); foto2("c-perfil"); rule.runOnUiThread { PfUi.open = "" }; pasar(300)
        rule.runOnUiThread { nav.go(Screen.Detail(sl.id)) }; pasar(1200); foto("c-x"); pasar(300); rule.runOnUiThread { nav.memory.list("detail-${sl.id}").requestScrollToItem(0, 420) }; pasar(400); foto2("c-ficha")
    }
    /** Necesita internet: busca y trae fichas de verdad, sin guardar nada. */
    @Test fun importar() = kotlinx.coroutines.runBlocking {
        for ((f, q, serie) in listOf(Triple("tmdb", "Kendra", true), Triple("apple", "Kendra on Top", true), Triple("tmdb", "House of Wax", false), Triple("apple", "House of Wax", false))) {
            val r = Importador.buscar(f, q, serie); val x = Importador.ficha(f, r.first().id, serie); val o = AdminData.blankTitle(if (serie) "serie" else "pelicula")
            val e = Importador.sugerida(o, x); val mal = Importador.importar(o, x, e) {}
            println("IMP $f ${r.size} | ${x.fotos.mapValues { it.value.size }} | temps ${x.temps.map { it.n to it.cuantos }} | mal=$mal")
            val ss = o.getJSONArray("seasons"); val e1 = if (ss.length() > 0) ss.getJSONObject(0).getJSONArray("episodes").optJSONObject(0) else null
            println("IMP   " + org.json.JSONObject(o.toString()).apply { remove("seasons"); put("cast", o.getJSONArray("cast").length()) }); println("IMP   temporadas=${ss.length()} primero=$e1")
        }
    }
    @Test fun panel() {
        abrir(); pasar(900)
        fun pon(k: String) { val f = AdminData::class.java.getDeclaredField(k + "\$delegate"); f.isAccessible = true; @Suppress("UNCHECKED_CAST") (f.get(null) as androidx.compose.runtime.MutableState<Boolean>).value = true }
        Thread.sleep(3000); pasar(300); rule.runOnUiThread { pon("isAdmin"); pon("loaded"); nav.go(Screen.Admin("titulo", "new-serie")) }; pasar(900); foto2("i1")
        toque2(280, 200); foto2("i1b")
    }
    private fun toque2(x: Int, y: Int) { t0 = SystemClock.uptimeMillis(); ev(MotionEvent.ACTION_DOWN, x * 2f, y * 2f); pasar(100); ev(MotionEvent.ACTION_UP, x * 2f, y * 2f); pasar(900) }
    /** El importador, con resultados de verdad. */
    @Test fun importador() {
        rule.mainClock.autoAdvance = false; val d = Doc(AdminData.blankTitle("serie").put("title", "Kendra"))
        rule.setContent { MaterialTheme(colorScheme = darkColorScheme()) { ImportarScreen(d, "tmdb", nav) {} } }
        fun esperar(s: Int) = repeat(s * 4) { pasar(150); Thread.sleep(250); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
        esperar(6); foto("i2"); esperar(1); toque2(75, 330); esperar(8); foto("i3"); t0 = SystemClock.uptimeMillis(); ev(MotionEvent.ACTION_DOWN, 420f, 1400f); for (i in 1..20) { ev(MotionEvent.ACTION_MOVE, 420f, 1400f - i * 60); pasar(33) }; pasar(200); ev(MotionEvent.ACTION_UP, 420f, 200f); pasar(1500); esperar(2); foto("i4")
    }
    private fun roll(ms: Int) = repeat(ms * 30 / 1000) { cuadro() }
    private var t0 = 0L
    private fun ev(a: Int, x: Float, y: Float) = rule.runOnUiThread { val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), a, x, y, 0); rule.activity.dispatchTouchEvent(e); e.recycle() }
    /** Medidas en dp. */
    private fun swipe(x0: Int, y0: Int, x1: Int, y1: Int, ms: Int = 230, luego: Int = 900) {
        t0 = SystemClock.uptimeMillis(); val n = ms * 30 / 1000; dedo = x0 * 2f to y0 * 2f; ev(MotionEvent.ACTION_DOWN, x0 * 2f, y0 * 2f); cuadro()
        for (i in 1..n) { val k = (i.toFloat() / n).let { it * it * (3 - 2 * it) * .6f + it * .4f }; val x = (x0 + (x1 - x0) * k) * 2; val y = (y0 + (y1 - y0) * k) * 2; dedo = x to y; ev(MotionEvent.ACTION_MOVE, x, y); cuadro() }
        ev(MotionEvent.ACTION_UP, x1 * 2f, y1 * 2f); dedo = null; roll(luego)
    }
    private fun toque(x: Int, y: Int, luego: Int = 1200) { t0 = SystemClock.uptimeMillis(); dedo = x * 2f to y * 2f; ev(MotionEvent.ACTION_DOWN, x * 2f, y * 2f); roll(100); ev(MotionEvent.ACTION_UP, x * 2f, y * 2f); dedo = null; roll(luego) }
    private fun escribir(s: String) { for (c in s) { rule.onNode(hasSetTextAction()).performTextInput(c.toString()); roll(170) }; roll(900) }
    private fun grabar(name: String, f: () -> Unit) {
        rule.mainClock.autoAdvance = false
        val p = ProcessBuilder("ffmpeg", "-v", "error", "-y", "-f", "image2pipe", "-framerate", "30", "-c:v", "mjpeg", "-i", "-", "-c:v", "libx264", "-crf", "19", "-preset", "veryfast", "-pix_fmt", "yuv420p", "$out/$name.mp4").redirectErrorStream(true).start()
        ff = java.io.BufferedOutputStream(p.outputStream, 1 shl 20); f(); ff!!.close(); println(p.inputStream.bufferedReader().readText()); p.waitFor()
    }

    @Before fun datos() {
        Assume.assumeTrue("falta RV_FOTOS", File(fotos, "catalog.json").exists())
        // sin internet: los banners con foto de afuera usan la foto de fondo del título
        val j = org.json.JSONObject(File(fotos, "catalog.json").readText()); val bs = j.getJSONArray("banners")
        for (i in 0 until bs.length()) { val b = bs.getJSONObject(i).let { it.optJSONObject("data") ?: it }; for (k in listOf("image", "imageMobile")) if (b.optString(k).startsWith("http")) b.put(k, "") }
        File(rule.activity.filesDir, "catalog.json").writeText(j.toString())
        glassTest = ::vidrio
        val ctx = rule.activity
        Coil.setImageLoader(ImageLoader.Builder(ctx).allowHardware(false).interceptorDispatcher(Dispatchers.Main.immediate).fetcherDispatcher(Dispatchers.Unconfined).decoderDispatcher(Dispatchers.Unconfined).build())
        Store.init(ctx); I18n.en = false; Updater.init(ctx); Notifs.init(ctx)
        Store.session = Session("a", "b", "u", "a@a.com", Long.MAX_VALUE); Store.profile = Profile("main", "Valen", "", emptyList()); Store.profiles = listOf(Store.profile!!)
        // las miniaturas de afuera no se pueden bajar acá: se usa la foto del programa
        Store.live?.channels?.let { l -> Store.live = Store.live!!.copy(channels = l.map { if (it.guideImage.startsWith("http")) it.copy(guideImage = Store.byId(it.items.first().titleId)?.wide.orEmpty()) else it }) }
        Store.closed = false; val p = Store.published(); val sl = p.first { it.title == "The Simple Life" }.id
        Store.top10 = p.filter { !it.isSoon }.shuffled(Random(4)).take(10).map { it.id }; Store.myList = p.shuffled(Random(9)).take(6).map { it.id }
        Store.progress = listOf(Progress(sl, 1, 3, listOf("1-1", "1-2"), "", mapOf("1-3" to (600L to 1330L)))) + p.filter { !it.isSerie && !it.isSoon }.shuffled(Random(2)).take(5).map { Progress(it.id, null, null, emptyList(), "", mapOf("m" to (1500L to 5000L))) }
        (1L..900L).firstOrNull { Store.bannerSeed = it; slides().mapNotNull { x -> x.t }.let { l -> l.getOrNull(1)?.id == sl && !l[0].isSoon && l.getOrNull(2)?.isSoon == false } }
        Store.loaded = true; Store.askProfile = false; nav.section(Screen.Home)
    }
}

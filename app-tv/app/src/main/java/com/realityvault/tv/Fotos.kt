package com.realityvault.tv

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import coil.decode.DataSource
import coil.imageLoader
import coil.intercept.Interceptor
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.request.ImageResult
import coil.request.SuccessResult
import coil.size.Dimension
import coil.size.Precision
import coil.size.Scale
import coil.transition.CrossfadeTransition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/* ======================================================================
   Las fotos. Cada una se pide del tamaño en que se va a ver y esa copia queda guardada en la tele: la próxima vez
   aparece en el acto, sin bajarla ni achicarla de nuevo. Los colores que salen de cada foto también se guardan.
   ====================================================================== */

object Fotos {
    private var dir: File? = null
    private var colores: SharedPreferences? = null
    private val listas = ConcurrentHashMap.newKeySet<String>()
    private val enCola = ConcurrentHashMap.newKeySet<String>()
    /** Un solo hilo y con poca prioridad: guarda copias y adelanta fotos sin sacarle fuerza a la pantalla. */
    private val fondo = Executors.newSingleThreadExecutor { r -> Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "fotos") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + fondo)
    private const val TOPE = 300L * 1024 * 1024
    /** Se apaga solo en las pruebas. */
    var adelanto = true
    /** Cuándo se tocó el control por última vez. */
    @Volatile var tecla = 0L

    fun init(ctx: Context) {
        val d = File(ctx.cacheDir, "fotos"); d.mkdirs(); dir = d
        colores = ctx.getSharedPreferences("rv_colores", Context.MODE_PRIVATE)
        d.list()?.forEach { if (!it.endsWith(".tmp")) listas.add(it) }
        scope.launch { limpia(d) }
    }

    /** Si juntó demasiado, se van las más viejas. */
    private fun limpia(d: File) {
        val l = d.listFiles().orEmpty(); var total = l.sumOf { it.length() }
        if (total > TOPE) for (f in l.sortedBy { it.lastModified() }) { if (total < TOPE * 2 / 3) break; total -= f.length(); listas.remove(f.name); f.delete() }
        l.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
    }

    private fun huella(s: String): String { var h = -0x340d631b7bdddcdbL; for (c in s) { h = h xor c.code.toLong(); h *= 0x100000001b3L }; return java.lang.Long.toUnsignedString(h, 36) }
    /** Con qué nombre queda en la memoria una foto de ese tamaño: sirve para mostrar la chica mientras llega la grande. */
    fun clave(url: String, w: Int, h: Int, s: Scale = Scale.FILL) = "${imgUrl(url)}|${w}x$h" + if (s == Scale.FIT) "f" else ""

    private val vistas = ConcurrentHashMap<String, String>()
    /** La versión de esa foto que todavía está en la memoria (de un póster, de un banner), si hay alguna. */
    fun vista(ctx: Context, url: String): String? = vistas[imgUrl(url)]?.takeIf { ctx.imageLoader.memoryCache?.get(coil.memory.MemoryCache.Key(it)) != null }
    /** Deja lista a pantalla entera la foto de lo que está elegido: si entrás, ya está. */
    fun prepara(ctx: Context, url: String) { if (url.isNotBlank()) ctx.resources.displayMetrics.let { ctx.imageLoader.enqueue(ImageRequest.Builder(ctx).data(url).size(it.widthPixels, it.heightPixels).scale(Scale.FILL).precision(Precision.INEXACT).build()) } }

    private val Tmdb = Regex("^(https?://image\\.tmdb\\.org/t/p/)[^/]+/")
    /** TMDB entrega la misma foto en varios anchos: el más chico que alcanza. */
    internal fun medida(u: String, px: Int): String {
        val m = Tmdb.find(u) ?: return u
        val w = intArrayOf(185, 342, 500, 780, 1280, 1920).firstOrNull { it >= px * .94f } ?: 1920
        return m.groupValues[1] + "w$w/" + u.substring(m.range.last + 1)
    }

    /** Se pone delante de todas las fotos de la app: si la copia de ese tamaño ya está, va esa; si no, la pide justa y la guarda. */
    class Guardadas : Interceptor {
        override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
            val r = chain.request
            val u = (r.data as? String)?.takeIf { it.startsWith("http") || it.startsWith("file:") }?.let(::imgUrl) ?: return chain.proceed(r)
            val w = (chain.size.width as? Dimension.Pixels)?.px ?: 0; val h = (chain.size.height as? Dimension.Pixels)?.px ?: 0
            if (w <= 0 || h <= 0 || r.transformations.isNotEmpty()) return chain.proceed(if (w > 0) r.newBuilder().data(medida(u, w)).build() else r)
            val clave = clave(u, w, h, r.scale); val n = huella(clave); val d = dir
            fun pide(data: Any) = r.newBuilder().memoryCacheKey(clave).data(data)
            if (d != null && n in listas) {
                val x = chain.proceed(pide(File(d, n)).apply { if (r.transitionFactory is CrossfadeTransition.Factory) crossfade(120) }.build())
                if (x is SuccessResult) { if (w >= 400) vistas[u] = clave; return x }
                listas.remove(n); File(d, n).delete()   // se dañó: va de nuevo
            }
            val justa = medida(u, w)
            var x = chain.proceed(pide(justa).allowHardware(false).build())
            if (x !is SuccessResult && justa != u) x = chain.proceed(pide(u).allowHardware(false).build())
            if (x is SuccessResult && w >= 400) vistas[u] = clave
            if (x is SuccessResult && x.dataSource != DataSource.MEMORY_CACHE) (x.drawable as? BitmapDrawable)?.bitmap?.let { guarda(n, it) }
            return x
        }
    }

    private fun guarda(n: String, b: Bitmap) {
        val d = dir ?: return
        if (b.width.toLong() * b.height > 4_300_000L || !enCola.add(n)) return
        scope.launch {
            try {
                val t = File(d, "$n.tmp")
                t.outputStream().use { b.compress(if (b.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it) }
                if (t.renameTo(File(d, n))) listas.add(n)
            } catch (_: Exception) {} finally { enCola.remove(n) }
        }
    }

    /** Deja listas, de a una y con la tele quieta, las fotos que todavía no pasaron por la pantalla. */
    suspend fun adelanta(ctx: Context, l: List<Triple<String, Int, Int>>, espera: Long = 2500) {
        for ((url, w, h) in l) {
            if (url.isBlank() || huella(clave(url, w, h)) in listas) continue
            while (SystemClock.uptimeMillis() - tecla < espera) delay(400)
            ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(url).size(w, h).scale(Scale.FILL).precision(Precision.INEXACT).memoryCachePolicy(CachePolicy.DISABLED).fetcherDispatcher(fondo).decoderDispatcher(fondo).build())
        }
    }

    /* ---------------- lo que se saca de cada foto ---------------- */

    fun lee(que: String, de: String): String? = colores?.getString(que + huella(de), null)
    fun anota(que: String, de: String, v: String) { colores?.edit()?.putString(que + huella(de), v)?.apply() }
    /** La foto en chico y con los píxeles a mano. Es del mismo tamaño que la de los pósters abiertos: casi siempre ya está guardada. */
    suspend fun chica(ctx: Context, url: String): Bitmap? = runCatching {
        ctx.imageLoader.execute(ImageRequest.Builder(ctx).data(url).size(629, 354).scale(Scale.FILL).precision(Precision.INEXACT).allowHardware(false).build())
    }.getOrNull()?.let { (it.drawable as? BitmapDrawable)?.bitmap }
}

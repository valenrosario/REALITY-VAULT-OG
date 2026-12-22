package com.realityvault.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.realityvault.tv.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/* ======================================================================
   Importar fichas desde Apple TV o TMDB, igual que en el panel de la web.
   Las dos fuentes se convierten en la misma Ficha; el resto (elegir y volcar) es común.
   ====================================================================== */

class Hallado(val id: String, val titulo: String, val anio: String, val poster: String)
class Foto(val url: String, val mini: String)
class Persona(val nombre: String, val rol: String, val foto: String)
class Cap(val n: Int, val titulo: String, val texto: String, val tituloEn: String, val textoEn: String, val dura: String, val foto: String)
/** caps = null: todavía no se bajaron (TMDB los da de a una temporada). */
class Temp(val n: Int, val cuantos: Int, val nombre: String, val caps: List<Cap>?)
class Ficha(
    val tmdbId: Int?, val titulo: String, val tituloEn: String, val texto: String, val textoEn: String, val frase: String, val fraseEn: String,
    val anio: String, val hasta: String?, val edad: String, val generos: List<String>, val dura: String, val direccion: String,
    val reparto: List<Persona>, val fotos: Map<String, List<Foto>>, val temps: List<Temp>
)

object Importador {
    /** [clave, nombre, campo del título, medida con la que se guarda] */
    val FOTOS = listOf(listOf("poster", "Póster", "poster", "poster"), listOf("logo", "Logo", "logo", "logo"), listOf("backdrop", "Fondo", "backdrop", "backdrop"), listOf("wide", "Miniatura", "thumbWide", "thumb"))
    private val GEN = mapOf("Telerrealidad" to "Reality", "Reality TV" to "Reality", "Documentales" to "Documental", "Comedias" to "Comedia", "Infantiles y familiares" to "Familia", "Niños y familia" to "Familia",
        "Sci-Fi & Fantasy" to "Ciencia ficción", "Action & Adventure" to "Acción y aventura", "War & Politics" to "Bélica", "Kids" to "Infantil")

    private suspend fun get(url: String): JSONObject = withContext(Dispatchers.IO) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000; c.readTimeout = 45000; c.setRequestProperty("Accept", "application/json")
            val ok = c.responseCode in 200..299
            val j = runCatching { JSONObject((if (ok) c.inputStream else c.errorStream).bufferedReader().use { it.readText() }) }.getOrNull()
            if (!ok || j == null) throw Exception(j?.s("error")?.ifBlank { null } ?: "No respondió (${c.responseCode}). Probá de nuevo en un rato.")
            j
        } catch (e: java.io.IOException) { throw Exception("No se pudo conectar. Fijate la conexión y probá de nuevo.") } finally { c.disconnect() }
    }
    private fun q(p: List<Pair<String, String>>) = p.joinToString("&") { "${it.first}=${java.net.URLEncoder.encode(it.second, "UTF-8")}" }
    private suspend fun apple(vararg p: Pair<String, String>) = get(BuildConfig.SITE_URL.trimEnd('/') + "/api/appletv?" + q(p.toList()))
    private suspend fun tmdb(path: String, vararg p: Pair<String, String>): JSONObject {
        val l = if (p.any { it.first == "language" }) p.toList() else p.toList() + ("language" to "es-MX")
        return get("https://api.themoviedb.org/3$path?" + q(l + ("api_key" to BuildConfig.TMDB_KEY)))
    }
    private fun JSONObject.s(k: String) = if (isNull(k)) "" else optString(k).trim()
    private fun JSONObject.l(k: String): List<JSONObject> = optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
    private fun img(path: String, size: String) = if (path.isBlank()) "" else "https://image.tmdb.org/t/p/$size$path"

    /** Clasificación de cualquier país → la del sitio (igual que la web). */
    fun edad(c0: String): String {
        val c = c0.uppercase().replace(" ", "")
        return when {
            c.isBlank() -> ""
            c == "TV-Y7" -> "+7"
            Regex("ATP|G|TV-G|TV-Y|0|U|AA|A|TP|L").matches(c) -> "ATP"
            Regex("\\+?7|PG|TV-PG|B").matches(c) -> "+7"
            Regex("\\+?13|\\+?12|PG-13|TV-14|B-15|14").matches(c) -> "+13"
            Regex("\\+?16|R|15|C").matches(c) -> "+16"
            Regex("\\+?18|NC-17|TV-MA|D").matches(c) -> "+18"
            else -> ""
        }
    }
    private fun minutos(m: Int) = when { m <= 0 -> ""; m >= 60 -> "${m / 60} h" + if (m % 60 > 0) " ${m % 60} min" else ""; else -> "$m min" }

    /** Enlace de tv.apple.com → (tipo, id); null si no es un enlace de Apple. */
    fun enlace(t: String): Pair<String, String>? {
        if ("tv.apple.com" !in t.lowercase()) return null
        Regex("[?&]showId=(umc\\.cmc\\.[a-z0-9]+)", RegexOption.IGNORE_CASE).find(t)?.let { return "show" to it.groupValues[1] }
        return Regex("/(show|movie)/(?:\\S*/)?(umc\\.cmc\\.[a-z0-9]+)", RegexOption.IGNORE_CASE).find(t)?.let { it.groupValues[1].lowercase() to it.groupValues[2] } ?: ("" to "")
    }

    suspend fun buscar(fuente: String, texto: String, serie: Boolean): List<Hallado> =
        if (fuente == "apple") apple("q" to texto, "type" to if (serie) "show" else "movie").l("results").map { Hallado(it.s("id"), it.s("title"), it.s("year"), it.s("poster")) }
        else tmdb(if (serie) "/search/tv" else "/search/movie", "query" to texto, "include_adult" to "false").l("results").take(18).map { r ->
            Hallado(r.s("id"), r.s("name").ifBlank { r.s("title") }, r.s("first_air_date").ifBlank { r.s("release_date") }.take(4), img(r.s("poster_path"), "w342")) }

    suspend fun ficha(fuente: String, id: String, serie: Boolean): Ficha = if (fuente == "apple") fichaApple(id, serie) else fichaTmdb(id, serie)

    private suspend fun fichaApple(id: String, serie: Boolean): Ficha {
        val p = apple("id" to id, "type" to if (serie) "show" else "movie"); val im = p.optJSONObject("images") ?: JSONObject()
        val gen = p.optJSONArray("genres")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        return Ficha(null, p.s("title"), p.s("title_en"), p.s("description"), p.s("description_en"), p.s("tagline"), p.s("tagline_en"), p.s("year"), null, edad(p.s("rating")),
            gen.map { GEN[it] ?: it }.distinct(), minutos(p.optInt("duration")), p.s("director"), p.l("cast").map { Persona(it.s("name"), it.s("role"), it.s("photo")) },
            FOTOS.associate { f -> f[0] to im.l(f[0]).map { Foto(it.s("url"), it.s("mini")) } },
            p.l("seasons").map { s -> val e = s.l("episodes"); Temp(s.optInt("number"), e.size, "", e.map { Cap(it.optInt("number"), it.s("title"), it.s("description"), it.s("title_en"), it.s("description_en"), it.s("duration"), it.s("thumb")) }) })
    }

    private suspend fun fichaTmdb(id: String, serie: Boolean): Ficha = coroutineScope {
        val base = (if (serie) "/tv/" else "/movie/") + id
        val a = async { tmdb(base, "append_to_response" to if (serie) "aggregate_credits,content_ratings" else "credits,release_dates") }
        val b = async { runCatching { tmdb(base, "language" to "en-US") }.getOrDefault(JSONObject()) }
        val c = async { runCatching { tmdb(base, "language" to "es-ES") }.getOrDefault(JSONObject()) }
        val i = async { runCatching { tmdb("$base/images", "language" to "", "include_image_language" to "es,en,null") }.getOrDefault(JSONObject()) }
        val d = a.await(); val en = b.await(); val es = c.await(); val im = i.await()
        val cert = (if (serie) d.optJSONObject("content_ratings") else d.optJSONObject("release_dates"))?.l("results").orEmpty().let { r ->
            listOf("AR", "MX", "US").firstNotNullOfOrNull { k -> r.firstOrNull { it.s("iso_3166_1") == k } }?.let { x -> if (serie) x.s("rating") else x.l("release_dates").map { it.s("certification") }.firstOrNull { it.isNotBlank() }.orEmpty() } }.orEmpty()
        val cred = d.optJSONObject(if (serie) "aggregate_credits" else "credits") ?: JSONObject()
        fun orden(l: List<JSONObject>, vararg len: String) = l.sortedWith(compareBy<JSONObject> { x -> len.indexOf(x.s("iso_639_1")).let { if (it < 0) 9 else it } }.thenByDescending { it.optDouble("vote_average", 0.0) }).map { it.s("file_path") }
        fun fotos(l: List<String>, grande: String, chica: String) = l.filter { it.isNotBlank() }.distinct().take(14).map { Foto(img(it, grande), img(it, chica)) }
        val fondos = im.l("backdrops"); val pos = orden(im.l("posters"), "es", "en", "")
        val desde = d.s("first_air_date").ifBlank { d.s("release_date") }.take(4); val fin = d.s("last_air_date").take(4)
        Ficha(d.optInt("id"), d.s("name").ifBlank { d.s("title") }, en.s("name").ifBlank { en.s("title") }, d.s("overview").ifBlank { es.s("overview").ifBlank { en.s("overview") } }, en.s("overview"),
            d.s("tagline").ifBlank { es.s("tagline") }, en.s("tagline"), desde, if (!serie) null else if (d.s("status") in listOf("Ended", "Canceled") && fin != desde) fin else "", edad(cert),
            d.l("genres").map { GEN[it.s("name")] ?: it.s("name") }.distinct(), if (serie) "" else minutos(d.optInt("runtime")),
            if (serie) d.l("created_by").joinToString(", ") { it.s("name") } else cred.l("crew").filter { it.s("job") == "Director" }.joinToString(", ") { it.s("name") },
            cred.l("cast").take(16).map { x -> Persona(x.s("name"), if (serie) x.l("roles").firstOrNull()?.s("character").orEmpty() else x.s("character"), img(x.s("profile_path"), "w185")) },
            mapOf("poster" to fotos((if (im.l("posters").any { it.s("iso_639_1") == "es" }) pos.take(1) else emptyList()) + d.s("poster_path") + pos, "w780", "w342"),
                "logo" to fotos(orden(im.l("logos").filter { !it.s("file_path").endsWith(".svg") }, "es", "en", ""), "w500", "w300"),
                "backdrop" to fotos(listOf(d.s("backdrop_path")) + orden(fondos.filter { it.s("iso_639_1").isBlank() }, ""), "original", "w300"),
                "wide" to fotos(orden(fondos.filter { it.s("iso_639_1").isNotBlank() }, "es", "en"), "w1280", "w300")),
            d.l("seasons").filter { it.optInt("episode_count") > 0 }.map { Temp(it.optInt("season_number"), it.optInt("episode_count"), it.s("name"), null) })
    }

    private val generico = Regex("(Episodio|Episode|Capítulo)\\s*\\d+", RegexOption.IGNORE_CASE)
    private suspend fun temporadaTmdb(id: Int, t: Temp): Temp = coroutineScope {
        val a = async { tmdb("/tv/$id/season/${t.n}") }; val b = async { runCatching { tmdb("/tv/$id/season/${t.n}", "language" to "en-US") }.getOrDefault(JSONObject()) }
        val es = a.await(); val en = b.await().l("episodes").associateBy { it.optInt("episode_number") }
        Temp(t.n, t.cuantos, es.s("name").takeIf { !Regex("(Temporada|Season)\\s*\\d+", RegexOption.IGNORE_CASE).matches(it) }.orEmpty(), es.l("episodes").map { e ->
            val x = en[e.optInt("episode_number")]; val nEn = x?.s("name").orEmpty().takeIf { !generico.matches(it) }.orEmpty(); val n = e.s("name")
            Cap(e.optInt("episode_number"), if (n.isBlank() || generico.matches(n)) nEn.ifBlank { n } else n, e.s("overview").ifBlank { x?.s("overview").orEmpty() }, nEn, x?.s("overview").orEmpty(), minutos(e.optInt("runtime")), img(e.s("still_path"), "w780"))
        })
    }

    /** Lo que se eligió traer. fotos: clave → posición (-1 = dejar la que está). */
    class Eleccion(val fotos: Map<String, Int>, val textos: Boolean, val reparto: Set<Int>, val temps: Set<Int>)

    fun mia(o: JSONObject, p: Persona) = o.l("cast").firstOrNull { it.s("name").equals(p.nombre, true) }

    /** Arranca eligiendo solo lo que falta: lo que ya está cargado queda como está. */
    fun sugerida(o: JSONObject, f: Ficha): Eleccion {
        val tengo = o.l("seasons").filter { it.l("episodes").isNotEmpty() }.map { it.optInt("number") }
        return Eleccion(FOTOS.associate { x -> x[0] to if (o.s(x[2]).isNotBlank() || f.fotos[x[0]].isNullOrEmpty()) -1 else 0 }, o.s("description").isBlank() || o.s("title").isBlank(),
            f.reparto.indices.filter { i -> mia(o, f.reparto[i]).let { it == null || (it.s("photo").isBlank() && f.reparto[i].foto.isNotBlank()) } }.toSet(), f.temps.map { it.n }.filter { it > 0 && it !in tengo }.toSet())
    }

    /** Baja lo elegido y recién al final lo vuelca en el título. Devuelve cuántas imágenes quedaron con el enlace original. */
    suspend fun importar(o: JSONObject, f: Ficha, e: Eleccion, aviso: (String) -> Unit): Int = coroutineScope {
        val serie = o.s("type") == "serie"
        val temps = if (!serie) emptyList() else f.temps.filter { it.n in e.temps }.mapIndexed { i, t -> if (t.caps != null) t else { aviso("Trayendo temporada ${t.n} (${i + 1} de ${e.temps.size})…"); temporadaTmdb(f.tmdbId!!, t) } }
        // las imágenes de Apple se copian a tu almacenamiento (como en la web); las de TMDB quedan con su enlace
        val medida = LinkedHashMap<String, String>()
        val fotos = FOTOS.mapNotNull { x -> f.fotos[x[0]]?.getOrNull(e.fotos[x[0]] ?: -1)?.let { x to it.url } }
        fotos.forEach { (x, u) -> medida[u] = x[3] }
        val gente = e.reparto.sorted().mapNotNull { f.reparto.getOrNull(it) }
        gente.forEach { if (it.foto.isNotBlank()) medida[it.foto] = "face" }
        temps.forEach { t -> t.caps!!.forEach { if (it.foto.isNotBlank()) medida[it.foto] = "thumb" } }
        val copia = java.util.concurrent.ConcurrentHashMap<String, String>(); var fallo = 0
        if (f.tmdbId == null) {
            val turno = Semaphore(3); var hechas = 0
            medida.map { (u, k) -> launch { turno.withPermit {
                try { val b = AdminData.download(u); copia[u] = AdminData.upload(b, k, null) } catch (x: CancellationException) { throw x } catch (_: Throwable) { fallo++ }
                aviso("Copiando imágenes… ${++hechas} de ${medida.size}")
            } } }.joinAll()
        }
        fun dir(u: String) = copia[u] ?: u
        fun JSONObject.pon(k: String, v: String) { if (v.isNotBlank()) put(k, v) }

        fotos.forEach { (x, u) -> o.put(x[2], dir(u)) }
        if (f.tmdbId != null) o.put("tmdbId", f.tmdbId)
        if (e.textos) {
            o.pon("title", f.titulo); o.pon("description", f.texto); o.pon("tagline", f.frase); o.pon("title_en", f.tituloEn); o.pon("description_en", f.textoEn); o.pon("tagline_en", f.fraseEn)
            o.pon("year", f.anio); f.hasta?.let { o.put("yearEnd", it) }; o.pon("rating", f.edad); o.pon("director", f.direccion); if (!serie) o.pon("duration", f.dura)
            if (f.generos.isNotEmpty()) o.put("genres", JSONArray(f.generos))
        }
        val cast = o.optJSONArray("cast") ?: JSONArray().also { o.put("cast", it) }
        gente.forEach { p -> val m = mia(o, p); if (m == null) cast.put(JSONObject().put("name", p.nombre).put("role", p.rol).put("photo", dir(p.foto))) else { m.pon("photo", dir(p.foto)); if (m.s("role").isBlank()) m.pon("role", p.rol) } }
        if (temps.isNotEmpty()) {
            val ss = o.l("seasons").filter { it.l("episodes").isNotEmpty() || it.l("extras").isNotEmpty() || it.s("title").isNotBlank() || it.optInt("number") in e.temps }.toMutableList()
            temps.forEach { t ->
                val s = ss.firstOrNull { it.optInt("number") == t.n } ?: JSONObject().put("id", AdminData.uid("s")).put("number", t.n).put("title", t.nombre).put("extras", JSONArray()).put("episodes", JSONArray()).also { ss += it }
                val eps = s.l("episodes").toMutableList()
                t.caps!!.forEach { c ->
                    val x = eps.firstOrNull { it.optInt("number") == c.n } ?: JSONObject().put("id", AdminData.uid("e")).put("number", c.n).put("title", "").put("description", "").put("duration", "").put("thumb", "").put("url", "").also { eps += it }
                    x.pon("title", c.titulo); x.pon("description", c.texto); x.pon("title_en", c.tituloEn); x.pon("description_en", c.textoEn); x.pon("duration", c.dura); x.pon("thumb", dir(c.foto))
                }
                s.put("episodes", JSONArray(eps.sortedBy { it.optInt("number") }))
            }
            o.put("seasons", JSONArray(ss.sortedBy { it.optInt("number") }))
        }
        fallo
    }
}

/* ---------------- pantalla ---------------- */

@Composable
fun ImportarScreen(doc: Doc, inicial: String, nav: Nav, cerrar: () -> Unit) {
    val scope = rememberCoroutineScope(); val serie = doc.str("type") == "serie"
    var fuente by remember { mutableStateOf(inicial) }
    var q by remember { mutableStateOf(doc.str("title")) }
    var lista by remember { mutableStateOf<List<Hallado>>(emptyList()) }
    var estado by remember { mutableStateOf("") }
    var cargando by remember { mutableStateOf(false) }
    var ficha by remember { mutableStateOf<Ficha?>(null) }
    var trabajo by remember { mutableStateOf<Job?>(null) }
    var importando by remember { mutableStateOf(false) }
    val fotos = remember { mutableStateMapOf<String, Int>() }; var textos by remember { mutableStateOf(true) }
    var gente by remember { mutableStateOf(emptySet<Int>()) }; var temps by remember { mutableStateOf(emptySet<Int>()) }

    fun abrir(id: String) {
        trabajo?.cancel(); cargando = true; estado = "Trayendo la ficha…"
        trabajo = scope.launch {
            try { val f = Importador.ficha(fuente, id, serie); val e = Importador.sugerida(doc.o, f); fotos.clear(); fotos.putAll(e.fotos); textos = e.textos; gente = e.reparto; temps = e.temps; ficha = f; estado = "" }
            catch (x: CancellationException) { throw x } catch (x: Exception) { estado = x.message ?: "No se pudo traer la ficha." }
            cargando = false
        }
    }
    fun atras() { when { importando -> {}; ficha != null -> { ficha = null; estado = "" }; else -> cerrar() } }
    // busca solo, un momento después de que dejás de escribir
    LaunchedEffect(q, fuente) {
        trabajo?.cancel(); lista = emptyList(); estado = ""; cargando = false
        val t = q.trim(); if (t.length < 2) return@LaunchedEffect
        cargando = true; delay(500)
        val link = if (fuente == "apple") Importador.enlace(t) else null
        if (link != null) {
            val quiero = if (serie) "show" else "movie"
            if (link.second.isBlank()) { cargando = false; estado = "No reconozco ese enlace: tiene que ser el de una serie o una película." }
            else if (link.first != quiero) { cargando = false; estado = if (serie) "Ese enlace es de una película y estás cargando una serie." else "Ese enlace es de una serie y estás cargando una película." }
            else abrir(link.second)
            return@LaunchedEffect
        }
        try { lista = Importador.buscar(fuente, t, serie); if (lista.isEmpty()) estado = "No encontré nada con ese nombre. Probá con el título en inglés" + if (fuente == "apple") " o pegá el enlace." else "." }
        catch (x: CancellationException) { throw x } catch (x: Exception) { estado = x.message ?: "No se pudo buscar." }
        cargando = false
    }
    BackHandler { atras() }
    val f = ficha; val nombre = if (fuente == "apple") "Apple TV" else "TMDB"
    Box(Modifier.fillMaxSize().background(Color(0xFF0D090C)).tap({}, 1f)) {
        Column(Modifier.fillMaxSize()) {
            AdminTop(if (f == null) "Importar" else "Importar de $nombre", if (serie) "Serie" else "Película", nav, onBack = { atras() })
            if (f == null) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    ASegment(listOf("apple" to "Apple TV", "tmdb" to "TMDB"), fuente) { fuente = it }
                    Spacer(Modifier.height(14.dp))
                    AField("Buscar", q, { q = it }, if (fuente == "apple") "Nombre o enlace de tv.apple.com" else if (serie) "Nombre de la serie" else "Nombre de la película")
                }
                when {
                    cargando -> Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(color = C.accent, strokeWidth = 2.5.dp); if (estado.isNotBlank()) Text(estado, style = ts(14, color = C.muted), modifier = Modifier.padding(top = 14.dp)) }
                    estado.isNotBlank() -> Text(estado, style = ts(14.5f, color = C.fg2).copy(textAlign = TextAlign.Center), modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 30.dp))
                    else -> LazyVerticalGrid(GridCells.Fixed(3), Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 40.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        items(lista, key = { it.id }) { h -> Column(Modifier.tap({ abrir(h.id) }, .97f)) {
                            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(10.dp)).background(C.surface)) { if (h.poster.isNotBlank()) Img(h.poster, Modifier.fillMaxSize()) }
                            Text(h.titulo, style = ts(13, FontWeight.Bold, Color.White), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                            if (h.anio.isNotBlank()) Text(h.anio, style = ts(12, color = C.muted))
                        } }
                    }
                }
            } else {
                val total = fotos.values.count { it >= 0 } + (if (textos) 1 else 0) + gente.size + (if (serie) temps.size else 0)
                LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 20.dp)) {
                    item { Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                        Text(f.titulo, style = nd(24)); Text(listOf(f.anio, f.edad, f.generos.joinToString(", ")).filter { it.isNotBlank() }.joinToString(", "), style = ts(13.5f, color = C.muted), modifier = Modifier.padding(top = 4.dp))
                        if (f.texto.isNotBlank()) Text(f.texto, style = ts(14.5f, color = C.fg2).copy(lineHeight = 20.sp), maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 10.dp))
                    } }
                    item { ACard { AToggle("Textos y datos", "Título, descripción, año, géneros y clasificación, en español e inglés", textos) { textos = it } } }
                    Importador.FOTOS.forEach { x -> val l = f.fotos[x[0]].orEmpty(); if (l.isNotEmpty()) item(key = x[0]) {
                        val k = x[0]; val ancho = when (k) { "poster" -> 92.dp; "logo" -> 150.dp; else -> 176.dp }; val prop = when (k) { "poster" -> 2f / 3f; "logo" -> 1.9f; else -> 16f / 9f }; val mia = doc.str(x[2])
                        Titulito(x[1])
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            item { Opcion(mia, if (mia.isBlank()) "Ninguna" else "La que tenés", fotos[k] == -1, ancho, prop, k == "logo") { fotos[k] = -1 } }
                            itemsIndexed(l) { i, o -> Opcion(o.mini, "", fotos[k] == i, ancho, prop, k == "logo") { fotos[k] = i } }
                        }
                    } }
                    if (serie && f.temps.isNotEmpty()) item(key = "temps") {
                        Titulito("Temporadas", if (temps.size == f.temps.size) "Ninguna" else "Todas") { temps = if (temps.size == f.temps.size) emptySet() else f.temps.map { it.n }.toSet() }
                        Column(Modifier.padding(horizontal = 16.dp)) {
                            FlowChips(f.temps.map { "${it.n}" }) { n -> val t = f.temps.first { "${it.n}" == n }; Chip((if (t.n == 0) "Especiales" else "T${t.n}") + ", ${t.cuantos} cap.", t.n in temps) { temps = if (t.n in temps) temps - t.n else temps + t.n } }
                            Text("En las que ya tenés se actualizan nombres, descripciones, duración y miniaturas. Los enlaces de los videos no se tocan.", style = ts(12.5f, color = C.muted).copy(lineHeight = 17.sp), modifier = Modifier.padding(top = 10.dp))
                        }
                    }
                    if (f.reparto.isNotEmpty()) item(key = "gente") {
                        Titulito("Reparto", if (gente.size == f.reparto.size) "Ninguno" else "Todos") { gente = if (gente.size == f.reparto.size) emptySet() else f.reparto.indices.toSet() }
                        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) { itemsIndexed(f.reparto) { i, p -> val on = i in gente
                            Column(Modifier.width(78.dp).tap({ gente = if (on) gente - i else gente + i }, .95f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.size(70.dp)) {
                                    Box(Modifier.fillMaxSize().clip(CircleShape).background(Color.White.copy(alpha = .12f)).then(if (on) Modifier.border(2.dp, Color.White, CircleShape) else Modifier), contentAlignment = Alignment.Center) { Text(p.nombre.take(1), style = ts(20, FontWeight.Bold, Color.White)); if (p.foto.isNotBlank()) Img(p.foto, Modifier.fillMaxSize().padding(if (on) 2.dp else 0.dp).clip(CircleShape)) }
                                    if (on) Tilde(Modifier.align(Alignment.BottomEnd))
                                }
                                Text(p.nombre, style = ts(12, FontWeight.Bold, Color.White.copy(alpha = if (on) 1f else .6f)).copy(textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                                if (p.rol.isNotBlank()) Text(p.rol, style = ts(11, color = C.muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            } } }
                    }
                }
                Column(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = .5f)).navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (estado.isNotBlank()) Text(estado, style = ts(13, color = C.fg2), modifier = Modifier.padding(bottom = 8.dp))
                    BotonVer(if (importando) "Importando…" else "Importar", Modifier.fillMaxWidth(), null, !importando && total > 0) {
                        if (importando || total == 0) return@BotonVer
                        importando = true; estado = "Importando…"
                        scope.launch {
                            try {
                                val mal = Importador.importar(doc.o, f, Importador.Eleccion(fotos.toMap(), textos, gente, temps)) { estado = it }
                                doc.touch(); val ingles = textos && f.texto.isNotBlank() && f.texto == f.textoEn
                                AdminToast.show(listOf("Importado", if (mal == 0) "" else if (mal == 1) "1 imagen quedó con el enlace de Apple" else "$mal imágenes quedaron con el enlace de Apple", if (ingles) "La descripción vino en inglés: revisala" else "", "Tocá Guardar").filter { it.isNotBlank() }.joinToString(". ")); cerrar()
                            } catch (x: CancellationException) { throw x } catch (x: Exception) { estado = x.message ?: "No se pudo importar." }
                            importando = false
                        }
                    }
                }
            }
        }
        // mientras importa no se puede cambiar lo elegido
        if (importando) Box(Modifier.fillMaxSize().padding(bottom = 130.dp).background(Color.Black.copy(alpha = .55f)).tap({}, 1f), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = C.accent, strokeWidth = 2.5.dp) }
    }
}

@Composable
private fun Titulito(t: String, accion: String = "", ok: () -> Unit = {}) = Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(t, style = ts(16, FontWeight.Bold, Color.White), modifier = Modifier.weight(1f))
    if (accion.isNotBlank()) Text(accion, style = ts(13.5f, FontWeight.Bold, C.fg2), modifier = Modifier.tap(ok))
}

@Composable
private fun Tilde(m: Modifier) = Box(m.size(20.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) { Icon(Ic.check, null, tint = Color.Black, modifier = Modifier.size(12.dp)) }

@Composable
private fun Opcion(img: String, texto: String, on: Boolean, ancho: Dp, prop: Float, logo: Boolean, ok: () -> Unit) = Box(Modifier.width(ancho).aspectRatio(prop).tap(ok, .97f).clip(RoundedCornerShape(10.dp)).background(Color(0xFF241E23)).then(if (on) Modifier.border(2.5.dp, Color.White, RoundedCornerShape(10.dp)) else Modifier), contentAlignment = Alignment.Center) {
    if (img.isNotBlank()) Img(img, Modifier.fillMaxSize().padding(if (logo) 14.dp else if (on) 2.5.dp else 0.dp).clip(RoundedCornerShape(if (logo) 0.dp else 8.dp)), scale = if (logo) ContentScale.Fit else ContentScale.Crop)
    if (texto.isNotBlank()) Text(texto, style = ts(11.5f, FontWeight.Bold, Color.White), modifier = if (img.isBlank()) Modifier else Modifier.align(Alignment.BottomStart).padding(7.dp).background(Color.Black.copy(alpha = .7f), RoundedCornerShape(5.dp)).padding(horizontal = 7.dp, vertical = 3.dp))
    if (on) Tilde(Modifier.align(Alignment.TopEnd).padding(6.dp))
}

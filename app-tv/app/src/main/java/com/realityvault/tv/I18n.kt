package com.realityvault.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Idioma de la app: español (como siempre) o inglés. Se elige por cuenta (user_metadata.lang),
 * así vale igual en la web, la tele y el celular. Compartido con la app del celular.
 */
object I18n {
    var en by mutableStateOf(false)

    private val GENRES = mapOf(
        "Acción" to "Action", "Aventura" to "Adventure", "Animación" to "Animation", "Comedia" to "Comedy",
        "Crimen" to "Crime", "Documental" to "Documentary", "Drama" to "Drama", "Familia" to "Family",
        "Fantasía" to "Fantasy", "Historia" to "History", "Terror" to "Horror", "Música" to "Music",
        "Misterio" to "Mystery", "Romance" to "Romance", "Ciencia ficción" to "Science Fiction",
        "Película de TV" to "TV Movie", "Suspense" to "Thriller", "Bélica" to "War", "Western" to "Western",
        "Reality" to "Reality", "Infantil" to "Kids", "Noticias" to "News", "Talk show" to "Talk Show",
        "Telenovela" to "Soap", "Musical" to "Musical", "Deporte" to "Sports", "Concierto" to "Concert",
        "Biografía" to "Biography", "Juegos" to "Game Show", "Moda" to "Fashion", "Cocina" to "Cooking"
    )
    fun genre(g: String) = if (en) GENRES[g] ?: g else g

    /**
     * Copia de los datos del panel con los textos en inglés puestos en su lugar: donde hay un
     * "campo_en" cargado (title_en, description_en…), reemplaza a "campo". Los géneros se traducen.
     */
    fun loc(src: JSONObject): JSONObject = JSONObject(src.toString()).also { walk(it) }

    private fun walk(o: JSONObject) {
        val ks = o.keys().asSequence().toList()
        for (k in ks) {
            val v = o.opt(k)
            if (k.endsWith("_en") && v is String && v.isNotBlank()) o.put(k.removeSuffix("_en"), v)
            if (v is JSONObject) walk(v)
            if (v is JSONArray) {
                for (i in 0 until v.length()) {
                    val x = v.opt(i)
                    if (x is JSONObject) walk(x)
                    else if (k == "genres" && x is String) v.put(i, GENRES[x] ?: x)
                }
            }
        }
    }
}

/** Texto según el idioma elegido. */
fun L(es: String, en: String) = if (I18n.en) en else es

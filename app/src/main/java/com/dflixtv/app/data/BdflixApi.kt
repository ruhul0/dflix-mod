package com.dflixtv.app.data

import com.dflixtv.app.BuildConfig
import com.dflixtv.app.DflixApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

/** One TMDB episode row for the BDFLIX details screen. */
data class BdflixEpisode(
    val number: Int,
    val name: String,
    val overview: String? = null,
    val stillUrl: String? = null,
    val airDate: String? = null,
)

/** Embed provider URL templates (same four servers as BDFLIX web player). */
object EmbedProviders {
    val labels = listOf("Server 1", "Server 2", "Server 3", "Server 4")

    fun url(server: Int, tmdbId: Long, kind: String?, season: Int, episode: Int): String =
        if (kind == "tv") when (server) {
            1 -> "https://vidsrc.to/embed/tv/$tmdbId/$season/$episode"
            2 -> "https://www.2embed.cc/embedtv/$tmdbId&s=$season&e=$episode"
            3 -> "https://vidlink.pro/tv/$tmdbId/$season/$episode"
            else -> "https://vidsrc.me/embed/tv?tmdb=$tmdbId&season=$season&episode=$episode"
        } else when (server) {
            1 -> "https://vidsrc.to/embed/movie/$tmdbId"
            2 -> "https://www.2embed.cc/embed/$tmdbId"
            3 -> "https://vidlink.pro/movie/$tmdbId"
            else -> "https://vidsrc.me/embed/movie?tmdb=$tmdbId"
        }
}

/**
 * TMDB client for the merged BDFLIX catalog. Results are mapped onto the same
 * [TitleSummary]/[TitleDetails] models the dflix.live screens render, tagged
 * `source = "bdflix"` so navigation can route them to the embed player.
 * The API key comes from Settings (Store.tmdbApiKey) or BuildConfig.TMDB_API_KEY.
 */
object BdflixApi {
    private const val BASE = "https://api.themoviedb.org/3"
    private const val POSTER = "https://image.tmdb.org/t/p/w500"
    private const val BACKDROP = "https://image.tmdb.org/t/p/w780"

    fun apiKey(): String = DflixApp.store.tmdbApiKey.ifBlank { BuildConfig.TMDB_API_KEY }.trim()
    val enabled: Boolean get() = apiKey().isNotEmpty()

    private data class RowDef(val label: String, val path: String, val kind: String? = null, val params: Map<String, String> = emptyMap())

    private val ROW_DEFS = listOf(
        RowDef("BDFLIX · Trending Movies", "/trending/movie/day", "movie"),
        RowDef("BDFLIX · Trending TV", "/trending/tv/day", "tv"),
        RowDef("BDFLIX · Popular This Week", "/trending/all/week"),
        RowDef("BDFLIX · Only on BDFLIX", "/discover/tv", "tv", mapOf("with_networks" to "213", "sort_by" to "popularity.desc")),
        RowDef("BDFLIX · Top Rated Movies", "/movie/top_rated", "movie"),
        RowDef("BDFLIX · Anime", "/discover/tv", "tv", mapOf("with_genres" to "16", "with_original_language" to "ja", "sort_by" to "popularity.desc")),
        RowDef("BDFLIX · K-Dramas", "/discover/tv", "tv", mapOf("with_original_language" to "ko", "sort_by" to "popularity.desc")),
        RowDef("BDFLIX · Action Movies", "/discover/movie", "movie", mapOf("with_genres" to "28,12", "sort_by" to "popularity.desc")),
        RowDef("BDFLIX · Crime & Thriller", "/discover/movie", "movie", mapOf("with_genres" to "80,53", "sort_by" to "popularity.desc")),
        RowDef("BDFLIX · Documentaries", "/discover/movie", "movie", mapOf("with_genres" to "99", "sort_by" to "popularity.desc")),
    )

    suspend fun homeRows(): List<HomeRow> {
        if (!enabled) return emptyList()
        return coroutineScope {
            ROW_DEFS.map { def ->
                async {
                    runCatching { page(def.path, def.kind, def.params) }
                        .getOrDefault(emptyList())
                        .takeIf { it.isNotEmpty() }
                        ?.let { HomeRow(def.label, it) }
                }
            }.awaitAll().filterNotNull()
        }
    }

    suspend fun search(query: String): List<TitleSummary> {
        if (!enabled) return emptyList()
        // Explicit user search is not playable-filtered: they asked for that exact title.
        return page("/search/multi", null, mapOf("query" to query), playableOnly = false)
    }

    /** Details (with trailer key) plus same-type recommendations. */
    suspend fun detailsPage(tmdbId: Long, kind: String): Pair<TitleDetails, List<TitleSummary>> = coroutineScope {
        val detailsDeferred = async { get("/$kind/$tmdbId") }
        val videosDeferred = async { runCatching { get("/$kind/$tmdbId/videos") }.getOrNull() }
        val recsDeferred = async { runCatching { page("/$kind/$tmdbId/recommendations", kind) }.getOrDefault(emptyList()) }
        val raw = DflixApi.json.decodeFromString<TmdbDetails>(detailsDeferred.await())
        val videos = videosDeferred.await()?.let { DflixApi.json.decodeFromString<TmdbVideos>(it) }
        val trailer = videos?.results?.firstOrNull { it.site == "YouTube" && it.type == "Trailer" }
            ?: videos?.results?.firstOrNull { it.site == "YouTube" }
        val details = TitleDetails(
            id = tmdbId, kind = kind,
            title = raw.title ?: raw.name ?: "",
            year = (raw.releaseDate ?: raw.firstAirDate)?.take(4)?.toIntOrNull(),
            overview = raw.overview,
            tmdbId = tmdbId,
            posterPath = raw.posterPath?.let { POSTER + it },
            backdropPath = raw.backdropPath?.let { BACKDROP + it },
            rating = raw.voteAverage,
            genres = DflixApi.json.encodeToString(raw.genres.map { it.name }),
            runtime = raw.runtime,
            tagline = raw.tagline,
            originalLanguage = raw.originalLanguage,
            numberOfSeasons = raw.numberOfSeasons,
            trailerKey = trailer?.key,
            source = "bdflix",
        )
        details to recsDeferred.await().filter { it.id != tmdbId }
    }

    suspend fun seasonEpisodes(tmdbId: Long, season: Int): List<BdflixEpisode> {
        if (!enabled) return emptyList()
        val parsed = DflixApi.json.decodeFromString<TmdbSeason>(get("/tv/$tmdbId/season/$season"))
        return parsed.episodes.map { ep ->
            BdflixEpisode(
                number = ep.episodeNumber, name = ep.name ?: "Episode ${ep.episodeNumber}",
                overview = ep.overview,
                stillUrl = ep.stillPath?.let { "https://image.tmdb.org/t/p/w300$it" },
                airDate = ep.airDate,
            )
        }.sortedBy { it.number }
    }

    private suspend fun page(
        path: String,
        fallbackKind: String?,
        params: Map<String, String> = emptyMap(),
        // Catalog rows show only playable-likely titles; trending is exempt (current demand).
        playableOnly: Boolean = !path.startsWith("/trending"),
    ): List<TitleSummary> {
        if (!enabled) return emptyList()
        return parseResults(get(path, params), fallbackKind, playableOnly)
    }

    internal fun parseResults(text: String, fallbackKind: String?, playableOnly: Boolean = false): List<TitleSummary> {
        val page = DflixApi.json.decodeFromString<TmdbPage>(text)
        return page.results.mapNotNull { item ->
            if (playableOnly && item.voteCount < 10 && item.popularity < 25.0) return@mapNotNull null
            val kind = item.mediaType ?: fallbackKind ?: return@mapNotNull null
            if (kind != "movie" && kind != "tv") return@mapNotNull null
            val title = item.title ?: item.name ?: return@mapNotNull null
            TitleSummary(
                id = item.id, kind = kind, title = title,
                year = (item.releaseDate ?: item.firstAirDate)?.take(4)?.toIntOrNull(),
                posterPath = item.posterPath?.let { POSTER + it },
                backdropPath = item.backdropPath?.let { BACKDROP + it },
                rating = item.voteAverage,
                genres = DflixApi.json.encodeToString(item.genreIds.mapNotNull { GENRE_NAMES[it] }),
                overview = item.overview,
                source = "bdflix", tmdbId = item.id,
            )
        }
    }

    private suspend fun get(path: String, params: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        val url = "$BASE$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> addQueryParameter(k, v) }
            addQueryParameter("api_key", apiKey())
        }.build()
        val request = okhttp3.Request.Builder().url(url).build()
        DflixApp.http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("TMDB HTTP ${response.code} for $path")
            response.body.string()
        }
    }

    @Serializable
    private data class TmdbPage(val results: List<TmdbItem> = emptyList())

    @Serializable
    private data class TmdbItem(
        val id: Long,
        @kotlinx.serialization.SerialName("media_type") val mediaType: String? = null,
        val title: String? = null,
        val name: String? = null,
        @kotlinx.serialization.SerialName("poster_path") val posterPath: String? = null,
        @kotlinx.serialization.SerialName("backdrop_path") val backdropPath: String? = null,
        @kotlinx.serialization.SerialName("release_date") val releaseDate: String? = null,
        @kotlinx.serialization.SerialName("first_air_date") val firstAirDate: String? = null,
        @kotlinx.serialization.SerialName("vote_average") val voteAverage: Double? = null,
        val popularity: Double = 0.0,
        @kotlinx.serialization.SerialName("vote_count") val voteCount: Int = 0,
        val overview: String? = null,
        @kotlinx.serialization.SerialName("genre_ids") val genreIds: List<Int> = emptyList(),
    )

    @Serializable
    private data class TmdbGenre(val id: Int = 0, val name: String = "")

    @Serializable
    private data class TmdbDetails(
        val id: Long,
        val title: String? = null,
        val name: String? = null,
        val overview: String? = null,
        @kotlinx.serialization.SerialName("poster_path") val posterPath: String? = null,
        @kotlinx.serialization.SerialName("backdrop_path") val backdropPath: String? = null,
        @kotlinx.serialization.SerialName("release_date") val releaseDate: String? = null,
        @kotlinx.serialization.SerialName("first_air_date") val firstAirDate: String? = null,
        @kotlinx.serialization.SerialName("vote_average") val voteAverage: Double? = null,
        val runtime: Int? = null,
        @kotlinx.serialization.SerialName("number_of_seasons") val numberOfSeasons: Int? = null,
        val genres: List<TmdbGenre> = emptyList(),
        val tagline: String? = null,
        @kotlinx.serialization.SerialName("original_language") val originalLanguage: String? = null,
    )

    @Serializable
    private data class TmdbVideos(val results: List<TmdbVideo> = emptyList())

    @Serializable
    private data class TmdbVideo(val key: String = "", val site: String? = null, val type: String? = null)

    @Serializable
    private data class TmdbSeason(val episodes: List<TmdbEpisode> = emptyList())

    @Serializable
    private data class TmdbEpisode(
        @kotlinx.serialization.SerialName("episode_number") val episodeNumber: Int,
        val name: String? = null,
        val overview: String? = null,
        @kotlinx.serialization.SerialName("still_path") val stillPath: String? = null,
        @kotlinx.serialization.SerialName("air_date") val airDate: String? = null,
    )

    private val GENRE_NAMES = mapOf(
        28 to "Action", 12 to "Adventure", 16 to "Animation", 35 to "Comedy", 80 to "Crime",
        99 to "Documentary", 18 to "Drama", 10751 to "Family", 14 to "Fantasy", 36 to "History",
        27 to "Horror", 10402 to "Music", 9648 to "Mystery", 10749 to "Romance", 878 to "Science Fiction",
        10770 to "TV Movie", 53 to "Thriller", 10752 to "War", 37 to "Western", 10759 to "Action & Adventure",
        10762 to "Kids", 10763 to "News", 10764 to "Reality", 10765 to "Sci-Fi & Fantasy", 10766 to "Soap",
        10767 to "Talk", 10768 to "War & Politics",
    )
}

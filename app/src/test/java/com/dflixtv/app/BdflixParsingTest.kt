package com.dflixtv.app

import com.dflixtv.app.data.BdflixApi
import com.dflixtv.app.data.DflixApi
import com.dflixtv.app.data.EmbedProviders
import com.dflixtv.app.update.Updater
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** TMDB (BDFLIX) merge: page mapping onto shared models + embed URL templates. */
class BdflixParsingTest {

    private val tmdbPage = """
        {"page":1,"results":[
          {"id":1003596,"media_type":"movie","title":"Avengers: Doomsday","poster_path":"/p.jpg","backdrop_path":"/b.jpg","release_date":"2026-12-18","vote_average":8.1,"overview":"Heroes assemble.","genre_ids":[28,12,878]},
          {"id":1396,"media_type":"tv","name":"Breaking Bad","poster_path":"/bb.jpg","backdrop_path":null,"first_air_date":"2008-01-20","vote_average":9.5,"genre_ids":[18]},
          {"id":31,"media_type":"person","name":"Tom Hanks","poster_path":"/t.jpg"}
        ]}
    """.trimIndent()

    @Test
    fun tmdbResultsMapToBdflixSummaries() {
        val results = BdflixApi.parseResults(tmdbPage, null)
        assertEquals(2, results.size) // person filtered out

        val movie = results[0]
        assertEquals("bdflix", movie.source)
        assertEquals("BDFLIX", movie.sourceLabel)
        assertEquals(1003596L, movie.id)
        assertEquals(1003596L, movie.tmdbId)
        assertEquals("Avengers: Doomsday", movie.title)
        assertEquals(2026, movie.year)
        assertEquals("https://image.tmdb.org/t/p/w500/p.jpg", movie.posterUrl)
        assertEquals("https://image.tmdb.org/t/p/w780/b.jpg", movie.backdropUrl)
        assertEquals(listOf("Action", "Adventure", "Science Fiction"), movie.genreList)

        val show = results[1]
        assertTrue(show.isShow)
        assertEquals("Breaking Bad", show.title)
        assertNull(show.backdropUrl)
    }

    @Test
    fun fallbackKindAppliesToDiscoverResults() {
        val json = """{"results":[{"id":550,"title":"Fight Club","release_date":"1999-10-15","genre_ids":[18]}]}"""
        val results = BdflixApi.parseResults(json, "movie")
        assertEquals("movie", results.single().kind)
        assertEquals(listOf("Drama"), results.single().genreList)
    }

    @Test
    fun playableOnlyDropsObscureCatalogTitles() {
        val json = """{"results":[
          {"id":1,"title":"Obscure","vote_count":0,"popularity":0.5},
          {"id":2,"title":"Popular Newinc","vote_count":3,"popularity":87.0},
          {"id":3,"title":"Voted Classic","vote_count":500,"popularity":2.0},
          {"id":4,"title":"Borderline","vote_count":9,"popularity":24.9}
        ]}"""
        val kept = BdflixApi.parseResults(json, "movie", playableOnly = true).map { it.id }
        assertEquals(listOf(2L, 3L), kept)
        // Default (search) keeps everything.
        assertEquals(4, BdflixApi.parseResults(json, "movie").size)
    }

    @Test
    fun embedUrlsMatchBdflixTemplates() {
        assertEquals("https://vidsrc.me/embed/movie?tmdb=1003596", EmbedProviders.url(0, 1003596, "movie", 1, 1))
        assertEquals("https://vidsrc.to/embed/tv/1396/2/7", EmbedProviders.url(1, 1396, "tv", 2, 7))
        assertEquals("https://www.2embed.cc/embedtv/1396&s=2&e=7", EmbedProviders.url(2, 1396, "tv", 2, 7))
        assertEquals("https://vidlink.pro/movie/550", EmbedProviders.url(3, 550, "movie", 1, 1))
    }

    @Test
    fun updaterParsesTagFromWebRedirect() {
        assertEquals("v1.0.31", Updater.tagFromPath("/ruhul0/dflix-mod/releases/tag/v1.0.31"))
        assertEquals("v1.0.31", Updater.tagFromPath("/ruhul0/dflix-mod/releases/tag/v1.0.31/extra"))
        assertEquals(null, Updater.tagFromPath("/ruhul0/dflix-mod/releases/latest"))
        assertEquals(31, Updater.versionCodeFromTag("v1.0.31"))
        assertEquals(null, Updater.versionCodeFromTag("nightly"))
        assertEquals(null, Updater.versionCodeFromTag(null))
    }

    @Test
    fun dflixSummariesStaySourceDflixByDefault() {
        val parsed = DflixApi.parseRows(
            """1:["${'$'}","x",null,{"label":"Trending Now","titles":[{"id":11,"title":"Dark","kind":"tv","posterPath":"/d.jpg"}]}]"""
        )
        val t = parsed.single().titles.single()
        assertEquals("dflix", t.source)
        assertEquals("DFLIX", t.sourceLabel)
        assertEquals("https://dflix.live/api/image/poster/d.jpg", t.posterUrl)
    }
}

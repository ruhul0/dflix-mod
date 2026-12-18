package com.dflixtv.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.dflixtv.app.DflixApp
import com.dflixtv.app.data.BdflixApi
import com.dflixtv.app.data.BdflixEpisode
import com.dflixtv.app.data.EmbedProviders
import com.dflixtv.app.data.TitleDetails
import com.dflixtv.app.data.TitleSummary
import com.dflixtv.app.player.EmbedPlayerActivity
import androidx.compose.foundation.shape.RoundedCornerShape

/**
 * Title page for TMDB-sourced ("bdflix") titles merged into the library.
 * Playback goes to the embed WebView player instead of PlayerActivity,
 * because these titles have no dflix.live files.
 */
@Composable
fun BdflixDetailsScreen(summary: TitleSummary, open: (TitleSummary) -> Unit) {
    val context = LocalContext.current
    val store = DflixApp.store
    var details by remember(summary.id) { mutableStateOf<TitleDetails?>(null) }
    var recs by remember(summary.id) { mutableStateOf<List<TitleSummary>>(emptyList()) }
    var episodes by remember(summary.id) { mutableStateOf<List<BdflixEpisode>>(emptyList()) }
    var error by remember(summary.id) { mutableStateOf<String?>(null) }
    var reloadTick by remember(summary.id) { mutableIntStateOf(0) }
    var season by rememberSaveable(summary.id) { mutableIntStateOf(1) }
    var serverIdx by rememberSaveable(summary.id) { mutableIntStateOf(0) }
    var inList by remember(summary.id) {
        mutableStateOf(store.myList().any { it.id == summary.id && it.source == "bdflix" })
    }

    LaunchedEffect(summary.id, summary.kind, reloadTick) {
        error = null
        runCatching { BdflixApi.detailsPage(summary.id, summary.kind ?: "movie") }
            .onSuccess { (d, r) -> details = d; recs = r }
            .onFailure { error = it.message ?: "Could not load" }
    }
    LaunchedEffect(season, details?.isShow) {
        if (details?.isShow == true) {
            episodes = runCatching { BdflixApi.seasonEpisodes(summary.id, season) }.getOrDefault(emptyList())
        }
    }

    val d = details
    if (d == null) {
        if (error != null) RetryMessage("Could not load title: $error") { reloadTick++ } else CenterMessage("Loading…")
        return
    }

    fun play(episode: Int) =
        EmbedPlayerActivity.start(context, summary.id, d.kind, season, episode, serverIdx, d.title)

    LazyColumn(contentPadding = PaddingValues(bottom = 48.dp)) {
        item(key = "header") {
            Column {
                Backdrop(d.backdropUrl, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Column(Modifier.padding(horizontal = gutter(), vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(d.title, fontSize = 30.sp, fontWeight = FontWeight.Black, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        d.rating?.takeIf { it > 0 }?.let {
                            Text("★ %.1f".format(it), color = Color(0xFF46D369), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        d.year?.let { Text("$it", color = Dim, fontSize = 14.sp) }
                        if (d.isShow) Text("${d.numberOfSeasons ?: 1} Season${if ((d.numberOfSeasons ?: 1) == 1) "" else "s"}", color = Dim, fontSize = 14.sp)
                        else d.runtime?.let { Text("${it / 60}h ${it % 60}m", color = Dim, fontSize = 14.sp) }
                        Badge("BDFLIX")
                    }
                    GenreLine(d.genreList)
                    d.overview?.takeIf { it.isNotBlank() }?.let {
                        Text(it, color = Color(0xFFD6D6D6), fontSize = 15.sp, lineHeight = 22.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp)) {
                        NetflixButton(if (d.isShow) "Play S${season}E1" else "Play", onClick = { play(1) }, primary = true, icon = "▶")
                        NetflixButton("My List", onClick = { inList = store.toggleMyList(d.toSummary().copy()) }, icon = if (inList) "✓" else "+")
                        d.trailerKey?.let { key -> NetflixButton("Trailer", onClick = { openTrailer(context, key) }, icon = "🎬") }
                    }
                    SectionLabel("Stream server")
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(EmbedProviders.labels) { idx, label ->
                            Pill(label, selected = serverIdx == idx, onClick = { serverIdx = idx })
                        }
                    }
                }
            }
        }

        if (d.isShow) {
            item(key = "seasons") {
                Column(Modifier.padding(horizontal = gutter())) {
                    SectionLabel("Episodes")
                    val seasons = 1..(d.numberOfSeasons ?: 1)
                    if (seasons.count() > 1) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 12.dp)) {
                            items(seasons.toList()) { s ->
                                Pill("Season $s", selected = season == s, onClick = { season = s })
                            }
                        }
                    }
                }
            }
            items(episodes, key = { "ep-${it.number}" }) { ep ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = gutter(), vertical = 8.dp)
                        .clip(RoundedCornerShape(8.dp)).clickable { play(ep.number) },
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (ep.stillUrl != null) {
                        AsyncImage(
                            model = ep.stillUrl, contentDescription = ep.name,
                            modifier = Modifier.width(150.dp).height(84.dp).clip(RoundedCornerShape(6.dp)),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("E${ep.number}. ${ep.name}", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        ep.overview?.let {
                            Text(it, color = Dim, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            if (episodes.isEmpty()) {
                item(key = "noeps") { CenterMessage("Loading episodes…") }
            }
        }

        if (recs.isNotEmpty()) {
            item(key = "recs") { TitleRow("More Like This", recs, onClick = { open(it) }) }
        }
    }
}

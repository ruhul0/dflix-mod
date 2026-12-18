package com.dflixtv.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import com.dflixtv.app.DflixApp
import com.dflixtv.app.data.AiSuggest
import com.dflixtv.app.data.BdflixApi
import com.dflixtv.app.data.ContinueEntry
import com.dflixtv.app.data.DflixApi
import com.dflixtv.app.data.HomeRow
import com.dflixtv.app.data.NewEpisodes
import com.dflixtv.app.data.SyncState
import com.dflixtv.app.data.TitleSummary
import com.dflixtv.app.player.PlayerActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import java.io.IOException

class HomeViewModel : ViewModel() {
    var rows by mutableStateOf<List<HomeRow>>(emptyList())
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var continueWatching by mutableStateOf<List<ContinueEntry>>(emptyList())
        private set
    var myList by mutableStateOf<List<TitleSummary>>(emptyList())
        private set
    var topPicks by mutableStateOf(AiSuggest.cachedForYou())
        private set
    private var picksJob: Job? = null
    var featured by mutableStateOf<TitleSummary?>(null)
    /** False off the home Wi-Fi (dflix.live unreachable): DFLIX rows/cards are hidden, BDFLIX stay. */
    var dflixAvailable by mutableStateOf(true)
        private set

    init {
        load()
    }

    fun load() {
        error = null
        viewModelScope.launch {
            // Last session's rows show instantly; fresh ones replace them when they arrive.
            if (rows.isEmpty()) readCache()?.let(::show)
            // Probe first: off the home Wi-Fi dflix.live is unreachable, so DFLIX rows are
            // hidden entirely and only the internet (BDFLIX/TMDB) catalog is shown.
            val avail = DflixApi.isReachable()
            dflixAvailable = avail
            val dflix = if (avail) runCatching { DflixApi.homeRows() }
                else runCatching<List<HomeRow>> { throw IOException("DFLIX unavailable on this connection") }
            if (avail) {
                dflix.onSuccess { result ->
                    show(result)
                    writeCache(result)
                }
            } else {
                // Strip any cached DFLIX rows from what is on screen.
                rows = rows.mapNotNull { row ->
                    row.titles.filter { it.source == "bdflix" }.takeIf { it.isNotEmpty() }?.let { HomeRow(row.label, it) }
                }
                if (featured?.source == "dflix") featured = null
            }
            // Merged BDFLIX/TMDB catalog appended after the dflix.live rows.
            val bdflix = runCatching { BdflixApi.homeRows() }.getOrDefault(emptyList())
            if (bdflix.isNotEmpty()) {
                rows = (if (avail) dflix.getOrNull().orEmpty() else emptyList()) + bdflix
                if (featured == null) {
                    featured = rows.firstNotNullOfOrNull { row -> row.titles.firstOrNull { it.backdropPath != null } }
                }
            }
            dflix.onFailure {
                if (bdflix.isEmpty()) {
                    error = if (avail) it.message ?: "Could not load"
                    else "DFLIX is not available on this connection, and BDFLIX titles could not load."
                }
            }
        }
    }

    private fun show(result: List<HomeRow>) {
        rows = result
        if (featured == null) {
            featured = (result.firstOrNull { it.label.startsWith("Trending") } ?: result.firstOrNull())
                ?.titles?.firstOrNull { it.backdropPath != null }
        }
    }

    private val cacheFile get() = File(DflixApp.instance.filesDir, "home-rows.json")

    private suspend fun readCache(): List<HomeRow>? = withContext(Dispatchers.IO) {
        runCatching { DflixApi.json.decodeFromString<List<HomeRow>>(cacheFile.readText()) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun writeCache(result: List<HomeRow>) = withContext(Dispatchers.IO) {
        runCatching { cacheFile.writeText(DflixApi.json.encodeToString(result)) }
    }

    fun refreshLocal() {
        continueWatching = DflixApp.store.continueWatching()
        myList = DflixApp.store.myList()
        viewModelScope.launch {
            val avail = DflixApi.isReachable()
            dflixAvailable = avail
            if (!avail) continueWatching = emptyList() // all continue entries are DFLIX files
        }
        viewModelScope.launch { runCatching { NewEpisodes.checkIfDue() } }
        // AI picks refresh in the background when the viewer's history changed or once a day.
        if (picksJob?.isActive != true) {
            picksJob = viewModelScope.launch {
                runCatching { AiSuggest.refreshForYou() }.getOrNull()?.let { topPicks = it }
            }
        }
    }
}

@Composable
fun HomeScreen(open: (TitleSummary) -> Unit, topInset: Dp, listState: LazyListState) {
    val vm: HomeViewModel = viewModel()
    val context = LocalContext.current
    val isTv = LocalIsTv.current
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshLocal() }
    // The other device's Continue Watching and My List arrived.
    LaunchedEffect(SyncState.version) { vm.refreshLocal() }

    if (vm.rows.isEmpty()) {
        val error = vm.error
        if (error != null) RetryMessage("Could not reach dflix.live: $error", vm::load) else CenterMessage("Loading…")
        return
    }

    val trending = vm.rows.firstOrNull { it.label.startsWith("Trending") }
    val others = vm.rows.filter { it !== trending }
    // Off the home Wi-Fi, DFLIX-sourced cards are hidden everywhere on Home.
    val visibleMyList = if (vm.dflixAvailable) vm.myList else vm.myList.filter { it.source == "bdflix" }

    // The billboard is the first list item, so it scrolls away under the header like Netflix.
    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 48.dp)) {
        vm.featured?.let { featured ->
            item(key = "hero") {
                if (isTv) TvBillboard(featured, topInset, onInfo = { open(featured) }, onListChanged = vm::refreshLocal)
                else PhoneBillboard(featured, topInset, onInfo = { open(featured) }, onListChanged = vm::refreshLocal)
            }
        }
        if (vm.dflixAvailable && vm.continueWatching.isNotEmpty()) {
            item(key = "continue") {
                ContinueRow(vm.continueWatching) { PlayerActivity.start(context, it.titleId, it.fileId) }
            }
        }
        if (visibleMyList.isNotEmpty()) {
            item(key = "mylist") { TitleRow("My List", visibleMyList, onClick = { open(it) }) }
        }
        if (vm.dflixAvailable && vm.topPicks.isNotEmpty()) {
            item(key = "picks") {
                TitleRow("Top Picks for You", vm.topPicks, onClick = { open(it) }, onFocused = { if (isTv) vm.featured = it })
            }
        }
        trending?.let { row ->
            item(key = "top10") {
                Top10Row("Top 10 Today", row.titles, onClick = { open(it) }, onFocused = { if (isTv) vm.featured = it })
            }
        }
        items(others, key = { it.label }) { row ->
            // On TV the billboard follows the focused card; "Recently Added" uses wide tiles for variety.
            TitleRow(
                row.label,
                row.titles,
                onClick = { open(it) },
                onFocused = { if (isTv) vm.featured = it },
                landscape = isTv && row.label.startsWith("Recently"),
            )
        }
    }
}

@Composable
private fun TvBillboard(title: TitleSummary, topInset: Dp, onInfo: () -> Unit, onListChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val height = (LocalConfiguration.current.screenHeightDp * 0.72f).dp
    var inList by remember(title.id) { mutableStateOf(DflixApp.store.isInMyList(title.id)) }
    Box(Modifier.fillMaxWidth().height(height)) {
        Backdrop(title.backdropUrl, Modifier.fillMaxSize())
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = gutter(), bottom = 28.dp, top = topInset)
                .fillMaxWidth(0.45f),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                title.title,
                fontSize = 48.sp,
                fontWeight = FontWeight.Black,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 52.sp,
            )
            MetaLine(title)
            Text(
                title.cleanOverview ?: "",
                fontSize = 16.sp,
                color = Color.White,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp)) {
                NetflixButton(
                    "Play",
                    onClick = { scope.launch { playTitle(context, title.id) } },
                    primary = true,
                    icon = "▶",
                    memoryKey = "hero/play",
                )
                NetflixButton("More info", onClick = onInfo, icon = "ⓘ", memoryKey = "hero/info")
                NetflixButton(
                    "My List",
                    onClick = { inList = DflixApp.store.toggleMyList(title); onListChanged() },
                    icon = if (inList) "✓" else "+",
                    memoryKey = "hero/list",
                )
                title.trailerKey?.let { key ->
                    NetflixButton("Trailer", onClick = { openTrailer(context, key) }, icon = "🎬", memoryKey = "hero/trailer")
                }
            }
        }
    }
}

@Composable
private fun PhoneBillboard(title: TitleSummary, topInset: Dp, onInfo: () -> Unit, onListChanged: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var inList by remember(title.id) { mutableStateOf(DflixApp.store.isInMyList(title.id)) }
    Box(Modifier.fillMaxWidth()) {
        // Blurred-feel backdrop behind a centered poster card, as in Netflix's phone app.
        Backdrop(title.backdropUrl ?: title.posterUrl, Modifier.matchParentSize(), fadeLeft = false)
        Column(
            Modifier.fillMaxWidth().padding(top = topInset + 8.dp, start = 28.dp, end = 28.dp, bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(CardColor)
            ) {
                AsyncImage(
                    model = title.posterUrl,
                    contentDescription = title.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color(0xEE000000))))
                Column(
                    Modifier.align(Alignment.BottomCenter).padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GenreLine(title.genreList)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        NetflixButton(
                            "Play",
                            onClick = { scope.launch { playTitle(context, title.id) } },
                            primary = true,
                            icon = "▶",
                            modifier = Modifier.weight(1f),
                        )
                        NetflixButton(
                            "My List",
                            onClick = { inList = DflixApp.store.toggleMyList(title); onListChanged() },
                            icon = if (inList) "✓" else "+",
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Text(
                "ⓘ  More info",
                color = Dim,
                fontSize = 14.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 10.dp)
                    .focusRing()
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = onInfo)
                    .padding(8.dp),
            )
        }
    }
}

@Composable
fun MetaLine(title: TitleSummary) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        title.rating?.takeIf { it > 0 }?.let {
            Text("★ %.1f".format(it), color = Color(0xFF46D369), fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        title.year?.let { Text("$it", color = Color.White, fontSize = 15.sp) }
        if (title.isShow) Badge("Series")
        title.quality?.let { Badge(if (it.startsWith("2160")) "4K" else "HD") }
        GenreLine(title.genreList)
    }
}

@Composable
private fun ContinueRow(entries: List<ContinueEntry>, onClick: (ContinueEntry) -> Unit) {
    val isTv = LocalIsTv.current
    Column(Modifier.padding(bottom = 18.dp)) {
        SectionLabel("Continue Watching")
        LazyRow(
            contentPadding = PaddingValues(horizontal = gutter(), vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(if (isTv) 12.dp else 8.dp),
        ) {
            items(entries, key = { it.titleId }) { entry ->
                Column(Modifier.width(if (isTv) 280.dp else 180.dp)) {
                    FocusCard(
                        onClick = { onClick(entry) },
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    ) {
                        AsyncImage(
                            model = entry.imageUrl,
                            contentDescription = entry.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Text(
                            "▶",
                            color = Color.White,
                            fontSize = 22.sp,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(50))
                                .background(Color(0x99000000))
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                        ProgressBar(entry.progress, Modifier.fillMaxWidth().align(Alignment.BottomStart))
                        if (entry.titleId in NewEpisodes.ids) NewEpisodesTag(Modifier.align(Alignment.TopCenter))
                    }
                    Text(
                        listOfNotNull(entry.title, entry.subtitle?.substringBefore(" · ")).joinToString(" · "),
                        fontSize = 13.sp,
                        color = Dim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}

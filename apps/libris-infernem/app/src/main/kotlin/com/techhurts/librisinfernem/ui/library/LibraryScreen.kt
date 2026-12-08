package com.techhurts.librisinfernem.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.R
import com.techhurts.librisinfernem.data.db.DownloadState
import com.techhurts.librisinfernem.data.db.LibraryRow
import com.techhurts.librisinfernem.data.db.MetaState
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.ui.common.CoverImage
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.TimecodeStyle
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: LibraryState,
    settings: Settings,
    onOpenBook: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSources: () -> Unit,
) {
    val rows by state.rows.collectAsState()
    val query by state.query.collectAsState()
    val filter by state.filter.collectAsState()
    val sort by state.sort.collectAsState()
    val sources by state.sources.collectAsState()
    val syncing by state.syncing.collectAsState()
    val scan by state.scanProgress.collectAsState()
    val message by state.message.collectAsState()

    var searching by remember { mutableStateOf(false) }
    var sortMenuOpen by remember { mutableStateOf(false) }

    // Hoisted so the index rail can drive them. Both exist at once, so
    // toggling list/grid keeps each view's own position.
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()

    // Changing the order and staying at item 140 of a different list is
    // disorienting. The guard matters: without it a restore after process
    // death would be clobbered straight back to the top.
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(sort, filter, query) {
        if (!settled) {
            settled = true
            return@LaunchedEffect
        }
        listState.scrollToItem(0)
        gridState.scrollToItem(0)
    }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            state.dismissMessage()
        }
    }

    Scaffold(
        // The tab bar below is reserved by the outer Scaffold.
        contentWindowInsets = WindowInsets.statusBars,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text("Library", style = MaterialTheme.typography.titleLarge)
                            if (rows.isNotEmpty()) {
                                Text(
                                    text = subtitleFor(rows),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    actions = {
                        IconAction(Nf.SEARCH) { searching = !searching }
                        IconAction(if (settings.libraryGrid) Nf.LIST else Nf.GRID) {
                            state.setLibraryGrid(!settings.libraryGrid)
                        }
                        Box {
                            IconAction(Nf.SORT) { sortMenuOpen = true }
                            DropdownMenu(
                                expanded = sortMenuOpen,
                                onDismissRequest = { sortMenuOpen = false },
                            ) {
                                LibrarySort.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.label) },
                                        leadingIcon = {
                                            if (option == sort) NfIcon(Nf.CHECK, size = 16.dp)
                                            else Spacer(Modifier.width(16.dp))
                                        },
                                        onClick = {
                                            state.setSort(option)
                                            sortMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                        IconAction(Nf.REFRESH, spinning = syncing.isNotEmpty()) { state.syncAll() }
                        IconAction(Nf.SETTINGS, onClick = onOpenSettings)
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                )

                AnimatedVisibility(visible = searching) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = state::setQuery,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        placeholder = { Text("Title, author, series or format") },
                        leadingIcon = { NfIcon(Nf.SEARCH, size = 18.dp) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                NfIcon(
                                    Nf.CLOSE,
                                    size = 18.dp,
                                    modifier = Modifier.clickable { state.setQuery("") },
                                )
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    )
                }

                FilterRow(selected = filter, onSelect = state::setFilter)

                // A hairline that only appears while the scanner is working, so
                // background progress is visible without being a spinner in the
                // user's face.
                AnimatedVisibility(visible = scan.running) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                    )
                }

                sources.firstOrNull { it.truncated }?.let {
                    TruncationBanner(onOpenSources)
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            val stripArticles = settings.libraryIgnoreLeadingArticles
            // Derived from the very list being drawn, not a second flow: two
            // flows can land in different frames, and scrolling to an index
            // that list doesn't have yet silently lands in the wrong place.
            val index = remember(rows, sort, stripArticles) {
                LibraryIndex.buckets(rows, sort, stripArticles)
            }
            val showRail = LibraryIndex.shouldShowRail(
                rowCount = rows.size,
                bucketCount = index.size,
                sort = sort,
                searching = query.isNotBlank(),
            )
            val railWidth = if (showRail) RAIL_WIDTH else 0.dp

            when {
                sources.isEmpty() -> EmptyLibrary(onOpenSources)
                rows.isEmpty() -> NoResults(query.isNotBlank())
                settings.libraryGrid -> BookGrid(rows, state, gridState, railWidth, onOpenBook)
                else -> BookList(rows, state, listState, railWidth, onOpenBook)
            }

            if (showRail) {
                // derivedStateOf, or reading the scroll position would
                // recompose this whole Box on every frame of every scroll.
                val activeLabel by remember(index, settings.libraryGrid) {
                    derivedStateOf {
                        val first = if (settings.libraryGrid) {
                            gridState.firstVisibleItemIndex
                        } else {
                            listState.firstVisibleItemIndex
                        }
                        index.getOrNull(LibraryIndex.bucketAt(index, first))?.label
                    }
                }
                LibraryIndexRail(
                    buckets = index,
                    activeLabel = activeLabel,
                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                    onSelect = { bucket ->
                        scope.launch {
                            // Instant, never animated: animating across
                            // hundreds of rows would compose every one of them
                            // and fire its metadata request on the way past.
                            if (settings.libraryGrid) {
                                gridState.scrollToItem(bucket.firstIndex)
                            } else {
                                listState.scrollToItem(bucket.firstIndex)
                            }
                        }
                    },
                )
            }
        }
    }
}

private fun subtitleFor(rows: List<LibraryRow>): String {
    val inProgress = rows.count {
        (it.progress ?: 0f) > LibraryFiltering.MEANINGFUL_PROGRESS && it.finishedAt == null
    }
    val downloaded = rows.count { it.downloadState == DownloadState.DONE }
    return buildString {
        append("${rows.size} books")
        if (inProgress > 0) append(" · $inProgress in progress")
        if (downloaded > 0) append(" · $downloaded downloaded")
    }
}

@Composable
private fun IconAction(glyph: String, spinning: Boolean = false, onClick: () -> Unit) {
    NfIcon(
        glyph = glyph,
        size = 22.dp,
        tint = if (spinning) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .size(44.dp)
            .clickable(onClick = onClick)
            .padding(11.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FilterRow(selected: LibraryFilter, onSelect: (LibraryFilter) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LibraryFilter.entries.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(option.label) },
                colors = FilterChipDefaults.filterChipColors(),
            )
        }
    }
}

@Composable
private fun BookList(
    rows: List<LibraryRow>,
    state: LibraryState,
    listState: LazyListState,
    railWidth: Dp,
    onOpenBook: (String) -> Unit,
) {
    LazyColumn(
        state = listState,
        // contentPadding rather than a Modifier.padding, so overscroll and the
        // fling edge effect still reach the physical edge of the screen.
        contentPadding = PaddingValues(
            start = 12.dp, end = 12.dp + railWidth, top = 4.dp, bottom = 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items(rows, key = { it.bookKey }) { row ->
            // Becoming visible is the signal to fetch this book's metadata.
            LaunchedEffect(row.bookKey) {
                if (row.metadataState == MetaState.LISTING_ONLY) state.onRowVisible(row.bookKey)
            }
            BookRow(row = row, onClick = { onOpenBook(row.bookKey) })
        }
    }
}

@Composable
private fun BookRow(row: LibraryRow, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverImage(
                coverPath = row.coverPath,
                bookKey = row.bookKey,
                modifier = Modifier.size(64.dp),
            )

            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                row.author?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Spacer(Modifier.height(6.dp))

                val progress = row.progress ?: 0f
                if (progress > LibraryFiltering.MEANINGFUL_PROGRESS) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                    )
                    Spacer(Modifier.height(4.dp))
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = listOfNotNull(
                            LibraryFiltering.releaseYear(row.releaseDate),
                            when {
                                row.finishedAt != null -> "Finished"
                                progress > LibraryFiltering.MEANINGFUL_PROGRESS ->
                                    Format.remaining(progress, row.pageCount, row.isPaged)

                                row.pageCount > 0 -> Format.length(row.pageCount, row.isPaged)
                                else -> "Reading details…"
                            },
                        ).joinToString(" · "),
                        style = TimecodeStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.weight(1f))
                    RowBadges(row)
                }
            }
        }
    }
}

@Composable
private fun RowBadges(row: LibraryRow) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (row.sourceCount > 1) {
            // Worth surfacing: the same book found behind more than one link
            // shares a single position.
            Badge(Nf.LINK, row.sourceCount.toString())
        }
        when (row.downloadState) {
            DownloadState.DONE -> NfIcon(
                Nf.CHECK, size = 14.dp, tint = MaterialTheme.colorScheme.primary,
            )

            DownloadState.RUNNING, DownloadState.QUEUED -> NfIcon(
                Nf.DOWNLOAD, size = 14.dp, tint = MaterialTheme.colorScheme.secondary,
            )

            DownloadState.MISSING -> NfIcon(
                Nf.WARNING, size = 14.dp, tint = MaterialTheme.colorScheme.error,
            )

            else -> NfIcon(
                Nf.CLOUD, size = 14.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Badge(glyph: String, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        NfIcon(glyph, size = 12.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(2.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BookGrid(
    rows: List<LibraryRow>,
    state: LibraryState,
    gridState: LazyGridState,
    railWidth: Dp,
    onOpenBook: (String) -> Unit,
) {
    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 120.dp),
        contentPadding = PaddingValues(
            start = 12.dp, end = 12.dp + railWidth, top = 12.dp, bottom = 12.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // One span-1 item per book, so a grid item index equals a row index
        // and the index rail can scroll to bucket.firstIndex unchanged. A
        // full-width header added here later would break that.
        items(rows, key = { it.bookKey }) { row ->
            LaunchedEffect(row.bookKey) {
                if (row.metadataState == MetaState.LISTING_ONLY) state.onRowVisible(row.bookKey)
            }
            Column(Modifier.clickable { onOpenBook(row.bookKey) }) {
                Box {
                    CoverImage(
                        coverPath = row.coverPath,
                        bookKey = row.bookKey,
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f),
                        glyphSize = 34.dp,
                    )
                    val progress = row.progress ?: 0f
                    if (progress > LibraryFiltering.MEANINGFUL_PROGRESS) {
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(3.dp),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        row.author,
                        LibraryFiltering.releaseYear(row.releaseDate),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun EmptyLibrary(onOpenSources: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_logo),
            contentDescription = null,
            modifier = Modifier.size(96.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text("No books yet", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            text = "Paste a public Google Drive folder link and Libris Infernem will list " +
                "everything in it. Nothing is downloaded until you ask.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        Button(onClick = onOpenSources) {
            NfIcon(Nf.PLUS, size = 16.dp, tint = MaterialTheme.colorScheme.onPrimary)
            Spacer(Modifier.width(8.dp))
            Text("Add a Drive folder")
        }
    }
}

@Composable
private fun NoResults(searching: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        NfIcon(Nf.SEARCH, size = 40.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Text(
            text = if (searching) "Nothing matches that search" else "Nothing in this filter",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TruncationBanner(onOpenSources: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenSources),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NfIcon(Nf.WARNING, size = 16.dp, tint = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(10.dp))
            Text(
                text = "A folder only listed its first 50 files. Tap to retry.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}

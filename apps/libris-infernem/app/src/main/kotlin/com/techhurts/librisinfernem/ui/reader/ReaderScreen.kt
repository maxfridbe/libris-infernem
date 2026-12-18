package com.techhurts.librisinfernem.ui.reader

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.book.OpenBook
import com.techhurts.librisinfernem.data.diag.BugReport
import com.techhurts.librisinfernem.data.diag.BugReportContext
import com.techhurts.librisinfernem.data.format.TocEntry
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.ui.common.BugReportDialog
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.Nf
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

/**
 * The reader.
 *
 * Immersive by default — a book should be the whole screen, with nothing
 * competing for attention. The chrome appears on a deliberate tap in the centre
 * band and fades away again, the same pattern the audiobook original used for
 * its full-screen cover.
 *
 * Every touch that reaches this screen goes through [TouchGuard] first, which is
 * what makes it possible to hold a tablet by the edge without turning pages.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    bookKey: String,
    startLocator: String?,
    settings: Settings,
    onBack: () -> Unit,
    onOpenReadingSettings: () -> Unit,
    onDownload: () -> Unit,
    viewModel: ReaderViewModel = viewModel(),
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    var chromeVisible by remember { mutableStateOf(false) }
    var showToc by remember { mutableStateOf(false) }
    var refusal by remember { mutableStateOf<GuardedTouch?>(null) }
    var renderError by remember(state.book, state.unit) { mutableStateOf<String?>(null) }
    var bugReportFile by remember { mutableStateOf<File?>(null) }
    var pagedZoomed by remember(state.book, state.unit) { mutableStateOf(false) }

    LaunchedEffect(bookKey) { viewModel.open(bookKey, startLocator) }

    // Reading is a long, still activity; a screen that dims mid-page is the
    // one interruption a reader notices most.
    DisposableEffect(settings.keepScreenOnWhileReading) {
        view.keepScreenOn = settings.keepScreenOnWhileReading
        onDispose { view.keepScreenOn = false }
    }

    // The position must survive backing out, and the debounced save would not.
    DisposableEffect(Unit) { onDispose { viewModel.saveAndCheckpoint() } }

    // A refused touch says why, briefly — otherwise the guard feels like a bug
    // rather than a feature the first time it stops something.
    LaunchedEffect(refusal) {
        if (refusal != null) {
            kotlinx.coroutines.delay(1_400)
            refusal = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(readerBackground(state, settings.readerTheme))
            .guardedTaps(settings.touchGuard) { touch ->
                // A swipe turns exactly one page, whatever its speed.
                //
                // The document itself is no longer scrollable by touch: a
                // flung multi-column body is tens of thousands of pixels wide
                // and the engine cannot rasterise it fast enough to keep up,
                // so the page goes blank and then reappears. One page per
                // swipe keeps every movement small enough to stay drawn — and
                // is what a book does anyway.
                if (touch.swipe != TouchGuard.Swipe.NONE) {
                    // When a fixed page (PDF/comic) is zoomed in, dragging pans
                    // across the page; PagedReader itself turns pages only when
                    // the user is already at an edge and continues panning.
                    if (state.isPaged && pagedZoomed) return@guardedTaps

                    val forward = when (touch.swipe) {
                        TouchGuard.Swipe.LEFT, TouchGuard.Swipe.UP -> true
                        else -> false
                    }
                    val isHorizontalSwipe =
                        touch.swipe == TouchGuard.Swipe.LEFT ||
                            touch.swipe == TouchGuard.Swipe.RIGHT
                    // A sideways flick on a downward-paging book, or vice
                    // versa, is not the gesture for turning it. Fixed-layout
                    // pages always turn horizontally.
                    val matchesDirection = if (state.isPaged) {
                        isHorizontalSwipe
                    } else {
                        settings.readerTypography.layout.isHorizontal == isHorizontalSwipe
                    }
                    if (matchesDirection && (state.isPaged || settings.readerTypography.paginated)) {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        turnPage(viewModel, state, forward)
                    }
                    return@guardedTaps
                }

                if (!touch.accepted) {
                    // A refusal is not worth interrupting a page for. The grip
                    // zone especially: a hand resting on the edge refuses
                    // constantly and by design, and saying so every time is the
                    // distraction rather than the help. What remains is shown
                    // out of the way at the top, where the eye is not reading.
                    if (touch.verdict == TouchGuard.Verdict.HELD_TOO_LONG) refusal = touch
                    return@guardedTaps
                }
                // While zoomed into a PDF/comic, don't let edge taps turn pages
                // accidentally (e.g. while tapping to zoom out); centre tap still
                // toggles the chrome.
                if (state.isPaged && pagedZoomed && touch.zone != TouchGuard.Zone.MENU) {
                    return@guardedTaps
                }
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                when (touch.zone) {
                    TouchGuard.Zone.PREVIOUS -> turnPage(viewModel, state, forward = false)
                    TouchGuard.Zone.NEXT -> turnPage(viewModel, state, forward = true)
                    TouchGuard.Zone.MENU -> chromeVisible = !chromeVisible
                }
            },
    ) {
        when {
            // Everything that isn't the book itself is app chrome, and has to
            // sit on the app's own surface. Drawn over the reader's page colour
            // it would be grey-on-white in the light theme — technically
            // present, effectively invisible.
            state.fetching != null -> ChromePane { FetchingPane(state) }
            state.loading -> ChromePane {
                Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            }

            state.locked != null -> ChromePane { LockedPane(state.locked!!, state.title, onBack) }
            state.error != null -> ChromePane { ErrorPane(state.error!!, onBack, onDownload) }

            // The page keeps clear of the notch and the navigation bar.
            //
            // The reader is immersive in the sense that its own chrome is
            // hidden, not in the sense that the system's is: the status and
            // navigation bars are still there, and text running under them is
            // text that cannot be read. Insetting the page costs a little
            // height and is the difference between a full page and a page with
            // its first and last lines obscured.
            else -> Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
                when (val book = state.book) {
                is OpenBook.Reflowable -> WebViewReader(
                    book = book,
                    unit = state.unit,
                    theme = settings.readerTheme,
                    typography = settings.readerTypography,
                    styleMode = settings.readerStyleMode,
                    allowTextSelection = settings.allowTextSelection,
                    restoreFraction = state.unitFraction,
                    onProgress = { fraction, _ -> viewModel.reportFraction(fraction) },
                    onReachedEnd = { viewModel.nextUnit() },
                    onReachedStart = { viewModel.previousUnit() },
                    onRenderError = { renderError = it },
                )

                is OpenBook.Paged -> PagedReader(
                    book = book,
                    page = state.unit,
                    theme = settings.readerTheme,
                    onZoomChanged = { pagedZoomed = it },
                    onNextPage = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        viewModel.nextUnit()
                    },
                    onPreviousPage = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        viewModel.previousUnit()
                    },
                )

                else -> Unit
                }
            }
        }

        // ---- markup error banner (dismissible) ------------------------------

        AnimatedVisibility(
            visible = renderError != null && !chromeVisible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            renderError?.let { message ->
                RenderErrorBanner(
                    message = message,
                    onReportBug = {
                        val app = context.applicationContext as? LibrisApp ?: return@RenderErrorBanner
                        scope.launch {
                            bugReportFile = BugReport.create(
                                app = app,
                                settings = settings,
                                bugContext = BugReportContext(
                                    source = "reader_render_error",
                                    errorSummary = message,
                                    bookTitle = state.title,
                                    bookFormat = state.book?.metadata?.format?.name,
                                    unit = state.unit,
                                    unitCount = state.unitCount,
                                ),
                            )
                        }
                    },
                    onDismiss = { renderError = null },
                )
            }
        }

        // ---- chrome ---------------------------------------------------------

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderTopBar(
                title = state.title,
                subtitle = viewModel.currentTocTitle() ?: state.author,
                canShare = ShareBook.canShare(state.localFile),
                onBack = onBack,
                onShare = {
                    state.localFile?.let {
                        ShareBook.share(context, it, state.title, state.fileName)
                    }
                },
                onDownloadToShare = onDownload,
            )
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            ReaderBottomBar(
                state = state,
                onSeek = viewModel::seekTo,
                onPrevious = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    turnPage(viewModel, state, forward = false)
                },
                onNext = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    turnPage(viewModel, state, forward = true)
                },
                onToc = { showToc = true },
                onQuickSettings = onOpenReadingSettings,
                onBookmark = {
                    viewModel.addBookmark(viewModel.currentTocTitle().orEmpty())
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                },
            )
        }

        // A thin progress line stays visible even with the chrome hidden: it is
        // the one piece of state worth knowing without asking for it.
        if (!chromeVisible && state.book != null) {
            LinearProgressIndicator(
                progress = { state.progress },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(2.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                trackColor = Color.Transparent,
            )
        }

        refusal?.let { touch ->
            RefusalToast(
                touch,
                Modifier.align(Alignment.TopCenter).statusBarsPadding(),
            )
        }
    }

    if (showToc) {
        ModalBottomSheet(
            onDismissRequest = { showToc = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            TocSheet(
                toc = state.toc,
                currentUnit = state.unit,
                unitOf = viewModel::unitOf,
                onSelect = {
                    viewModel.goToLocator(it.locator)
                    showToc = false
                },
            )
        }
    }

    bugReportFile?.let { file ->
        BugReportDialog(
            file = file,
            errorSummary = renderError,
            onDismiss = { bugReportFile = null },
        )
    }
}

@Composable
private fun RenderErrorBanner(
    message: String,
    onReportBug: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NfIcon(Nf.WARNING, size = 18.dp, tint = MaterialTheme.colorScheme.onErrorContainer)
                Text(
                    text = "Markup error in this chapter",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = onReportBug) {
                    Text("Report bug", color = MaterialTheme.colorScheme.onErrorContainer)
                }
                TextButton(onClick = onDismiss) {
                    Text("Dismiss", color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
    }
}

private fun turnPage(viewModel: ReaderViewModel, state: ReaderState, forward: Boolean) {
    // Reflowable books turn inside the document until it runs out, at which
    // point the engine reports back and the spine advances; fixed formats have
    // no inside to turn within.
    if (state.isPaged) {
        if (forward) viewModel.nextUnit() else viewModel.previousUnit()
    } else {
        ReaderPageTurns.request(forward)
    }
}

/**
 * A one-slot channel between the gesture layer and the WebView.
 *
 * The turn has to run as JavaScript inside the live document, which the
 * composable owns; this is how the tap that happened outside it gets in.
 */
object ReaderPageTurns {
    private var turn: ((Boolean) -> Unit)? = null
    private var seek: ((Float) -> Unit)? = null

    fun bind(onTurn: (Boolean) -> Unit, onSeek: (Float) -> Unit) {
        turn = onTurn
        seek = onSeek
    }

    fun unbind() {
        turn = null
        seek = null
    }

    fun request(forward: Boolean) { turn?.invoke(forward) }

    /** Jump to a fraction of the *current* document, 0-1. */
    fun seekWithin(fraction: Float) { seek?.invoke(fraction) }
}

@Composable
private fun readerBackground(state: ReaderState, theme: ReaderTheme): Color =
    if (state.isPaged) MaterialTheme.colorScheme.surface
    else Color(android.graphics.Color.parseColor(theme.background))

// ---- panes -----------------------------------------------------------------

/** The app's surface, for the states that are not a page of a book. */
@Composable
private fun ChromePane(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        content()
    }
}

@Composable
private fun FetchingPane(state: ReaderState) {
    val fetching = state.fetching ?: return
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NfIcon(Nf.CLOUD_DOWNLOAD, size = 48.dp)
        Spacer(Modifier.height(16.dp))
        Text(state.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            "Getting the book",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        if (fetching.total > 0) {
            LinearProgressIndicator(
                progress = { fetching.fraction },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "${Format.bytes(fetching.fetched)} of ${Format.bytes(fetching.total)}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            // No Content-Length, so there is no honest fraction to draw.
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text(
                Format.bytes(fetching.fetched),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "Kept for a month so it opens straight away next time.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun LockedPane(reason: String, title: String, onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NfIcon(Nf.WARNING, size = 40.dp, tint = MaterialTheme.colorScheme.tertiary)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(12.dp))
        Text(
            reason,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        TextButton(onClick = onBack) { Text("Back to the library") }
    }
}

@Composable
private fun ErrorPane(error: String, onBack: () -> Unit, onDownload: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NfIcon(Nf.WARNING, size = 40.dp, tint = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(16.dp))
        Text(error, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack) { Text("Back") }
            TextButton(onClick = onDownload) { Text("Download a copy") }
        }
    }
}

@Composable
private fun RefusalToast(touch: GuardedTouch, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.padding(24.dp),
        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.92f),
        shape = MaterialTheme.shapes.large,
    ) {
        Text(
            touch.verdict.explanation,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.inverseOnSurface,
        )
    }
}

// ---- bars ------------------------------------------------------------------

@Composable
private fun ReaderTopBar(
    title: String,
    subtitle: String?,
    canShare: Boolean,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onDownloadToShare: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack, contentPadding = PaddingValues(8.dp)) {
                NfIcon(Nf.BACK, size = 20.dp)
            }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                subtitle?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            TextButton(
                onClick = if (canShare) onShare else onDownloadToShare,
                contentPadding = PaddingValues(8.dp),
            ) {
                NfIcon(
                    Nf.SHARE,
                    size = 20.dp,
                    // Dimmed rather than hidden: the button explains that
                    // sharing needs a downloaded copy, instead of vanishing.
                    tint = if (canShare) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                )
            }
        }
    }
}

@Composable
private fun ReaderBottomBar(
    state: ReaderState,
    onSeek: (Float) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToc: () -> Unit,
    onQuickSettings: () -> Unit,
    onBookmark: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 3.dp,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            Slider(
                value = state.progress.coerceIn(0f, 1f),
                onValueChange = onSeek,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    positionLabel(state),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onToc, contentPadding = PaddingValues(8.dp)) {
                        NfIcon(Nf.LIST, size = 20.dp)
                    }
                    TextButton(onClick = onBookmark, contentPadding = PaddingValues(8.dp)) {
                        NfIcon(Nf.BOOKMARK, size = 20.dp)
                    }
                    TextButton(onClick = onQuickSettings, contentPadding = PaddingValues(8.dp)) {
                        NfIcon(Nf.TEXT_SIZE, size = 20.dp)
                    }
                }
            }

            // Explicit page turns, for when tapping the page is the wrong tool:
            // a zoomed-in PDF, a hand that keeps landing in the grip zone, or
            // simply not wanting to guess where the tap targets are. These are
            // ordinary buttons and bypass the touch guard entirely — pressing a
            // button is already a deliberate act.
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onPrevious,
                    enabled = state.unit > 0 || state.unitFraction > 0f,
                    modifier = Modifier.weight(1f),
                ) {
                    NfIcon(Nf.STEP_BACKWARD, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Previous")
                }
                OutlinedButton(
                    onClick = onNext,
                    enabled = state.unit < state.unitCount - 1 || state.unitFraction < 1f,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Next")
                    Spacer(Modifier.width(8.dp))
                    NfIcon(Nf.STEP_FORWARD, size = 16.dp)
                }
            }
        }
    }
}

/** "Page 12 of 340" for fixed books, a percentage for ones without real pages. */
internal fun positionLabel(state: ReaderState): String = when {
    state.isPaged -> "Page ${state.unit + 1} of ${state.unitCount}"
    state.unitCount > 1 -> "${(state.progress * 100).roundToInt()}% · section ${state.unit + 1} of ${state.unitCount}"
    else -> "${(state.progress * 100).roundToInt()}%"
}

// ---- sheets ----------------------------------------------------------------

@Composable
private fun TocSheet(
    toc: List<TocEntry>,
    currentUnit: Int,
    /** Where an entry sits in the same terms as [currentUnit]. */
    unitOf: (String) -> Int,
    onSelect: (TocEntry) -> Unit,
) {
    val listState = rememberLazyListState()

    // Open on where you are, not at the top — a 60-chapter contents list that
    // always starts at chapter one is useless mid-book.
    LaunchedEffect(toc, currentUnit) {
        val index = toc.indexOfLast { unitOf(it.locator) <= currentUnit }
        if (index > 0) listState.scrollToItem(index)
    }

    if (toc.isEmpty()) {
        Text(
            "This book has no table of contents.",
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        return
    }

    LazyColumn(state = listState, modifier = Modifier.fillMaxWidth()) {
        items(toc) { entry ->
            TextButton(
                onClick = { onSelect(entry) },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = (16 + entry.depth * 16).dp, end = 16.dp, top = 12.dp, bottom = 12.dp,
                ),
            ) {
                Text(
                    entry.title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Start,
                    maxLines = 2,
                )
            }
        }
    }
}

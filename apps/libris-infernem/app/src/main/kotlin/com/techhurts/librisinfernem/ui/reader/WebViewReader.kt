package com.techhurts.librisinfernem.ui.reader

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.techhurts.librisinfernem.data.book.DocumentType
import com.techhurts.librisinfernem.data.book.MimeTypes
import com.techhurts.librisinfernem.data.book.OpenBook
import com.techhurts.librisinfernem.data.book.normalise
import java.io.ByteArrayInputStream
import kotlinx.coroutines.runBlocking

/**
 * Renders EPUB, HTML and converted MOBI.
 *
 * A WebView is the right engine here and not a compromise: these formats *are*
 * HTML, and every reading control the requirements ask for — light/dark/easy on
 * the eyes, font scaling, margins, pagination — is a stylesheet, applied
 * instantly to a laid-out document without re-parsing the book.
 *
 * The book is served from a synthetic origin so relative hrefs, images and
 * stylesheets resolve normally; nothing is written to disk and nothing is
 * fetched from the network.
 */
object WebViewReader {
    /** Requests under this host are answered from the book, never the network. */
    const val ORIGIN = "https://book.libris.local/"
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun WebViewReader(
    book: OpenBook.Reflowable,
    /**
     * Which window to show — not a spine document. A long chapter is several
     * windows, and the reader walks between them the same way it walks between
     * chapters, so a boundary crossing looks like an ordinary page turn.
     */
    unit: Int,
    theme: ReaderTheme,
    typography: ReaderTypography,
    styleMode: ReaderStyleMode,
    allowTextSelection: Boolean,
    /** Fraction 0-1 within the current window to restore on load. */
    restoreFraction: Float,
    onProgress: (fraction: Float, charOffset: Int) -> Unit,
    onReachedEnd: () -> Unit,
    onReachedStart: () -> Unit,
    onRenderError: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val currentProgress by rememberUpdatedState(onProgress)
    val currentRenderError by rememberUpdatedState(onRenderError)
    // Read from inside the WebViewClient, which outlives any one composition.
    val currentTheme by rememberUpdatedState(theme)
    val currentTypography by rememberUpdatedState(typography)
    val currentMode by rememberUpdatedState(styleMode)
    // Read at load time, not at construction time. The client below outlives
    // every window the reader walks through, so a captured fraction is frozen
    // at whatever the position happened to be when the book was first opened —
    // which meant turning *back* into a window always landed on its first page
    // instead of its last, and one more swipe fell out of it again.
    val currentRestore by rememberUpdatedState(restoreFraction)
    /*
     * Whether the page on screen is the one the reader is currently in.
     *
     * A window being torn down goes on reporting where it was scrolled to, and
     * those reports arrive *after* the move to the next window has been
     * decided. Believing them saves the old page's position as the new
     * window's, so turning one page forward out of page twenty landed twenty
     * pages into the next window.
     */
    val settled = remember { mutableStateOf(false) }
    val webView = remember { mutableWebView() }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                webView.value = this

                // Match the parent explicitly. A WebView left to size itself
                // from its content, showing a document sized in `vh`, has a
                // circular definition: the view's height comes from the page
                // and the page's height comes from the viewport. It settles at
                // a stable, tiny fixed point — a book rendered in a strip forty
                // pixels tall — which looks exactly like a page that failed to
                // load.
                layoutParams = android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(Color.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.blockNetworkLoads = true
                settings.textZoom = textZoomFor(typography)
                // The reader owns scaling; the platform's own pinch-zoom would
                // fight the CSS pagination and break the column layout.
                settings.builtInZoomControls = false
                settings.setSupportZoom(false)

                // The page's own errors are otherwise invisible: a book that
                // renders blank because of one bad stylesheet looks identical
                // to one that never loaded at all.
                webChromeClient = object : android.webkit.WebChromeClient() {
                    override fun onConsoleMessage(
                        message: android.webkit.ConsoleMessage,
                    ): Boolean {
                        android.util.Log.d(
                            "ReaderWebView",
                            message.message() + " (" + message.sourceId() + ":" +
                                message.lineNumber() + ")",
                        )
                        return true
                    }
                }

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView,
                        request: WebResourceRequest,
                    ): WebResourceResponse? {
                        val url = request.url.toString()
                        if (!url.startsWith(WebViewReader.ORIGIN)) {
                            // Anything off-origin is a tracker or a broken link;
                            // an empty response is better than a network hit.
                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        }
                        val path = normalise(url.removePrefix(WebViewReader.ORIGIN))

                        // A window is not a file in the book; it is a slice of
                        // one, rebuilt into a whole document so the renderer
                        // and everything downstream can stay ignorant of the
                        // fact that a long chapter was divided.
                        if (book.paged.isWindowPath(path)) {
                            val index = book.paged.indexOfPath(path)
                            val document = index?.let { book.paged.documentFor(it) }
                            if (document != null) {
                                return WebResourceResponse(
                                    DocumentType.of("window.xhtml", document.toByteArray()),
                                    "utf-8",
                                    ByteArrayInputStream(document.toByteArray()),
                                )
                            }
                        }

                        // Refusing the stylesheet is how "ignore the book's
                        // styling" is actually kept: blocking it at the source
                        // beats trying to out-specify it rule by rule, which is
                        // a contest the publisher can always win with one more
                        // class selector.
                        if (currentMode == ReaderStyleMode.STRIPPED &&
                            MimeTypes.of(path) == "text/css"
                        ) {
                            return WebResourceResponse(
                                "text/css", "utf-8", ByteArrayInputStream(ByteArray(0)),
                            )
                        }

                        val bytes = runBlocking { book.resources.open(path) }
                        if (bytes == null) {
                            android.util.Log.w("ReaderWebView", "missing entry: " + path)
                            return null
                        }
                        return WebResourceResponse(
                            // The content decides, not the extension — see
                            // DocumentType for why either parser alone renders
                            // some real books as a blank page.
                            DocumentType.of(path, bytes),
                            "utf-8",
                            ByteArrayInputStream(bytes),
                        )
                    }

                    override fun onPageFinished(view: WebView, url: String) {
                        settled.value = true
                        // The style is applied here as well as on change,
                        // because pagination needs the view's real height and
                        // the effect below runs before the view has been laid
                        // out — leaving every book scrolling instead of turning.
                        view.evaluateJavascript(
                            ReaderScript.applyStyle(
                                ReaderStyle.css(currentTheme, currentTypography, currentMode),
                            ),
                            null,
                        )
                        view.evaluateJavascript(
                            ReaderScript.onLoaded(
                                restoreFraction = currentRestore,
                                paginated = currentTypography.paginated,
                                columnsPerPage =
                                    if (currentTypography.layout == PageLayout.TWO_COLUMN) 2 else 1,
                                horizontal = currentTypography.layout.isHorizontal,
                                stripStyles = currentMode == ReaderStyleMode.STRIPPED,
                            ),
                            null,
                        )
                    }
                }

                addJavascriptInterface(
                    ReaderBridge(
                        onProgress = { fraction, offset ->
                            if (settled.value) currentProgress(fraction, offset)
                        },
                        // The moment a turn is handed to the next window,
                        // this page stops being the authority on where the
                        // reader is — before the load has even been asked for.
                        // Otherwise the tail of its own turn animation reports
                        // a position that is then restored into the window
                        // being moved to.
                        onReachedEnd = { settled.value = false; onReachedEnd() },
                        onReachedStart = { settled.value = false; onReachedStart() },
                        onRenderError = { msg ->
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                currentRenderError(msg)
                            }
                        },
                    ),
                    "LibrisReader",
                )

                // Text selection is the other thing a resting thumb triggers, so
                // it obeys the same setting as page turns.
                setOnLongClickListener { !allowTextSelection }
                isLongClickable = allowTextSelection
            }
        },
        update = { view ->
            view.isLongClickable = allowTextSelection
            // Applied to the live view rather than baked into the page, so
            // changing the size restyles what is on screen without reloading
            // it and losing the reader's place.
            view.settings.textZoom = textZoomFor(typography)
        },
    )

    // Loading a document and restyling one are deliberately separate effects:
    // changing the theme mid-page must not reload the page and lose the
    // reading position, which is the whole point of injecting CSS.
    //
    // Keyed on the view as well as the book: the factory that creates the
    // WebView runs during layout, which is *after* this composition, so an
    // effect keyed only on the book fires while there is still nothing to load
    // into — and the reader sits on a blank page for ever.
    LaunchedEffect(book, unit, webView.value) {
        val view = webView.value ?: return@LaunchedEffect
        if (unit !in 0 until book.paged.size) return@LaunchedEffect
        // Loaded relative to the document the window came from, so relative
        // links and images inside the text still resolve.
        val base = book.spine.getOrNull(
            book.paged.windows.getOrNull(unit)?.spineIndex ?: 0
        ).orEmpty()
        val directory = base.substringBeforeLast('/', "")
        val prefix = if (directory.isBlank()) "" else "$directory/"
        settled.value = false
        view.loadUrl(WebViewReader.ORIGIN + prefix + book.paged.pathFor(unit))
    }

    LaunchedEffect(theme, typography, styleMode, webView.value) {
        val view = webView.value ?: return@LaunchedEffect
        view.setBackgroundColor(Color.parseColor(theme.background))
        view.evaluateJavascript(
            ReaderScript.applyStyle(ReaderStyle.css(theme, typography, styleMode)), null,
        )
    }

    // Taps land on the Box outside this view, so the turn arrives through the
    // channel rather than as a gesture on the WebView itself.
    DisposableEffect(webView.value) {
        ReaderPageTurns.bind(
            onTurn = { forward ->
                webView.value?.evaluateJavascript(ReaderScript.turn(forward), null)
            },
            onSeek = { fraction ->
                webView.value?.evaluateJavascript(ReaderScript.goTo(fraction), null)
            },
        )
        onDispose { ReaderPageTurns.unbind() }
    }

    DisposableEffect(Unit) {
        onDispose {
            webView.value?.destroy()
            webView.value = null
        }
    }
}

private fun mutableWebView() = androidx.compose.runtime.mutableStateOf<WebView?>(null)

/**
 * Text size as a percentage for the WebView's own zoom.
 *
 * Clamped to the range the engine accepts; a font scale outside it would be
 * silently ignored rather than clipped, which is worse.
 */
internal fun textZoomFor(typography: ReaderTypography): Int =
    (typography.fontScale * 100).toInt().coerceIn(50, 300)

/** The bridge the injected script reports back through. */
private class ReaderBridge(
    private val onProgress: (Float, Int) -> Unit,
    private val onReachedEnd: () -> Unit,
    private val onReachedStart: () -> Unit,
    private val onRenderError: (String) -> Unit,
) {
    @android.webkit.JavascriptInterface
    fun progress(fraction: Float, charOffset: Int) = onProgress(fraction, charOffset)

    @android.webkit.JavascriptInterface
    fun reachedEnd() = onReachedEnd()

    @android.webkit.JavascriptInterface
    fun reachedStart() = onReachedStart()

    @android.webkit.JavascriptInterface
    fun renderError(message: String) = onRenderError(message)
}

/**
 * The JavaScript injected into every document.
 *
 * Kept as plain strings built by pure functions so the whole of it is
 * inspectable — and so [ReaderStyle] can be unit-tested without a WebView.
 */
object ReaderScript {

    private const val STYLE_ID = "libris-reader-style"

    fun applyStyle(css: String): String = """
        (function() {
          try {
            var el = document.getElementById('$STYLE_ID');
            if (!el) {
              // createElementNS, not createElement.
              //
              // EPUB chapters are XHTML, and in an XML document
              // createElement() produces an element in the *null* namespace —
              // a <style> that is not the HTML <style> element and that the
              // browser therefore ignores completely. Every rule below was
              // silently discarded for exactly the documents that needed them,
              // which is why publisher CSS kept winning and covers kept
              // rendering with no height.
              el = document.createElementNS('http://www.w3.org/1999/xhtml', 'style');
              el.setAttribute('id', '$STYLE_ID');
              // A document without a <head> is not hypothetical: EPUB cover
              // pages are often a bare <svg> root, and appending to a null head
              // throws before anything is styled.
              var host = document.head
                || document.getElementsByTagName('head')[0]
                || document.documentElement
                || document.body;
              if (!host) return;
              host.appendChild(el);
            }
            el.textContent = ${css.asJsString()};
            // The type size and the margins both change how many columns the
            // text occupies, so the measured end of the content is stale the
            // moment the stylesheet is replaced.
            if (window.__librisRemeasure) window.__librisRemeasure();
          } catch (e) {
            console.log('style injection failed: ' + e);
          }
        })();
    """.trimIndent()

    /** Restores position, then reports progress as the reader moves. */
    fun onLoaded(
        restoreFraction: Float,
        paginated: Boolean,
        columnsPerPage: Int,
        horizontal: Boolean,
        stripStyles: Boolean,
        turnMs: Int = TURN_MS,
    ): String = """
        (function() {
          try {
          var paginated = $paginated;
          // Sideways pages ride a multi-column body; downward pages are an
          // ordinary document scrolled a screen at a time. The direction
          // decides which element scrolls and along which axis, and every
          // measurement below follows from it.
          var horizontal = $horizontal;

          /*
           * Inline SVG collapses to nothing, and takes the illustration with it.
           *
           * An <svg> in the document tree is not a replaced element, so it does
           * not size itself from its viewBox the way an <img> sizes from its
           * pixels. Its auto height resolves against the containing block, and
           * inside a block of auto height that is zero. Publishers write
           * `<svg viewBox="0 0 1200 1600"><image …/></svg>` and rely on the
           * reading system giving every page a definite height — which is a
           * fair assumption about a paginated reader and false while a document
           * is being measured.
           *
           * The ratio is right there in the viewBox, so it is supplied as the
           * aspect-ratio the element should have had. Only elements that
           * actually came out with no height are touched: an SVG the publisher
           * sized correctly is left exactly as it is.
           */
          function fixCollapsedSvg() {
            var repaired = 0;
            var all = document.querySelectorAll('svg');
            for (var i = 0; i < all.length; i++) {
              var svg = all[i];
              if (svg.getBoundingClientRect().height >= 1) continue;
              var box = svg.getAttribute('viewBox');
              if (!box) continue;
              var parts = box.trim().split(/[\s,]+/);
              var w = parseFloat(parts[2]);
              var h = parseFloat(parts[3]);
              if (!(w > 0 && h > 0)) continue;
              // The height is computed here rather than left to CSS. Asking
              // for `height: auto` with an aspect-ratio relies on the element
              // being treated as having a preferred ratio, which an inline SVG
              // root is not reliably; measuring the width and multiplying is
              // arithmetic, and arithmetic works everywhere.
              var width = svg.getBoundingClientRect().width;
              if (!(width > 0) && svg.parentElement) {
                width = svg.parentElement.getBoundingClientRect().width;
              }
              if (!(width > 0)) width = document.body.clientWidth;
              if (!(width > 0)) continue;

              // Inline is the SVG default, and width and height do not apply to
              // a non-replaced inline box.
              svg.style.display = 'block';
              svg.style.width = width + 'px';
              svg.style.height = (width * h / w) + 'px';
              repaired++;
            }
            return repaired;
          }
          // The columns live on <body>, and <html> is fixed and clipped — so
          // when paginated it is the body that scrolls, not the window.
          // Measuring the window instead reports no extent at all, and every
          // page turn then silently does nothing.
          /*
           * In a paginated book the body is a fixed window that the reader
           * moves; only free scrolling lets the document move itself. That is
           * what keeps a fast swipe from outrunning the engine's rasteriser and
           * leaving the page blank.
           */
          var scroller = paginated ? document.body : document.documentElement;
          function extent() {
            if (horizontal) return scroller.scrollWidth - scroller.clientWidth;
            return paginated
              ? scroller.scrollHeight - scroller.clientHeight
              : scroller.scrollHeight - window.innerHeight;
          }
          function position() {
            if (horizontal) return scroller.scrollLeft;
            return paginated ? scroller.scrollTop : window.scrollY;
          }
          /*
           * The distance between one column and the next, read from the layout
           * rather than assumed.
           *
           * Computing it from the CSS by hand means reproducing the engine's
           * arithmetic — how `vw` resolves, what the padding did, how a
           * fractional column was rounded — and being wrong by a few pixels is
           * not a rounding error to a reader: every page turn drifts a little
           * further and text is clipped mid-word. The engine has already
           * resolved all of it, so ask it.
           */
          /*
           * Inline styling, which no request interception can catch.
           *
           * A <style> block in the document and a style="" attribute on an
           * element both live in the file itself. Left alone they would be the
           * only styling that survived stripping, which is the opposite of what
           * was asked for. Ours is spared by its id.
           */
          function stripPublisherStyles() {
            var blocks = document.querySelectorAll('style, link[rel="stylesheet"]');
            for (var i = 0; i < blocks.length; i++) {
              if (blocks[i].id === '$STYLE_ID') continue;
              blocks[i].parentNode && blocks[i].parentNode.removeChild(blocks[i]);
            }
            var styled = document.querySelectorAll('[style]');
            for (var j = 0; j < styled.length; j++) {
              styled[j].removeAttribute('style');
            }
          }

          function styleRuleCount() {
            var el = document.getElementById('$STYLE_ID');
            try { return el && el.sheet ? el.sheet.cssRules.length : -1; } catch (e) { return -2; }
          }

          function describeFirstChild() {
            var el = document.body.firstElementChild;
            if (!el) return 'none';
            var box = el.getBoundingClientRect();
            var style = window.getComputedStyle(el);
            return el.tagName + ':' + Math.round(box.width) + 'x' + Math.round(box.height)
              + ':' + style.display + ':' + style.height;
          }

          function pageStep() {
            // Downward pages step by a whole screen; free scrolling keeps a
            // couple of lines of overlap so the eye can pick up the thread.
            if (!horizontal) {
              return paginated ? scroller.clientHeight : window.innerHeight * 0.92;
            }
            /*
             * The pitch is the scroller's own visible width, and nothing else.
             *
             * Not the viewport: the body is a little narrower than the screen.
             * Not the computed column-width either — that property reports what
             * was *asked for*, and `column-width` is a minimum, so the column
             * the engine actually laid out is as wide as the content box. Both
             * were tried; both were out by thirteen pixels a page, which after
             * ten turns is half a column of clipped text.
             *
             * The stylesheet sets the gap to exactly twice the side padding, so
             *
             *     pitch = content + gap = (client - 2p) + 2p = client
             *
             * which is measured, not derived, and stays right whatever the
             * margin setting happens to be.
             */
            return scroller.clientWidth * $columnsPerPage;
          }

          /*
           * The last page with words on it, which is not the last page you can
           * scroll to.
           *
           * A multi-column body is wider than its text. The right-hand padding,
           * and whatever slack the final column leaves, add a strip that
           * scrolls but holds nothing — so turning to the end of a window, or
           * restoring a position at the end of one, lands on a page that is
           * genuinely blank. Blank is the one thing a page turn must never look
           * like, because it is indistinguishable from the book having failed
           * to load.
           *
           * Measured from the last laid-out child rather than assumed, and
           * cached, because it is read on every scroll frame but only changes
           * when the text is laid out again.
           */
          var pageMax = null;
          window.__librisRemeasure = function() { pageMax = null; };
          window.addEventListener('resize', window.__librisRemeasure);
          function measureLastPage() {
            var step = pageStep();
            if (!paginated || step <= 0) return extent();
            var kids = document.body.children;
            var edge = 0;
            for (var i = kids.length - 1; i >= 0; i--) {
              // Skip anything that was never laid out: a trailing empty div is
              // common and would place the end of the book past its last word.
              if (!kids[i].getClientRects().length) continue;
              var box = kids[i].getBoundingClientRect();
              edge = position() + (horizontal ? box.right : box.bottom);
              break;
            }
            if (!(edge > 0)) return extent();
            var page = Math.floor((edge - 1) / step) * step;
            return Math.max(0, Math.min(extent(), page));
          }
          function lastPage() {
            if (pageMax === null) pageMax = measureLastPage();
            return pageMax;
          }

          function scrollTo(offset) {
            if (horizontal) scroller.scrollLeft = offset;
            else if (paginated) scroller.scrollTop = offset;
            else window.scrollTo(0, offset);
          }

          /*
           * Where the page is *going*, which is not the same as where it is.
           *
           * Animating a turn used to be impossible to do safely, because the
           * next turn read the live scroll position and a position read
           * mid-flight carried the animation's own error forward for ever. The
           * answer is not to stop animating but to stop asking the scrollbar
           * where the reader is: this is the authority, the animation merely
           * catches up to it, and a turn taken during one starts from the page
           * it was already heading to.
           */
          var target = null;
          var animation = null;

          function settledPosition() {
            return target === null ? position() : target;
          }

          function animateTo(to, duration) {
            target = to;
            if (animation) { cancelAnimationFrame(animation); animation = null; }
            if (!(duration > 0)) { scrollTo(to); report(); return; }

            var from = position();
            var distance = to - from;
            if (Math.abs(distance) < 1) { scrollTo(to); report(); return; }
            var startedAt = null;

            function frame(now) {
              if (startedAt === null) startedAt = now;
              var t = Math.min(1, (now - startedAt) / duration);
              // Ease in and out: a page that starts and stops gently reads as
              // paper being moved, where a linear slide reads as a machine.
              var eased = t < 0.5
                ? 4 * t * t * t
                : 1 - Math.pow(-2 * t + 2, 3) / 2;
              scrollTo(from + distance * eased);
              if (t < 1) {
                animation = requestAnimationFrame(frame);
              } else {
                animation = null;
                report();
              }
            }
            animation = requestAnimationFrame(frame);
          }
          function report() {
            var max = lastPage();
            var fraction = max > 0 ? position() / max : 0;
            var chars = document.body.textContent ? document.body.textContent.length : 0;
            LibrisReader.progress(fraction, Math.round(fraction * chars));
          }
          window.__librisGo = function(fraction) {
            var to = extent() * fraction;
            // Snap on restore too, not only on turning. A saved position is a
            // fraction of the book and lands wherever it lands; without this,
            // resuming drops you between two columns and every page after it
            // inherits the offset.
            if (paginated) {
              var step = pageStep();
              if (step > 0) to = Math.round(to / step) * step;
              to = Math.min(to, lastPage());
            }
            // Restoring is not a page turn and should not look like one.
            animateTo(to, 0);
            // What is actually under the reader's eyes after restoring. A page
            // that measures correctly and still shows nothing is a different
            // fault from one that never laid out, and only this tells them
            // apart.
            // Whether anything is under the reader's eyes after restoring. A
            // page that measures correctly and still shows nothing is a
            // different fault from one that never laid out, and the element at
            // the centre is what tells them apart — body means empty, a
            // paragraph means text. The tag is enough; the words themselves
            // have no business in the system log.
            var probe = document.elementFromPoint(
              Math.round(window.innerWidth / 2), Math.round(window.innerHeight / 2));
            console.log('go: fraction=' + fraction + ' to=' + to + ' at=' + position()
              + ' probe=' + (probe ? probe.tagName : 'none'));
          };
          window.__librisTurn = function(forward) {
            var step = pageStep();
            // Past the last page *with content* is the end of this window, and
            // the reader is handed on to the next one. Measuring the end any
            // other way puts an empty page between every pair of windows.
            var max = lastPage();
            // Count from a whole page, and from where the page is *going* —
            // both, so a turn taken mid-animation still lands square.
            var from = paginated && step > 0
              ? Math.round(settledPosition() / step) * step
              : settledPosition();
            var next = from + (forward ? step : -step);
            if (next > max + 1) { LibrisReader.reachedEnd(); return; }
            if (next < -1) { LibrisReader.reachedStart(); return; }
            next = Math.max(0, Math.min(max, next));
            // Snap to a whole column, or text ends up split across turns.
            if (paginated) next = Math.round(next / step) * step;
            animateTo(next, $turnMs);
          };
          // Progress is reported from whichever element actually moves.
          scroller.addEventListener('scroll', report, { passive: true });
          window.addEventListener('scroll', report, { passive: true });
          if ($stripStyles) stripPublisherStyles();
          // If Blink injected an XML <parsererror> box (e.g. a malformed
          // publisher XHTML file), strip the raw red banner from the page so
          // reading isn't blocked and surface it to Compose where the user can
          // dismiss it or file a bug report.
          var parseErr = document.querySelector('parsererror')
            || document.getElementsByTagName('parsererror')[0];
          if (parseErr) {
            var errText = (parseErr.textContent || 'Markup error in chapter').replace(/\s+/g, ' ').trim();
            if (parseErr.parentNode) parseErr.parentNode.removeChild(parseErr);
            window.__librisRemeasure();
            if (window.LibrisReader && LibrisReader.renderError) {
              LibrisReader.renderError(errText.slice(0, 500));
            }
          }
          var repaired = fixCollapsedSvg();
          console.log('layout: paginated=' + paginated
            + ' extent=' + extent()
            + ' body=' + document.body.scrollWidth + 'x' + document.body.scrollHeight
            + ' images=' + document.images.length
            + ' svg=' + document.querySelectorAll('svg').length
            + ' step=' + Math.round(pageStep())
            + ' repaired=' + repaired
            + ' styled=' + !!document.getElementById('$STYLE_ID')
            + ' rules=' + styleRuleCount()
            + ' bodyH=' + window.getComputedStyle(document.body).height
            + ' kids=' + document.body.children.length
            + ' text=' + (document.body.textContent || '').trim().length
            + ' last=' + lastPage()
            + ' first=' + describeFirstChild());
          window.__librisGo($restoreFraction);
          } catch (e) {
            // A page that cannot be measured is still a page worth showing;
            // losing the position is better than losing the book.
            console.log('reader script failed: ' + e);
          }
        })();
    """.trimIndent()

    fun turn(forward: Boolean): String = "window.__librisTurn($forward);"

    /**
     * How long a page takes to turn.
     *
     * Long enough to be a movement the eye can follow — which is what tells the
     * reader a page went by rather than the text simply changing — and short
     * enough not to be waited on.
     */
    private const val TURN_MS = 500


    fun goTo(fraction: Float): String = "window.__librisGo($fraction);"

    /** Escapes a CSS payload for embedding in a JS string literal. */
    internal fun String.asJsString(): String = buildString {
        append('"')
        this@asJsString.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(c)
            }
        }
        append('"')
    }
}

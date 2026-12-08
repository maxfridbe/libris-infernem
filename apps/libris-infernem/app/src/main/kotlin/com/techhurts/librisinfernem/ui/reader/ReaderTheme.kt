package com.techhurts.librisinfernem.ui.reader

/**
 * How the page itself looks, as distinct from the app's chrome.
 *
 * A reading surface is not a UI surface. The app's nine palettes decide the
 * shell, but the page wants paper: high enough contrast to read for an hour and
 * low enough not to glare. These three are the ones people actually use.
 */
enum class ReaderTheme(
    val label: String,
    /** CSS colours, injected into the rendered document. */
    val background: String,
    val text: String,
    val link: String,
    /** Applied over rendered PDF and comic pages, which have their own colours. */
    val pageFilter: PageFilter,
) {
    LIGHT("Light", "#ffffff", "#1a1a1a", "#1a5fb4", PageFilter.NONE),

    /**
     * Not pure black on white inverted: a dark page at full contrast leaves
     * after-images. Slightly lifted background, slightly dimmed text.
     */
    DARK("Dark", "#121212", "#d8d4cf", "#8ab4f8", PageFilter.INVERT),

    /**
     * The one that stops eyes aching: warm paper, brown-black ink, no blue.
     */
    EASY("Easy on eyes", "#f4ecd8", "#5b4636", "#7a5c2e", PageFilter.SEPIA),
    ;

    val isDark: Boolean get() = this == DARK

    companion object {
        fun from(id: String?): ReaderTheme =
            entries.firstOrNull { it.name == id } ?: LIGHT
    }
}

/** What to do to a fixed page image, which has no CSS to restyle. */
enum class PageFilter { NONE, INVERT, SEPIA }

/**
 * Type and layout for reflowable books.
 *
 * Every value is a user setting, because comfortable reading is genuinely
 * personal and a fixed choice will be wrong for most people.
 */
data class ReaderTypography(
    /** Multiplier on the base size, not an absolute — respects system scaling. */
    val fontScale: Float = 1.0f,
    val lineHeight: Float = 1.6f,
    /** Side margin as a percentage of width, so it adapts phone to tablet. */
    val marginPercent: Int = 8,
    val justify: Boolean = false,
    val fontFamily: ReaderFont = ReaderFont.SERIF,
    val layout: PageLayout = PageLayout.PAGED,
    /**
     * First-line indent, in ems.
     *
     * This is the single thing that most makes text look like a book rather
     * than a web page. Print separates paragraphs by indenting the first line;
     * the web separates them with a blank line. Doing both is a typographic
     * error, which is why the two settings below are paired rather than free.
     */
    val paragraphIndentEm: Float = 0f,
    /** Space between paragraphs, in ems. The web's way of separating them. */
    val paragraphSpacingEm: Float = 0.8f,
    /**
     * Whether to hyphenate. Justified text without it opens rivers of white
     * space down the page, which is worse than not justifying at all.
     */
    val hyphenate: Boolean = true,
) {
    /** True unless the book scrolls continuously. */
    val paginated: Boolean get() = layout != PageLayout.SCROLL

    companion object {
        val FONT_SCALE_RANGE = 0.6f..2.5f
        val LINE_HEIGHT_RANGE = 1.0f..2.4f
        val MARGIN_RANGE = 0..20
        val INDENT_RANGE = 0f..3f
        val SPACING_RANGE = 0f..2f
    }
}

/**
 * How the text is broken up.
 *
 * Two columns is not merely a preference on a tablet: at a comfortable reading
 * size a full-width line on a 10-inch screen runs to well over a hundred
 * characters, and the eye loses its place returning to the start of the next
 * one. Splitting the page halves the measure without shrinking the type.
 */
enum class PageLayout(val label: String, val description: String) {
    PAGED("Pages", "Turn sideways, a page at a time, like a book"),

    /**
     * Pages that move downwards.
     *
     * Worth having for more than taste: this needs no column layout at all. The
     * text is an ordinary document and a turn scrolls by exactly one screen, so
     * none of the multi-column geometry — which publisher stylesheets can and do
     * disturb — can misalign it. When a book paginates badly sideways, this is
     * the setting that will always work.
     */
    VERTICAL_PAGED("Pages, downwards", "Turn downwards a screen at a time"),

    TWO_COLUMN("Two columns", "Two columns to a page — for tablets and landscape"),
    SCROLL("Scrolling", "One continuous column, scrolled freely"),
    ;

    /** Whether pages move sideways, which is what needs column layout. */
    val isHorizontal: Boolean get() = this == PAGED || this == TWO_COLUMN

    companion object {
        fun from(id: String?): PageLayout = entries.firstOrNull { it.name == id } ?: PAGED
    }
}

/**
 * How much of the book's own styling to keep.
 *
 * Publisher stylesheets are not decoration; they are part of the book, and some
 * are carefully made. They also routinely fight the reader — hardcoding black on
 * white, sizing text in points, zeroing the page margins with a class selector
 * that outranks anything a reader can reasonably write. There is no single right
 * answer to that, so it is a choice rather than a guess.
 */
enum class ReaderStyleMode(val label: String, val description: String) {

    /** The book as its publisher set it, with only the page geometry taken. */
    ORIGINAL("Original", "The book's own fonts, sizes and colours"),

    /** The book's layout, with the reader's colours and spacing over it. */
    ENHANCED("Enhanced", "The book's layout, with your theme and spacing"),

    /**
     * The book's stylesheets are not loaded at all.
     *
     * The reliable option. Nothing the publisher wrote can then interfere with
     * the page, at the cost of losing whatever it did well — worth having when
     * a book renders badly and worth explaining rather than hiding.
     */
    STRIPPED("Plain text", "Ignore the book's styling entirely"),
    ;

    companion object {
        fun from(id: String?): ReaderStyleMode =
            entries.firstOrNull { it.name == id } ?: ENHANCED
    }
}

enum class ReaderFont(val label: String, val css: String) {
    SERIF("Serif", "Georgia, 'Times New Roman', serif"),
    SANS("Sans", "system-ui, 'Helvetica Neue', sans-serif"),
    /** Wider letter spacing and shapes chosen to reduce letter confusion. */
    DYSLEXIC("Readable", "'Verdana', 'Trebuchet MS', sans-serif"),
    PUBLISHER("As published", "inherit"),
}

/**
 * Builds the stylesheet injected into every rendered document.
 *
 * Kept pure and stringly so it can be asserted in tests — the alternative is
 * discovering a broken layout only by looking at a phone.
 */
object ReaderStyle {

    fun css(
        theme: ReaderTheme,
        type: ReaderTypography,
        mode: ReaderStyleMode = ReaderStyleMode.ENHANCED,
    ): String {
        // Two columns to a page halves the measure; a page turn still moves by
        // a whole viewport, so the turning logic needs to know nothing about it.
        val perPage = if (type.layout == PageLayout.TWO_COLUMN) 2 else 1

        // The column arithmetic has to come out exactly, or every page turn
        // drifts and text is clipped mid-word.
        //
        // A column is inset from the screen edge by the margin, so the *gap*
        // between columns is two margins — one for the right of the column
        // leaving and one for the left of the column arriving. That makes the
        // pitch (column + gap) exactly one screen's share:
        //
        //     (100/n vw - 2m) + 2m  =  100/n vw
        //
        // which is why a turn can move by a whole viewport and always land on a
        // column boundary. Getting this wrong is not subtle: the reader turns
        // the page and the first few letters of every line are missing.
        val margin = type.marginPercent
        val columnWidth = "calc(${100 / perPage}vw - ${2 * margin}vw)"
        val columnGap = "${2 * margin}vw"

        // Sized in `vh`, not in pixels measured from the view.
        //
        // The height used to come from `WebView.height`, which is zero until
        // the view has been laid out — and the style is injected when the page
        // finishes loading, which is not the same moment. When it lost that
        // race the whole pagination block was skipped, so the book silently
        // scrolled instead of turning and `html { height: 100% }` resolved
        // against nothing. A viewport unit is correct by construction and
        // cannot be measured at the wrong time.
        val pagination = if (type.layout == PageLayout.VERTICAL_PAGED) {
            // Downward pages need no column layout at all: the text is an
            // ordinary document and a turn scrolls by one screen. Nothing a
            // publisher stylesheet does to the page box can misalign that,
            // which is why this mode always works when sideways paging fights
            // the book.
            """
            html { height: 100vh; overflow: hidden; }
            body {
                /* A fixed window the reader scrolls, for the same reason as
                   above: a flung document outruns its own rasterisation. */
                height: 100vh;
                box-sizing: border-box;
                overflow: hidden;
            }
            """.trimIndent()
        } else if (type.paginated) {
            // CSS columns turn a scrolling document into discrete pages: one
            // column exactly one viewport wide, so scrolling by a viewport is a
            // page turn.
            //
            // The columns go on `body` alone. Putting them on `html` as well
            // nests one multi-column context inside another, and what the page
            // then does with its content is not something any specification
            // promises.
            """
            html {
                height: 100vh;
                overflow: hidden;
            }
            body {
                height: 100vh;
                /*
                 * The page box is the reader's, not the publisher's.
                 *
                 * These are !important because a page turn moves by the
                 * scroller's width, and that is only a whole column while the
                 * gap stays exactly twice the side padding. Publishers write
                 * rules like `body.calibre44 { padding-left: 0 }` — a class
                 * selector, which beats a bare `body` — and zeroing the padding
                 * breaks the relationship: the column grows by the padding it
                 * lost, every turn falls short by that much, and the text ends
                 * up sliced down the middle of the screen.
                 *
                 * Margins and paragraph spacing remain the publisher's; it is
                 * only the geometry the pagination depends on that is taken.
                 */
                margin: 0 !important;
                box-sizing: border-box !important;
                padding: 1.2em ${margin}vw !important;
                column-width: $columnWidth !important;
                column-gap: $columnGap !important;
                /*
                 * Hidden, not auto: the reader moves this, a finger does not.
                 *
                 * The body is as wide as the whole chapter — tens of thousands
                 * of pixels — and a fling scrolls it faster than the engine can
                 * rasterise, which shows as the page going blank and then
                 * reappearing. Swipes are read as page turns instead, so the
                 * scroll only ever moves one page at a time and always has time
                 * to be drawn. Hidden overflow still scrolls programmatically.
                 */
                overflow: hidden;
            }
            """.trimIndent()
        } else {
            // A definite height on `html` is what makes a publisher's
            // `height: 100%` resolve to something other than zero.
            "html { height: 100%; } body { min-height: 100%; overflow-x: hidden; }"
        }

        return """
        :root { color-scheme: ${if (theme.isDark) "dark" else "light"}; }
        html {
            /*
             * Text size is applied through the WebView's own textZoom, not
             * here. A percentage on `body` is inherited, and inheritance loses
             * to any publisher rule that states a size in points or pixels —
             * which most do, so the setting appeared to do nothing at all.
             * textZoom scales the rendered text whatever the stylesheet says.
             */
            background: ${theme.background};
        }
        body {
            margin: 0;
            box-sizing: border-box;
            padding: 1.2em ${type.marginPercent}%;
            background: ${theme.background};
            color: ${theme.text};
            font-family: ${type.fontFamily.css};
            font-size: 100%;
            line-height: ${type.lineHeight};
            text-align: ${if (type.justify) "justify" else "start"};
            hyphens: ${if (type.hyphenate) "auto" else "manual"};
            word-wrap: break-word;
        }

        /*
         * How paragraphs are separated. Print indents the first line; the web
         * leaves a gap. A page that does both reads as neither, so the two
         * values are set together and one of them is normally zero.
         *
         * The first paragraph after a heading or a scene break is never
         * indented — an indent marks continuation, and there is nothing there
         * to continue from.
         */
        p {
            text-indent: ${type.paragraphIndentEm}em;
            margin-top: 0;
            margin-bottom: ${type.paragraphSpacingEm}em;
        }
        h1 + p, h2 + p, h3 + p, h4 + p, h5 + p, h6 + p,
        hr + p, blockquote + p, div > p:first-child, body > p:first-child {
            text-indent: 0;
        }
        $pagination
        ${if (mode == ReaderStyleMode.ORIGINAL) "" else "a { color: ${theme.link}; }"}

        /*
         * Publishers size cover images with `height: 100%`, which resolves
         * against the body's height — and against an auto-height body that is
         * zero. The image is then present, laid out, and invisible, which looks
         * exactly like a book that failed to open.
         *
         * Overriding to a viewport-relative cap fixes it without needing the
         * body to have a definite height: a cover fills the screen, an inline
         * illustration keeps its own size, and neither overflows.
         */
        img, video {
            max-width: 100% !important;
            max-height: 100vh !important;
            height: auto !important;
            width: auto !important;
        }

        /*
         * SVG is capped but not re-sized. It has its own sizing model — a
         * viewBox, an aspect ratio, and width/height that may be percentages of
         * a container — and forcing `auto` on it discards all of that. Cover
         * pages built as a single full-page <svg> are the common case, and they
         * want the height they asked for.
         */
        svg {
            max-width: 100% !important;
            max-height: 100vh !important;
        }
        ${
            // Publisher styles routinely hardcode black on white, which defeats
            // the theme entirely. Forcing the colour back is the whole point of
            // Enhanced — and precisely what Original exists not to do.
            if (mode == ReaderStyleMode.ORIGINAL) "" else """
        p, div, span, li, td, th, h1, h2, h3, h4, h5, h6, blockquote {
            color: ${theme.text} !important;
            background-color: transparent !important;
        }
        """
        }
        /* Selection is gated by the touch guard, but when it does happen it
           should be visible against a warm background. */
        ::selection { background: ${theme.link}55; }
        """.trimIndent()
    }

    /**
     * Sample prose for the settings preview.
     *
     * Real sentences of varying length, because the thing being judged is how a
     * paragraph sets — where lines break, how the indent reads, whether
     * justification opens gaps. Lorem ipsum would show none of that, and a
     * single short line would show less.
     */
    fun sampleDocument(theme: ReaderTheme, type: ReaderTypography): String =
        // Always shown scrolling, whatever the page setting.
        //
        // A preview is a few centimetres tall and a page is a whole screen, so
        // laying the sample out in pages would show the top third of the first
        // one and nothing else. What the sample is for is the type — the face,
        // the size, the leading, the margins, how a paragraph is separated —
        // and all of that reads the same either way.
        // Built by concatenation rather than one interpolated template:
        // trimIndent runs *after* interpolation and would re-indent the
        // stylesheet it was handed, leaving the preview subtly unlike the page.
        buildString {
            append("<!doctype html>\n")
            append("<html><head>")
            append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
            append("<style>\n")
            append(css(theme, type.copy(layout = PageLayout.SCROLL)))
            append("\n</style></head><body>\n")
            append(SAMPLE_BODY)
            append("\n</body></html>")
        }

    /**
     * Real sentences of varying length, because what is being judged is how a
     * paragraph *sets* — where lines break, how the indent reads, whether
     * justification opens gaps between words. Lorem ipsum shows none of that,
     * and one short line shows less.
     */
    private val SAMPLE_BODY = """
        <h2>Chapter One</h2>
        <p>The lamps along the embankment came on one after another, and for a
        moment the whole river seemed to hesitate, as though deciding whether to
        carry the light away or keep it.</p>
        <p>She had been walking since morning without any particular destination,
        which is a thing that sounds aimless and is not. There is a kind of
        walking that is really thinking, and the feet are only there to keep the
        rest of it honest.</p>
        <p>Somewhere behind her a bell rang twice and stopped.</p>
    """.trimIndent()

    /** The CSS filter for a fixed page image, or null to leave it alone. */
    fun pageFilterCss(filter: PageFilter): String? = when (filter) {
        PageFilter.NONE -> null
        PageFilter.INVERT -> "invert(1) hue-rotate(180deg)"
        PageFilter.SEPIA -> "sepia(0.35) brightness(0.96) contrast(0.95)"
    }
}

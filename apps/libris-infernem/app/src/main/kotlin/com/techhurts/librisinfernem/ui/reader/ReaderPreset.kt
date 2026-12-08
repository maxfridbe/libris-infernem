package com.techhurts.librisinfernem.ui.reader

/**
 * Named page styles, each a set of typographic choices that go together.
 *
 * The individual settings are all still there, but almost nobody wants to
 * discover for themselves that justified text needs hyphenation, or that
 * indenting a first line *and* spacing the paragraph is a typographic error
 * rather than twice as clear. These are the combinations that work, named after
 * the thing they look like.
 *
 * Choosing one sets every value at once; changing any value afterwards leaves
 * the preset behind and the screen says so, because a preset that silently no
 * longer describes what you are looking at is worse than none.
 */
enum class ReaderPreset(
    val label: String,
    val description: String,
    val typography: ReaderTypography,
) {
    /**
     * What a mass-market novel looks like: justified, hyphenated, first lines
     * indented, no gap between paragraphs.
     */
    PAPERBACK(
        "Paperback",
        "Justified and indented, the way a novel is set",
        ReaderTypography(
            fontScale = 1.0f,
            lineHeight = 1.5f,
            marginPercent = 8,
            justify = true,
            fontFamily = ReaderFont.SERIF,
            layout = PageLayout.PAGED,
            paragraphIndentEm = 1.2f,
            paragraphSpacingEm = 0f,
            hyphenate = true,
        ),
    ),

    /**
     * The same idea with room around it — wider margins and more leading, which
     * is what makes a hardback feel unhurried.
     */
    HARDBACK(
        "Hardback",
        "Wider margins and more space between lines",
        ReaderTypography(
            fontScale = 1.05f,
            lineHeight = 1.75f,
            marginPercent = 13,
            justify = true,
            fontFamily = ReaderFont.SERIF,
            layout = PageLayout.PAGED,
            paragraphIndentEm = 1.5f,
            paragraphSpacingEm = 0f,
            hyphenate = true,
        ),
    ),

    /**
     * Large print is not simply bigger: it is also ragged-right and unhyphenated,
     * because both justification and broken words cost more in legibility than
     * they return once the type is this size.
     */
    LARGE_PRINT(
        "Large print",
        "Bigger type, ragged edge, no broken words",
        ReaderTypography(
            fontScale = 1.45f,
            lineHeight = 1.7f,
            marginPercent = 5,
            justify = false,
            fontFamily = ReaderFont.SERIF,
            layout = PageLayout.PAGED,
            paragraphIndentEm = 0f,
            paragraphSpacingEm = 0.9f,
            hyphenate = false,
        ),
    ),

    /**
     * Generous spacing and an even-width face, which is what most helps when
     * lines are hard to track or letters hard to tell apart.
     */
    EASY_READING(
        "Easy reading",
        "Loose spacing and a plain face, for tired or struggling eyes",
        ReaderTypography(
            fontScale = 1.2f,
            lineHeight = 1.95f,
            marginPercent = 6,
            justify = false,
            fontFamily = ReaderFont.DYSLEXIC,
            layout = PageLayout.PAGED,
            paragraphIndentEm = 0f,
            paragraphSpacingEm = 1.1f,
            hyphenate = false,
        ),
    ),

    /** Two columns, for a tablet or a phone held sideways. */
    TWO_UP(
        "Two columns",
        "Halves the line length without shrinking the type",
        ReaderTypography(
            fontScale = 1.0f,
            lineHeight = 1.5f,
            marginPercent = 5,
            justify = true,
            fontFamily = ReaderFont.SERIF,
            layout = PageLayout.TWO_COLUMN,
            paragraphIndentEm = 1.2f,
            paragraphSpacingEm = 0f,
            hyphenate = true,
        ),
    ),

    /** Scrolling, spaced, sans — how a long article reads on a phone. */
    ARTICLE(
        "Article",
        "Scrolls continuously, spaced like a web page",
        ReaderTypography(
            fontScale = 1.05f,
            lineHeight = 1.65f,
            marginPercent = 6,
            justify = false,
            fontFamily = ReaderFont.SANS,
            layout = PageLayout.SCROLL,
            paragraphIndentEm = 0f,
            paragraphSpacingEm = 1f,
            hyphenate = false,
        ),
    ),

    /**
     * Leaves the publisher's own type alone and changes only what the reader
     * must control — the size, the theme, and how pages turn. Some books are
     * designed, and overriding a designed book makes it worse.
     */
    AS_PUBLISHED(
        "As published",
        "Keeps the book's own typography; only size and theme apply",
        ReaderTypography(
            fontScale = 1.0f,
            lineHeight = 1.5f,
            marginPercent = 6,
            justify = false,
            fontFamily = ReaderFont.PUBLISHER,
            layout = PageLayout.PAGED,
            paragraphIndentEm = 0f,
            paragraphSpacingEm = 0f,
            hyphenate = false,
        ),
    ),
    ;

    companion object {

        fun from(id: String?): ReaderPreset? = entries.firstOrNull { it.name == id }

        /**
         * The preset a set of values corresponds to, or null when it matches
         * none of them.
         *
         * Compared on the values rather than trusting a stored name, so a
         * preset whose definition changes in a later version stops claiming
         * settings it no longer describes.
         */
        fun matching(typography: ReaderTypography): ReaderPreset? =
            entries.firstOrNull { it.typography == typography }
    }
}

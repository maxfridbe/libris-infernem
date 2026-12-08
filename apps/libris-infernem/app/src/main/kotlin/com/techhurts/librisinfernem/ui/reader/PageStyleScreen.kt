package com.techhurts.librisinfernem.ui.reader

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Surface
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import kotlin.math.roundToInt

/**
 * Page style: named book layouts, with a live sample of each.
 *
 * The individual controls were always there, but a slider labelled "line
 * spacing" tells you nothing about whether the result will read like a novel.
 * So this screen leads with the styles — Paperback, Hardback, Large print — and
 * shows real prose set the way the choice would set it.
 *
 * The preview is rendered by the same [ReaderStyle] that renders the book, in
 * the same engine. Anything else is a mock-up, and a mock-up is a promise the
 * reader has not made.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageStyleScreen(
    settings: Settings,
    onTypographyChange: (ReaderTypography) -> Unit,
    onThemeChange: (ReaderTheme) -> Unit,
    onStyleModeChange: (ReaderStyleMode) -> Unit,
    onGuardChange: (TouchGuard.Settings) -> Unit,
    onAllowTextSelection: (Boolean) -> Unit,
    onKeepScreenOn: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val type = settings.readerTypography
    val theme = settings.readerTheme
    val active = remember(type) { ReaderPreset.matching(type) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reading") },
                navigationIcon = {
                    TextButton(onClick = onBack) { NfIcon(Nf.BACK, size = 20.dp) }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            // The preview sits at the top and stays put, so a change made
            // further down is visible without scrolling back up.
            StylePreview(
                theme = theme,
                typography = type,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(top = 8.dp, bottom = 4.dp),
            )

            Text(
                text = (active?.description ?: "Your own settings, adjusted from a style below.") +
                    " · the sample shows type, not page turns",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )

            SectionLabel("Style")
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = preset == active,
                        onClick = { onTypographyChange(preset.typography) },
                        label = { Text(preset.label) },
                    )
                }
            }

            SectionLabel("Page")
            PageLayout.entries.forEach { layout ->
                ChoiceRow(
                    label = layout.label,
                    description = layout.description,
                    selected = type.layout == layout,
                    onSelect = { onTypographyChange(type.copy(layout = layout)) },
                ) { tint -> PageLayoutDiagram(layout, tint) }
            }

            SectionLabel("The book's own styling")
            Text(
                "Publisher stylesheets are part of the book, and some are carefully made. " +
                    "They also fight the reader — hardcoding colours, sizing text in points, " +
                    "zeroing the page margins. If a book renders badly, ignoring its styling " +
                    "always works.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
            )
            ReaderStyleMode.entries.forEach { mode ->
                ChoiceRow(
                    label = mode.label,
                    description = mode.description,
                    selected = settings.readerStyleMode == mode,
                    onSelect = { onStyleModeChange(mode) },
                ) { tint -> StyleModeDiagram(mode, tint) }
            }

            SectionLabel("Paper")
            Row(
                Modifier.padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ReaderTheme.entries.forEach { candidate ->
                    PaperSwatch(candidate, candidate == theme) { onThemeChange(candidate) }
                }
            }

            SectionLabel("Type")
            Row(
                Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReaderFont.entries.forEach { font ->
                    FilterChip(
                        selected = font == type.fontFamily,
                        onClick = { onTypographyChange(type.copy(fontFamily = font)) },
                        label = { Text(font.label) },
                    )
                }
            }

            Column(Modifier.padding(horizontal = 20.dp)) {
                Tweak(
                    "Text size", "${(type.fontScale * 100).roundToInt()}%",
                    type.fontScale, ReaderTypography.FONT_SCALE_RANGE,
                ) { onTypographyChange(type.copy(fontScale = it)) }

                Tweak(
                    "Line spacing", String.format("%.2f", type.lineHeight),
                    type.lineHeight, ReaderTypography.LINE_HEIGHT_RANGE,
                ) { onTypographyChange(type.copy(lineHeight = it)) }

                Tweak(
                    "Margins", "${type.marginPercent}%",
                    type.marginPercent.toFloat(),
                    ReaderTypography.MARGIN_RANGE.first.toFloat()..
                        ReaderTypography.MARGIN_RANGE.last.toFloat(),
                ) { onTypographyChange(type.copy(marginPercent = it.roundToInt())) }

                SectionLabel("Paragraphs", inset = false)
                Text(
                    "Print indents the first line; the web leaves a gap. Doing both " +
                        "reads as neither, so one of these is normally zero.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))

                Tweak(
                    "First-line indent", String.format("%.1fem", type.paragraphIndentEm),
                    type.paragraphIndentEm, ReaderTypography.INDENT_RANGE,
                ) { onTypographyChange(type.copy(paragraphIndentEm = it)) }

                Tweak(
                    "Space between", String.format("%.1fem", type.paragraphSpacingEm),
                    type.paragraphSpacingEm, ReaderTypography.SPACING_RANGE,
                ) { onTypographyChange(type.copy(paragraphSpacingEm = it)) }

                SwitchRow(
                    "Justify both edges",
                    type.justify,
                    "Straight right margin, as a printed book has.",
                ) { onTypographyChange(type.copy(justify = it)) }

                SwitchRow(
                    "Break words at line ends",
                    type.hyphenate,
                    if (type.justify) {
                        "Justified text needs this, or gaps open up between words."
                    } else {
                        "Fewer ragged lines, at the cost of broken words."
                    },
                ) { onTypographyChange(type.copy(hyphenate = it)) }

                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { onTypographyChange(ReaderPreset.PAPERBACK.typography) }) {
                    Text("Back to Paperback")
                }
            }

            SectionLabel("Holding your device")
            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(
                    "Resting fingers on the screen shouldn't turn pages. A touch only counts " +
                        "when it passes all four of these.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val guard = settings.touchGuard
                Tweak(
                    "Ignore touches quicker than", "${guard.minDwellMs} ms",
                    guard.minDwellMs.toFloat(), 0f..300f,
                ) { onGuardChange(guard.copy(minDwellMs = it.toLong())) }

                Tweak(
                    "Ignore touches held longer than", "${guard.maxHoldMs} ms",
                    guard.maxHoldMs.toFloat(), 150f..2_000f,
                ) { onGuardChange(guard.copy(maxHoldMs = it.toLong())) }

                Tweak(
                    "Ignore touches that move more than", "${guard.slopDp.roundToInt()} dp",
                    guard.slopDp, 0f..48f,
                ) { onGuardChange(guard.copy(slopDp = it)) }

                Tweak(
                    "Dead zone around the edges", "${guard.edgeDeadZoneDp.roundToInt()} dp",
                    guard.edgeDeadZoneDp, 0f..64f,
                ) { onGuardChange(guard.copy(edgeDeadZoneDp = it)) }

                if (!guard.isCoherent) {
                    Text(
                        "The minimum is longer than the maximum, so no touch can ever be " +
                            "accepted.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                SwitchRow(
                    "Allow text selection",
                    settings.allowTextSelection,
                    "Long-pressing selects text. Turn this off if resting a thumb keeps " +
                        "starting selections.",
                    onAllowTextSelection,
                )
                SwitchRow(
                    "Keep the screen on while reading",
                    settings.keepScreenOnWhileReading,
                    "Reading is still, and a screen that dims mid-page is the interruption " +
                        "you notice most.",
                    onKeepScreenOn,
                )

                Spacer(Modifier.height(12.dp))
                TouchGuardPad(guard)
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { onGuardChange(TouchGuard.Settings()) }) {
                    Text("Reset to defaults")
                }
                Spacer(Modifier.height(40.dp))
            }
        }
    }
}

/**
 * The sample page.
 *
 * A real WebView with the real stylesheet: the preview and the book cannot
 * disagree, because there is only one implementation of what either looks like.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StylePreview(
    theme: ReaderTheme,
    typography: ReaderTypography,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().height(260.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = Color(android.graphics.Color.parseColor(theme.background)),
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = false
                    settings.blockNetworkLoads = true
                    settings.allowFileAccess = false
                    isVerticalScrollBarEnabled = false
                    // The sample is a picture of a page, not a page: scrolling
                    // it would only invite trying to read three paragraphs.
                    setOnTouchListener { _, _ -> true }
                }
            },
            update = { view ->
                view.setBackgroundColor(android.graphics.Color.parseColor(theme.background))
                // Loaded with a base URL on the book's own origin so the sample
                // is subject to the same rules as a real page.
                view.loadDataWithBaseURL(
                    WebViewReader.ORIGIN,
                    ReaderStyle.sampleDocument(theme, typography),
                    "text/html",
                    "utf-8",
                    null,
                )
            },
        )
    }
}

// ---- pieces ----------------------------------------------------------------

@Composable
private fun SectionLabel(text: String, inset: Boolean = true) {
    Spacer(Modifier.height(16.dp))
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = if (inset) Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
        else Modifier.padding(vertical = 4.dp),
    )
}

@Composable
private fun ChoiceRow(
    label: String,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit,
    diagram: (@Composable (Color) -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
                else Color.Transparent
            )
            .clickable(onClick = onSelect)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
            if (diagram != null) {
                diagram(
                    if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    if (selected) NfIcon(Nf.CHECK, size = 16.dp, tint = MaterialTheme.colorScheme.primary)
                }
                Text(
                    description,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
    }
}

@Composable
private fun PaperSwatch(theme: ReaderTheme, selected: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .width(64.dp)
                .height(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(android.graphics.Color.parseColor(theme.background)))
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = if (selected) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(8.dp),
                )
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "Aa",
                color = Color(android.graphics.Color.parseColor(theme.text)),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(theme.label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Tweak(
    label: String,
    value: String,
    current: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(
                value,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(value = current, onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    subtitle: String,
    onChange: (Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(checked = checked, onCheckedChange = onChange)
        }
        Text(
            subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Try-it-here: the real rule, the real verdict, and no page turned.
 *
 * Four numbers in milliseconds and dp mean nothing until a finger has been put
 * on them. This runs exactly what the reader runs, so what it reports is what
 * would have happened — including the refusals, which are the whole point.
 */
@Composable
fun TouchGuardPad(guard: TouchGuard.Settings) {
    var last by remember { mutableStateOf<GuardedTouch?>(null) }

    Column {
        Text("Try it here", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
                .guardedTaps(guard) { last = it },
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = RoundedCornerShape(12.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                val touch = last
                if (touch == null) {
                    Text(
                        "Tap, hold, or rest a finger near an edge.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            touch.verdict.explanation,
                            style = MaterialTheme.typography.titleSmall,
                            color = if (touch.accepted) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${touch.dwellMs} ms · moved ${touch.movedDp.roundToInt()} dp" +
                                if (touch.accepted) " · ${touch.zone.name.lowercase()}" else "",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

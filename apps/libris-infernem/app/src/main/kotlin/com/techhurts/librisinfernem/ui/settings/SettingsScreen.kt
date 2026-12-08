package com.techhurts.librisinfernem.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.diag.BugReport
import com.techhurts.librisinfernem.data.diag.BugReportContext
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.ui.common.BugReportDialog
import com.techhurts.librisinfernem.ui.common.Format
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.TimecodeStyle
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    app: LibrisApp,
    settings: Settings,
    onRefetchMetadata: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenSources: () -> Unit,
    onOpenStorage: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenReading: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = app.settingsStore
    val throttle by app.throttle.stats.collectAsState()
    val scan by app.scanner.progress.collectAsState()
    var bugReportFile by remember { mutableStateOf<File?>(null) }

    Scaffold(
        // The tab bar below is reserved by the outer Scaffold.
        contentWindowInsets = WindowInsets.statusBars,
        topBar = { TopAppBar(title = { Text("Settings") }) },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            SectionHeader("Appearance")
            NavRow(
                glyph = Nf.MOON,
                title = "Theme",
                subtitle = "${settings.theme.label} · ${settings.darkMode.label}",
                onClick = onOpenTheme,
            )
            SwitchRow(
                glyph = Nf.GRID,
                title = "Grid library view",
                subtitle = "Show covers in a grid instead of a list",
                checked = settings.libraryGrid,
                onChange = { scope.launch { store.setLibraryGrid(it) } },
            )

            SectionHeader("Library")
            SwitchRow(
                glyph = Nf.SORT,
                title = "Ignore \"The\" and \"A\" when sorting",
                subtitle = "Sorts \"The Martian\" under M, and groups the A-Z rail to match",
                checked = settings.libraryIgnoreLeadingArticles,
                onChange = { scope.launch { store.setIgnoreLeadingArticles(it) } },
            )
            NavRow(
                glyph = Nf.LINK,
                title = "Drive folders",
                subtitle = "Add and manage the links Libris Infernem reads from",
                onClick = onOpenSources,
            )
            NavRow(
                glyph = Nf.FOLDER,
                title = "Storage & downloads",
                subtitle = "Where downloaded books are kept",
                onClick = onOpenStorage,
            )
            NavRow(
                glyph = Nf.DATABASE,
                title = "Backup & restore",
                subtitle = "Export positions and settings as JSON",
                onClick = onOpenBackup,
            )

            SectionHeader("Reading")
            NavRow(
                glyph = Nf.TEXT_SIZE,
                title = "Reading",
                subtitle = "Pages, type, the book's own styling, and how touches are read",
                onClick = onOpenReading,
            )
            SwitchRow(
                glyph = Nf.CLOSE,
                title = "Ask before resuming",
                subtitle = "Offer resume, start over, or an earlier position",
                checked = settings.askResumeOnOpen,
                onChange = { scope.launch { store.setAskResume(it) } },
            )

            SectionHeader("Network manners")
            Text(
                text = "Libris Infernem reads only the few hundred kilobytes it needs from each " +
                    "file and spaces its requests out. Loosening these makes scanning " +
                    "faster and a rate-limit more likely.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            SliderRow(
                glyph = Nf.CLOCK,
                title = "Minimum gap between requests",
                value = settings.driveMinRequestIntervalMs.toFloat(),
                range = 100f..3000f,
                steps = 28,
                display = "${settings.driveMinRequestIntervalMs} ms",
                onChange = { scope.launch { store.setThrottleMs(it.toLong()) } },
            )
            SliderRow(
                glyph = Nf.CLOUD,
                title = "Concurrent requests",
                value = settings.driveMaxConcurrent.toFloat(),
                range = 1f..6f,
                steps = 4,
                display = "${settings.driveMaxConcurrent}",
                onChange = { scope.launch { store.setConcurrent(it.toInt()) } },
            )
            SwitchRow(
                glyph = Nf.REFRESH,
                title = "Background metadata scan",
                subtitle = "Fill in covers and chapters while idle",
                checked = settings.metadataScanEnabled,
                onChange = { scope.launch { store.setScanEnabled(it) } },
            )
            SwitchRow(
                glyph = Nf.INFO,
                title = "Fetch online metadata",
                subtitle = "Look up covers, narrators and series by ASIN or ISBN",
                checked = settings.fetchOnlineMetadata,
                onChange = { scope.launch { store.setOnlineMetadata(it) } },
            )
            NavRow(
                glyph = Nf.REFRESH,
                title = "Re-check online details",
                subtitle = "Try again for books that came back without a narrator",
                onClick = onRefetchMetadata,
            )

            SectionHeader("Drive activity")
            StatRow("Requests made", "${throttle.requests}")
            StatRow("Retries", "${throttle.retries}")
            StatRow("Rate-limit rejections", "${throttle.rejections}")
            if (throttle.cooldownRemainingMs > 0) {
                StatRow(
                    "Cooling down",
                    "${throttle.cooldownRemainingMs / 1000}s",
                    warn = true,
                )
            }
            StatRow("Books scanned", "${scan.done}")
            StatRow("Metadata downloaded", Format.bytes(scan.bytesRead))

            SectionHeader("Diagnostics")
            NavRow(
                glyph = Nf.WARNING,
                title = "Report a bug",
                subtitle = "Create a bugreport_yymmddhhss.tar.gz archive to share or save",
                onClick = {
                    scope.launch {
                        bugReportFile = BugReport.create(
                            app = app,
                            settings = settings,
                            bugContext = BugReportContext(source = "settings"),
                        )
                    }
                },
            )

            Spacer(Modifier.height(32.dp))
        }
    }

    bugReportFile?.let { file ->
        BugReportDialog(
            file = file,
            onDismiss = { bugReportFile = null },
        )
    }
}

@Composable
fun SectionHeader(text: String) {
    Column {
        Spacer(Modifier.height(16.dp))
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
    }
}

@Composable
fun NavRow(glyph: String, title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NfIcon(glyph, size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        NfIcon(Nf.CHEVRON_RIGHT, size = 14.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun SwitchRow(
    glyph: String,
    title: String,
    subtitle: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NfIcon(glyph, size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            subtitle?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun SliderRow(
    glyph: String,
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    display: String,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NfIcon(glyph, size = 18.dp, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(display, style = TimecodeStyle, color = MaterialTheme.colorScheme.primary)
        }
        Slider(
            value = value.coerceIn(range),
            onValueChange = onChange,
            valueRange = range,
            steps = steps,
        )
    }
}

@Composable
fun StatRow(label: String, value: String, warn: Boolean = false) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = TimecodeStyle,
            color = if (warn) MaterialTheme.colorScheme.error
            else MaterialTheme.colorScheme.onSurface,
        )
    }
}

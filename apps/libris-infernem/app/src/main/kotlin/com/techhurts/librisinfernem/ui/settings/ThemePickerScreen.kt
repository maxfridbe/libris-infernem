package com.techhurts.librisinfernem.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.techhurts.librisinfernem.LibrisApp
import com.techhurts.librisinfernem.data.prefs.Settings
import com.techhurts.librisinfernem.ui.theme.AppTheme
import com.techhurts.librisinfernem.ui.theme.DarkMode
import com.techhurts.librisinfernem.ui.theme.Nf
import com.techhurts.librisinfernem.ui.theme.NfIcon
import com.techhurts.librisinfernem.ui.theme.colorScheme
import kotlinx.coroutines.launch

/**
 * Theme picker.
 *
 * Each swatch is rendered from the palette it represents rather than from a
 * hardcoded preview, so a theme can never look different in the picker than it
 * does once applied.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ThemePickerScreen(
    app: LibrisApp,
    settings: Settings,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val previewDark = when (settings.darkMode) {
        DarkMode.SYSTEM -> systemDark
        DarkMode.LIGHT -> false
        DarkMode.DARK -> true
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Theme") },
                navigationIcon = {
                    NfIcon(
                        Nf.BACK,
                        size = 20.dp,
                        modifier = Modifier.size(44.dp).clickable(onClick = onBack).padding(12.dp),
                    )
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {

            SectionHeader("Light or dark")
            SingleChoiceSegmentedButtonRow(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            ) {
                DarkMode.entries.forEachIndexed { index, mode ->
                    SegmentedButton(
                        selected = settings.darkMode == mode,
                        onClick = { scope.launch { app.settingsStore.setDarkMode(mode) } },
                        shape = SegmentedButtonDefaults.itemShape(index, DarkMode.entries.size),
                    ) {
                        Text(mode.label, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            SectionHeader("Palette")
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 150.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(AppTheme.available, key = { it.id }) { theme ->
                    ThemeCard(
                        theme = theme,
                        dark = previewDark,
                        selected = theme == settings.theme,
                        onClick = { scope.launch { app.settingsStore.setTheme(theme) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeCard(
    theme: AppTheme,
    dark: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    // Built from the theme's real scheme, so the preview cannot drift.
    val scheme = theme.colorScheme(dark, null, null)
    val border = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent

    Column(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .border(2.dp, border, RoundedCornerShape(14.dp))
            .background(scheme.background)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = theme.label,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onBackground,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (selected) NfIcon(Nf.CHECK, size = 14.dp, tint = scheme.primary)
        }

        Spacer(Modifier.height(10.dp))

        // A miniature of a library row: cover block, two text lines, progress.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(scheme.primary)
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Box(
                    Modifier
                        .fillMaxWidth(0.8f)
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(scheme.onBackground.copy(alpha = 0.75f))
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    Modifier
                        .fillMaxWidth(0.5f)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(scheme.onSurfaceVariant.copy(alpha = 0.6f))
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(CircleShape)
                .background(scheme.surfaceVariant)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.42f)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(scheme.secondary)
            )
        }

        if (theme.darkOnly) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = "dark only",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

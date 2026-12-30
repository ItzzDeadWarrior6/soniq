package com.itzfallenme.katmusic.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.itzfallenme.katmusic.R

private val CREDITS = """
SONIQ is a modified version of KatMusic, licensed under the GNU General Public License v3.0. It comes with no warranty.

Original KatMusic authors: ItzFallenMe, Atixshay and Arct Development.
https://github.com/Arct-Development/KatMusic

Poster, Timeline and Lyrics player styles are adapted from Mochy Music by InlitX (GPL-3.0).
https://github.com/InlitX/Mochy-Music

USB audio driver: Copyright (c) 2026 Marcelo Silva (MIT License).

Also built on: SimpMusic, RiMusic, Monochrome Music, NewPipe Extractor, Coil, Oboe, AndroidX, Jetpack Compose, Material 3 and Media3.
""".trim()

/** Offline credits and full licence texts, read from assets/licenses. */
@Composable
internal fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val paragraphs = remember {
        val licences = listOf("MIT-usb-audio-driver.txt", "GPL-3.0.txt").flatMap { name ->
            runCatching {
                context.assets.open("licenses/$name").bufferedReader().use { it.readText() }
            }.getOrDefault("Licence text unavailable: $name").split("\n\n")
        }
        CREDITS.split("\n\n") + licences
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_source_code)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier) {
                items(paragraphs) { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

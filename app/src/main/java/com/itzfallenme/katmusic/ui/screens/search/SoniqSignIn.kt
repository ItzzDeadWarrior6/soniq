package com.itzfallenme.katmusic.ui.screens.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.itzfallenme.katmusic.data.soniq.SoniqAccount
import com.itzfallenme.katmusic.data.soniq.SoniqSync
import com.itzfallenme.katmusic.data.soniq.SoniqTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** SONIQ account button: sign in, play songs from the SONIQ library, and sync. */
@Composable
fun SoniqSignIn(
    soniq: SoniqAccount,
    sync: SoniqSync,
    onPlay: (List<SoniqTrack>, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var open by remember { mutableStateOf(false) }
    var signedIn by remember { mutableStateOf(soniq.signedIn) }
    var server by remember { mutableStateOf(soniq.server) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<SoniqTrack>()) }
    var message by remember { mutableStateOf("") }
    var showPremium by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun run(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                message = error.message ?: "Something went wrong"
                signedIn = soniq.signedIn
            }
        }
    }

    fun signIn(register: Boolean) = run {
        message = "Signing in…"
        soniq.signIn(server, email, password, register)
        signedIn = true
        password = ""
        message = "Syncing…"
        sync.sync()
        message = "Synced"
    }

    Button(
        onClick = { message = ""; signedIn = soniq.signedIn; open = true },
        modifier = modifier.zIndex(1f).padding(end = 16.dp, bottom = 160.dp),
    ) { Text(if (signedIn) "SONIQ" else "SONIQ sign in") }

    if (!open) return
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(if (signedIn) "SONIQ library" else "SONIQ sign in") },
        text = {
            Column {
                if (signedIn) TextButton(onClick = { showPremium = !showPremium }) { Text(if (showPremium) "Back to library" else "Premium") }
                if (signedIn && showPremium) {
                    SoniqPremium(soniq)
                } else if (signedIn) {
                    OutlinedTextField(query, { query = it }, label = { Text("Song or artist") }, singleLine = true)
                    TextButton(onClick = {
                        run {
                            results = soniq.search(query)
                            message = if (results.isEmpty()) "No results" else ""
                        }
                    }) { Text("Search SONIQ") }
                    LazyColumn(Modifier.heightIn(max = 260.dp)) {
                        itemsIndexed(results) { index, track ->
                            Text(
                                "${track.title} · ${track.artist}",
                                Modifier.fillMaxWidth().clickable { onPlay(results, index); open = false }.padding(vertical = 10.dp),
                            )
                        }
                    }
                } else {
                    OutlinedTextField(server, { server = it }, label = { Text("Server") }, singleLine = true)
                    OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true)
                    OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation())
                    TextButton(onClick = { signIn(register = true) }) { Text("Create account") }
                }
                Text(message)
            }
        },
        confirmButton = {
            if (signedIn) {
                TextButton(onClick = { run { message = "Syncing…"; sync.sync(); message = "Synced" } }) { Text("Sync now") }
            } else {
                TextButton(onClick = { signIn(register = false) }) { Text("Sign in") }
            }
        },
        dismissButton = {
            if (signedIn) {
                TextButton(onClick = { run { soniq.logout(); signedIn = false; results = emptyList(); open = false } }) { Text("Sign out") }
            }
        },
    )
}

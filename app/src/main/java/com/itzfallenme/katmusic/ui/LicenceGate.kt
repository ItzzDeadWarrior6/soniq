package com.itzfallenme.katmusic.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import coil.compose.AsyncImage
import com.itzfallenme.katmusic.data.soniq.*
import com.itzfallenme.katmusic.playback.MusicPlayer
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LicenceEntry {
    fun account(): SoniqAccount
    fun musicPlayer(): MusicPlayer
}

private fun date(seconds: Long) = SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(seconds * 1000))

/** Shows the app only while the licence allows it; otherwise the sign-in or activation screens. */
@Composable
fun LicenceGate(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val entry = remember { EntryPointAccessors.fromApplication(context, LicenceEntry::class.java) }
    val account = remember { entry.account() }
    val signedIn by account.signedInState.collectAsState()
    val active by Licence.active.collectAsState()
    val ending by Licence.ending.collectAsState()
    val scope = rememberCoroutineScope()
    val record by account.recordState.collectAsState()
    var offline by remember { mutableStateOf(false) }
    var activated by remember { mutableStateOf<ActivationInfo?>(null) }
    var activating by remember { mutableStateOf(false) }

    suspend fun refresh() {
        offline = account.sync() == SyncResult.OFFLINE
    }

    // Opening the app is the moment to notice a renewal, expiry or revocation.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (account.signedIn && (!Licence.active.value || account.isStale())) scope.launch { refresh() }
    }

    val info = activated
    when {
        info != null && active -> ActivatedScreen(info) { activated = null }
        ending != null && signedIn -> EndingScreen(ending!!, remember { entry.musicPlayer() })
        // While activating, stay on the key screen until the details for the success screen arrive.
        active && !activating -> content()
        !signedIn -> SignInScreen(account) { offline = false }
        // Signed in but never checked on this phone.
        record == null && !offline && !activating -> {
            CheckingScreen()
            LaunchedEffect(Unit) { refresh() }
        }
        else -> ActivationScreen(
            account = account,
            offline = offline,
            onBusy = { activating = it },
            onActivated = { activated = it },
            onRetry = { refresh() },
        )
    }
}

@Composable
private fun SignInScreen(account: SoniqAccount, onSignedIn: () -> Unit) {
    var register by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var rememberMe by rememberSaveable { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var emailError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf(false) }
    var offline by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<Notice?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current

    fun clear() {
        notice = null
        refused = false
        offline = false
    }

    fun submit() {
        if (busy) return
        clear()
        emailError = if (Regex("^\\S+@\\S+\\.\\S+$").matches(email.trim())) null else "Enter a valid email address"
        passwordError = if (password.length >= 8) null else "Use at least 8 characters"
        if (emailError != null || passwordError != null) return
        focus.clearFocus()
        busy = true
        scope.launch {
            try {
                account.signIn(SONIQ_SERVER, email, password, register, rememberMe)
                onSignedIn()
            } catch (error: CancellationException) {
                throw error
            } catch (error: SoniqException) {
                refused = error.code == 401
                notice = Notice(
                    null,
                    if (error.code == 401) "Wrong email or password. Please try again." else error.message.orEmpty(),
                )
            } catch (error: IOException) {
                offline = true
                notice = Notice(null, "Can't reach SONIQ. Check your connection and retry.")
            } catch (error: Exception) {
                offline = true
                notice = Notice(null, "Can't reach SONIQ. Check your connection and retry.")
            } finally {
                busy = false
            }
        }
    }

    SoniqPage {
        Spacer(Modifier.height(48.dp))
        SoniqLogo(headphones = 112)
        Equaliser(Modifier.padding(top = 14.dp), bars = 14, barWidth = 3, maxHeight = 20)
        Spacer(Modifier.height(16.dp))
        if (register) Heading("Create your account", "Your music, on every device")
        else Heading("Welcome back", "Sign in to keep listening")
        NoticeCard(notice, Modifier.padding(top = 18.dp))
        SoniqField(
            "Email", email, { email = it; emailError = null; clear() },
            placeholder = "you@example.com", icon = Icons.Outlined.Email,
            error = emailError, invalid = emailError != null || refused,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next, autoCorrectEnabled = false),
            actions = KeyboardActions.Default,
        )
        SoniqField(
            "Password", password, { password = it; passwordError = null; clear() },
            placeholder = "At least 8 characters", icon = Icons.Outlined.Lock,
            error = passwordError, invalid = passwordError != null || refused,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            actions = KeyboardActions(onDone = { submit() }),
            transformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            trailing = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
                        contentDescription = if (visible) "Hide password" else "Show password",
                        tint = Soniq.Muted,
                    )
                }
            },
        )
        RememberRow(rememberMe) { rememberMe = it }
        PrimaryButton(
            text = when {
                busy && register -> "Creating account..."
                busy -> "Signing in..."
                offline -> "Retry"
                register -> "Create account"
                else -> "Log in"
            },
            onClick = ::submit,
            busy = busy,
        )
        LinkButton(if (register) "I already have an account" else "New to SONIQ? Create an account", enabled = !busy) {
            register = !register
            emailError = null
            passwordError = null
            clear()
        }
    }
}

@Composable
private fun CheckingScreen() {
    SoniqPage {
        Spacer(Modifier.height(200.dp))
        SuccessMark()
        Spacer(Modifier.height(20.dp))
        Text("You're in", style = Soniq.style(28, FontWeight.ExtraBold))
        Text(
            "Checking your licence on this phone...",
            style = Soniq.style(15, color = Soniq.Muted),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun ActivationScreen(
    account: SoniqAccount,
    offline: Boolean,
    onBusy: (Boolean) -> Unit,
    onActivated: (ActivationInfo) -> Unit,
    onRetry: suspend () -> Unit,
) {
    val context = LocalContext.current
    var key by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<ActivationResult?>(null) }
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val complete = key.text.length == 14
    val record by account.recordState.collectAsState()
    val block = LicencePolicy.localBlock(record, System.currentTimeMillis() / 1000)

    fun expired(at: Long) = Notice(
        "Licence expired",
        (if (at > 0) "It ended on ${date(at)}. " else "") + "Renew to keep listening.",
        amber = true,
    )
    val revoked = Notice("Licence revoked", "This key was turned off. Contact support if that looks wrong.")
    val noConnection = Notice("No connection", "Activation needs the internet once. Your key is still here.", amber = true)

    // What the last attempt said, or else why the app is locked.
    val notice = when (val last = result) {
        is ActivationResult.Rejected -> when (last.block) {
            Block.REVOKED -> revoked
            Block.EXPIRED -> expired(last.endedAt)
            else -> Notice("Invalid key", "This key is wrong or already used. Check it and try again.")
        }
        is ActivationResult.Offline -> noConnection
        is ActivationResult.Failed -> Notice(null, last.message)
        else -> when (block) {
            Block.EXPIRED -> expired(record?.until ?: 0L)
            Block.REVOKED -> revoked
            Block.RECHECK -> Notice(
                "Connect to continue",
                "SONIQ hasn't been able to check your licence for 30 days. Connect to the internet once.",
                amber = true,
            )
            else -> if (offline) noConnection else null
        }
    }
    val retry = result is ActivationResult.Offline || (result == null && (offline || block == Block.RECHECK))

    fun submit() {
        if (busy || (!complete && !retry)) return
        focus.clearFocus()
        busy = true
        result = null
        scope.launch {
            try {
                if (complete) {
                    onBusy(true)
                    val answer = account.activate(key.text)
                    if (answer is ActivationResult.Activated) onActivated(answer.info) else result = answer
                } else {
                    onRetry()
                }
            } finally {
                onBusy(false)
                busy = false
            }
        }
    }

    SoniqPage {
        Spacer(Modifier.height(24.dp))
        SoniqLogo(headphones = 88)
        Spacer(Modifier.height(20.dp))
        Heading("Activate your licence", "One time on this phone. Signed in as\n${account.email}")
        NoticeCard(notice, Modifier.padding(top = 18.dp))
        Text(
            "Licence key",
            style = Soniq.style(13, FontWeight.Medium),
            modifier = Modifier.align(Alignment.Start).padding(top = 18.dp, bottom = 6.dp),
        )
        val shape = RoundedCornerShape(18.dp)
        val line = when {
            notice == null -> Soniq.Line
            notice.amber -> Soniq.Amber
            else -> Soniq.Red
        }
        BasicTextField(
            key,
            { typed ->
                val formatted = LicencePolicy.formatKey(typed.text)
                if (formatted != key.text) result = null
                key = if (formatted == typed.text) typed else TextFieldValue(formatted, TextRange(formatted.length))
            },
            singleLine = true,
            textStyle = Soniq.style(22, FontWeight.Bold).copy(letterSpacing = 3.sp, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Soniq.Blue),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { input ->
                Box(
                    Modifier.height(68.dp).background(Soniq.Field, shape).border(1.dp, line, shape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (key.text.isEmpty()) {
                        Text("XXXX-XXXX-XXXX", style = Soniq.style(22, FontWeight.Bold, Soniq.Muted).copy(letterSpacing = 3.sp))
                    }
                    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) { input() }
                }
            },
        )
        // One bar per group of four characters.
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val typed = key.text.count { it != '-' }
            repeat(3) { group ->
                Box(
                    Modifier.weight(1f).height(3.dp)
                        .background(if (typed >= (group + 1) * 4) Soniq.Blue else Soniq.Line, RoundedCornerShape(2.dp)),
                )
            }
        }
        PrimaryButton(
            text = when {
                busy -> "Activating..."
                retry -> "Retry"
                else -> "Activate licence"
            },
            onClick = ::submit,
            enabled = complete || retry || busy,
            busy = busy,
        )
        if (busy) {
            Text(
                "Checking the key and linking this phone...",
                style = Soniq.style(14, color = Soniq.Muted),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
        LinkButton("Buy or renew a key") { openWebsite(context) }
        LinkButton("Log out", muted = true, enabled = !busy) { scope.launch { account.logout() } }
    }
}

private fun openWebsite(context: Context) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$SONIQ_SERVER/premium")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun ActivatedScreen(info: ActivationInfo, onStart: () -> Unit) {
    val daysLeft = ((info.until - System.currentTimeMillis() / 1000 + 86_399) / 86_400).coerceAtLeast(0)
    val lifetime = info.until >= LIFETIME_UNTIL
    val plan = info.days?.let {
        when {
            it >= 36500 -> "Lifetime"
            it == 30 -> "1 month"
            it == 90 -> "3 months"
            it == 180 -> "6 months"
            it == 365 -> "12 months"
            else -> "$it days"
        }
    }
    SoniqPage {
        Spacer(Modifier.height(32.dp))
        SuccessMark()
        Spacer(Modifier.height(20.dp))
        Text("Licence activated", style = Soniq.style(28, FontWeight.ExtraBold))
        Text("You won't be asked again on this phone", style = Soniq.style(15, color = Soniq.Muted), textAlign = TextAlign.Center)
        val shape = RoundedCornerShape(20.dp)
        Column(
            Modifier.fillMaxWidth().padding(top = 20.dp)
                .background(Soniq.Field, shape).border(1.dp, Soniq.Line, shape)
                .padding(horizontal = 18.dp, vertical = 6.dp),
        ) {
            val rows = buildList {
                add("Device" to "Linked · this phone")
                info.devices?.let { used ->
                    add("Devices used" to (info.deviceLimit?.let { "$used of $it" } ?: "$used"))
                }
                plan?.let { add("Plan" to it) }
                add("Expires" to if (lifetime) "Never" else date(info.until))
            }
            rows.forEachIndexed { index, (label, value) ->
                if (index > 0) HorizontalDivider(color = Soniq.Line)
                Row(Modifier.fillMaxWidth().padding(vertical = 13.dp)) {
                    Text(label, style = Soniq.style(15, color = Soniq.Muted), modifier = Modifier.weight(1f))
                    Text(value, style = Soniq.style(15, FontWeight.Bold, if (label == "Device") Soniq.Green else Soniq.Text))
                }
            }
            if (!lifetime) {
                val total = info.days?.takeIf { it > 0 }?.toFloat() ?: daysLeft.toFloat().coerceAtLeast(1f)
                LinearProgressIndicator(
                    progress = { (daysLeft / total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(5.dp),
                    color = Soniq.Blue, trackColor = Soniq.Line,
                    gapSize = 0.dp, drawStopIndicator = {},
                )
                Text("$daysLeft days left", style = Soniq.style(13, color = Soniq.Muted), modifier = Modifier.padding(vertical = 8.dp))
            }
        }
        PrimaryButton("Start listening", onStart)
    }
}

/** The licence ended mid-song: the song plays out, then the activation screen takes over. */
@Composable
private fun EndingScreen(reason: Block, player: MusicPlayer) {
    val state by player.state.collectAsState()
    val track = state.current
    SoniqPage {
        Spacer(Modifier.height(24.dp))
        NoticeCard(
            Notice(
                when (reason) {
                    Block.REVOKED -> "Your licence was revoked"
                    Block.EXPIRED -> "Your licence expired"
                    else -> "Your licence is no longer active"
                },
                "This song will finish, then playback stops.",
                amber = true,
            ),
        )
        val shape = RoundedCornerShape(24.dp)
        Box(
            Modifier.padding(top = 32.dp).fillMaxWidth(0.75f).aspectRatio(1f)
                .clip(shape).background(Soniq.Field).border(1.dp, Soniq.Line, shape),
            contentAlignment = Alignment.Center,
        ) {
            track?.artworkUrl?.let {
                AsyncImage(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alpha = 0.35f)
            }
            Equaliser(Modifier.fillMaxWidth(), bars = 9, barWidth = 10, maxHeight = 90, moving = state.isPlaying)
        }
        Text(
            track?.title.orEmpty(), style = Soniq.style(20, FontWeight.Bold), maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 18.dp),
        )
        Text(track?.artist.orEmpty(), style = Soniq.style(15, color = Soniq.Muted), maxLines = 1, overflow = TextOverflow.Ellipsis)
        val duration = state.durationMs.coerceAtLeast(0L)
        val position = state.positionMs.coerceIn(0L, duration)
        LinearProgressIndicator(
            progress = { if (duration > 0) position.toFloat() / duration else 0f },
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp).height(4.dp),
            color = Soniq.Text, trackColor = Soniq.Line,
            gapSize = 0.dp, drawStopIndicator = {},
        )
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            Text(clock(position), style = Soniq.style(13, color = Soniq.Muted), modifier = Modifier.weight(1f))
            Text(clock(duration), style = Soniq.style(13, color = Soniq.Muted))
        }
    }
}

private fun clock(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)

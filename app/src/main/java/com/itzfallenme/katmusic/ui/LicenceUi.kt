package com.itzfallenme.katmusic.ui

import android.app.Activity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.itzfallenme.katmusic.R

/** Colours and parts of the sign-in and licence screens, taken from the approved design. */
internal object Soniq {
    val Black = Color(0xFF000000)
    val Navy = Color(0xFF0A1B36)
    val Blue = Color(0xFF8FBCFF)
    val OnBlue = Color(0xFF07152E)
    val Field = Color(0xFF111214)
    val Line = Color(0xFF2A2C31)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFF9A9CA3)
    val Red = Color(0xFFD9736F)
    val RedFill = Color(0xFF2A1214)
    val RedLine = Color(0xFF5E2A2E)
    val Amber = Color(0xFFE7B65C)
    val AmberFill = Color(0xFF2B2009)
    val AmberLine = Color(0xFF5F4814)
    val Green = Color(0xFF5CD69C)
    val GreenFill = Color(0xFF10281E)
    val Disabled = Color(0xFF1C1D21)

    @OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
    val Family = FontFamily(
        listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold).map {
            Font(R.font.figtree, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
        },
    )

    fun style(size: Int, weight: FontWeight = FontWeight.Normal, color: Color = Text) =
        TextStyle(fontFamily = Family, fontSize = size.sp, fontWeight = weight, color = color)
}

/** Black page with the navy glow at the top, scrollable and clear of the keyboard and system bars. */
@Composable
internal fun SoniqPage(content: @Composable ColumnScope.() -> Unit) {
    val view = LocalView.current
    // The page is always dark, so the status bar icons must be light whatever the phone theme is.
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val status = bars?.isAppearanceLightStatusBars ?: false
        val navigation = bars?.isAppearanceLightNavigationBars ?: false
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            bars?.isAppearanceLightStatusBars = status
            bars?.isAppearanceLightNavigationBars = navigation
        }
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(
        Modifier
            .fillMaxSize()
            .onSizeChanged { size = it }
            .background(Soniq.Black)
            .background(
                Brush.radialGradient(
                    listOf(Soniq.Navy, Color.Transparent),
                    center = Offset(size.width / 2f, 0f),
                    radius = maxOf(size.width, 1) * 0.95f,
                ),
            )
            .safeDrawingPadding()
            .imePadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            content = content,
        )
    }
}

@Composable
internal fun SoniqLogo(headphones: Int) {
    Image(painterResource(R.drawable.ic_launcher_logo), contentDescription = null, Modifier.size(headphones.dp))
    Text("SONIQ", style = Soniq.style(if (headphones > 100) 30 else 24, FontWeight.Bold).copy(letterSpacing = 1.sp))
}

/** The small moving equaliser under the logo and on the "song will finish" card. */
@Composable
internal fun Equaliser(modifier: Modifier, bars: Int, barWidth: Int, maxHeight: Int, moving: Boolean = true) {
    val transition = rememberInfiniteTransition(label = "equaliser")
    val phase by transition.animateFloat(
        0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "phase",
    )
    Row(
        modifier.height(maxHeight.dp),
        horizontalArrangement = Arrangement.spacedBy(barWidth.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.Bottom,
    ) {
        repeat(bars) { i ->
            val level = if (moving) 0.55f + 0.45f * kotlin.math.sin(phase + i * 1.9f) else 0.35f
            Box(
                Modifier.width(barWidth.dp).height((maxHeight * level.coerceAtLeast(0.12f)).dp)
                    .background(Soniq.Blue, RoundedCornerShape(barWidth.dp)),
            )
        }
    }
}

@Composable
internal fun Heading(title: String, subtitle: String) {
    Text(title, style = Soniq.style(28, FontWeight.ExtraBold), textAlign = TextAlign.Center)
    Text(subtitle, style = Soniq.style(15, color = Soniq.Muted), textAlign = TextAlign.Center)
}

internal data class Notice(val title: String?, val body: String, val amber: Boolean = false)

@Composable
internal fun NoticeCard(notice: Notice?, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(notice) }
    if (notice != null) shown = notice
    AnimatedVisibility(notice != null, modifier) {
        val current = shown ?: return@AnimatedVisibility
        val accent = if (current.amber) Soniq.Amber else Soniq.Red
        val shape = RoundedCornerShape(14.dp)
        Row(
            Modifier.fillMaxWidth()
                .background(if (current.amber) Soniq.AmberFill else Soniq.RedFill, shape)
                .border(1.dp, if (current.amber) Soniq.AmberLine else Soniq.RedLine, shape)
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.ErrorOutline, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            Column {
                current.title?.let { Text(it, style = Soniq.style(15, FontWeight.Bold, accent)) }
                Text(current.body, style = Soniq.style(14, color = accent))
            }
        }
    }
}

@Composable
internal fun SoniqField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    placeholder: String,
    icon: ImageVector,
    error: String?,
    invalid: Boolean = error != null,
    keyboard: KeyboardOptions,
    actions: KeyboardActions,
    transformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth().padding(top = 14.dp)) {
        Text(label, style = Soniq.style(13, FontWeight.Medium), modifier = Modifier.padding(bottom = 6.dp))
        BasicTextField(
            value, onValue,
            singleLine = true,
            textStyle = Soniq.style(16),
            cursorBrush = SolidColor(Soniq.Blue),
            keyboardOptions = keyboard,
            keyboardActions = actions,
            visualTransformation = transformation,
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { input ->
                val shape = RoundedCornerShape(16.dp)
                Row(
                    Modifier.heightIn(min = 54.dp)
                        .background(Soniq.Field, shape)
                        .border(1.dp, if (invalid) Soniq.Red else Soniq.Line, shape)
                        .padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, contentDescription = null, tint = Soniq.Muted, modifier = Modifier.size(20.dp))
                    Box(Modifier.weight(1f).padding(start = 12.dp)) {
                        if (value.isEmpty()) Text(placeholder, style = Soniq.style(16, color = Soniq.Muted))
                        input()
                    }
                    trailing?.invoke()
                }
            },
        )
        AnimatedVisibility(error != null) {
            Text(error.orEmpty(), style = Soniq.style(13, color = Soniq.Red), modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
internal fun RememberRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Remember me", style = Soniq.style(15), modifier = Modifier.weight(1f))
        Switch(
            checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedTrackColor = Soniq.Blue, checkedThumbColor = Soniq.OnBlue, checkedBorderColor = Soniq.Blue,
                uncheckedTrackColor = Soniq.Field, uncheckedThumbColor = Soniq.Muted, uncheckedBorderColor = Soniq.Line,
            ),
        )
    }
}

@Composable
internal fun PrimaryButton(text: String, onClick: () -> Unit, enabled: Boolean = true, busy: Boolean = false) {
    Button(
        onClick = { if (!busy) onClick() },
        enabled = enabled,
        shape = CircleShape,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 56.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Soniq.Blue, contentColor = Soniq.OnBlue,
            disabledContainerColor = Soniq.Disabled, disabledContentColor = Soniq.Muted,
        ),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = Soniq.OnBlue, strokeWidth = 2.dp)
            Spacer(Modifier.width(12.dp))
        }
        Text(text, style = Soniq.style(17, FontWeight.Bold, Color.Unspecified))
    }
}

@Composable
internal fun LinkButton(text: String, muted: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick, enabled = enabled, modifier = Modifier.padding(top = 6.dp)) {
        Text(
            text,
            style = if (muted) Soniq.style(15, color = Soniq.Muted) else Soniq.style(15, FontWeight.Bold, Soniq.Blue),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun SuccessMark() {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val scale by animateFloatAsState(if (shown) 1f else 0.4f, spring(Spring.DampingRatioMediumBouncy), label = "mark")
    Box(
        Modifier.size(112.dp).scale(scale)
            .background(Soniq.GreenFill, CircleShape)
            .border(BorderStroke(1.dp, Soniq.Green.copy(alpha = 0.3f)), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Check, contentDescription = null, tint = Soniq.Green, modifier = Modifier.size(56.dp))
    }
}

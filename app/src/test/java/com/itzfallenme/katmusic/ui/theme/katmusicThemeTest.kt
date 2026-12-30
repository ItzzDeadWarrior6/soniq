package com.itzfallenme.katmusic.ui.theme

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class KatMusicThemeTest {

    @Test
    fun katMusicDarkScheme_usesBrandColors() {
        val scheme = PaletteBuilder.buildKatMusicDarkScheme(amoled = false)

        assertThat(scheme.primary).isEqualTo(Color(0xFF7550FF))
        assertThat(scheme.onPrimary).isEqualTo(Color.White)
        assertThat(scheme.surface).isEqualTo(Color.Black)
        assertThat(scheme.background).isEqualTo(Color.Black)
    }

    @Test
    fun katMusicDarkScheme_amoled_pureBlackSurfaces() {
        val scheme = PaletteBuilder.buildKatMusicDarkScheme(amoled = true)

        assertThat(scheme.primary).isEqualTo(Color(0xFF7550FF))
        assertThat(scheme.onPrimary).isEqualTo(Color.White)
        assertThat(scheme.background).isEqualTo(Color.Black)
        assertThat(scheme.surface).isEqualTo(Color.Black)
        assertThat(scheme.surfaceContainerLowest).isEqualTo(Color.Black)
        assertThat(scheme.surfaceContainerLow).isEqualTo(Color.Black)
    }

    @Test
    fun katMusicLightScheme_usesBrandHighlights() {
        val scheme = PaletteBuilder.buildKatMusicLightScheme()

        assertThat(scheme.onPrimaryContainer).isEqualTo(Color(0xFF1C0A5C))
        assertThat(scheme.inversePrimary).isEqualTo(Color(0xFFB6A5FF))
        assertThat(scheme.inverseSurface).isEqualTo(Color(0xFF101116))
    }
}

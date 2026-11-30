package com.iquintero.kavern.ui.reader.model

import androidx.annotation.StringRes
import com.iquintero.kavern.R
import com.iquintero.kavern.core.storage.ReaderThemeMode

data class ReaderFontFace(
    val assetPath: String,
    val weight: Int = 400,
    val style: String = "normal",
)

data class ReaderFontOption(
    val id: String,
    val label: String,
    val cssFamily: String,
    val assetPath: String? = null,
    val fontFaces: List<ReaderFontFace> = emptyList(),
    val isSerif: Boolean = true,
)

fun ReaderFontOption.fontFaceCss(): String {
    if (fontFaces.isNotEmpty()) {
        return fontFaces.joinToString("\n") { face ->
            """
            @font-face {
                font-family: '$cssFamily';
                src: url('${face.assetPath}');
                font-weight: ${face.weight};
                font-style: ${face.style};
            }
            """.trimIndent()
        }
    }
    return assetPath?.let {
        """
        @font-face {
            font-family: '$cssFamily';
            src: url('$it');
            font-weight: 100 900;
            font-style: normal;
        }
        """
    } ?: ""
}

@Suppress("ktlint:standard:max-line-length")
val readerFontOptions =
    listOf(
        ReaderFontOption("literata", "Literata", "Literata", "file:///android_asset/fonts/Literata/Literata-Variable.woff2", isSerif = true),
        ReaderFontOption("noto_serif", "Noto Serif", "Noto Serif", "file:///android_asset/fonts/Noto_Serif/NotoSerif-Variable.woff2", isSerif = true),
        ReaderFontOption("noto_sans", "Noto Sans", "Noto Sans", "file:///android_asset/fonts/Noto_Sans/NotoSans-Variable.woff2", isSerif = false),
        ReaderFontOption("roboto", "Roboto", "Roboto", "file:///android_asset/fonts/Roboto/Roboto-Variable.woff2", isSerif = false),
        ReaderFontOption(
            "roboto_serif",
            "Roboto Serif",
            "Roboto Serif",
            "file:///android_asset/fonts/Roboto_Serif/RobotoSerif-Variable.woff2",
            isSerif = true,
        ),
        ReaderFontOption("roboto_mono", "Roboto Mono", "Roboto Mono", "file:///android_asset/fonts/Roboto_Mono/RobotoMono-Variable.woff2", isSerif = false),
        ReaderFontOption("open_sans", "Open Sans", "Open Sans", "file:///android_asset/fonts/Open_Sans/OpenSans-Variable.woff2", isSerif = false),
        ReaderFontOption(
            "open_dyslexic",
            "OpenDyslexic",
            "OpenDyslexic",
            isSerif = false,
            fontFaces =
                listOf(
                    ReaderFontFace("file:///android_asset/fonts/OpenDyslexic/OpenDyslexic-Regular.woff2"),
                    ReaderFontFace("file:///android_asset/fonts/OpenDyslexic/OpenDyslexic-Bold.woff2", weight = 700),
                    ReaderFontFace("file:///android_asset/fonts/OpenDyslexic/OpenDyslexic-Italic.woff2", style = "italic"),
                    ReaderFontFace(
                        "file:///android_asset/fonts/OpenDyslexic/OpenDyslexic-BoldItalic.woff2",
                        weight = 700,
                        style = "italic",
                    ),
                ),
        ),
        ReaderFontOption("nunito", "Nunito", "Nunito", "file:///android_asset/fonts/Nunito/Nunito-Variable.woff2", isSerif = false),
        ReaderFontOption("bitter", "Bitter", "Bitter", "file:///android_asset/fonts/Bitter/Bitter-Variable.woff2", isSerif = true),
        ReaderFontOption("ubuntu", "Ubuntu", "Ubuntu", "file:///android_asset/fonts/Ubuntu/Ubuntu-Regular.woff2", isSerif = false),
        ReaderFontOption("system_sans", "System Sans", "sans-serif", assetPath = null, isSerif = false),
        ReaderFontOption("system_serif", "System Serif", "serif", assetPath = null, isSerif = true),
    )

data class ReaderThemeOption(
    val mode: ReaderThemeMode,
    @StringRes val labelRes: Int,
)

val readerThemeOptions =
    listOf(
        ReaderThemeOption(ReaderThemeMode.Light, R.string.reader_theme_day),
        ReaderThemeOption(ReaderThemeMode.Dark, R.string.reader_theme_night),
        ReaderThemeOption(ReaderThemeMode.DarkHighContrast, R.string.reader_theme_night_high_contrast),
        ReaderThemeOption(ReaderThemeMode.Sepia, R.string.reader_theme_sepia),
        ReaderThemeOption(ReaderThemeMode.SepiaHighContrast, R.string.reader_theme_sepia_high_contrast),
        ReaderThemeOption(ReaderThemeMode.Gray, R.string.reader_theme_gray),
    )

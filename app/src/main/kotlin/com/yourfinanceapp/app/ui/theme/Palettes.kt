package com.yourfinanceapp.app.ui.theme

/** A color of a palette (DEC-160): a stable key, its value, and for the neutral one, whether text on it is white. */
data class PaletteColor(val key: String, val hex: String, val whiteText: Boolean? = null)

/**
 * DEC-160: the two palettes, complete and with the values the product owner chose. Neutral colors carry their
 * own text color (white except Arena and Plata); feminine colors take it from [Ink].
 */
object Palettes {
    val NEUTRAL: List<PaletteColor> = listOf(
        PaletteColor("red", "#d73337", true), PaletteColor("orange", "#ec6f00", true), PaletteColor("amber", "#f5a400", true),
        PaletteColor("yellow", "#e7c100", true), PaletteColor("lime", "#8ab700", true), PaletteColor("green", "#00943e", true),
        PaletteColor("turquoise", "#00917d", true), PaletteColor("cyan", "#009bab", true), PaletteColor("sky", "#0094ce", true),
        PaletteColor("blue", "#0065d2", true), PaletteColor("indigo", "#4449c6", true), PaletteColor("violet", "#7544cd", true),
        PaletteColor("purple", "#8c2faf", true), PaletteColor("magenta", "#c72da2", true), PaletteColor("pink", "#d8488c", true),
        PaletteColor("brown", "#945820", true), PaletteColor("sand", "#c1a681", false), PaletteColor("slate", "#576574", true),
        PaletteColor("graphite", "#2f3338", true), PaletteColor("silver", "#b9bec4", false),
    )

    val FEMININE: List<PaletteColor> = listOf(
        PaletteColor("coral", "#fda19a"), PaletteColor("apricot", "#ffb286"), PaletteColor("honey", "#fbc77c"),
        PaletteColor("lemon", "#f7dd7d"), PaletteColor("pistachio", "#c4e785"), PaletteColor("mint", "#8fe1a1"),
        PaletteColor("foam", "#85decd"), PaletteColor("aquamarine", "#7bd9e3"), PaletteColor("heaven", "#85cff3"),
        PaletteColor("cornflower", "#8cbaf7"), PaletteColor("periwinkle", "#9dabf7"), PaletteColor("lavender", "#bda8fc"),
        PaletteColor("lilac", "#d79df0"), PaletteColor("orchid", "#f292d3"), PaletteColor("rose", "#f6a0c1"),
        PaletteColor("mocha", "#c39b81"), PaletteColor("cream", "#f8eace"), PaletteColor("mist", "#bbc5d5"),
        PaletteColor("plum", "#985593"), PaletteColor("raspberry", "#c94f7c"),
    )

    fun of(feminine: Boolean): List<PaletteColor> = if (feminine) FEMININE else NEUTRAL
}

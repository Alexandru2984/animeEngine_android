package eu.animaengine.android.wallpaper

import android.content.Context
import androidx.annotation.StringRes
import eu.animaengine.android.R
import eu.animaengine.android.engine.EngineDirectories
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * What the live wallpaper shows behind its characters. A wallpaper is
 * opaque — Android does not show another wallpaper through it — so it
 * always has one of these.
 */
sealed interface WallpaperBackdrop {
    data class Solid(val color: Int) : WallpaperBackdrop

    data class Gradient(val top: Int, val bottom: Int) : WallpaperBackdrop

    /** The picture the user chose; [version] changes with each new one, so it is drawn again. */
    data class Picture(val version: Long) : WallpaperBackdrop

    /** As the engine takes it (`crates/anima-android/src/backdrop.rs`). */
    fun toJson(): JSONObject = when (this) {
        is Solid -> JSONObject().put("kind", "solid").put("color", hex(color))
        is Gradient -> JSONObject().put("kind", "gradient").put("top", hex(top)).put("bottom", hex(bottom))
        is Picture -> JSONObject().put("kind", "picture")
    }

    /** Its main colours, for the system's colours drawn from the wallpaper; none for a picture. */
    fun colors(): Pair<Int, Int>? = when (this) {
        is Solid -> color to color
        is Gradient -> top to bottom
        is Picture -> null
    }

    companion object {
        val DEFAULT: WallpaperBackdrop = Gradient(Backdrops.gradients[0].top, Backdrops.gradients[0].bottom)

        /** `#rrggbb`, the alpha left out. */
        fun hex(color: Int): String = String.format(Locale.ROOT, "#%06x", color and 0xFFFFFF)

        /** Where the engine keeps the chosen picture (`backdrop::picture_path`). */
        fun pictureFile(context: Context): File =
            File(EngineDirectories.of(context).data, "wallpaper/backdrop.png")
    }
}

/** A colour or a gradient offered for the backdrop, and its name for people. */
data class NamedColor(@param:StringRes val name: Int, val color: Int)

data class NamedGradient(@param:StringRes val name: Int, val top: Int, val bottom: Int)

/** The backdrops offered: a few colours and gradients that characters stand out on. */
object Backdrops {
    val colors = listOf(
        NamedColor(R.string.backdrop_night, 0xFF101826.toInt()),
        NamedColor(R.string.backdrop_slate, 0xFF37474F.toInt()),
        NamedColor(R.string.backdrop_ocean, 0xFF0E4C6E.toInt()),
        NamedColor(R.string.backdrop_forest, 0xFF1E4D2B.toInt()),
        NamedColor(R.string.backdrop_plum, 0xFF4A2545.toInt()),
        NamedColor(R.string.backdrop_sand, 0xFFE8D9B5.toInt()),
        NamedColor(R.string.backdrop_rose, 0xFFF2C4CE.toInt()),
        NamedColor(R.string.backdrop_snow, 0xFFF4F5F7.toInt()),
    )

    val gradients = listOf(
        NamedGradient(R.string.backdrop_midnight, 0xFF05070F.toInt(), 0xFF26315A.toInt()),
        NamedGradient(R.string.backdrop_dusk, 0xFF2B1E3F.toInt(), 0xFFF28C6B.toInt()),
        NamedGradient(R.string.backdrop_sea, 0xFF0B3D5C.toInt(), 0xFF4FB3BF.toInt()),
        NamedGradient(R.string.backdrop_meadow, 0xFF0F2E1F.toInt(), 0xFF6FA36A.toInt()),
        NamedGradient(R.string.backdrop_dawn, 0xFFFCE3C8.toInt(), 0xFF9EC5E8.toInt()),
    )
}

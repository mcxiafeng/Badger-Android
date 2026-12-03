package top.mcxiafeng.badger.ui.glass

import androidx.compose.runtime.Immutable

/**
 * One global optical recipe (2026-12-01 user request): every glass surface — icon pills, long
 * capsules, menus, dialogs and the nav indicator — reads the same depth/refraction/dispersion
 * baseline. Per-shape presets were removed on purpose so a single edit retunes the whole app;
 * the user re-specifies the values themselves from here on.
 *
 * History: 30/50/15 → 39/63/23 → 48/78/23 → 56/90/32 (settled values) → all-zero during the
 * 2026-12-03 notch hunt (the notch turned out to be the sampling scale, not these) → restored
 * to the settled 56/90/32.
 */
internal const val GLASS_DEPTH = 56f
internal const val GLASS_REFRACTION = 90f
internal const val GLASS_DISPERSION = 32f

/** Default frost: 5 design units. Only modal dialogs take the deeper 30-unit frost. */
internal const val GLASS_FROST_UNITS = 5f
internal const val DIALOG_FROST_UNITS = 30f

/**
 * The floating bottom bar's own lens, one step stronger than the global recipe (2026-12-02
 * request): the bar is the largest glass surface on screen and floats over scrolling content,
 * so it carries the extra depth and bend without crowding a small pane. Dispersion stays on
 * the global value — the wide capsule showed rainbow striping at high dispersion before.
 */
internal const val BAR_LENS_DEPTH = 66f
internal const val BAR_LENS_REFRACTION = 105f

/** Optical settings use the same design units as the glass sample, before density conversion. */
@Immutable
internal data class GlassOpticalParameters(
    val depth: Float = GLASS_DEPTH,
    val refraction: Float = GLASS_REFRACTION,
    val dispersion: Float = GLASS_DISPERSION,
    /**
     * Fraction by which the lens demagnifies its sampled backdrop (0 = none, 0.05 = content
     * appears 95% of true size). Only the selection capsule's enlarged state uses it
     * (2026-12-04 user spec); it fades out together with the rest of the optical recipe.
     */
    val sampleShrink: Float = 0f,
    /**
     * Gaussian frost strength in the same design units as the optical sample. Defaults to the
     * shared 5-unit pane frost; the modal dialog preset raises it to 30 (2026-12-04 user spec).
     */
    val frostUnits: Float = GLASS_FROST_UNITS,
) {
    fun faded(progress: Float): GlassOpticalParameters {
        val fraction = progress.coerceIn(0f, 1f)
        return GlassOpticalParameters(
            depth * fraction,
            refraction * fraction,
            dispersion * fraction,
            sampleShrink * fraction,
            frostUnits * fraction,
        )
    }

    companion object {
        val Default = GlassOpticalParameters()

        /** Kept as an alias so call sites keep their shape intent while sharing one recipe. */
        val Icon = Default

        /**
         * Long capsules — grouped toolbars, floating toolbars. They stay on the global recipe:
         * the stronger [BottomBar] values are tuned for the bar's size and would crowd these
         * smaller pills.
         */
        val Bar = Default

        /** The floating bottom bar alone: deeper band, stronger bend, global dispersion. */
        val BottomBar = GlassOpticalParameters(depth = BAR_LENS_DEPTH, refraction = BAR_LENS_REFRACTION)

        /** Modal dialogs keep the deep 30-unit frost; every other glass surface uses 5. */
        val Dialog = GlassOpticalParameters(frostUnits = DIALOG_FROST_UNITS)

        /**
         * The selection capsule on the bottom bar (2026-12-03): a thin, quiet lens — the
         * capsule is small and moves constantly, so the global band width and bend read as a
         * heavy wobbling edge there. Depth and refraction both sit well below the global
         * recipe; dispersion stays global.
         */
        val Indicator = GlassOpticalParameters(depth = 28f, refraction = 72f)
    }
}

package me.cortex.voxy.client.core;

/**
 * The vanilla fog values of the current frame, captured before Voxy removes the
 * vanilla fog from the vanilla chunks.
 *
 * <p>A close fog (water, lava, powder snow, blindness, darkness, and any
 * dimension whose fog ends before the vanilla render distance) stays on the
 * vanilla chunks and hides the LOD behind it. A far fog is removed from the
 * vanilla chunks and applied by Voxy to the LOD only, so the scene has one fog
 * instead of two that disagree at the border.
 */
public final class VanillaFog {
    /** True when the fog is a close fog that vanilla keeps on the vanilla chunks. */
    public static boolean closeFog;
    /** True when the vanilla environmental fog was removed from the vanilla chunks. */
    public static boolean vanillaEnvRemoved;
    /** Original vanilla environmental fog distances, in blocks. */
    public static float vanillaEnvStart;
    public static float vanillaEnvEnd;

    private VanillaFog() {}
}

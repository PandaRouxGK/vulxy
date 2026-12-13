package me.cortex.voxy.client.core.rendering.building;

import me.cortex.voxy.common.Logger;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Counts the water Voxy really meshes and really submits, once per second.
 *
 * <p>-Dvoxy.debugFluidStats=true turns it on; -Dvoxy.debugFluidMarker=true turns
 * it on too, since the marker is only useful next to these numbers.
 *
 * <p>The counts split the near sections (lvl 0, inside Minecraft's own render
 * distance) from the LOD sections (lvl &gt; 0). Far water that is never meshed
 * shows up as "lodQuads=0" while "quads" keeps growing, and water that is meshed
 * but never drawn shows up as "lodQuads&gt;0" with "translucentDraws=0".
 */
public final class VoxyDebugFluidStats {
    private static final boolean ENABLED = Boolean.getBoolean("voxy.debugFluidStats")
            || Boolean.getBoolean("voxy.debugFluidMarker")
            || Boolean.getBoolean("voxy.debugWaterOnly");

    private static final AtomicLong FLUID_QUADS = new AtomicLong();
    private static final AtomicLong FLUID_QUADS_LOD = new AtomicLong();
    private static final AtomicLong FLUID_SECTIONS = new AtomicLong();
    private static final AtomicLong FLUID_SECTIONS_LOD = new AtomicLong();
    private static final AtomicLong SECTIONS = new AtomicLong();

    //Filled from the GPU draw-count readback (sections the translucent pass drew).
    private static volatile int translucentDraws = -1;
    private static volatile int translucentCap = -1;
    private static volatile int geometrySections = -1;
    //Water quads the translucent vertex shader saw in the last frame it read back.
    //This is after culling: a section the traversal drops, or a quad the draw does
    //not include, is not counted. -1 means no readback yet.
    private static volatile int waterQuadsDrawn = -1;

    //One column per LOD level: sections meshed, sections that emitted water, water quads.
    private static final int LEVELS = 8;
    private static final AtomicLong[] LEVEL_SECTIONS = new AtomicLong[LEVELS];
    private static final AtomicLong[] LEVEL_FLUID = new AtomicLong[LEVELS];
    private static final AtomicLong[] LEVEL_QUADS = new AtomicLong[LEVELS];
    private static final boolean[] SEA_ROW_DUMPED = new boolean[LEVELS];
    static {
        for (int i = 0; i < LEVELS; i++) {
            LEVEL_SECTIONS[i] = new AtomicLong();
            LEVEL_FLUID[i] = new AtomicLong();
            LEVEL_QUADS[i] = new AtomicLong();
        }
    }

    private static long lastLog = System.nanoTime();
    private static long lastQuads, lastQuadsLod, lastSections, lastSectionsLod, lastSectionsAll;

    private VoxyDebugFluidStats() {
    }

    /**
     * One dump per level: what the raw section data holds on the sea row (y=63), so a
     * missing LOD sea can be read as missing data instead of missing meshing.
     */
    public static void seaRow(int lvl, int water, int air, int solid, long sample) {
        if (!ENABLED || lvl < 0 || lvl >= LEVELS || SEA_ROW_DUMPED[lvl]) return;
        SEA_ROW_DUMPED[lvl] = true;
        Logger.info("Voxy searow: lvl=" + lvl + " water=" + water + " air=" + air
                + " solid=" + solid + " sampleId=" + sample);
    }

    public static boolean enabled() {
        return ENABLED;
    }

    /** One fluid quad left the mesher. lvl is the section's LOD level. */
    public static void fluidQuad(int lvl) {
        if (!ENABLED) return;
        FLUID_QUADS.incrementAndGet();
        if (lvl > 0) FLUID_QUADS_LOD.incrementAndGet();
        if (lvl >= 0 && lvl < LEVELS) LEVEL_QUADS[lvl].incrementAndGet();
    }

    /** One section finished meshing; hasFluid says whether it emitted fluid quads. */
    public static void section(int lvl, boolean hasFluid) {
        if (!ENABLED) return;
        SECTIONS.incrementAndGet();
        if (lvl >= 0 && lvl < LEVELS) {
            LEVEL_SECTIONS[lvl].incrementAndGet();
            if (hasFluid) LEVEL_FLUID[lvl].incrementAndGet();
        }
        if (hasFluid) {
            FLUID_SECTIONS.incrementAndGet();
            if (lvl > 0) FLUID_SECTIONS_LOD.incrementAndGet();
        }
    }

    /** From the GPU readback: how many sections the translucent pass drew, and its ceiling. */
    public static void translucentDraws(int draws, int cap, int sections) {
        translucentDraws = draws;
        translucentCap = cap;
        geometrySections = sections;
    }

    /** From the GPU readback: water quads the translucent vertex shader received. */
    public static void waterQuadsDrawn(int quads) {
        waterQuadsDrawn = quads;
    }

    /** Logs one line per second. Called from the render thread. */
    public static void tick() {
        if (!ENABLED) return;
        long now = System.nanoTime();
        if (now - lastLog < 1_000_000_000L) return;
        lastLog = now;

        long q = FLUID_QUADS.get();
        long ql = FLUID_QUADS_LOD.get();
        long s = FLUID_SECTIONS.get();
        long sl = FLUID_SECTIONS_LOD.get();
        long sa = SECTIONS.get();

        Logger.info("Voxy fluid: quads=" + q + " (+" + (q - lastQuads) + ")"
                + " lodQuads=" + ql + " (+" + (ql - lastQuadsLod) + ")"
                + " fluidSections=" + s + " (+" + (s - lastSections) + ")"
                + " lodFluidSections=" + sl + " (+" + (sl - lastSectionsLod) + ")"
                + " meshedSections=" + sa + " (+" + (sa - lastSectionsAll) + ")"
                + " translucentDraws=" + translucentDraws
                + " translucentCap=" + translucentCap
                + " waterQuadsDrawn=" + waterQuadsDrawn
                + " geometrySections=" + geometrySections);

        StringBuilder sb = new StringBuilder("Voxy levels:");
        for (int i = 0; i < LEVELS; i++) {
            long ls = LEVEL_SECTIONS[i].get();
            if (ls == 0) continue;
            sb.append(" lvl").append(i)
              .append(" s=").append(ls)
              .append(" w=").append(LEVEL_FLUID[i].get())
              .append(" q=").append(LEVEL_QUADS[i].get());
        }
        Logger.info(sb.toString());

        lastQuads = q;
        lastQuadsLod = ql;
        lastSections = s;
        lastSectionsLod = sl;
        lastSectionsAll = sa;
    }
}

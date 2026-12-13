package me.cortex.voxy.client.core.rendering.building;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * The data brick of the flat ocean pass: four 16x16-cell quads per section, at sea level.
 *
 * <p>Nothing draws this buffer yet. It exists so the next step (a dedicated opaque pass) has
 * its input, and so the numbers can be checked before any renderer touches it.
 *
 * <p>Entry layout, 24 bytes, little endian: world origin X (int), world origin Z (int), cell size
 * in blocks (int), level &lt;&lt; 2 | quad index (int), sea level in blocks (float), reserved (int).
 */
public final class FlatWaterQuads {
    /** Quads per section: the quad encoding carries the span on 4 bits, so 32 cells need 4 quads. */
    public static final int QUADS_PER_SECTION = 4;
    /** Cells per side of one flat quad. */
    public static final int CELLS = 16;
    public static final int ENTRY_BYTES = 24;
    /** Sea level in blocks, the height every flat water quad is written at. */
    public static final float SEA_LEVEL = 63.0f;

    private static final boolean ENABLED =
            Boolean.parseBoolean(System.getProperty("voxy.flatWater", "true"));

    private static ByteBuffer buffer = ByteBuffer.allocateDirect(ENTRY_BYTES * 4096).order(ByteOrder.nativeOrder());
    private static int entries;
    private static int sections;

    private FlatWaterQuads() {}

    /** The recorded entries, ready to copy: position at 0, {@link #byteSize()} bytes valid. */
    public static synchronized ByteBuffer data() {
        ByteBuffer copy = buffer.duplicate().order(ByteOrder.nativeOrder());
        copy.position(0);
        copy.limit(entries * ENTRY_BYTES);
        return copy.slice().order(ByteOrder.nativeOrder());
    }

    public static synchronized int byteSize() {
        return entries * ENTRY_BYTES;
    }

    public static boolean enabled() {
        return ENABLED;
    }

    /** Number of flat quads written so far. */
    public static synchronized int quadCount() {
        return entries;
    }

    /** Number of sections taken so far. */
    public static synchronized int sectionCount() {
        return sections;
    }

    /**
     * Record one section that carries surface water: its four flat quads at sea level.
     * Called from the mesher when the section is cooked, never from the renderer.
     */
    public static synchronized void section(int sectionX, int sectionZ, int lvl) {
        if (!ENABLED) return;
        sections++;
        //World origin and cell size are resolved here, once, so the draw pass never has to
        //decode a section key.
        int cell = 1 << lvl;
        int originX = sectionX << (lvl + 5);
        int originZ = sectionZ << (lvl + 5);
        for (int quad = 0; quad < QUADS_PER_SECTION; quad++) {
            put(originX, originZ, cell, lvl, quad);
        }
        if (sections <= 8 || sections % 250 == 0) {
            me.cortex.voxy.common.Logger.info(
                    "Voxy flatwater: sections=" + sections + " quads=" + entries
                            + " last=lvl" + lvl + " origin=" + originX + "," + originZ + " cell=" + cell);
        }
    }

    private static void put(int originX, int originZ, int cell, int lvl, int quad) {
        if (buffer.remaining() < ENTRY_BYTES) {
            grow();
        }
        buffer.putInt(originX);
        buffer.putInt(originZ);
        buffer.putInt(cell);
        buffer.putInt((lvl << 2) | quad);
        buffer.putFloat(SEA_LEVEL);
        buffer.putInt(0);
        entries++;
    }

    private static void grow() {
        ByteBuffer bigger = ByteBuffer.allocateDirect(buffer.capacity() * 2).order(ByteOrder.nativeOrder());
        buffer.flip();
        bigger.put(buffer);
        buffer = bigger;
    }
}

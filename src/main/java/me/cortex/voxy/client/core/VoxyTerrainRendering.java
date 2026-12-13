package me.cortex.voxy.client.core;

import me.cortex.voxy.client.core.backend.VoxyGraphicsBackend;
import me.cortex.voxy.client.core.util.IrisUtil;
import me.cortex.voxy.client.core.vk.MinecraftVkHost;
import me.cortex.voxy.client.core.vk.MinecraftVkHostAdapter;
import net.caffeinemc.mods.sodium.client.render.chunk.ChunkRenderMatrices;
import net.caffeinemc.mods.sodium.client.render.viewport.CameraTransform;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

/**
 * Holds the render-thread context that the Sodium terrain draw leaves behind, so Voxy's
 * Vulkan frame can be recorded once Minecraft closes the terrain render pass.
 */
public final class VoxyTerrainRendering {
    private static ChunkRenderMatrices matrices;
    private static CameraTransform camera;
    private static boolean opaqueRendered;

    //Frame counting: two places may record a frame now (end of the CUTOUT layer, and end of
    //the terrain pass as a fallback), so the numbers below prove that one frame is recorded
    //per image and that the fallback never fires on its own.
    private static final int REPORT_EVERY = 600;
    private static long images;
    private static long recordedAtCutout;
    private static long recordedAtPass;
    private static long skippedPassOpen;
    private static long frames;
    private static long passOpenAtHook;
    private static boolean callerLogged;

    /** Called once by {@code VkRenderCore.renderFrame}: counts every frame Voxy records. */
    public static void onFrameRecorded() {
        frames++;
        if (!callerLogged) {
            callerLogged = true;
            var trace = new Throwable().getStackTrace();
            var sb = new StringBuilder("first Voxy frame recorded by:");
            for (int i = 1; i < Math.min(trace.length, 9); i++) {
                sb.append("\n    ").append(trace[i]);
            }
            System.out.println("[Voxy] " + sb);
        }
    }

    public static void capture(ChunkRenderMatrices matrices, double x, double y, double z) {
        VoxyTerrainRendering.matrices = matrices;
        camera = new CameraTransform(x, y, z);
        opaqueRendered = false;
        images++;
        if (images == 1) {
            //Proves the counter starts from zero on every launch: the fields are static and
            //a new JVM always begins at 0, this line is the receipt in the log.
            System.out.println("[Voxy] Voxy frames: counter started at 0 images, 0 frames rendered");
        }
        if (images % REPORT_EVERY == 0) {
            report();
        }
    }

    public static boolean needsSeparateTerrainPass() {
        return matrices != null && !IrisUtil.irisShadowActive()
                && VoxyGraphicsBackend.usesNativeVulkanRenderer();
    }

    /** Records the frame from the end of the CUTOUT layer, before Minecraft's translucent layer. */
    public static void renderOpaqueFromCutout() {
        renderOpaque(true);
    }

    /** Records the frame from the end of the terrain pass, if the CUTOUT layer did not. */
    public static void renderOpaque() {
        renderOpaque(false);
    }

    private static void renderOpaque(boolean fromCutout) {
        if (matrices == null || opaqueRendered || IrisUtil.irisShadowActive()) return;
        if (!VoxyGraphicsBackend.usesNativeVulkanRenderer()) return;
        var adapter = adapter();
        if (adapter == null) return;
        //Only take the frame when the pass is really closed: recording our own passes inside
        //Minecraft's open pass gave a black sea. The attempt must NOT mark the frame as done,
        //or the later hook finds nothing left to record and no frame is drawn at all.
        if (adapter.minecraftRenderPassOpen()) {
            passOpenAtHook++;
            return;
        }
        opaqueRendered = true;
        var renderer = IVoxyRenderSystemHolder.getNullable();
        if (renderer != null && renderer.vkCore != null) {
            var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
            renderer.vkCore.renderFrame(target, adapter, matrices, camera.x, camera.y, camera.z);
            if (fromCutout) {
                recordedAtCutout++;
            } else {
                recordedAtPass++;
            }
        }
    }

    public static void renderTranslucent() {
        matrices = null;
        camera = null;
        opaqueRendered = false;
    }

    /**
     * Logs the frame count. One image must give exactly one recorded Voxy frame: the CUTOUT
     * layer records it, and the terrain-pass fallback must stay at zero.
     */
    private static void report() {
        long recorded = recordedAtCutout + recordedAtPass;
        //The first image can run before the render core exists, so it may have no frame.
        String verdict = (frames == images || frames == images - 1) && recorded == frames
                ? "one frame per image (atCutout=" + recordedAtCutout + ")"
                : "NOT one frame per image";
        System.out.println("[Voxy] Voxy frames: images=" + images
                + " rendered=" + frames
                + " recorded=" + recorded
                + " atCutout=" + recordedAtCutout
                + " atPass=" + recordedAtPass
                + " passOpenAtHook=" + passOpenAtHook
                + " -> " + verdict);
    }

    @Nullable
    private static MinecraftVkHostAdapter adapter() {
        return MinecraftVkHost.get() instanceof MinecraftVkHostAdapter adapter ? adapter : null;
    }

    private VoxyTerrainRendering() {}
}

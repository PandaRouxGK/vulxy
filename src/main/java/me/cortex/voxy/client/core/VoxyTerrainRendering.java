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

    public static void capture(ChunkRenderMatrices matrices, double x, double y, double z) {
        VoxyTerrainRendering.matrices = matrices;
        camera = new CameraTransform(x, y, z);
        opaqueRendered = false;
    }

    public static boolean needsSeparateTerrainPass() {
        return matrices != null && !IrisUtil.irisShadowActive()
                && VoxyGraphicsBackend.usesNativeVulkanRenderer();
    }

    public static void renderOpaque() {
        if (matrices == null || opaqueRendered || IrisUtil.irisShadowActive()) return;
        opaqueRendered = true;
        if (!VoxyGraphicsBackend.usesNativeVulkanRenderer()) return;
        var adapter = adapter();
        if (adapter == null) return;
        if (adapter.minecraftRenderPassOpen()) return;
        var renderer = IVoxyRenderSystemHolder.getNullable();
        if (renderer != null && renderer.vkCore != null) {
            var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
            renderer.vkCore.renderFrame(target, adapter, matrices, camera.x, camera.y, camera.z);
        }
    }

    public static void renderTranslucent() {
        matrices = null;
        camera = null;
        opaqueRendered = false;
    }

    @Nullable
    private static MinecraftVkHostAdapter adapter() {
        return MinecraftVkHost.get() instanceof MinecraftVkHostAdapter adapter ? adapter : null;
    }

    private VoxyTerrainRendering() {}
}

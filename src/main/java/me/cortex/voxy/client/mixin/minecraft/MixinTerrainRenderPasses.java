package me.cortex.voxy.client.mixin.minecraft;

import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import me.cortex.voxy.client.core.VoxyTerrainRendering;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 26.4 keeps sky, opaque terrain and (classic) translucent terrain in one render pass that
 * LevelRenderer.close()s before the OIT or always-on-top passes run. Voxy records its
 * Vulkan draws here: Minecraft's command buffer is still recording, the terrain pass is
 * closed, and the depth buffer holds the vanilla terrain.
 */
@Mixin(LevelRenderer.class)
public class MixinTerrainRenderPasses {
    @Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/commands/RenderPass;close()V", ordinal = 0,
            shift = At.Shift.AFTER))
    private void voxy$afterTerrainPass(GpuBufferSlice fog, FeatureRenderDispatcher.PreparedFrame features,
                                      boolean useOit, ChunkSectionsToRender sections, boolean seeThrough,
                                      boolean alwaysOnTop, CallbackInfo ci) {
        //The frame is normally recorded earlier, right after the CUTOUT layer closes, so the
        //LOD sits under the water and the ice. These two calls only cover a path where no
        //cutout layer ran this frame (no terrain pass at all): then the matrices are still
        //held and the frame has to be recorded here, or not at all.
        VoxyTerrainRendering.renderOpaque();
        VoxyTerrainRendering.renderTranslucent();
    }
}

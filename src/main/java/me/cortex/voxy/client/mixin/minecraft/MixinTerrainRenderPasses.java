package me.cortex.voxy.client.mixin.minecraft;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.textures.FilterMode;
import me.cortex.voxy.client.core.VoxyTerrainRendering;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LevelTargetBundle;
import net.minecraft.client.renderer.RenderPassLayouts;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;
import java.util.OptionalDouble;

/**
 * 26.4 keeps sky, opaque terrain and (classic) translucent terrain in one render pass that
 * LevelRenderer.close()s before the OIT or always-on-top passes run. Voxy records its
 * Vulkan draws here: Minecraft's command buffer is still recording, the terrain pass is
 * closed, and the depth buffer holds the vanilla terrain.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinTerrainRenderPasses {
    @Shadow
    private LevelTargetBundle targets;

    @Shadow
    private void executeClassicTransparency(ChunkSectionsToRender sections,
            ChunkSectionsToRender.ImprovedFogTextures fog, FeatureRenderDispatcher.PreparedFrame features,
            RenderPass pass, boolean seeThrough) {
        throw new AssertionError();
    }

    @Inject(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/commands/RenderPass;close()V", ordinal = 0,
            shift = At.Shift.AFTER))
    private void voxy$afterTerrainPass(GpuBufferSlice fog, FeatureRenderDispatcher.PreparedFrame features,
                                      boolean useOit, ChunkSectionsToRender sections, boolean seeThrough,
                                      boolean alwaysOnTop, CallbackInfo ci) {
        //The frame is normally recorded earlier, right before the translucent layer, so the
        //LOD sits under the water and the ice. These two calls only cover a path where no
        //terrain pass ran this frame: then the matrices are still held and the frame has to
        //be recorded here, or not at all.
        VoxyTerrainRendering.renderOpaque();
        VoxyTerrainRendering.renderTranslucent();
    }

    /**
     * 26.4 draws the solid terrain and the classic translucent terrain (water, ice) in one
     * render pass, so Voxy cannot record its frame between them: the frame would land after
     * the water, and the LOD would be hidden behind it. Close the solid pass here, record
     * Voxy's frame (the depth holds only opaque and cutout terrain, so the LOD sits under
     * the water), then open a load-only pass for the translucent layer.
     */
    @Redirect(method = "lambda$addMainPass$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;executeClassicTransparency(Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender;Lnet/minecraft/client/renderer/chunk/ChunkSectionsToRender$ImprovedFogTextures;Lnet/minecraft/client/renderer/feature/FeatureRenderDispatcher$PreparedFrame;Lcom/mojang/renderpearl/api/commands/RenderPass;Z)V"))
    private void voxy$splitTranslucent(LevelRenderer self, ChunkSectionsToRender sections,
                                       ChunkSectionsToRender.ImprovedFogTextures fog,
                                       FeatureRenderDispatcher.PreparedFrame features,
                                       RenderPass pass, boolean seeThrough) {
        if (!VoxyTerrainRendering.needsSeparateTerrainPass()) {
            this.executeClassicTransparency(sections, fog, features, pass, seeThrough);
            return;
        }
        //Close the solid pass so Voxy's own render passes can run on the command buffer.
        pass.close();
        VoxyTerrainRendering.renderOpaqueFromCutout();
        //Reopen the same attachments (load, no clear) for the translucent layer.
        RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        RenderPass translucent = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
                () -> "Voxy translucent", RenderPassLayouts.COLOR_DEPTH,
                main.getColorTextureView(), Optional.empty(),
                main.getDepthTextureView(), OptionalDouble.empty());
        RenderSystem.bindDefaultUniforms(translucent);
        translucent.setUniform("WaterMaskSampler",
                this.targets.waterMask.get().getColorTextureView(),
                RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST));
        this.executeClassicTransparency(sections, fog, features, translucent, seeThrough);
        translucent.close();
    }
}

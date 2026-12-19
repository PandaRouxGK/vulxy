package me.cortex.voxy.client.mixin.minecraft;

import me.cortex.voxy.client.config.VoxyConfig;
import me.cortex.voxy.client.core.IVoxyRenderSystemHolder;
import me.cortex.voxy.client.core.VanillaFog;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.world.level.material.FogType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = FogRenderer.class, priority = 900)//We must execute before sodium
public class MixinFogRenderer {
    @Inject(method = "setupFog", at = @At("RETURN"))
    private void voxy$modifyFog(Camera camera, int renderDistanceInChunks, DeltaTracker deltaTracker, float darkenWorldAmount, ClientLevel level, boolean thickFog, CallbackInfoReturnable<FogData> cir) {
        if (!VoxyConfig.CONFIG.isRenderingEnabled()) return;

        var vrs = IVoxyRenderSystemHolder.getNullable();
        if (vrs == null) return;
        var data = cir.getReturnValue();
        var fogType = camera.getFogType();
        float renderDistance = renderDistanceInChunks * 16.0f;
        //A close fog hides everything near (water, lava, powder snow, blindness,
        //darkness) or ends before the vanilla render distance (the Nether): vanilla
        //keeps it on the vanilla chunks and Voxy hides the LOD behind it. A far fog
        //is removed from the vanilla chunks and applied by Voxy to the LOD only, so
        //the scene has one fog instead of two that disagree at the border.
        boolean closeFog = (fogType != null && fogType != FogType.NONE && fogType != FogType.ATMOSPHERIC)
                || data.environmentalEnd < renderDistance;
        VanillaFog.closeFog = closeFog;
        VanillaFog.vanillaEnvStart = data.environmentalStart;
        VanillaFog.vanillaEnvEnd = data.environmentalEnd;

        var mode = VoxyConfig.CONFIG.getFogMode();
        boolean removeEnvFog = mode.removesVanillaEnvFog || (vrs.isVulkanBackend() && mode.hasFog);
        VanillaFog.vanillaEnvRemoved = removeEnvFog && !closeFog;
        if (VanillaFog.vanillaEnvRemoved) {
            data.environmentalStart = 99999999;
            data.environmentalEnd = 99999999;
        }

        data.renderDistanceStart = 999999999;
        data.renderDistanceEnd = 999999999;
    }
}

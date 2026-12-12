package me.cortex.voxy.client.mixin.minecraft;

import com.mojang.renderpearl.backend.opengl.GlStateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

//GlDevice is package private in 26.4, so its state manager is reached through this accessor.
@Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlDevice")
public interface AccessorGlDevice {
    @Accessor("stateManager")
    GlStateManager voxy$stateManager();
}

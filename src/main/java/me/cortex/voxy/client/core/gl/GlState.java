package me.cortex.voxy.client.core.gl;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import me.cortex.voxy.client.mixin.minecraft.AccessorGlDevice;

//Minecraft 26.4 keeps one GlStateManager per GlDevice instead of static methods, so Voxy
//borrows the live one. Render thread only.
public final class GlState {
    public static GlStateManager get() {
        return ((AccessorGlDevice) RenderSystem.getDevice()).voxy$stateManager();
    }

    private GlState() {}
}

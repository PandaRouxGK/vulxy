package me.cortex.voxy.client.core.gl;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import com.mojang.renderpearl.backend.opengl.GlStateManager;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;
import me.cortex.voxy.client.mixin.minecraft.AccessorGlDevice;
import me.cortex.voxy.client.mixin.minecraft.MixinFrontendGpuDevice;

//Minecraft 26.4 keeps one GlStateManager per GlDevice instead of static methods, so Voxy
//borrows the live one. Render thread only.
public final class GlState {
    public static GlStateManager get() {
        GpuDeviceBackend backend = backend(RenderSystem.getDevice());
        if (backend instanceof AccessorGlDevice glDevice) {
            return glDevice.voxy$stateManager();
        }
        throw new IllegalStateException("Voxy needs the OpenGL backend to borrow its state manager, the active backend is "
                + (backend == null ? "unknown" : backend.getClass().getName()));
    }

    /**
     * RenderSystem hands out a RenderPearl frontend device, which only wraps the real
     * backend. GlDevice is package private, so a cast to the accessor interface is the
     * only way to reach it (see MixinFrontendGpuDevice).
     */
    public static GpuDeviceBackend backend(GpuDevice device) {
        if (device == null) return null;
        if (device instanceof FrontendGpuDevice frontend) {
            return ((MixinFrontendGpuDevice) frontend).voxy$getBackend();
        }
        return device instanceof GpuDeviceBackend raw ? raw : null;
    }

    private GlState() {}
}

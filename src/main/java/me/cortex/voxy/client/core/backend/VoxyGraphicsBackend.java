package me.cortex.voxy.client.core.backend;

import com.mojang.renderpearl.api.device.GpuDevice;

import java.util.Locale;

/** Selects a Voxy renderer on top of Minecraft's active graphics API. */
public enum VoxyGraphicsBackend {
    UNKNOWN,
    OPENGL,
    VULKAN;

    public enum RendererMode {
        NATIVE,
        BLAZE3D
    }

    public enum ActiveRenderer {
        UNAVAILABLE,
        NATIVE,
        BLAZE3D
    }

    private static VoxyGraphicsBackend current = UNKNOWN;
    private static ActiveRenderer activeRenderer = ActiveRenderer.UNAVAILABLE;
    private static boolean nativeRendererAvailable;
    private static String vulkanUnavailableReason;

    /** Why the Vulkan renderer cannot run on this device, or null. */
    public static String vulkanUnavailableReason() {
        return vulkanUnavailableReason;
    }

    public static void setVulkanUnavailableReason(String reason) {
        vulkanUnavailableReason = reason;
    }

    public static void initialize(GpuDevice device) {
        String backendName = device.getDeviceInfo().backendName().toLowerCase(Locale.ROOT);
        if (backendName.contains("vulkan")) {
            current = VULKAN;
        } else if (backendName.contains("opengl")) {
            current = OPENGL;
        } else {
            current = UNKNOWN;
        }
        nativeRendererAvailable = false;
        activeRenderer = ActiveRenderer.UNAVAILABLE;
    }

    public static VoxyGraphicsBackend current() {
        return current;
    }

    public static void resolveRenderer(RendererMode preference, boolean nativeAvailable) {
        nativeRendererAvailable = nativeAvailable;
        applyPreference(preference);
    }

    /** Keeps all Voxy render paths disabled while an interactive choice is pending. */
    public static void deferRendererSelection() {
        nativeRendererAvailable = false;
        activeRenderer = ActiveRenderer.UNAVAILABLE;
    }

    public static void applyPreference(RendererMode preference) {
        RendererMode resolvedPreference = preference == null ? RendererMode.NATIVE : preference;
        activeRenderer = switch (resolvedPreference) {
            case BLAZE3D -> ActiveRenderer.BLAZE3D;
            case NATIVE -> nativeRendererAvailable ? ActiveRenderer.NATIVE : ActiveRenderer.UNAVAILABLE;
        };
    }

    public static ActiveRenderer activeRenderer() {
        return activeRenderer;
    }

    public static boolean isNativeRendererAvailable() {
        return nativeRendererAvailable;
    }

    public static boolean usesNativeRenderer() {
        return activeRenderer == ActiveRenderer.NATIVE;
    }

    public static boolean usesBlaze3dRenderer() {
        return activeRenderer == ActiveRenderer.BLAZE3D;
    }

    /**
     * Minecraft's Vulkan device is created before any mod runs and it enables
     * neither VK_KHR_dynamic_rendering, VK_KHR_push_descriptor nor the
     * vertexPipelineStoresAndAtomics/fragmentStoresAndAtomics features, so Voxy's
     * Vulkan shaders and passes cannot be created on it (see docs/VULKAN_PORT.md).
     * -Dvoxy.experimentalNativeVulkan=true forces the attempt on another device.
     */
    public static boolean usesNativeVulkanRenderer() {
        if (current != VULKAN || !usesNativeRenderer()) return false;
        if (Boolean.getBoolean("voxy.experimentalNativeVulkan")) return true;
        return vulkanUnavailableReason == null;
    }

    public static boolean usesNativeOpenGlRenderer() {
        return current == OPENGL && usesNativeRenderer();
    }

    public boolean hasImplementedRenderer() {
        return usesNativeRenderer();
    }

    /**
     * Kept for the existing mixin call sites. The alternative renderer only
     * uses public Blaze3D APIs, so it works on both OpenGL and Vulkan devices.
     */
    public boolean supportsBlaze3dProbe() {
        return usesBlaze3dRenderer();
    }

    public static String statusLine() {
        return "minecraft=" + current.name().toLowerCase(Locale.ROOT)
                + ", renderer=" + activeRenderer.name().toLowerCase(Locale.ROOT)
                + ", nativeAvailable=" + nativeRendererAvailable;
    }
}

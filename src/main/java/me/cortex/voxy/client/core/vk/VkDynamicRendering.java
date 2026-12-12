package me.cortex.voxy.client.core.vk;

import me.cortex.voxy.common.Logger;
import org.lwjgl.system.JNI;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.KHRDynamicRendering;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkRenderingInfo;

/**
 * Dynamic rendering entry points.
 *
 * VK_KHR_dynamic_rendering is core in Vulkan 1.3, so Minecraft's device does not
 * enable the extension, and the LWJGL device capabilities Voxy sees were built
 * from a lower API level: every vkCmd*Rendering pointer in them is zero even
 * though the driver exports the entry points. The pointers are resolved once per
 * device through vkGetDeviceProcAddr and written back into the capabilities table,
 * after which the normal LWJGL calls work.
 */
public final class VkDynamicRendering {
    private static final java.util.Set<Long> PATCHED = java.util.Collections.newSetFromMap(new java.util.HashMap<>());

    public static void begin(VkCommandBuffer cmd, VkRenderingInfo info) {
        install(cmd);
        KHRDynamicRendering.vkCmdBeginRenderingKHR(cmd, info);
    }

    public static void end(VkCommandBuffer cmd) {
        install(cmd);
        KHRDynamicRendering.vkCmdEndRenderingKHR(cmd);
    }

    private static void install(VkCommandBuffer cmd) {
        var caps = cmd.getCapabilities();
        if (!PATCHED.add(caps.hashCode() == 0 ? -1L : (long) System.identityHashCode(caps))) return;
        var device = cmd.getDevice();
        long begin = resolve(device, "vkCmdBeginRendering", "vkCmdBeginRenderingKHR");
        long end = resolve(device, "vkCmdEndRendering", "vkCmdEndRenderingKHR");
        if (begin == 0 || end == 0) {
            throw new IllegalStateException("The Vulkan device does not expose dynamic rendering");
        }
        patch(caps, "vkCmdBeginRendering", begin);
        patch(caps, "vkCmdBeginRenderingKHR", begin);
        patch(caps, "vkCmdEndRendering", end);
        patch(caps, "vkCmdEndRenderingKHR", end);
        Logger.info("Voxy VK: installed dynamic rendering entry points (begin=0x"
                + Long.toHexString(begin) + " end=0x" + Long.toHexString(end) + ")");
    }

    //The entry point must be the driver's device-level function: those take the
    //command buffer as first argument. The pointer the loader returns through the
    //instance is a trampoline that reads a dispatch table from its first argument
    //as if it were the VkDevice, so it is only used to look vkGetDeviceProcAddr up.
    private static long resolve(org.lwjgl.vulkan.VkDevice device, String core, String khr) {
        long pointer = VK10.vkGetDeviceProcAddr(device, core);
        if (pointer == 0) {
            pointer = VK10.vkGetDeviceProcAddr(device, khr);
        }
        if (pointer == 0) {
            var host = MinecraftVkHost.get();
            if (host != null) {
                pointer = driverProcAddress(host.instance(), device, core);
                if (pointer == 0) {
                    pointer = driverProcAddress(host.instance(), device, khr);
                }
            }
        }
        return pointer;
    }

    private static long driverProcAddress(org.lwjgl.vulkan.VkInstance instance,
                                          org.lwjgl.vulkan.VkDevice device, String name) {
        long getDeviceProcAddr = VK10.vkGetInstanceProcAddr(instance, "vkGetDeviceProcAddr");
        if (getDeviceProcAddr == 0) return 0;
        try (var stack = MemoryStack.stackPush()) {
            var address = MemoryUtil.memAddress(stack.UTF8(name));
            return JNI.callPPP(device.address(), address, getDeviceProcAddr);
        }
    }

    private static void patch(Object caps, String fieldName, long pointer) {
        try {
            var unsafe = UnsafeHolder.UNSAFE;
            var field = org.lwjgl.vulkan.VKCapabilitiesDevice.class.getDeclaredField(fieldName);
            unsafe.putLong(caps, (long) unsafe.objectFieldOffset(field), pointer);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot install " + fieldName, e);
        }
    }

    private static final class UnsafeHolder {
        static final sun.misc.Unsafe UNSAFE;
        static {
            try {
                var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
                field.setAccessible(true);
                UNSAFE = (sun.misc.Unsafe) field.get(null);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    }

    private VkDynamicRendering() {
    }
}

package me.cortex.voxy.client.core.vk;

import me.cortex.voxy.common.Logger;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK11;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryBudgetPropertiesEXT;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties2;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * One line every five seconds with the numbers that show whether a long session
 * holds: frames per second, process memory and, when VK_EXT_memory_budget is on
 * the device, the VRAM the driver reports in use.
 */
public final class VkStats {
    private static final long INTERVAL_NANOS = 5_000_000_000L;
    private static long windowStart = System.nanoTime();
    private static long windowFrames;
    private static long totalFrames;
    private static boolean budgetAvailable = true;

    public static void frame(VkPhysicalDevice physicalDevice, VkDevice device) {
        windowFrames++;
        totalFrames++;
        long now = System.nanoTime();
        if (now - windowStart < INTERVAL_NANOS) return;
        double seconds = (now - windowStart) / 1.0e9;
        long frames = windowFrames;
        windowStart = now;
        windowFrames = 0;

        StringBuilder line = new StringBuilder("Voxy VK stats: fps=")
                .append(String.format(java.util.Locale.ROOT, "%.1f", frames / seconds))
                .append(", frames=").append(totalFrames)
                .append(", rssMb=").append(rssMb());
        line.append(", chunks=").append(loadedChunks());
        long vram = vramUsedMb(physicalDevice, device);
        if (vram >= 0) {
            line.append(", vramUsedMb=").append(vram);
        }
        Logger.info(line.toString());
        Runtime runtime = Runtime.getRuntime();
        Logger.info("Voxy VK stats: heapUsedMb=" + (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024));
    }

    private static long vramUsedMb(VkPhysicalDevice physicalDevice, VkDevice device) {
        if (!budgetAvailable) return -1;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var budget = VkPhysicalDeviceMemoryBudgetPropertiesEXT.calloc(stack).sType$Default();
            var properties = VkPhysicalDeviceMemoryProperties2.calloc(stack).sType$Default();
            properties.pNext(budget.address());
            VK11.vkGetPhysicalDeviceMemoryProperties2(physicalDevice, properties);
            long used = 0;
            for (int i = 0; i < budget.heapUsage().capacity(); i++) {
                used += budget.heapUsage(i);
            }
            return used / (1024 * 1024);
        } catch (RuntimeException e) {
            //Extension not enabled on this device: stop asking.
            budgetAvailable = false;
            return -1;
        }
    }

    private static int loadedChunks() {
        try {
            var level = net.minecraft.client.Minecraft.getInstance().level;
            return level == null ? 0 : level.getChunkSource().getLoadedChunksCount();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static long rssMb() {
        try {
            for (String line : Files.readAllLines(Path.of("/proc/self/status"))) {
                if (line.startsWith("VmRSS:")) {
                    String kb = line.replaceAll("[^0-9]", "");
                    if (!kb.isEmpty()) return Long.parseLong(kb) / 1024;
                }
            }
        } catch (IOException | RuntimeException ignored) {
            //No /proc: report 0 rather than fail the frame
        }
        return 0;
    }

    private VkStats() {
    }
}

package me.cortex.voxy.client.core.vk;

import me.cortex.voxy.common.Logger;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkAllocationCallbacks;
import org.lwjgl.vulkan.VkBaseOutStructure;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkExtensionProperties;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceFeatures;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan13Features;
import org.lwjgl.vulkan.KHRDynamicRendering;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VK14;
import org.lwjgl.vulkan.VkPhysicalDeviceDynamicRenderingFeatures;

import static org.lwjgl.system.MemoryStack.stackPush;

/**
 * Adds the Vulkan features Voxy's renderer needs to Minecraft's device creation.
 *
 * Minecraft builds its VkDeviceCreateInfo from a RenderPearl FeatureSet and calls
 * vkCreateDevice once, before any mod is loaded. Device features cannot be turned
 * on afterwards, so the last moment to ask for them is that call: this class
 * rewrites the extension list and the feature chain just before vkCreateDevice
 * runs.
 *
 * Every request is gated on what the GPU supports, and the whole patch is off with
 * -Dvoxy.patchVulkanDevice=false, which leaves Minecraft's device exactly as it
 * would be without Voxy.
 */
public final class VulkanDevicePatcher {
    private static final String PROPERTY = "voxy.patchVulkanDevice";
    //LWJGL parses the create info again after vkCreateDevice returns (to build the
    //VkDevice capability table), so everything this patch points at must outlive
    //the call. These native blocks live for the process lifetime: a few hundred
    //bytes, allocated once per device creation.
    private static final java.util.List<Object> KEEP_ALIVE = new java.util.ArrayList<>();
    private static final String DYNAMIC_RENDERING = "VK_KHR_dynamic_rendering";

    /**
     * Patches {@code info}, runs vkCreateDevice and returns its result.
     */
    public static int createDevice(VkPhysicalDevice physicalDevice, VkDeviceCreateInfo info,
                                   VkAllocationCallbacks allocator, PointerBuffer pDevice) {
        try (MemoryStack stack = stackPush()) {
            if (Boolean.parseBoolean(System.getProperty(PROPERTY, "true"))) {
                try {
                    patch(physicalDevice, info, stack);
                } catch (RuntimeException e) {
                    Logger.error("Voxy could not extend Minecraft's Vulkan device features, the device stays as Minecraft created it", e);
                }
            }
            return VK12.vkCreateDevice(physicalDevice, info, allocator, pDevice);
        }
    }

    private static void patch(VkPhysicalDevice physicalDevice, VkDeviceCreateInfo info, MemoryStack stack) {
        var supported = VkPhysicalDeviceFeatures.calloc(stack);
        VK10.vkGetPhysicalDeviceFeatures(physicalDevice, supported);
        boolean dynamicRendering = supportsExtension(physicalDevice, stack, DYNAMIC_RENDERING);

        //Core feature bits: only ask for what the GPU supports. Minecraft passes the
        //same struct as pEnabledFeatures and through the VkPhysicalDeviceFeatures2
        //chain, so one write covers both.
        var features = info.pEnabledFeatures();
        boolean vertexStores = false;
        boolean fragmentStores = false;
        if (features != null) {
            if (supported.vertexPipelineStoresAndAtomics()) {
                features.vertexPipelineStoresAndAtomics(true);
                vertexStores = true;
            }
            if (supported.fragmentStoresAndAtomics()) {
                features.fragmentStoresAndAtomics(true);
                fragmentStores = true;
            }
        }

        //Only used by the periodic statistics line; harmless when unused.
        if (supportsExtension(physicalDevice, stack, "VK_EXT_memory_budget")) {
            addExtension(info, "VK_EXT_memory_budget", stack);
        }

        boolean dynamicRenderingFeature = false;
        if (dynamicRendering) {
            dynamicRenderingFeature = enableDynamicRenderingFeature(info, stack);
            addExtension(info, DYNAMIC_RENDERING, stack);
        }

        Logger.info("Voxy VK device patch: vertexPipelineStoresAndAtomics=" + vertexStores
                + ", fragmentStoresAndAtomics=" + fragmentStores
                + ", dynamicRenderingExtension=" + dynamicRendering
                + ", dynamicRenderingFeature=" + dynamicRenderingFeature);
    }

    /**
     * Sets dynamicRendering in the pNext chain: on an existing Vulkan 1.3 feature
     * struct when Minecraft already has one, otherwise on a new one added in front.
     * Returns true when the flag ends up enabled.
     */
    private static boolean enableDynamicRenderingFeature(VkDeviceCreateInfo info, MemoryStack stack) {
        long head = info.pNext();
        if (head == 0) {
            return false;
        }
        long node = head;
        while (node != 0) {
            var base = VkBaseOutStructure.createSafe(node);
            int sType = base.sType();
            if (sType == VK14.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES
                    || sType == KHRDynamicRendering.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DYNAMIC_RENDERING_FEATURES_KHR) {
                VkPhysicalDeviceDynamicRenderingFeatures.createSafe(node).dynamicRendering(true);
                return true;
            }
            if (sType == VK13.VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES) {
                //Only flip the bit: the other 1.3 features in this struct are
                //Minecraft's choice (synchronization2 and friends) and must stay.
                VkPhysicalDeviceVulkan13Features.createSafe(node).dynamicRendering(true);
                return true;
            }
            var next = base.pNext();
            long nextAddress = next == null ? 0 : next.address();
            if (nextAddress == node) break;
            node = nextAddress;
        }
        //A struct that carries only the dynamic rendering flag: it cannot turn off
        //any feature Minecraft asked for.
        var dynamicRendering = VkPhysicalDeviceDynamicRenderingFeatures.calloc().sType$Default()
                .dynamicRendering(true)
                .pNext(head);
        KEEP_ALIVE.add(dynamicRendering);
        info.pNext(dynamicRendering.address());
        return true;
    }

    private static void addExtension(VkDeviceCreateInfo info, String name, MemoryStack stack) {
        var existing = info.ppEnabledExtensionNames();
        int count = existing == null ? 0 : existing.remaining();
        Logger.info("Voxy VK device patch: Minecraft asked for " + count + " device extensions");
        var nameBuffer = MemoryUtil.memUTF8(name);
        KEEP_ALIVE.add(nameBuffer);
        long address = MemoryUtil.memAddress(nameBuffer);
        for (int i = 0; i < count; i++) {
            var existingName = MemoryUtil.memUTF8(existing.get(i));
            if (existingName.equals(name)) return;
        }
        var names = MemoryUtil.memAllocPointer(count + 1);
        KEEP_ALIVE.add(names);
        for (int i = 0; i < count; i++) {
            names.put(i, existing.get(i));
        }
        names.put(count, address);
        //absolute puts do not move the position, so set it explicitly before flip
        names.position(count + 1).flip();
        info.ppEnabledExtensionNames(names);
        Logger.info("Voxy VK device patch: asked for " + info.enabledExtensionCount() + " device extensions");
    }

    private static boolean supportsExtension(VkPhysicalDevice physicalDevice, MemoryStack stack, String wanted) {
        var count = stack.mallocInt(1);
        VK10.vkEnumerateDeviceExtensionProperties(physicalDevice, (String) null, count, null);
        if (count.get(0) <= 0) return false;
        //Native memory: a whole extension list does not fit in a MemoryStack frame
        //when the call stack above already holds frames.
        long address = org.lwjgl.system.MemoryUtil.nmemAllocChecked((long) count.get(0) * VkExtensionProperties.SIZEOF);
        try {
            var list = VkExtensionProperties.create(address, count.get(0));
            if (VK10.vkEnumerateDeviceExtensionProperties(physicalDevice, (String) null, count, list) != VK10.VK_SUCCESS) {
                return false;
            }
            for (int i = 0; i < count.get(0); i++) {
                if (list.get(i).extensionNameString().equals(wanted)) return true;
            }
            return false;
        } finally {
            org.lwjgl.system.MemoryUtil.nmemFree(address);
        }
    }

    private VulkanDevicePatcher() {
    }
}

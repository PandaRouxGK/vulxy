package me.cortex.voxy.client.core.vk;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAttachmentDescription2;
import org.lwjgl.vulkan.VkAttachmentReference2;
import org.lwjgl.vulkan.VkClearValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkFramebufferCreateInfo;
import org.lwjgl.vulkan.VkRenderPassBeginInfo;
import org.lwjgl.vulkan.VkRenderPassCreateInfo2;
import org.lwjgl.vulkan.VkSubpassBeginInfo;
import org.lwjgl.vulkan.VkSubpassDependency2;
import org.lwjgl.vulkan.VkSubpassDescription2;
import org.lwjgl.vulkan.VkSubpassEndInfo;
import org.lwjgl.vulkan.VK12;
import org.lwjgl.vulkan.VkDevice;

import java.util.HashMap;
import java.util.Map;

import static me.cortex.voxy.client.core.vk.VkUtil.check;
import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Classic VkRenderPass objects for Voxy's Vulkan frame.
 *
 * Minecraft 26.4 creates its Vulkan device at an API level below 1.3 and does
 * not enable VK_KHR_dynamic_rendering, so neither vkCmdBeginRendering nor its
 * KHR alias exists on the device: Minecraft renders through VkRenderPass
 * objects (vkCmdBeginRenderPass2) and Voxy has to do the same.
 *
 * One render pass is created per (usage, colour format, depth format); pipelines
 * are built against the pass of their usage, and begin() creates (and caches)
 * the framebuffer for the exact image views of the call.
 */
public final class VkRenderPasses {
    /** Depth-only pass that clears the depth-bound image. */
    public static final String DEPTH_CLEAR = "depth-clear";
    /** Clear colour + depth/stencil (stencil cleared to the given value). */
    public static final String SETUP = "setup";
    /** Load colour + depth/stencil (Voxy's offscreen LOD passes). */
    public static final String LOAD = "load";
    /** Load Minecraft's colour + depth (final composite). */
    public static final String COMPOSITE = "composite";

    private final VkFrameCtx ctx;
    private final Map<String, Long> passes = new HashMap<>();
    private final Map<String, Long> framebuffers = new HashMap<>();

    public VkRenderPasses(VkFrameCtx ctx) {
        this.ctx = ctx;
    }

    public long pass(String usage, int colorFormat, int depthFormat) {
        String key = usage + "|" + colorFormat + "|" + depthFormat;
        Long cached = this.passes.get(key);
        if (cached != null) {
            return cached;
        }
        long handle = this.create(usage, colorFormat, depthFormat);
        this.passes.put(key, handle);
        return handle;
    }

    private static boolean hasStencil(int depthFormat) {
        return depthFormat == VK_FORMAT_D16_UNORM_S8_UINT
                || depthFormat == VK_FORMAT_D24_UNORM_S8_UINT
                || depthFormat == VK_FORMAT_D32_SFLOAT_S8_UINT;
    }

    private long create(String usage, int colorFormat, int depthFormat) {
        boolean color = colorFormat != VK_FORMAT_UNDEFINED;
        boolean depth = depthFormat != VK_FORMAT_UNDEFINED;
        boolean stencil = depth && hasStencil(depthFormat);
        boolean clear = usage.equals(DEPTH_CLEAR) || usage.equals(SETUP);

        try (MemoryStack stack = stackPush()) {
            //v2 structures, like Minecraft's own backend: Mesa's Intel driver
            //crashes on vkCmdBeginRenderPass2/vkCmdEndRenderPass2 with a render
            //pass created through the Vulkan 1.0 vkCreateRenderPass entry point.
            var attachments = VkAttachmentDescription2.calloc((color ? 1 : 0) + (depth ? 1 : 0), stack);
            int attachmentCount = 0;
            if (color) {
                attachments.get(attachmentCount++)
                        .sType$Default()
                        .format(colorFormat)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(clear ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                        .initialLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                        .finalLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            }
            if (depth) {
                attachments.get(attachmentCount++)
                        .sType$Default()
                        .format(depthFormat)
                        .samples(VK_SAMPLE_COUNT_1_BIT)
                        .loadOp(clear ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD)
                        .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                        .stencilLoadOp(stencil
                                ? (clear ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD)
                                : VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                        .stencilStoreOp(stencil ? VK_ATTACHMENT_STORE_OP_STORE : VK_ATTACHMENT_STORE_OP_DONT_CARE)
                        .initialLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL)
                        .finalLayout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
            }

            var colorRef = VkAttachmentReference2.calloc(1, stack)
                    .sType$Default()
                    .attachment(0)
                    .layout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            var depthRef = VkAttachmentReference2.calloc(1, stack)
                    .sType$Default()
                    .attachment(color ? 1 : 0)
                    .layout(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);

            var subpass = VkSubpassDescription2.calloc(1, stack)
                    .sType$Default()
                    .pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS);
            if (color) {
                subpass.pColorAttachments(colorRef);
            }
            if (depth) {
                subpass.pDepthStencilAttachment(depthRef.get(0));
            }

            //Voxy transitions every image itself right before the pass, so the
            //dependencies only have to order the external writes against the
            //attachment reads/writes of the subpass and vice versa.
            var dependencies = VkSubpassDependency2.calloc(2, stack);
            for (int i = 0; i < 2; i++) {
                dependencies.get(i)
                        .sType$Default()
                        .srcSubpass(i == 0 ? VK_SUBPASS_EXTERNAL : 0)
                        .dstSubpass(i == 0 ? 0 : VK_SUBPASS_EXTERNAL)
                        .srcStageMask(VK_PIPELINE_STAGE_ALL_COMMANDS_BIT)
                        .dstStageMask(VK_PIPELINE_STAGE_ALL_COMMANDS_BIT)
                        .srcAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT)
                        .dstAccessMask(VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT);
            }

            var rpci = VkRenderPassCreateInfo2.calloc(stack).sType$Default()
                    .pAttachments(attachments)
                    .pSubpasses(subpass)
                    .pDependencies(dependencies);
            var pPass = stack.mallocLong(1);
            check(VK12.vkCreateRenderPass2(this.ctx.vk().device, rpci, null, pPass), "vkCreateRenderPass2(" + usage + ")");
            return pPass.get(0);
        }
    }

    /**
     * Begins {@code usage} over the given attachment views. Formats must match the
     * ones the pass was created with; {@code colorFormat == VK_FORMAT_UNDEFINED}
     * means depth-only.
     */
    public void begin(VkCommandBuffer cmd, String usage,
                      long colorView, int colorFormat,
                      long depthView, int depthFormat,
                      int width, int height,
                      float red, float green, float blue, float alpha,
                      float depthClear, int stencilClear) {
        long renderPass = this.pass(usage, colorFormat, depthFormat);
        long framebuffer = this.framebuffer(renderPass, colorView, depthView, width, height);
        try (MemoryStack stack = stackPush()) {
            //clearValueCount must equal the pass' attachment count
            boolean color = colorFormat != VK_FORMAT_UNDEFINED;
            boolean depth = depthFormat != VK_FORMAT_UNDEFINED;
            var clear = VkClearValue.calloc((color ? 1 : 0) + (depth ? 1 : 0), stack);
            int clearIndex = 0;
            if (color) {
                clear.get(clearIndex++).color().float32(0, red).float32(1, green).float32(2, blue).float32(3, alpha);
            }
            if (depth) {
                clear.get(clearIndex).depthStencil().depth(depthClear).stencil(stencilClear);
            }

            var begin = VkRenderPassBeginInfo.calloc(stack).sType$Default()
                    .renderPass(renderPass)
                    .framebuffer(framebuffer)
                    .pClearValues(clear);
            begin.renderArea().offset().set(0, 0);
            begin.renderArea().extent().set(width, height);
            var subpassBegin = VkSubpassBeginInfo.calloc(stack).sType$Default()
                    .contents(VK_SUBPASS_CONTENTS_INLINE);
            VK12.vkCmdBeginRenderPass2(cmd, begin, subpassBegin);
        }
    }

    public void end(VkCommandBuffer cmd) {
        //Minecraft's backend opens its passes with vkCmdBeginRenderPass2, so close
        //with the matching vkCmdEndRenderPass2.
        try (MemoryStack stack = stackPush()) {
            var subpassEnd = VkSubpassEndInfo.calloc(stack).sType$Default();
            VK12.vkCmdEndRenderPass2(cmd, subpassEnd);
        }
    }

    private long framebuffer(long renderPass, long colorView, long depthView, int width, int height) {
        String key = renderPass + "|" + colorView + "|" + depthView + "|" + width + "x" + height;
        Long cached = this.framebuffers.get(key);
        if (cached != null) {
            return cached;
        }
        try (MemoryStack stack = stackPush()) {
            int count = (colorView != 0 ? 1 : 0) + (depthView != 0 ? 1 : 0);
            var views = stack.mallocLong(count);
            int i = 0;
            if (colorView != 0) views.put(i++, colorView);
            if (depthView != 0) views.put(i, depthView);
            views.flip();
            var fbci = VkFramebufferCreateInfo.calloc(stack).sType$Default()
                    .renderPass(renderPass)
                    .pAttachments(views)
                    .width(width)
                    .height(height)
                    .layers(1);
            var pFramebuffer = stack.mallocLong(1);
            check(vkCreateFramebuffer(this.ctx.vk().device, fbci, null, pFramebuffer), "vkCreateFramebuffer");
            this.framebuffers.put(key, pFramebuffer.get(0));
            return pFramebuffer.get(0);
        }
    }

    public void free() {
        this.ctx.waitIdleRetireAll();
        VkDevice device = this.ctx.vk().device;
        for (long framebuffer : this.framebuffers.values()) {
            vkDestroyFramebuffer(device, framebuffer, null);
        }
        for (long renderPass : this.passes.values()) {
            vkDestroyRenderPass(device, renderPass, null);
        }
        this.framebuffers.clear();
        this.passes.clear();
    }
}


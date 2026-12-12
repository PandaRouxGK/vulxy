package me.cortex.voxy.client.core.vk.render;

import me.cortex.voxy.client.core.vk.VkDynamicRendering;

import com.mojang.renderpearl.api.textures.GpuTextureView;
import me.cortex.voxy.client.core.RenderProperties;
import me.cortex.voxy.client.core.VoxyRenderSystem;
import me.cortex.voxy.client.core.vk.VkBuffer;
import me.cortex.voxy.client.core.vk.VkCmd;
import me.cortex.voxy.client.core.vk.VkFrameCtx;
import me.cortex.voxy.client.core.vk.VkImage2D;
import me.cortex.voxy.client.core.vk.VkShaderPipeline;
import me.cortex.voxy.client.core.vk.VkShaderSource;
import me.cortex.voxy.client.core.vk.VkUploadStream;
import org.joml.Matrix4f;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkRenderingAttachmentInfoKHR;
import org.lwjgl.vulkan.VkRenderingInfoKHR;

import java.util.List;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.KHRDynamicRendering.vkCmdBeginRenderingKHR;
import static org.lwjgl.vulkan.KHRDynamicRendering.vkCmdEndRenderingKHR;
import static org.lwjgl.vulkan.VK10.*;

//The two fullscreen passes bracketing Voxy's VK frame, mirroring the GL
// NormalRenderPipeline:
//
//  SETUP  — clear Voxy's offscreen depth-stencil (depth=clear, stencil=1) and
//           colour, then copy MC's depth in (transformed into Voxy's projection
//           space by the fragment shader) writing stencil=0 where vanilla
//           terrain exists. LOD terrain then renders with stencil==1 only.
//
//  COMPOSITE — alpha-blend Voxy's offscreen colour into MC's frame, emitting
//           depth transformed back into vanilla's projection space, with the
//           environmental fog ramp applied.
public class VkCompositor {
    private final VkFrameCtx ctx;
    private final VkUploadStream uploadStream;
    private final RenderProperties properties;
    private final boolean useEnvFog;

    private final VkBuffer compositeParams;
    private final long depthSampler;
    private final long colourSampler;

    private VkShaderPipeline depthSetup;
    private VkShaderPipeline composite;
    private int setupDepthFormat = -1;
    private int compositeColorFormat = -1, compositeDepthFormat = -1;

    //Reused each frame for the composite-param matrices (no per-frame allocation)
    private final Matrix4f scratchA = new Matrix4f();

    public VkCompositor(VkFrameCtx ctx, VkUploadStream uploadStream, RenderProperties properties, boolean useEnvFog) {
        this.ctx = ctx;
        this.uploadStream = uploadStream;
        this.properties = properties;
        this.useEnvFog = useEnvFog;
        this.compositeParams = new VkBuffer(ctx, 256).zero();
        ctx.flushImmediate();
        this.depthSampler = VkImage2D.createSampler(ctx.vk(), false, false);
        this.colourSampler = VkImage2D.createSampler(ctx.vk(), false, false);
    }

    private void ensureSetupPipeline(VkViewportRT viewport) {
        if (this.depthSetup != null && this.setupDepthFormat == viewport.viewport.depthStencil.format) return;
        if (this.depthSetup != null) this.depthSetup.free();
        var d = new VkShaderPipeline.GfxDesc();
        d.name = "depth-setup";
        d.vertGlsl = VkShaderSource.load("voxy:post/fullscreen2.vert", VkShaderSource.defs().props(this.properties).build());
        d.fragGlsl = VkShaderSource.load("voxy:post/setup_stencil_depth.frag", VkShaderSource.defs().props(this.properties).build());
        //12 bytes: vec2 scaleFactor + uint faceIndex (see VkFaceMask)
        d.pushConstantBytes = 12;
        d.colorFormat = viewport.viewport.colour.format;
        d.depthFormat = viewport.viewport.depthStencil.format;
        d.stencilFormat = viewport.viewport.depthStencil.format;
        d.depthTest = true;
        d.depthWrite = true;
        d.depthCompare = VK_COMPARE_OP_ALWAYS;
        d.colorWrite = false;
        d.blend = false;
        d.stencilWriteAlways1 = true;
        d.stencilWriteRef = 0;//mark vanilla-covered pixels with 0; LOD renders where stencil==1
        d.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
        //0 = the depth of the face being drawn, 1 and 2 = the depth of the faces
        //already drawn. Bindings 1 and 2 are declared by the shader whether the face
        //mask is used or not, so the layout carries them from the start.
        d.bindings = List.of(VkShaderPipeline.sampler(0), VkShaderPipeline.sampler(1),
                VkShaderPipeline.sampler(2));
        d.renderPassUsage = me.cortex.voxy.client.core.vk.VkRenderPasses.SETUP;
        this.depthSetup = new VkShaderPipeline(this.ctx, d);
        me.cortex.voxy.common.Logger.info("Voxy VK setup pass: " + d.bindings.size()
                + " sampler bindings (0 current depth, 1 and 2 earlier faces), "
                + d.pushConstantBytes + " push constant bytes");
        this.setupDepthFormat = viewport.viewport.depthStencil.format;
    }

    private void ensureCompositePipeline(int mcColorFormat, int mcDepthFormat) {
        if (this.composite != null && this.compositeColorFormat == mcColorFormat && this.compositeDepthFormat == mcDepthFormat) return;
        if (this.composite != null) this.composite.free();
        var d = new VkShaderPipeline.GfxDesc();
        d.name = "composite";
        d.vertGlsl = VkShaderSource.load("voxy:post/fullscreen2.vert", VkShaderSource.defs().props(this.properties).build());
        d.fragGlsl = VkShaderSource.load("voxy:post/blit_texture_depth_cutout.frag", VkShaderSource.defs().props(this.properties)
                .def("EMIT_COLOUR")
                .defIf("HAS_FOG", this.useEnvFog)
                .defIf("VOXY_DEBUG_HOLE_TINT", VoxyDebugPassTint.enabled(VoxyDebugPassTint.Pass.HOLE))
                .build());
        d.colorFormat = mcColorFormat;
        d.depthFormat = mcDepthFormat;
        d.stencilFormat = VK_FORMAT_UNDEFINED;
        d.depthTest = true;
        d.depthWrite = true;
        d.depthCompare = VkCmd.closerEqual(this.properties);
        d.blend = true;
        d.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
        d.bindings = List.of(VkShaderPipeline.sampler(0), VkShaderPipeline.ubo(1), VkShaderPipeline.sampler(3));
        d.renderPassUsage = me.cortex.voxy.client.core.vk.VkRenderPasses.COMPOSITE;
        this.composite = new VkShaderPipeline(this.ctx, d);
        VoxyDebugPassTint.painted(VoxyDebugPassTint.Pass.HOLE);
        this.compositeColorFormat = mcColorFormat;
        this.compositeDepthFormat = mcDepthFormat;
    }

    /** Wrapper carrying the per-frame MC attachment info alongside Voxy's viewport. */
    public record VkViewportRT(VkViewport viewport,
                               GpuTextureView mcColour, GpuTextureView mcDepth,
                               int mcWidth, int mcHeight) {}

    //SETUP pass. MC's depth image is transitioned to shader-read for sampling
    // and back to attachment afterwards.
    public void setupDepthStencil(VkViewportRT rt) {
        this.setupDepthStencil(rt, VkFaceMask.NONE);
    }

    /**
     * SETUP pass with optional planet-face masking.
     *
     * <p>With {@link VkFaceMask#NONE} this is the pass every other user gets, unchanged.
     * With a face index of 1 or more the shader masks only the pixels an earlier face
     * hides, so a caller that draws the LOD once per face does not draw the hidden ones.
     * The caller owns the two face depth images and must leave them in
     * SHADER_READ_ONLY layout.
     */
    public void setupDepthStencil(VkViewportRT rt, VkFaceMask mask) {
        this.ensureSetupPipeline(rt);
        var cmd = this.ctx.cmd();
        var viewport = rt.viewport;

        //Voxy offscreen images -> attachment layouts (first use each frame).
        //Batched into a single vkCmdPipelineBarrier (colour + depthStencil together)
        // instead of two separate transitions
        VkImage2D.transitionBatch(java.util.List.of(
                new VkImage2D.BatchEntry(viewport.colour, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        VK_ACCESS_SHADER_READ_BIT, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT),
                new VkImage2D.BatchEntry(viewport.depthStencil, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL,
                        VK_ACCESS_SHADER_READ_BIT, VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT)),
                VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT);
        //depth-bound image: the clear happens inline as LOAD_OP_CLEAR inside
        // VkBoundRenderer's render pass (or a no-section clear-only pass when
        // there are no visible sections). Leave depthBound in its current layout;
        // VkBoundRenderer transitions it to DEPTH_STENCIL_ATTACHMENT directly.

        //MC depth -> sample-able
        VkFrameHost.transitionMcImage(cmd, rt.mcDepth, true,
                VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

        this.ctx.passes().begin(cmd, me.cortex.voxy.client.core.vk.VkRenderPasses.SETUP,
                viewport.colour.view, viewport.colour.format,
                viewport.depthStencil.view, viewport.depthStencil.format,
                viewport.width, viewport.height,
                0f, 0f, 0f, 0f,
                this.properties.clearDepth(), 1);
        this.depthSetup.bind(cmd);
        VkCmd.setViewportScissor(cmd, viewport.width, viewport.height);
        //Without a face mask the two extra bindings point at the same depth as
        //binding 0, which keeps the descriptors valid on the path that never reads them.
        var faceA = mask.masksFaces() ? mask.depthA() : rt.mcDepth;
        var faceB = mask.masksFaces() ? mask.depthB() : rt.mcDepth;
        try (var b = this.depthSetup.binder()) {
            b.sampler(0, VkFrameHost.vkView(rt.mcDepth), this.depthSampler, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(1, VkFrameHost.vkView(faceA), this.depthSampler, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .sampler(2, VkFrameHost.vkView(faceB), this.depthSampler, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .push(cmd);
        }
        try (MemoryStack stack = stackPush()) {
            var pc = stack.malloc(12);
            pc.putFloat(0, ((float) viewport.width) / rt.mcWidth);
            pc.putFloat(4, ((float) viewport.height) / rt.mcHeight);
            pc.putInt(8, mask.faceIndex());
            this.depthSetup.pushConstants(cmd, pc);
        }
        vkCmdDraw(cmd, 4, 1, 0, 0);
        this.ctx.passes().end(cmd);

        //MC depth back to attachment
        VkFrameHost.transitionMcImage(cmd, rt.mcDepth, true,
                VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL);
    }

    /** Transition Voxy's offscreen targets for sampling (HiZ build / composite). */
    public void offscreenToSampled(VkViewport viewport) {
        viewport.depthStencil.transition(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT, VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
    }

    public void offscreenToAttachment(VkViewport viewport) {
        viewport.depthStencil.transition(VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL,
                VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT,
                VK_PIPELINE_STAGE_EARLY_FRAGMENT_TESTS_BIT | VK_PIPELINE_STAGE_LATE_FRAGMENT_TESTS_BIT,
                VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_READ_BIT | VK_ACCESS_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT);
    }

    /** COMPOSITE pass into MC's frame attachments. */
    public void composite(VkViewportRT rt) {
        var viewport = rt.viewport;
        boolean fogCoversAllRendering = viewport.fogParameters != null
                && viewport.fogParameters.environmentalEnd() < VoxyRenderSystem.getVanillaRenderDistance();
        if (fogCoversAllRendering) {
            return;//mirrors the GL "fog covers everything -> skip blit" branch
        }
        int mcColorFormat = VkFrameHost.vkFormat(rt.mcColour);
        int mcDepthFormat = VkFrameHost.vkFormat(rt.mcDepth);
        this.ensureCompositePipeline(mcColorFormat, mcDepthFormat);
        var cmd = this.ctx.cmd();

        {//composite params UBO
            long ptr = this.uploadStream.upload(this.compositeParams, 0, 256);
            this.scratchA.set(viewport.MVP).invert().getToAddress(ptr); ptr += 64;
            this.scratchA.set(viewport.vanillaProjection).mul(viewport.modelView).getToAddress(ptr); ptr += 64;
            //endParams (vec4: invEndFogDelta, startDelta, clampedEnd, 0) + fog
            // colour (vec4). Default all-zero unless environmental fog is active.
            float e0 = 0, e1 = 0, e2 = 0, f0 = 0, f1 = 0, f2 = 0, f3 = 0;
            if (this.useEnvFog && viewport.fogParameters != null) {
                float start = viewport.fogParameters.environmentalStart();
                float endF = viewport.fogParameters.environmentalEnd();
                if (Math.abs(endF - start) > 1) {
                    float invEndFogDelta = 1f / (endF - start);
                    float endDistance = Math.max(VoxyRenderSystem.getVanillaRenderDistance(), 20 * 16) * (float) Math.sqrt(3);
                    float startDelta = -start * invEndFogDelta;
                    e0 = invEndFogDelta;
                    e1 = startDelta;
                    e2 = Math.clamp(endDistance * invEndFogDelta + startDelta, 0, 1);
                    f0 = viewport.fogParameters.red();
                    f1 = viewport.fogParameters.green();
                    f2 = viewport.fogParameters.blue();
                    f3 = viewport.fogParameters.alpha();
                }
            }
            MemoryUtil.memPutFloat(ptr, e0);
            MemoryUtil.memPutFloat(ptr + 4, e1);
            MemoryUtil.memPutFloat(ptr + 8, e2);
            MemoryUtil.memPutFloat(ptr + 12, 0f);
            ptr += 16;
            MemoryUtil.memPutFloat(ptr, f0);
            MemoryUtil.memPutFloat(ptr + 4, f1);
            MemoryUtil.memPutFloat(ptr + 8, f2);
            MemoryUtil.memPutFloat(ptr + 12, f3);
            this.uploadStream.commit();
        }

        //SSAO output colour (with translucents composited on top) -> sampled
        viewport.colourSSAO.transition(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
                VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_ACCESS_SHADER_READ_BIT);
        //(depth already SHADER_READ from the HiZ stage — offscreenToSampled)

        this.ctx.passes().begin(cmd, me.cortex.voxy.client.core.vk.VkRenderPasses.COMPOSITE,
                VkFrameHost.vkView(rt.mcColour), mcColorFormat,
                VkFrameHost.vkView(rt.mcDepth), mcDepthFormat,
                rt.mcWidth, rt.mcHeight,
                0f, 0f, 0f, 0f, 1f, 0);
        this.composite.bind(cmd);
        VkCmd.setViewportScissor(cmd, rt.mcWidth, rt.mcHeight);
        try (var b = this.composite.binder()) {
            b.sampler(0, viewport.depthSampleView, this.depthSampler, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .ubo(1, this.compositeParams)
                    .sampler(3, viewport.colourSSAO.view, this.colourSampler, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .push(cmd);
        }
        vkCmdDraw(cmd, 4, 1, 0, 0);
        this.ctx.passes().end(cmd);
    }

    public void free() {
        if (this.depthSetup != null) this.depthSetup.free();
        if (this.composite != null) this.composite.free();
        //depthSampler/colourSampler come from VkImage2D.createSampler's
        // device-lifetime cache (shared across compositor/SSAO/terrain); never
        // destroy them per-object (double vkDestroySampler -> SIGSEGV on unload)
        this.compositeParams.free();
    }
}

# Voxy on Fabric 26.4 with the Vulkan backend

This branch (`port/26.4`) ports Voxy to Minecraft 26.4 (RenderPearl graphics API,
Vulkan/OpenGL device split, Java 25) and runs the LOD renderer natively on
Vulkan, on Minecraft's own device.

## State

| Item | State |
| --- | --- |
| `./gradlew build` | green, jar in `build/libs/voxy-0.2.20-beta-<sha>.jar` |
| Minecraft starts on Vulkan | yes (`Using graphics backend Vulkan`) |
| Voxy adopts Minecraft's `VkDevice` | yes (`Voxy initialised on the Vulkan backend`) |
| LOD terrain drawn on Vulkan | yes, thousands of frames without an error |
| Voxy's offscreen passes | dynamic rendering (`vkCmdBeginRenderingKHR`) |
| Descriptors | ordinary descriptor sets from a per-pipeline pool |
| Model bakery on Vulkan | yes (software bakery, atlas read through `vkCmdCopyImageToBuffer`) |

Tested with Minecraft 26.4, Fabric Loader 0.20.1, fabric-api 0.169.3+26.4,
Sodium mc26.4-0.9.4-fabric, Graphics API = Vulkan, Mesa 26.2.4 on an Intel Arc
A750, Java 25.

## How it works

Minecraft creates the Vulkan device once, before any mod loads, and that device
was too small for Voxy: no dynamic rendering, no push descriptors, no storage
access from the vertex/fragment stages. Device features are fixed at creation
time, so Voxy now edits the create info in flight:

* `MixinVulkanBackend` redirects the single `vkCreateDevice` call of
  `com.mojang.renderpearl.backend.vulkan.VulkanBackend`, and
  `VulkanDevicePatcher` does the edit:
  * appends `VK_KHR_dynamic_rendering` to the requested device extensions when
    the GPU advertises it;
  * sets `dynamicRendering` in the feature chain, on Minecraft's own Vulkan 1.3
    feature struct when there is one, otherwise on a new
    `VkPhysicalDeviceDynamicRenderingFeatures` that carries only that flag;
  * turns on `vertexPipelineStoresAndAtomics` and `fragmentStoresAndAtomics` in
    `VkPhysicalDeviceFeatures`, but only when `vkGetPhysicalDeviceFeatures`
    reports them.
* `-Dvoxy.patchVulkanDevice=false` skips the whole patch, so Minecraft gets
  exactly the device it would have without Voxy. The mod then falls back to
  "no LOD renderer" and says why in one log line.

The render core then records into Minecraft's frame command buffer, right after
the game closes its terrain pass (`MixinTerrainRenderPasses`):

* `VkDynamicRendering` calls `vkCmdBeginRenderingKHR`/`vkCmdEndRenderingKHR`
  through the driver's device-level pointers (`vkGetDeviceProcAddr`), so it does
  not depend on LWJGL's capability table, which is built for the API level
  Minecraft created the device with.
* `VkRenderPasses` keeps the four scope names (`DEPTH_CLEAR`, `SETUP`, `LOAD`,
  `COMPOSITE`) and turns them into `VkRenderingInfo` with the matching load
  operations.
* `VkShaderPipeline` builds pipelines with `VkPipelineRenderingCreateInfo`
  (colour/depth/stencil formats) instead of a `VkRenderPass`, and binds a
  descriptor set from a ring of 1024 sets per pipeline, allocated from a pool
  the pipeline owns.
* Voxy's offscreen targets stay raw `VkImage`s on the game's device; nothing is
  allocated outside Minecraft's device and memory allocator.

## What blocked it before, and what each step showed

1. **Dynamic rendering was not reachable.** `VK_KHR_dynamic_rendering` was
   advertised by the GPU but not enabled, so `vkCmdBeginRenderingKHR` resolved to
   null (probe output: `vkCmdBeginRenderingKHR -> null`). Enabling the extension
   in the create info fixed it (`vkCmdBeginRenderingKHR -> 0x...`).
2. **Classic render passes crashed the driver.** With passes instead of dynamic
   rendering, any pass with a depth attachment segfaulted inside
   `vkCmdBeginRenderPass2` (`libvulkan_intel.so`), with `D32_SFLOAT_S8_UINT` and
   with `D32_SFLOAT` depth only, on a fresh image and a fresh command buffer.
   Dynamic rendering avoids that path completely.
3. **Push descriptors were not enabled.** `vkCreateDescriptorSetLayout` returned
   `VK_ERROR_EXTENSION_NOT_PRESENT` (-1000011001) for
   `VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR`. Replaced by pooled
   descriptor sets.
4. **Feature-dependent pipelines.** `vkCreateGraphicsPipelines(cullraster)` then
   failed with the same code; the Khronos validation layers gave the VUID:
   `vertexPipelineStoresAndAtomics`/`fragmentStoresAndAtomics` were not enabled
   on the device, and Voxy's cull-raster and terrain shaders write the visibility
   buffer. Enabling the two bits in the create info fixed it.
5. **Descriptor pool details.** `pSetLayouts`/`ppEnabledExtensionNames` were built
   with absolute puts and then `flip()`ed without setting the position, so Vulkan
   saw zero elements (`descriptorSetCount must be greater than 0`, "asked for 0
   device extensions"). Both now set the position before the flip, and the ring
   buffers are native allocations because they do not fit in LWJGL's memory
   stack frame.
6. **Fluid quads without material info.** 26.4 hands the bakery fluid
   `BakedQuad`s with a null `MaterialInfo`, which threw on the bakery thread;
   `ReuseVertexConsumer` now null-checks it.

## Regressions against 26.3

* Iris shader-pack hooks were removed (the 1.12 API changed too much).
* F3 debug entries (`DebugEntries`/`VoxyDebugScreenEntry`) were removed.
* The Chunky pregeneration hook was removed.

## Provenance / license

* Base: `PandaRouxGK/vulxy` (fork of `Flomaster7/vulxy`), branch `vulkan-support`,
  same license as Voxy ("Copyright 2025 MCRcortex, all rights reserved").
* `me.cortex.voxy.client.core.vk.**`, `VoxyGraphicsBackend`, `IRenderList`,
  `IDeviceBuffer`, `IModelStore`, `AbstractUploadStream`/`AbstractDownloadStream`,
  `BufferArena`, `ModelStore`, `ModelFactory`, `ModelBakerySubsystem`,
  `bounding/*`, `INodeGpuOps`, `GlNodeGpuOps`, `AsyncNodeManager`, `NodeCleaner`,
  `HierarchicalOcclusionTraverser`, `AbstractSectionRenderer`,
  `MDICSectionRenderer`, `geometry/*`, `GlBuffer`, `PrintfInjector`,
  `VoxyTerrainRendering` and the Vulkan shader assets come from the
  `vistaero/Voxyrium` fork, which descends from Voxy and carries the same license.
* New in this branch: `VulkanDevicePatcher`, `MixinVulkanBackend`,
  `VkDynamicRendering` (pointer-based entry points), the dynamic-rendering
  `VkRenderPasses`, the descriptor-set ring in `VkShaderPipeline`, the 26.4
  adaptations, `VkDeviceProbe` and the fallback logic.

## Reproduce

```
export JAVA_HOME=/path/to/jdk-25
./gradlew build
# jar: build/libs/voxy-0.2.20-beta-<sha>.jar
```

Start the game with the Vulkan graphics API, join a world, and fly up: the LOD
terrain fills the distance beyond the vanilla render distance.

To get the Vulkan validation output used above without root:

```
# LunarG SDK unpacked in ~/vulkan-sdk-dl/1.4.363.1, layer JSON copied to
# ~/vulk-validate with an absolute library_path
export VK_LAYER_PATH=~/vulk-validate
export VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation
```

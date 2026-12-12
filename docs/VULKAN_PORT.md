# Voxy on Fabric 26.4 with the Vulkan backend

This branch (`port/26.4`) ports Voxy to Minecraft 26.4 (RenderPearl graphics API,
Vulkan/OpenGL device split, Java 25) and prepares a pure-Vulkan LOD renderer.

## State

| Item | State |
| --- | --- |
| `./gradlew build` | green, jar in `build/libs/voxy-0.2.20-beta-<sha>.jar` |
| Minecraft starts on Vulkan | yes (`Using graphics backend Vulkan`) |
| Voxy adopts Minecraft's `VkDevice` | yes (`Voxy initialised on the Vulkan backend`) |
| Vulkan model bakery / shader compile | yes (software bakery reads the atlas through `vkCmdCopyImageToBuffer`) |
| LOD terrain drawn on Vulkan | **no** - see "Open blocker" |
| LOD terrain drawn on OpenGL | unchanged from upstream (26.4 has no GL device, so it is unreachable in game) |

Because the Vulkan LOD renderer is not usable yet, it is gated behind a system
property and the mod deliberately creates no renderer on a Vulkan device:

```
-Dvoxy.experimentalNativeVulkan=true
```

Without the flag the game runs normally on Vulkan, Voxy logs

```
Not creating the Voxy renderer: no usable renderer for the Vulkan device
```

and no LOD geometry is generated. With the flag Voxy builds its whole Vulkan
render core and crashes in the Intel driver on the first LOD frame (see below).

## Open blocker

Minecraft creates the Vulkan device before any mod loads, and that device is
narrower than what Voxy's renderer needs. Everything below is measured on this
machine (Mesa 26.2.4, Intel Arc A750, Vulkan 1.4.354) with the Khronos validation
layers enabled.

### 1. No dynamic rendering (checked first)

`VK_KHR_dynamic_rendering` and `VK_KHR_dynamic_rendering_local_read` are
advertised by the GPU (206 device extensions), but Minecraft does not enable them,
so the entry points do not exist:

```
Voxy VK probe: dynamicRenderingExtension=true, capableVertexPipelineStoresAndAtomics=true, capableFragmentStoresAndAtomics=true
Voxy VK probe: vkCmdBeginRenderingKHR -> null
Voxy VK probe: vkCmdEndRenderingKHR -> null
Voxy VK probe: vkCmdPushDescriptorSetKHR -> null
Voxy VK probe: vkCmdBeginRenderPass2 -> 0x...
```

Resolving them through `vkGetDeviceProcAddr` (core name and KHR alias) returns 0
as well, so the original `vkCmdBeginRendering` path of the port is unreachable on
this device. Classic render passes are the only option.

### 2. Classic render passes with a depth attachment crash the Intel driver

The core was converted to classic passes (`VkRenderPasses`, v2 structures, one
pass per usage, cached framebuffers). A pass with a colour attachment only records
fine. As soon as the pass carries a depth attachment, `libvulkan_intel.so`
segfaults inside `vkCmdBeginRenderPass2`:

* `D32_SFLOAT_S8_UINT` depth-stencil, colour + depth, on Minecraft's frame command
  buffer -> SIGSEGV;
* `D32_SFLOAT` depth only, `VK_IMAGE_ASPECT_DEPTH_BIT`, freshly allocated image,
  fresh transient command buffer from Minecraft's pool -> SIGSEGV;
* with and without `VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT` -> SIGSEGV.

No exception and no validation message: the signal is inside the driver, so Java
cannot recover from it.

### 3. What the validation layers say (`VK_LAYER_KHRONOS_validation`)

The layers are installed from the LunarG SDK archive (no root needed):

```
~/vulkan-sdk-dl/1.4.363.1/x86_64         # SDK unpacked here
~/vulk-validate/VkLayer_khronos_validation.json   # copy with an absolute library_path
VK_LAYER_PATH=~/vulk-validate VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation
```

They reported two real bugs in the port, then the wall:

1. `vkCreateDescriptorSetLayout` returned `VK_ERROR_EXTENSION_NOT_PRESENT`
   (-1000011001) because the layout used
   `VK_DESCRIPTOR_SET_LAYOUT_CREATE_PUSH_DESCRIPTOR_BIT_KHR`: the device does not
   enable `VK_KHR_push_descriptor`. Fixed: `VkShaderPipeline` now allocates
   ordinary descriptor sets from a per-pipeline pool (ring of 4096 sets).
2. `vkCreateGraphicsPipelines` then returned the same error for the `cullraster`
   pipeline, with the VUID that explains it:
   "If the vertexPipelineStoresAndAtomics feature is not enabled, then all storage
   image ... and storage buffer variables in the vertex ... stage must be readonly"
   and the same for `fragmentStoresAndAtomics` in the fragment stage. Minecraft's
   device leaves both features disabled; Voxy's cull-raster and terrain shaders
   write the visibility buffer from those stages.

Device features are fixed when the device is created, so no mod can enable them
afterwards. This is the wall, not a bug in the port.

### 4. What finishing needs

Either:

* rewrite the visibility-buffer writes as compute kernels (compute always has
  storage access) and keep the vertex stage read-only - a real shader rework, and
  the depth-attachment driver crash of point 2 still has to be solved; or
* move Voxy's offscreen targets to RenderPearl `GpuTexture` objects and draw
  through the game's own `createRenderPass`, so Voxy never creates a pass of its
  own; or
* give Voxy its own `VkDevice` (with the features it needs) and share the colour
  target with Minecraft through external memory + semaphores (the "weiter"
  approach, Vulkan-to-Vulkan instead of GL-to-Vulkan).

## Current behaviour on a Vulkan device

Because none of the above is done yet, the mod runs on Vulkan with the LOD
renderer switched off, and says why in one line:

```
Not creating the Voxy renderer: Minecraft's Vulkan device does not enable
VK_KHR_dynamic_rendering
```

The rest of the mod still initialises on the game's device (context adopted,
model bakery over Vulkan, world ingestion), so the game is playable and stable.
`-Dvoxy.experimentalNativeVulkan=true` forces the native renderer for
experiments; it currently stops at the `cullraster` pipeline.

## What was done for 26.4

* Mappings/API changes: `ResourceKey`/`Identifier`, level extractor
  (`LevelExtractor`), `FogRenderer`, `ClientLevel`/`Level` constructors,
  `TextureManager`/`TextureHandle`, `FluidRenderer` quad callback, Sodium 0.9.4
  chunk renderer signatures, Java 25.
* Graphics device: the game creates the device outside `Minecraft.<init>`, so the
  device is taken from `RenderSystem.initRenderer` (`MixinRenderSystem`) and the
  Vulkan device is the backend wrapped by `FrontendGpuDevice`.
* Stencil/depth setup, bounds raster, terrain, HiZ, traversal and composite are
  recorded into Minecraft's frame command buffer right after the terrain pass
  closes (`MixinTerrainRenderPasses`), which is the only supported hook point.
* The model bakery no longer calls GL: `IAtlasTextureReader` has a GL and a Vulkan
  implementation (`VkAtlasTextureReader`).
* Shaders come from Voxyrium's Vulkan-ready variants (`#ifdef VOXY_VULKAN`
  push-constant blocks, `*_vk.comp` sort/prefix-sum kernels).

## Provenance / license

* Base: `PandaRouxGK/vulxy` (fork of `Flomaster7/vulxy`), branch `vulkan-support`,
  same license as Voxy ("Copyright 2025 MCRcortex, all rights reserved").
* `me.cortex.voxy.client.core.vk.**`, `VoxyGraphicsBackend`, `IRenderList`,
  `IDeviceBuffer`, `IModelStore`, `AbstractUploadStream`/`AbstractDownloadStream`,
  `BufferArena`, `ModelStore`, `ModelFactory`, `ModelBakerySubsystem`,
  `bounding/*`, `INodeGpuOps`, `GlNodeGpuOps`, `AsyncNodeManager`, `NodeCleaner`,
  `HierarchicalOcclusionTraverser`, `AbstractSectionRenderer`,
  `MDICSectionRenderer`, `geometry/*`, `GlBuffer`, `PrintfInjector`,
  `VoxyTerrainRendering` and the Vulkan shader assets are taken from the
  `vistaero/Voxyrium` fork, which descends from Voxy and carries the same license.
* The classic-render-pass bridge (`VkRenderPasses`, `VkDynamicRendering` probe
  helper, reflection into `VulkanCommandEncoder`), the 26.4 adaptations and the
  gating logic are new work in this branch.

## Regressions against 26.3

* Iris shader-pack compatibility hooks were removed (the 1.12 API changed too
  much); Voxy's own shaders still compile for the Vulkan path.
* F3 debug entries (`DebugEntries`/`VoxyDebugScreenEntry`) were removed.
* The Chunky pregeneration hook was removed.

## Reproduce

```
export JAVA_HOME=/path/to/jdk-25
./gradlew build
# jar: build/libs/voxy-0.2.20-beta-<sha>.jar
```

Test instance used: Prism 26.4 with Fabric Loader 0.20.1, fabric-api
0.169.3+26.4, Sodium mc26.4-0.9.4-fabric, Graphics API = Vulkan (Mesa 26.2.4,
Intel Arc A750).

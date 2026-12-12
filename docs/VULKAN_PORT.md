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

Minecraft 26.4 creates its Vulkan device below API level 1.3:

* `VK_KHR_dynamic_rendering` is not enabled and `vkCmdBeginRendering` /
  `vkCmdBeginRenderingKHR` are not exported for that device - `vkGetDeviceProcAddr`
  returns 0 for both, and calling the loader's instance-level pointer crashes
  inside the driver because it dispatches through the first argument.
* RenderPearl therefore renders with classic passes (`vkCmdBeginRenderPass2`), and
  Voxy's old dynamic-rendering pipeline code cannot run.

The branch converts the Vulkan render core to classic render passes
(`VkRenderPasses`): one pass per usage (depth clear, setup, load, composite),
created with the Vulkan 1.2 `vkCreateRenderPass2` / v2 structures, with cached
framebuffers per image-view set. Pipelines are created against the pass of their
usage (`VkShaderPipeline.GfxDesc.renderPassUsage`).

With that, recorded passes work for a colour-only attachment, but Mesa 26.2.4
(`libvulkan_intel.so`) segfaults inside `vkCmdBeginRenderPass2` as soon as the
pass carries Voxy's `D32_SFLOAT_S8_UINT` depth-stencil attachment (tested with a
fresh transient command buffer, with and without
`VK_IMAGE_CREATE_MUTABLE_FORMAT_BIT`, with colour+depth and depth-only passes).
No exception, no validation message: a native SIGSEGV, so the Java side cannot
recover. Finishing this needs either

1. the Vulkan validation layers enabled (`VK_INSTANCE_LAYERS=VK_LAYER_KHRONOS_validation`,
   package `vulkan-validationlayers`) to get the exact VUID instead of the crash, or
2. rendering LODs through RenderPearl's own `createRenderPass` API, which requires
   Voxy's offscreen targets to become `GpuTexture`s instead of raw `VkImage`s.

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

#version 330 core

//Copies a depth image into one of Voxy's own depth images by drawing it, because the
//image Minecraft hands us has no TRANSFER_SRC usage to copy from. The caller keeps the
//face ring images and transitions them, so nobody outside Voxy has to.
layout(binding = 0) uniform sampler2D depthTex;
#ifdef VOXY_VULKAN
layout(push_constant) uniform PushConstants { vec2 scaleFactor; uint faceIndex; };
#else
layout(location = 1) uniform vec2 scaleFactor;
uniform uint faceIndex;
#endif

in vec2 UV;
void main() {
    gl_FragDepth = texture(depthTex, UV*scaleFactor).r;
}

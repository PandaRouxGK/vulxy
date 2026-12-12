#version 330 core

layout(binding = 0) uniform sampler2D depthTex;
//bindings 1 and 2 carry the depth of the faces already drawn this frame (see
//docs/voxy-vulkan-face-masking.md). Nothing reads them while faceIndex is 0, but
//they must exist in the layout because the pipeline declares them.
layout(binding = 1) uniform sampler2D faceDepthA;
layout(binding = 2) uniform sampler2D faceDepthB;
#ifdef VOXY_VULKAN
//SPIR-V refuses a global for this: the face index comes in the push constant block,
//which grows from 8 to 12 bytes.
layout(push_constant) uniform PushConstants { vec2 scaleFactor; uint faceIndex; };
#else
layout(location = 1) uniform vec2 scaleFactor;
uniform uint faceIndex;
#endif

#import <voxy:util/depthutils.glsl>

in vec2 UV;
void main() {
    gl_FragDepth = NEAR;
    vec2 uv = UV*scaleFactor;
    float here = texture(depthTex, uv).r;

    bool hidden;
    if (faceIndex == 0u) {
        //No face masking: the pixel is masked where the vanilla terrain covers it.
        //This is the only path other users take, and it is unchanged.
        hidden = here != FAR;
    } else {
        //Face masking: the pixel is masked only where a face drawn before this one
        //sits closer than this face's own depth. Everywhere else the fragment is
        //dropped, the stencil keeps its clear value and the LOD draws.
        float prev = DEPTH_SCALAR_COMPARE(texture(faceDepthA, uv).r, texture(faceDepthB, uv).r)
                ? texture(faceDepthA, uv).r
                : texture(faceDepthB, uv).r;
        hidden = DEPTH_SCALAR_COMPARE(prev, here);
    }

    if (!hidden) {
        discard;
    }
}

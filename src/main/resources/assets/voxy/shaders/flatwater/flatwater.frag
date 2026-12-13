#version 450

layout(location = 0) out vec4 outColour;

void main() {
#ifdef VOXY_FLATWATER_TINT
    //Probe: flat magenta, so the pixel counter can see this pass and nothing else.
    outColour = vec4(1.0, 0.0, 1.0, 1.0);
#else
    //Open sea seen from far away: one blue, no texture, no mip, no blending.
    outColour = vec4(0.05, 0.18, 0.44, 1.0);
#endif
}

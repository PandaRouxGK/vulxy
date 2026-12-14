#version 450

layout(location = 0) out vec4 outColour;

void main() {
    //Probe, unconditional for one run: if this shows nothing, the fault is the attachment or the
    //draw itself, not the tint or the fragment shader.
    outColour = vec4(0.0, 1.0, 0.0, 1.0);
#ifdef VOXY_FLATWATER_TINT
    outColour = vec4(0.0, 1.0, 0.0, 1.0);
#else
    //Open sea seen from far away: one blue, no texture, no mip, no blending.
    outColour = vec4(0.05, 0.18, 0.44, 1.0);
#endif
}

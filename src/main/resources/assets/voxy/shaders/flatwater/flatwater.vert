#version 450

//Flat ocean pass: one instance per flat quad, six vertices per quad, no index buffer.
//Entry layout is 24 bytes: originX, originZ, cell, (level<<2|quad), seaLevel, reserved.

layout(binding = 0, std140) uniform Uniforms {
    mat4 MVP;
};

layout(binding = 1, std430) readonly buffer Entries {
    uint data[];
};

void main() {
#ifdef VOXY_FLATWATER_FULLSCREEN
    //Probe: ignore the buffer and cover the whole screen, depth 0. If this shows nothing,
    //the pass does not write at all and the fault is above the position read.
    uint fv = uint(gl_VertexIndex);
    float fx = (fv == 1u || fv == 2u || fv == 4u) ? 1.0 : -1.0;
    float fy = (fv == 2u || fv == 4u || fv == 5u) ? 1.0 : -1.0;
    gl_Position = vec4(fx, fy, 0.0, 1.0);
    return;
#endif
    uint base = uint(gl_InstanceIndex) * 6u;
    vec2 origin = vec2(float(int(data[base + 0u])), float(int(data[base + 1u])));
    float cell = float(data[base + 2u]);
    uint packed = data[base + 3u];
    uint quad = packed & 3u;
    float seaLevel = uintBitsToFloat(data[base + 4u]);

    //Half a section: sixteen cells of this level, whatever the level.
    float size = 16.0 * cell;
    vec2 quadOffset = vec2(float(quad & 1u), float(quad >> 1u)) * size;

    //Two triangles over the quad: 0,1,2 and 0,2,3.
    uint v = uint(gl_VertexIndex);
    float cornerX = (v == 1u || v == 2u || v == 4u) ? 1.0 : 0.0;
    float cornerZ = (v == 2u || v == 4u || v == 5u) ? 1.0 : 0.0;
    vec2 corner = vec2(cornerX, cornerZ);

    vec3 point = vec3(origin.x + quadOffset.x + corner.x * size,
                      seaLevel,
                      origin.y + quadOffset.y + corner.y * size);

    gl_Position = MVP * vec4(point, 1.0);
}

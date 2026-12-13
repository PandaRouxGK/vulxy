//How far a water quad grows past its cells, in cell units. Two places need it and
//must agree, so it lives here: lod/quad_util.glsl grows the geometry and offsets
//the UV by it, lod/gl46/quads.frag fades the alpha over exactly that band.
//
//The water sheet is not broken by a height step: the dark dashes were small holes
//inside the sheet, two cells wide at a level boundary. Measured with
//tools/voxywater.py (fixed cameras, settled LOD), dark pixels in the far water:
//0.25 -> 109 at eye level and 80 from above, 0.5 -> 86 and 5, 1.0 -> 41 and 2,
//2.0 -> 2 and 0.
#define FLUID_EDGE_EPSILON 2.0

#import <voxy:lod/pos_util.glsl>
#import <voxy:lod/lighting.glsl>
#import <voxy:lod/fluid.glsl>
//Common utility functions for decoding and operating on quads

vec3 swizzelDataAxis(uint axis, vec3 data) {
    return mix(mix(data.zxy,data.xzy,bvec3(axis==0)),data,bvec3(axis==1));
}

vec4 getFaceSize(uint faceData) {
    float EPSILON = 0.00005f;

    vec4 faceOffsetsSizes = extractFaceSizes(faceData);

    //Expand the quads by a very small amount (because of the subtraction after this also becomes an implicit add)
    faceOffsetsSizes.xz -= vec2(EPSILON);

    //Make the end relative to the start
    faceOffsetsSizes.yw -= faceOffsetsSizes.xz;

    return faceOffsetsSizes;
}


vec2 taaOffset = vec2(0);//TODO: compute this

struct QuadData {
    uvec4 attributeData;

    float lodScale;
    uint axis;
    //Used for computing the 4 corners of the quad
    vec3 basePoint;
    vec2 quadSizeAddin;
    vec2 uvCorner;
    vec2 uvSizeAddin;
    uint face;
    uvec4 fluidDrops;
    bool isFluid;
};

uint makeQuadFlags(uint faceData, uint modelId, ivec2 quadSize, const in BlockModel model, uint face) {
    //bit: 0-use cuttout, 1-dont use mipmaps, 2|3-tint state, 4|6-face, 8|11-width, 12|15-height, 16|31-model id
    uint flags = 0;

    flags |= modelId<<16;//Model id
    flags |= (uint(quadSize.x-1)<<8)|(uint(quadSize.y-1)<<12);//quad size

    {//Cuttout
        flags |= faceHasAlphaCuttout(faceData);
        flags |= uint(any(greaterThan(quadSize, ivec2(1)))) & faceHasAlphaCuttoutOverride(faceData);
    }

    //TODO: remove, there is no non mip code path anymore
    //flags |= uint(!modelHasMipmaps(model))<<1;//Not mipmaps

    flags |= faceTintState(faceData)<<2;
    flags |= face<<4;//Face

    return flags;
}

uint packVec4(vec4 vec) {
    uvec4 vec_=uvec4(vec*255)<<uvec4(24,16,8,0);
    return vec_.x|vec_.y|vec_.z|vec_.w;
}


#ifndef PATCHED_SHADER
float computeDirectionalFaceTint(bool isShaded, uint face);
#endif

uvec3 makeRemainingAttributes(const in BlockModel model, const in Quad quad, uint lodLevel, uint face) {
    uvec3 attributes = uvec3(0);

    uint lighting = extractLightId(quad);

    //Apply model colour tinting
    uint tintColour = model.colourTint;

    if (modelHasBiomeLUT(model)) {
        tintColour = colourData[tintColour + extractBiomeId(quad)];
    }

    #ifdef PATCHED_SHADER
    attributes.x = lighting;
    attributes.y = tintColour;
    #else
    bool isTranslucent = modelIsTranslucent(model);

    //afak, these are the same variable in vanilla, (i.e. shaded == ao)
    bool isShaded = modelIsShaded(model);
    bool hasAO = isShaded;

    vec4 tinting = getLighting(lighting);

    uint conditionalTinting = 0;
    if (tintColour != uint(-1)) {
        conditionalTinting = tintColour;
    }

    uint addin = 0;
    if (!isTranslucent) {
        tinting.w = 0.0;
        //Encode the face, the lod level and
        uint encodedData = 0;
        encodedData |= face;
        encodedData |= (lodLevel<<3);
        encodedData |= uint(hasAO)<<6;
        addin = encodedData;
    }

    tinting.rgb *= computeDirectionalFaceTint(isShaded, face);

    attributes.x = packVec4(tinting);
    attributes.y = conditionalTinting;
    attributes.z = addin|(face<<8);
    #endif

    return attributes;
}

void setupQuad(out QuadData quad, const in Quad rawQuad, uvec2 sPos, bool generateAttributes, uint descriptorBase) {
    uint lodLevel = getLoDLevel(sPos);
    float lodScale = 1<<lodLevel;
    ivec3 baseSection = (getLoDPosition(sPos)<<lodLevel) - baseSectionPos;

    uint face = extractFace(rawQuad);
    uint modelId = extractStateId(rawQuad);
    BlockModel model = modelData[modelId];
    uint faceData = model.faceData[face];
    bool isFluid = modelIsFluid(model);
    //The span baked by the mesher is the real size of the surface: a fluid quad
    //that merged 8x4 cells must still be DRAWN as 8x4 cells. Its texture repeats
    //inside the model tile instead of being stretched over the span (see the UV
    //block below), so the flags carry the same cell span as any merged quad.
    ivec2 quadSize = isFluid ? ivec2(1) : extractSize(rawQuad);
    ivec2 textureQuadSize = quadSize;

    if (generateAttributes) {
        quad.attributeData.x = makeQuadFlags(faceData, modelId, textureQuadSize, model, face);
        quad.attributeData.yzw = makeRemainingAttributes(model, rawQuad, lodLevel, face);
        //Water needs the fragment to know two things the flags word has no room for:
        //that the quad repeats its tile and which LOD level it is on (bit 11 is the
        //marker, bits 13-15 the shift). Bit 11 and those bits are free on a
        //translucent model, and the low byte stays 0 so the alpha addin is untouched.
        quad.attributeData.w |= isFluid ? ((1u<<11)|(lodLevel<<13)) : 0u;
        #ifdef VOXY_DEBUG_FLUID_MARKER
        //Bit 7 of the flags word is unused: carry the emission-time fluid marker
        //to the fragment shader, which paints those quads green.
        quad.attributeData.x |= uint(isFluidMarkerQuad(rawQuad))<<7;
        #endif
    }

    if (isFluid) {
        //The per-quad descriptor holds the drop of each corner, in 1/128 of a block.
        Quad desc = quadData[descriptorBase + extractFluidIndex(rawQuad)];
        quad.fluidDrops = uvec4(extractFluidDrop(desc, 0u), extractFluidDrop(desc, 1u),
                                extractFluidDrop(desc, 2u), extractFluidDrop(desc, 3u));
        quad.isFluid = true;
    } else {
        quad.fluidDrops = uvec4(0u);
        quad.isFluid = false;
    }

    vec4 textureFaceSize = getFaceSize(faceData);
    vec4 geometryFaceSize = textureFaceSize;

    #ifdef USE_SINGLE_TRI
    textureFaceSize *= 2;
    geometryFaceSize *= 2;
    #endif
    vec3 quadStart = extractPos(rawQuad);
    float depthOffset = isFluid ? 0.0 : extractFaceIndentation(faceData);
    quadStart += swizzelDataAxis(face>>1, vec3(geometryFaceSize.xz, mix(depthOffset, 1-depthOffset, float(face&1u))));

    quad.lodScale = lodScale;
    quad.axis = face>>1;
    quad.basePoint = (quadStart*lodScale)+vec3(baseSection<<5);
    #ifdef USE_SINGLE_TRI
    quad.quadSizeAddin = (geometryFaceSize.yw + (quadSize - 1)*2);
    quad.uvSizeAddin = (textureFaceSize.yw + (textureQuadSize - 1)*2);
    #else
    quad.quadSizeAddin = geometryFaceSize.yw + quadSize - 1;
    quad.uvSizeAddin = textureFaceSize.yw + textureQuadSize - 1;
    #endif
    quad.uvCorner = textureFaceSize.xz;
    if (isFluid) {
        //Vanilla repeats the fluid tile once per block at every distance, so the UV
        //advances lodScale tiles across the cell and lod/gl46/quads.frag wraps it with fract().
        quad.uvSizeAddin = textureFaceSize.yw * lodScale;
    }
    quad.face = face;
}

vec3 getQuadCornerPoint(in QuadData quad, uint cornerId) {
    uvec2 cornerBits = uvec2((cornerId>>1)&1u, cornerId&1u);
    vec2 cornerMask = vec2(cornerBits)*quad.lodScale;
    vec3 point = quad.basePoint + swizzelDataAxis(quad.axis,vec3(quad.quadSizeAddin*cornerMask,0));

    if (quad.isFluid) {
        uint drop = (cornerId == 0u) ? quad.fluidDrops.x
                   : (cornerId == 1u) ? quad.fluidDrops.y
                   : (cornerId == 2u) ? quad.fluidDrops.z
                   : quad.fluidDrops.w;
        //The drop is a distance in blocks, never scaled by lodScale.
        point.y -= float(drop) / 128.0;
    }
    return point;
}

vec4 getQuadCornerPos(in QuadData quad, uint cornerId) {
    vec3 point = getQuadCornerPoint(quad, cornerId);
    vec4 pos = MVP * vec4(point, 1.0f);
    pos.xy += taaOffset*pos.w;
    return pos;
}

#ifndef USE_NV_BARRY
vec2 getCornerUV(const in QuadData quad, uint cornerId) {
    return quad.uvCorner + quad.uvSizeAddin*vec2((cornerId>>1)&1u, cornerId&1u);
}
#endif

#ifndef PATCHED_SHADER
float computeDirectionalFaceTint(bool isShaded, uint face) {
    //Apply face tint
    if (isShaded) {
        //just index on a const array with the face as an index, will be much faster
        // or use a vector and select/sum
        // but per face might be easier?


        if ((face>>1) == 1) {//NORTH, SOUTH
            return Z_AXIS_FACE_TINT;
        } else if ((face>>1) == 2) {//EAST, WEST
            return X_AXIS_FACE_TINT;
        } else if (face == 1) {//UP
            return UP_FACE_TINT;
        }
        //DOWN
        return DOWN_FACE_TINT;
    } else {
        return NO_SHADE_FACE_TINT;
    }
}
#endif

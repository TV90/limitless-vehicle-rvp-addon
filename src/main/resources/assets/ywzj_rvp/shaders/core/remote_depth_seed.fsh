#version 150

uniform sampler2D WorldDepthCopy;
uniform sampler2D PreviousDepthCopy;
uniform vec2 WorldToPass;
uniform int HasHorizon;
uniform vec2 WorldProjection;
uniform vec2 HorizonProjection;
uniform sampler2D HorizonDepth;
uniform vec2 PreviousToPass;
uniform int HasPreviousDepth;
in vec2 texCoord;
out vec4 fragColor;

// 空值必须精确判断，远端有效深度也可能非常接近 1。
float remapDepth(float depth, vec2 transform) {
    if (depth >= 1.0 || isnan(depth) || isinf(depth)) return 1.0;
    return clamp(transform.y + (depth - 1.0) * transform.x, 0.0, 1.0);
}

void main() {
    float nativeZ = texture(WorldDepthCopy, texCoord).r;
    float previous = HasPreviousDepth != 0
            ? remapDepth(texture(PreviousDepthCopy, texCoord).r, PreviousToPass) : 1.0;
    if (HasHorizon != 0 && previous > 0.0 && previous < 1.0) {
        // 已合成的远距像素使用本帧精确副本，不重复套用原版透视变换。
        float invD = (previous - HorizonProjection.x) / HorizonProjection.y;
        float dz = WorldProjection.y * invD;
        float compressed = 1.0 + 0.5 * dz;
        if (compressed < WorldProjection.x + dz && abs(nativeZ - compressed) <= 1.2e-7) nativeZ = 1.0;
    }
    float depth = remapDepth(nativeZ, WorldToPass);
    if (HasHorizon != 0) {
        float linear = texture(HorizonDepth, texCoord).r;
        if (linear < 1.0) {
            // WorldMotion 将远端压进主深度的最后一段。直接用线性视深度，避免反解时丢掉数米精度。
            float d = max(0.01, linear * 32768.0);
            float dz = WorldProjection.y / d;
            float terrainZ = min(WorldProjection.x + dz, 1.0 + 0.5 * dz);
            float terrain = clamp(HorizonProjection.x + HorizonProjection.y / (d + 0.35), 0.0, 1.0);
            // 近处仍由真实深度遮挡，量化误差仅在地形自身的深度处容许。
            depth = nativeZ + 1.2e-7 >= terrainZ ? terrain : min(depth, terrain);
        }
    }
    gl_FragDepth = min(depth, previous);
    fragColor = vec4(0.0);
}

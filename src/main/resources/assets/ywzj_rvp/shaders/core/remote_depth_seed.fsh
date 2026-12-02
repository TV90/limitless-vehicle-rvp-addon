#version 150

uniform sampler2D WorldDepthCopy;
uniform sampler2D PreviousDepthCopy;
uniform vec2 WorldToPass;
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
    float depth = remapDepth(texture(WorldDepthCopy, texCoord).r, WorldToPass);
    if (HasPreviousDepth != 0) {
        depth = min(depth, remapDepth(texture(PreviousDepthCopy, texCoord).r, PreviousToPass));
    }
    gl_FragDepth = depth;
    fragColor = vec4(0.0);
}

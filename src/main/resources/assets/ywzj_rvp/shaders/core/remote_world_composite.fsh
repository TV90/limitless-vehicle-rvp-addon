#version 150

uniform sampler2D PassColor;
uniform sampler2D PassDepth;
uniform sampler2D WorldDepthCopy;
uniform vec2 PassToWorld;
uniform vec2 WorldToPass;
uniform int HasHorizon;
uniform vec2 WorldProjection;
uniform vec2 HorizonProjection;
in vec2 texCoord;
out vec4 fragColor;

void main() {
    float passDepth = texture(PassDepth, texCoord).r;
    float worldDepth = texture(WorldDepthCopy, texCoord).r;
    float worldInPass = worldDepth >= 1.0 ? 1.0
            : clamp(WorldToPass.y + (worldDepth - 1.0) * WorldToPass.x, 0.0, 1.0);
    // 没有更近几何写入时原样保留世界深度，避免只写颜色或空批次造成往返量化漂移。
    float encoded = worldDepth;
    // 压缩过的远深度不能按原生投影逆推。此时在统一编码后再和主深度取近者。
    if (passDepth < worldInPass || (HasHorizon != 0 && passDepth > worldInPass && passDepth < 1.0)) {
        // far 外仍输出颜色；世界深度截到空值，真实远深度另存于本帧副本。
        encoded = clamp(PassToWorld.y + (passDepth - 1.0) * PassToWorld.x, 0.0, 1.0);
        if (HasHorizon != 0) {
            // 与远景和水面保持相同的远端压缩，世界 far 外的载具也要留有深度。
            float invD = (passDepth - HorizonProjection.x) / HorizonProjection.y;
            float dz = WorldProjection.y * invD;
            encoded = clamp(min(WorldProjection.x + dz, 1.0 + 0.5 * dz), 0.0, 1.0);
        }
    }
    gl_FragDepth = min(worldDepth, encoded);
    // 离屏已包含原画面和实际材质混合结果，直接输出，不再假定 Alpha 是累计覆盖率。
    fragColor = texture(PassColor, texCoord);
}

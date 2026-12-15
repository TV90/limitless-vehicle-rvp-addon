#version 150

uniform float Time;
uniform float Opacity;
uniform vec2 Resolution;
in vec2 texCoord0;
out vec4 fragColor;

// 与 TV 失图雪花共用同一套程序化噪声品质（细粒/粗粒/行噪声、滚动暗带与扫描线），
// 但无人机干扰为轻量滤镜：不画 CRT 弧形黑框，整体透明度只到轻微影响视线的程度。
uint hashNoise(uvec3 p) {
    uint h = p.x * 1597334677u ^ p.y * 3812015801u ^ p.z * 2798796415u;
    h = (h ^ (h >> 16u)) * 2246822519u;
    h = (h ^ (h >> 13u)) * 3266489917u;
    return h ^ (h >> 16u);
}
float noiseAt(uvec2 p, uint frame) {
    return float(hashNoise(uvec3(p, frame))) / 4294967295.0;
}
void main() {
    float scale = max(1.0, min(Resolution.x / 1920.0, Resolution.y / 1080.0));
    uvec2 cell = uvec2(floor(texCoord0 * Resolution / vec2(1.3 * scale, scale)));
    uint frame = uint(floor(mod(Time, 120.0) * 30.0));
    float fine = (noiseAt(cell, frame) + noiseAt(cell + uvec2(23u, 71u), frame)) * 0.5;
    float coarse = noiseAt(cell / 2u, frame + 37u);
    float row = noiseAt(uvec2(0u, cell.y / 2u), frame);
    float value = 0.5 + (fine - 0.5) * 1.30 + (coarse - 0.5) * 0.22 + (row - 0.5) * 0.10;
    float band = abs(fract(texCoord0.y - Time * 0.13) - 0.5);
    value *= 1.0 - 0.18 * (1.0 - smoothstep(0.025, 0.09, band));
    value *= 0.94 + 0.06 * mod(floor(gl_FragCoord.y / scale), 2.0);
    vec2 edge = (texCoord0 - 0.5) * vec2(1.0, 0.8);
    value *= 1.0 - 0.10 * dot(edge, edge);
    float grain = clamp(value, 0.0, 1.0);
    float alpha = Opacity * (0.09 + 0.15 * smoothstep(0.58, 0.95, grain));
    fragColor = vec4(vec3(grain), alpha);
}

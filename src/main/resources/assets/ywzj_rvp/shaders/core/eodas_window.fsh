#version 150

uniform sampler2D Sampler0; // 场景原色、HUD 绘制前的原色或机身绘制前的深度
uniform sampler2D Sampler1; // 不透明地形深度
uniform sampler2D Sampler2; // 普通实体批次完成后的深度
uniform sampler2D Sampler3; // 全屏后处理前的世界深度
uniform vec2 OutputSize;
uniform vec2 CaptureOrigin;
uniform vec2 CaptureSize;
uniform vec4 Aperture;
uniform int Mode;
in vec2 texCoord;
out vec4 fragColor;

vec3 softened(vec2 uv, vec3 center, vec2 stepUV) {
    vec2 dx = vec2(stepUV.x, 0.0);
    vec2 dy = vec2(0.0, stepUV.y);
    return (4.0 * center
        + 2.0 * (texture(Sampler0, uv + dx).rgb + texture(Sampler0, uv - dx).rgb
               + texture(Sampler0, uv + dy).rgb + texture(Sampler0, uv - dy).rgb)
        + texture(Sampler0, uv + dx + dy).rgb + texture(Sampler0, uv - dx + dy).rgb
        + texture(Sampler0, uv + dx - dy).rgb + texture(Sampler0, uv - dx - dy).rgb) / 16.0;
}

void main() {
    vec2 pixel = abs((texCoord - 0.5) * OutputSize);
    vec2 corner = pixel - Aperture.xy + Aperture.z;
    float distanceToEdge = length(max(corner, 0.0)) + min(max(corner.x, corner.y), 0.0) - Aperture.z;
    float coverage = 1.0 - smoothstep(-Aperture.w, 0.0, distanceToEdge);
    if (coverage <= 0.0) discard;

    vec2 capturedPixel = gl_FragCoord.xy - CaptureOrigin;
    ivec2 pixelIndex = ivec2(capturedPixel);
    if (Mode == 3) {
        // 与热像共用圆角边界，只还原窗口内被该 HUD 层覆盖的颜色。
        fragColor = texelFetch(Sampler0, pixelIndex, 0);
        gl_FragDepth = gl_FragCoord.z;
        return;
    }

    float threshold = fract(52.9829189 * fract(dot(floor(gl_FragCoord.xy), vec2(0.06711056, 0.00583715))));
    if (Mode != 0) {
        // 安装和恢复窗口时使用同一图案，确保每个被遮挡的深度像素都原样归还。
        if (coverage <= threshold) discard;
        gl_FragDepth = Mode == 1 ? 0.0 : texelFetch(Sampler0, pixelIndex, 0).r;
        fragColor = vec4(0.0);
        return;
    }

    vec2 uv = capturedPixel / CaptureSize;
    vec3 scene = texture(Sampler0, uv).rgb;
    if (coverage < 1.0) {
        float blur = smoothstep(0.0, 0.25, coverage);
        // 柔化交界处原画，减弱机身深度裁剪留下的抖点。
        scene = mix(scene, softened(uv, scene, 1.5 / CaptureSize), blur);
    }

    float terrainDepth = texelFetch(Sampler1, pixelIndex, 0).r;
    float entityDepth = texelFetch(Sampler2, pixelIndex, 0).r;
    float worldDepth = texelFetch(Sampler3, pixelIndex, 0).r;
    const float depthTolerance = 2.0e-7;
    // 已经通过世界实体深度测试的像素才是热源。羽化区仍保留机身的像素只用于原画过渡。
    bool heatSource = coverage > threshold && entityDepth + depthTolerance < terrainDepth
        && entityDepth <= worldDepth + depthTolerance;

    float brightness = dot(scene, vec3(0.299, 0.587, 0.114));
    vec2 screen = texCoord * 2.0 - 1.0;
    float microLight = min(1.0, pow(brightness, 0.64) * 1.19) * (1.0 - 0.18 * dot(screen, screen));
    if (worldDepth >= 0.999999) microLight *= 0.8;
    vec3 cold = mix(vec3(0.010, 0.028, 0.014), vec3(0.16, 0.86, 0.29), microLight);
    float heat = clamp((pow(0.40 + 0.60 * brightness, 0.80) - 0.40) / 0.51, 0.0, 1.0);
    vec3 hot = mix(vec3(0.82, 0.79, 0.12), vec3(1.0, 1.0, 0.66), heat);
    float warmLight = smoothstep(0.50, 0.90, brightness)
        * smoothstep(0.15, 0.40, scene.r - max(scene.g, scene.b));
    vec3 thermal = mix(cold, hot, heatSource ? 1.0 : warmLight * 0.55);
    gl_FragDepth = gl_FragCoord.z;
    fragColor = vec4(mix(scene, thermal, coverage), 1.0);
}

#version 150

uniform sampler2D DiffuseSampler; // 第一道取场景颜色，第二道取合成的传感器数据
uniform sampler2D ThermalSampler; // 经过世界深度测试的热源
uniform sampler2D SceneDepth;
uniform vec2 OutSize;
uniform int Palette; // 0 白热 1 黑热 2 绿色微光 3 青蓝微光 4 紫黄铁红 5 酒红
uniform int Clarity; // 0 高清晰度 1 中清晰度 2 低清晰度
uniform int ComposeScene;
uniform vec2 ViewScale;
uniform vec4 SkyLight; // xyz 为视空间太阳方向，w 为可见天空的天气透过率
in vec2 texCoord;
out vec4 fragColor;

float luma(vec3 color) {
    return dot(color, vec3(0.299, 0.587, 0.114));
}

float peak(vec3 color) {
    return max(max(color.r, color.g), color.b);
}

vec3 colorExcess(vec3 color) {
    return max(color - max(color.gbr, color.brg), vec3(0.0));
}

// 用屏幕中实际可见的太阳/月亮核心控制双尺度光晕。天体在镜头外或被深度遮挡时，
// 亮度采样不会凭空点亮天际；暗背景也能接到外围的柔和衰减。
float celestialGlare(vec2 heatUV) {
    if (SkyLight.w <= 0.0) return 0.0;
    bool sun = SkyLight.z < 0.0;
    vec3 direction = sun ? SkyLight.xyz : -SkyLight.xyz;
    if (direction.z >= -0.05) return 0.0;
    vec2 projected = -direction.xy / (direction.z * ViewScale);
    vec2 delta = (heatUV * 2.0 - 1.0 - projected) * vec2(OutSize.x / OutSize.y, 1.0);
    float radiusSq = dot(delta, delta);
    if (radiusSq >= 0.095 || any(greaterThan(abs(projected), vec2(0.99)))) return 0.0;
    vec2 sampleUV = 0.5 + 0.5 * projected;
    if (texture(SceneDepth, sampleUV).r < 0.999999) return 0.0;

    vec3 core = texture(DiffuseSampler, sampleUV).rgb;
    float neutral = 1.0 - smoothstep(0.05, 0.24, core.b - core.r);
    float strength = sun ? smoothstep(0.76, 0.98, luma(core)) : smoothstep(0.30, 0.62, luma(core));
    float center = exp2(-radiusSq / (sun ? 0.0038 : 0.0016));
    float skirt = exp2(-radiusSq / (sun ? 0.0200 : 0.0090));
    float fade = 1.0 - smoothstep(0.065, 0.095, radiusSq);
    return SkyLight.w * neutral * strength * fade * (0.70 * center + 0.31 * skirt);
}

// 天空按深度和天体方向提取光晕，地表仅保留高饱和的局部光源。
float lightSignal(vec3 color, float lightness, vec2 heatUV, bool sky) {
    float brightest = peak(color);
    float celestial = celestialGlare(heatUV);
    if (brightest < 0.32) return celestial;

    if (sky) {
        if (SkyLight.w <= 0.0) return celestial;
        vec3 ray = normalize(vec3((heatUV * 2.0 - 1.0) * ViewScale, -1.0));
        float alignment = dot(ray, SkyLight.xyz);
        float skyColor = 1.0 - smoothstep(0.045, 0.23, color.b - color.r);
        float sun = smoothstep(0.914, 0.969, alignment) * smoothstep(0.70, 0.965, lightness);
        float moon = smoothstep(0.955, 0.984, -alignment) * smoothstep(0.34, 0.80, lightness);
        return max(celestial, SkyLight.w * skyColor * max(sun, moon * 0.72));
    }

    // 邻域只可能削弱颜色通道的富余。达不到阈值的像素无需读取四个邻居。
    vec3 excess = colorExcess(color);
    if (peak(excess) <= 0.15) return celestial;

    vec2 radius = vec2(OutSize.y / OutSize.x, 1.0) * 0.045;
    vec3 east = texture(DiffuseSampler, heatUV + vec2(radius.x, 0)).rgb;
    vec3 west = texture(DiffuseSampler, heatUV - vec2(radius.x, 0)).rgb;
    vec3 north = texture(DiffuseSampler, heatUV + vec2(0, radius.y)).rgb;
    vec3 south = texture(DiffuseSampler, heatUV - vec2(0, radius.y)).rgb;
    // 沙面等浅色地形的明暗对比只参与冷背景。彩色光源按通道差和邻域识别。
    vec3 neighborColor = max(max(colorExcess(east), colorExcess(west)),
                             max(colorExcess(north), colorExcess(south)));
    float colorSource = smoothstep(0.15, 0.30, peak(excess - neighborColor))
                      * smoothstep(0.32, 0.68, brightest);
    return max(celestial, pow(colorSource, 0.78));
}

// 热亮度沿用本体白热曲线。把原始场景亮度和局部眩光单独写入同一中间纹理，
// 让微光看清地形，也让最终调色阶段读取眩光时不用增加整屏拷贝。
vec4 composeThermal(vec2 heatUV, vec2 p) {
    // 场景、热源、深度使用同一个像素坐标；镜面的畸变只在这一道应用。
    vec3 sceneColor = texture(DiffuseSampler, heatUV).rgb;
    vec4 heat = texture(ThermalSampler, heatUV);
    bool sky = texture(SceneDepth, heatUV).r >= 0.999999;
    float scene = luma(sceneColor);
    float noise = fract(sin(dot(texCoord * 100.0, vec2(12.9898, 78.233))) * 43758.5453123);
    vec2 vignetteUV = texCoord * (1.0 - texCoord.yx);
    float vignette = pow(vignetteUV.x * vignetteUV.y * 15.0, 0.25);
    float gray = (0.10 + scene * 0.20 + (noise - 0.5) * 0.06) * vignette;
    float warmth = sceneColor.r - max(sceneColor.g, sceneColor.b);
    // 暖色火光仍按颜色和亮度显形，浅色地面只保留灰阶细节。
    float environment = smoothstep(0.50, 0.90, scene) * smoothstep(0.15, 0.40, warmth);
    if (environment > 0.01) {
        gray = mix(gray, 0.50 + environment * 0.50, min(1.0, environment + 0.40));
    }
    gray = mix(gray, pow(0.40 + 0.60 * luma(heat.rgb), 0.80), heat.a);
    // 映射微光亮度后储存，给暗部留出更多 8 位阶调。坡面、墙面原有细纹按像素保留。
    float microLight = min(1.0, pow(scene, 0.64) * 1.19) * (1.0 - 0.18 * dot(p, p));
    if (sky) microLight *= 0.80;
    return vec4(gray, microLight, lightSignal(sceneColor, scene, heatUV, sky), heat.a);
}

// 一个低清感光单元内取四点平均，以免细节缩小时出现明显锯齿。
vec4 cellSignal(vec2 cell, vec2 stepUV) {
    vec2 c = (cell + 0.5) * stepUV;
    vec2 d = 0.25 * stepUV;
    return 0.25 * (texture(DiffuseSampler, c + d) + texture(DiffuseSampler, c - d)
                 + texture(DiffuseSampler, c + vec2(d.x, -d.y))
                 + texture(DiffuseSampler, c + vec2(-d.x, d.y)));
}

vec4 softSensor(float rows) {
    // 灰阶、微光、眩光和热源覆盖率共用采样网格，按窗口宽高比重建。
    vec2 grid = max(vec2(1.0), round(OutSize * min(0.60, rows / OutSize.y)));
    vec2 pos = texCoord * grid - 0.5;
    vec2 i = floor(pos), f = fract(pos), stepUV = 1.0 / grid;
    return mix(mix(cellSignal(i, stepUV), cellSignal(i + vec2(1, 0), stepUV), f.x),
               mix(cellSignal(i + vec2(0, 1), stepUV), cellSignal(i + vec2(1, 1), stepUV), f.x), f.y);
}

// 原白热合成带有单像素噪声。仅在亮度相近的相邻像素间降噪，避免铁红色带放大彩色噪点，
// 同时保住轮廓和表面热纹。输出仍取自同一张已做深度遮挡的白热图。
float ironGray(float center) {
    // 本体的颗粒叠在冷背景上。热源保留原始表面纹理，也省去邻域采样。
    if (center >= 0.45) return center;
    vec4 nearGray = vec4(textureOffset(DiffuseSampler, texCoord, ivec2(-1, -1)).r,
                         textureOffset(DiffuseSampler, texCoord, ivec2(-1, 1)).r,
                         textureOffset(DiffuseSampler, texCoord, ivec2(1, -1)).r,
                         textureOffset(DiffuseSampler, texCoord, ivec2(1, 1)).r);
    vec4 farGray = vec4(textureOffset(DiffuseSampler, texCoord, ivec2(-3, 0)).r,
                        textureOffset(DiffuseSampler, texCoord, ivec2(3, 0)).r,
                        textureOffset(DiffuseSampler, texCoord, ivec2(0, -3)).r,
                        textureOffset(DiffuseSampler, texCoord, ivec2(0, 3)).r);
    vec4 nearWeight = 1.0 - smoothstep(vec4(0.045), vec4(0.110), abs(nearGray - center));
    vec4 farWeight = 1.0 - smoothstep(vec4(0.045), vec4(0.110), abs(farGray - center));
    float filtered = (center + dot(nearGray, nearWeight) + dot(farGray, farWeight))
                   / (1.0 + dot(nearWeight + farWeight, vec4(1.0)));
    return mix(filtered, center, smoothstep(0.30, 0.45, center));
}

// 本体把环境亮度压在灰阶低段；在这段多留几个色阶，地表明暗也能经过紫红和橙色。
vec3 ironbow(float g) {
    const vec3 ink = vec3(0.035, 0.017, 0.10);
    const vec3 violet = vec3(0.29, 0.059, 0.58);
    const vec3 magenta = vec3(0.65, 0.095, 0.60);
    const vec3 red = vec3(0.91, 0.22, 0.33);
    const vec3 orange = vec3(0.99, 0.46, 0.045);
    const vec3 gold = vec3(1.0, 0.80, 0.075);
    const vec3 pale = vec3(1.0, 0.96, 0.64);
    if (g < 0.125) return mix(ink, violet, clamp((g - 0.035) / 0.090, 0.0, 1.0));
    if (g < 0.185) return mix(violet, magenta, (g - 0.125) / 0.060);
    if (g < 0.265) return mix(magenta, red, (g - 0.185) / 0.080);
    if (g < 0.530) return mix(red, orange, (g - 0.265) / 0.265);
    if (g < 0.670) return mix(orange, gold, (g - 0.530) / 0.140);
    return mix(gold, pale, clamp((g - 0.670) / 0.140, 0.0, 1.0));
}

void main() {
    // 保持与本体热缓冲采样相同的镜面变形，边框在黑热反相后仍为黑色。
    vec2 p = (texCoord - 0.5) * 2.0;
    vec2 heatUV = 0.5 + 0.5 * p * (1.0 + 0.05 * dot(p, p));
    if (any(lessThan(heatUV, vec2(0))) || any(greaterThan(heatUV, vec2(1)))) {
        fragColor = vec4(0, 0, 0, ComposeScene == 1 ? 0.0 : 1.0);
        return;
    }
    if (ComposeScene == 1) {
        fragColor = composeThermal(heatUV, p);
        return;
    }

    // 清晰度决定采样网格：高清保持原生像素，中清 480 行、低清 240 行柔化采样。
    bool softRes = Clarity != 0;
    bool greenLowLight = Palette == 2;
    vec4 sensor = softRes ? softSensor(Clarity == 2 ? 240.0 : 480.0) : texture(DiffuseSampler, texCoord);
    vec3 color = vec3(sensor.r);
    vec3 haloTint = vec3(1.0);
    float glare = sensor.b;
    if (Palette == 5) {
        // 酒红：暗酒红环境、暖红中间调和浅珊瑚红热源沿灰度连续过渡。
        float g = sensor.r;
        const vec3 brick = vec3(0.63, 0.294, 0.30);
        color = mix(vec3(0.22, 0.095, 0.12), brick, clamp(g / 0.25, 0.0, 1.0));
        color = mix(color, vec3(0.965, 0.51, 0.495), clamp((g - 0.25) / 0.70, 0.0, 1.0));
        // 实体按覆盖率单独提亮，环境背景色保持不变。
        color = mix(color, pow(color, vec3(0.70)) * 1.05, clamp(sensor.a, 0.0, 1.0));
        haloTint = vec3(1.0, 0.51, 0.48);
    } else if (Palette == 1) {
        // 适度增强冷背景中的地形层次，热源沿用原黑热灰阶。
        float coldScene = 0.96 - 0.38 * sensor.g;
        float hotCoverage = max(sensor.a, smoothstep(0.30, 0.48, sensor.r));
        color = vec3(mix(1.0 - sensor.r, coldScene, 0.44 * (1.0 - hotCoverage)));
    } else if (Palette == 4) {
        // 低/中清采样已经柔化画面，只有高清档在调色前做邻域降噪。
        color = ironbow(softRes ? sensor.r : ironGray(sensor.r));
        haloTint = vec3(1.0, 0.70, 0.15);
    } else if (Palette == 2 || Palette == 3) {
        float heat = clamp((sensor.r - 0.40) / 0.51, 0.0, 1.0);
        vec3 cold;
        vec3 hot;
        if (greenLowLight) {
            cold = mix(vec3(0.010, 0.028, 0.014), vec3(0.16, 0.86, 0.29), sensor.g);
            hot = mix(vec3(0.82, 0.79, 0.12), vec3(1.0, 1.0, 0.66), heat);
            haloTint = vec3(0.51, 1.0, 0.65);
        } else {
            cold = mix(vec3(0.018, 0.074, 0.10), vec3(0.37, 0.82, 0.94), sensor.g);
            hot = mix(vec3(0.48, 0.76, 0.86), vec3(0.86, 0.99, 1.0), heat);
            haloTint = vec3(0.43, 0.87, 1.0);
        }
        color = mix(cold, hot, sensor.a);
    }

    // 夜视同款的亮芯与外围晕。低/中清档沿用低通后的源，避免在模糊画面上叠回清晰的边缘。
    float halo = glare;
    if (!softRes) {
        vec2 px = max(1.0, OutSize.y / 900.0) / OutSize;
        float tight = texture(DiffuseSampler, texCoord + vec2( 2,  2) * px).b
                    + texture(DiffuseSampler, texCoord + vec2(-2,  2) * px).b
                    + texture(DiffuseSampler, texCoord + vec2( 2, -2) * px).b
                    + texture(DiffuseSampler, texCoord + vec2(-2, -2) * px).b;
        float wide = texture(DiffuseSampler, texCoord + vec2( 7,  3) * px).b
                   + texture(DiffuseSampler, texCoord + vec2(-3,  7) * px).b
                   + texture(DiffuseSampler, texCoord + vec2( 3, -7) * px).b
                   + texture(DiffuseSampler, texCoord + vec2(-7, -3) * px).b;
        halo = tight * 0.095 + wide * 0.035;
    }
    vec3 whiteCore = mix(haloTint, vec3(1.0), smoothstep(0.12, 0.75, glare));
    color = clamp(color + glare * 0.90 * whiteCore + halo * 0.38 * haloTint, 0.0, 1.0);
    fragColor = vec4(color, 1.0);
}

#version 150

// 当前画面的只读颜色副本，用于空气折射，避免边读边写同一张纹理。
uniform sampler2D SceneColor;
// 非零视口原点下的原始插值坐标。
uniform sampler2D RasterUV;
// 插值表内的视口左下角，单位像素。
uniform vec2 RasterOrigin;
// -3 独立波面实例，-2 检查量化，-1 记录插值，0 局部绘制，1/2 半精度原点/偏移，3/4 八位原点/偏移。
uniform int CompositeMode;
// 当前画面的只读深度副本，用于裁掉被前景挡住的波面。
uniform sampler2D SceneDepth;
// 自适应积分场，xy 为原屏像素偏移，z 为雾量，w 为插值有效标记。
uniform sampler2D OpticalField;
// 0 原始绘制，1 生成积分场，2 全分辨率合成。
uniform int FieldMode;
// 当前世界投影的逆矩阵，把像素和深度还原成真实观察空间坐标。
uniform mat4 InverseProjection;
// 观察空间方向转回世界方向，使空气纹理固定在爆心，不随相机转动。
uniform mat3 ViewToWorld;
// 当前投影的横向、纵向缩放，用于估算波面在屏幕中的大小。
uniform vec2 ProjectionScale;
// 复制视口的实际像素尺寸。
uniform vec2 ScreenSize;
// 爆心的观察空间坐标，摄像机位于原点。
flat in vec3 CenterView;
// 空气层的内、外半径，单位格。
flat in vec2 Radii;
// 凝结雾亮度；透明压力层传入 0，只扭曲背景。
flat in float Brightness;
// 同时作用于凝结雾和折射的生命周期淡出。
flat in float LifeFade;
// 背景推挤与回弹的强度。
flat in float Refraction;
// 折射边缘的轻微颜色分离强度。
flat in float Dispersion;
// 按统一时钟换算的动画年龄，用于缓慢改变空气纹理。
flat in float Age;
// 按爆心区分的纹理偏移，避免不同爆炸使用完全相同的雾形。
flat in vec3 NoiseOrigin;

// 顶点程序提供的屏幕采样坐标。
in vec2 screenUV;
// 已包含原背景的最终颜色。
out vec4 fragColor;

vec3 viewPosition(vec2 uv, float depth) {
    vec4 point = InverseProjection * vec4(uv * 2.0 - 1.0, depth * 2.0 - 1.0, 1.0);
    return point.xyz / (abs(point.w) < 0.000001 ? 0.000001 : point.w);
}

// 投影平移时，远裁剪点本身不再表示从相机出发的方向。
void viewRay(vec2 uv, out vec3 rayOrigin, out vec3 rayDirection) {
    rayOrigin = viewPosition(uv, 0.25);
    rayDirection = normalize(viewPosition(uv, 0.75) - rayOrigin);
}

// 返回视线进入、离开球体的距离；负判别量表示没有相交。
vec2 sphereInterval(float along, float chordBase, float radius) {
    float discriminant = chordBase + radius * radius;
    if (discriminant <= 0.0) return vec2(1.0, -1.0);
    float halfChord = sqrt(discriminant);
    return vec2(along - halfChord, along + halfChord);
}

// 用采样点自身的视线还原场景距离，调用方跳过天空深度。
float sceneDistance(vec2 uv, vec3 rayOrigin, vec3 ray, float depth) {
    return max(0.0, dot(viewPosition(uv, depth) - rayOrigin, ray));
}

// 连续、低频的空气扰动；只轻微打散密度，保留连贯而宽厚的波面。
float billow(vec3 point) {
    vec3 p = ViewToWorld * point / max(Radii.y, 0.01) * 5.5 + NoiseOrigin;
    p.y += Age * 0.022;
    float broad = sin(p.x + sin(p.z * 0.73)) * sin(p.y * 1.23 + sin(p.x * 0.61));
    float detail = sin(p.z * 2.1 + p.y) * sin(p.x * 1.8 - p.y * 1.1);
    return 0.72 + 0.22 * broad + 0.06 * detail;
}

// 只沿朝向玩家的空气层采样八次，分别累计空气和白雾厚度，以及外推和反向恢复。
void integrate(vec3 rayOrigin, vec3 ray, float begin, float end, inout float opticalDepth, inout float mistDepth, inout vec2 bend) {
    float band = max(Radii.y - Radii.x, 0.001);
    float stepLength = (end - begin) / 8.0;
    for (int i = 0; i < 8; ++i) {
        vec3 point = rayOrigin + ray * (begin + (float(i) + 0.5) * stepLength) - CenterView;
        float distanceToCenter = length(point);
        vec3 normal = point / max(distanceToCenter, 0.001);
        float q = clamp((distanceToCenter - Radii.x) / band, 0.0, 1.0);
        // 两侧都平滑消失，避免把宽厚空气层画成硬边圆圈。
        float density = smoothstep(0.0, 0.24, q) * (1.0 - smoothstep(0.66, 1.0, q));
        float variation = billow(point);
        opticalDepth += density * variation * stepLength / band;
        // 白雾在空气层内侧更浓，向外递减；独立累计，不削弱外侧压力折射。
        float mistDensity = density * 2.2 * pow(max(1.0 - q, 0.0), 1.6);
        mistDepth += mistDensity * variation * stepLength / band;
        float front = exp(-pow((q - 0.76) / 0.19, 2.0));
        float recovery = exp(-pow((q - 0.30) / 0.23, 2.0));
        vec2 outward = normal.xy - ray.xy * (normal.z / min(ray.z, -0.001));
        bend += outward * (front - 0.38 * recovery) * variation * stepLength / band;
    }
}

// 折射后的取样也检查深度，避免把波面前方的物体拖进空气层。
vec2 safeRefractedUV(vec2 uv, vec2 offset, float entryDistance) {
    vec2 halfPixel = 0.5 / ScreenSize;
    vec2 sampleUV = clamp(uv + offset, halfPixel, 1.0 - halfPixel);
    float depth = texture(SceneDepth, sampleUV).r;
    if (depth >= 0.999999) return sampleUV;
    vec3 origin, ray;
    viewRay(sampleUV, origin, ray);
    return sceneDistance(sampleUV, origin, ray, depth) + 0.05 < entryDistance ? uv : sampleUV;
}

// 局部绘制保留原目标；交替绘制必须逐像素传递上一层的颜色和透明度。
void preserveBackground() {
    if (FieldMode == 1) { fragColor = vec4(0.0); return; }
    if (CompositeMode <= 0) discard;
    fragColor = texelFetch(SceneColor, ivec2(screenUV * ScreenSize), 0);
}

// 波面投影中心的完全通透半径比例，提前退出与可见度曲线共用同一界限。
const float CLEAR_RADIUS = 0.12;

// 始终按原始分辨率取背景和三个色散通道，保留全精度遮挡检查与逐层颜色转换。
void composite(vec2 uv, vec2 offset, float mist, float begin) {
    vec2 redUV = safeRefractedUV(uv, offset * (1.0 + Dispersion), begin);
    vec2 greenUV = safeRefractedUV(uv, offset, begin);
    vec2 blueUV = safeRefractedUV(uv, offset * (1.0 - Dispersion), begin);
    vec4 background = texture(SceneColor, uv);
    vec3 refracted = vec3(texture(SceneColor, redUV).r, texture(SceneColor, greenUV).g,
            texture(SceneColor, blueUV).b);
    fragColor = vec4(mix(refracted, vec3(0.94, 0.965, 0.985), mist), background.a);
    if (CompositeMode >= 3) {
        // 仅在硬件检查通过时复现每层写入八位目标后的舍入，再交给半精度副本。
        vec4 fixedColor = floor(clamp(fragColor, 0.0, 1.0) * 4096.0) / 4096.0;
        fragColor = ceil(fixedColor * 255.0 - 0.5) / 255.0;
    }
}

void main() {
    if (CompositeMode == -2) {
        // 检查每个八位跳变点和紧邻的低侧值，只有硬件转换一致时才启用八位交替。
        float edge = (floor(gl_FragCoord.x * 4096.0 / 255.0) + 1.0) / 4096.0;
        fragColor = vec4(edge - 1.0 / 16777216.0, edge, 0.0, 1.0);
        return;
    }
    if (CompositeMode == -1) { fragColor = vec4(screenUV, 0.0, 1.0); return; }
    // 实例矩形直接按窗口像素查表，避免重新插值造成颜色采样偏移。
    vec2 uv = screenUV;
    if (CompositeMode == -3) uv = texelFetch(RasterUV, ivec2(gl_FragCoord.xy), 0).xy;
    else if (FieldMode == 0 && (CompositeMode == 2 || CompositeMode == 4))
        uv = texelFetch(RasterUV, ivec2(screenUV * ScreenSize + RasterOrigin), 0).xy;
    if (LifeFade <= 0.0001 || Radii.y <= Radii.x) { preserveBackground(); return; }
    vec3 rayOrigin;
    vec3 ray;
    viewRay(uv, rayOrigin, ray);
    // 内外球同心，两次求交共用爆心在视线上的投影与判别式公共项。
    vec3 center = CenterView - rayOrigin;
    float along = dot(ray, center);
    float chordBase = along * along - dot(center, center);
    vec2 outer = sphereInterval(along, chordBase, Radii.y);
    float begin = max(outer.x, 0.0);
    // 到视线离爆心最近的位置就停止，只保留正面；背面不再叠成一颗发白的球。
    float end = min(outer.y, along);
    if (end <= begin) { preserveBackground(); return; }
    // 积分场只包含完整波面，物体截断波面时在原像素上沿实际可见区间重算。
    float depth = FieldMode == 1 ? 1.0 : texture(SceneDepth, uv).r;
    float limit = depth < 0.999999 ? sceneDistance(uv, rayOrigin, ray, depth) : 1.0e20;
    vec2 inner = sphereInterval(along, chordBase, Radii.x);
    float opticalDepth = 0.0;
    float mistDepth = 0.0;
    vec2 bend = vec2(0.0);
    // 穿过内球时仅缩短正面采样区间，两种视线共用同一段八步积分。
    if (inner.y > inner.x) end = min(end, inner.x);
    bool clipped = limit < end;
    end = min(end, limit);

    // 由真实波面与视线的夹角决定通透程度，偏离屏幕中心的爆炸也能正确显示。
    // 保留负的入射距离，使玩家进入空气层后仍平滑过渡，不出现包住镜头的亮球。
    vec3 entryNormal = (rayOrigin + ray * outer.x - CenterView) / Radii.y;
    float facing = clamp(-dot(ray, entryNormal), 0.0, 1.0);
    float faceRadius = sqrt(max(1.0 - facing * facing, 0.0));
    // 只剔除 smoothstep 下界以内的全透明中心；双缓冲仍须透传上一层颜色。
    if (end <= begin || faceRadius <= CLEAR_RADIUS) { preserveBackground(); return; }
    // 只有插值邻域完全有效才复用，否则按原分辨率执行八步积分。
    if (FieldMode == 2 && !clipped) {
        vec4 field = texture(OpticalField, uv);
        if (field.w == 1.0) {
            composite(uv, field.xy / ScreenSize, field.z, begin);
            return;
        }
    }
    integrate(rayOrigin, ray, begin, end, opticalDepth, mistDepth, bend);
    if (opticalDepth <= 0.00001) { preserveBackground(); return; }

    float centerVisibility = smoothstep(CLEAR_RADIUS, 0.62, faceRadius);
    float grazing = pow(1.0 - facing, 0.7);

    float projectedRadius = Radii.y * ProjectionScale.y * ScreenSize.y * 0.5
            / max(-CenterView.z, Radii.y * 0.4);
    float displacementPixels = clamp(1.0 + projectedRadius * 0.030, 1.2, 16.0);
    bend /= 1.0 + length(bend) * 0.35;
    vec2 offset = bend * displacementPixels * Refraction * LifeFade * centerVisibility / ScreenSize;
    // 可见波带由内向外逐渐透明，外层以折射表现薄空气，内层保留较厚的凝结雾。
    float innerRatio = Radii.x / Radii.y;
    float mistProgress = clamp((faceRadius - innerRatio) / max(1.0 - innerRatio, 0.001), 0.0, 1.0);
    float outwardMist = pow(1.0 - mistProgress, 1.35);
    float mistFacing = mix(0.35, 1.0, grazing);
    // 雾量的中心过渡与折射分开，保留正面通透，同时避免外沿因斜视而更白。
    float mist = clamp(Brightness * LifeFade * 4.6 * mistFacing * pow(centerVisibility, 1.5)
            * outwardMist * (1.0 - exp(-mistDepth * 0.8)), 0.0, 0.7);
    if (FieldMode == 1) {
        // 只在平滑区域插值。球壳相切处和轮廓边缘保留逐像素积分。
        float margin = 5.0 / max(projectedRadius, 1.0);
        bool edge = (1.0 - faceRadius < margin || abs(faceRadius - innerRatio) < margin);
        fragColor = vec4(offset * ScreenSize, mist, edge ? -1.0 : 1.0);
        return;
    }
    composite(uv, offset, mist, begin);
}

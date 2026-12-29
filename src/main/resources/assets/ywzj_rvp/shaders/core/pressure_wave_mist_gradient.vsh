#version 150

// 前三个输入顶点用于原全屏三角形。
in vec3 Position;
// 原三角形的标准化屏幕坐标。
out vec2 screenUV;
// 当前视口的像素尺寸。
uniform vec2 ScreenSize;
// 最多 16 个波面、每个两层，每层五个 vec4，与 RVP_PressureWavePass.pack 一致。
uniform vec4 WaveData[160];
// 当前轮次在统一参数表中的首层。
uniform int FirstWave;
// -3 按实例矩形绘制，其他模式沿用全屏三角形。
uniform int CompositeMode;
// 爆心的观察空间坐标，摄像机位于原点。
flat out vec3 CenterView;
// 空气层的内、外半径，单位格。
flat out vec2 Radii;
// 凝结雾亮度；透明压力层传入 0，只扭曲背景。
flat out float Brightness;
// 同时作用于凝结雾和折射的生命周期淡出。
flat out float LifeFade;
// 背景推挤与回弹的强度。
flat out float Refraction;
// 折射边缘的轻微颜色分离强度。
flat out float Dispersion;
// 按统一时钟换算的动画年龄，用于缓慢改变空气纹理。
flat out float Age;
// 按爆心区分的纹理偏移，避免不同爆炸使用完全相同的雾形。
flat out vec3 NoiseOrigin;

void main() {
    gl_Position = vec4(Position, 1.0);
    screenUV = Position.xy * 0.5 + 0.5;
    int base = (FirstWave + gl_InstanceID) * 5;
    CenterView = WaveData[base].xyz;
    Radii = vec2(WaveData[base].w, WaveData[base + 1].x);
    Brightness = WaveData[base + 1].y;
    LifeFade = WaveData[base + 1].z;
    Refraction = WaveData[base + 1].w;
    NoiseOrigin = WaveData[base + 2].xyz;
    Age = WaveData[base + 2].w;
    Dispersion = WaveData[base + 4].x;
    // 同批实例按独立的像素边界生成矩形，单层保留全屏三角形。
    if (CompositeMode == -3) {
        vec4 box = WaveData[base + 3];
        vec2 corner = vec2(gl_VertexID & 1, gl_VertexID >> 1);
        gl_Position.xy = mix(box.xy, box.zw, corner) / ScreenSize * 2.0 - 1.0;
    }
}

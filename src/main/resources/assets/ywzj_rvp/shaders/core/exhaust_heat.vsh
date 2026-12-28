#version 150
uniform vec4 Screen;
uniform vec4 Jet;
uniform vec4 Flow;
uniform vec4 JetB;
uniform vec4 FlowB;
flat out vec4 axisData;
flat out vec3 flowData;

void main() {
    bool second = gl_InstanceID != 0;
    vec4 jet = second ? JetB : Jet;
    vec4 flow = second ? FlowB : Flow;
    vec2 axis = jet.zw - jet.xy;
    float len2 = dot(axis, axis);
    vec2 dir = len2 > 1e-6 ? axis * inversesqrt(len2) : vec2(1.0, 0.0);
    // 两端各留一个半径，主体沿喷流轴插值深度。深度测试可先于折射计算。
    int column = gl_VertexID / 2;
    bool tail = column >= 2;
    float cap = column == 0 ? -flow.x : (column == 3 ? flow.x : 0.0);
    float side = (gl_VertexID % 2 == 0) ? -flow.x : flow.x;
    vec2 pixel = (tail ? jet.zw : jet.xy) + dir * cap + vec2(-dir.y, dir.x) * side;
    float depth = tail && len2 > 1e-6 ? (second ? Screen.w : Screen.z) : flow.w;
    gl_Position = vec4(pixel * Screen.xy - 1.0, depth, 1.0);
    axisData = jet;
    flowData = flow.xyz;
}

#version 150
uniform sampler2D Scene;
uniform vec4 Region;
uniform vec4 Screen;
uniform vec4 Jet;
uniform vec4 Flow;
out vec4 fragColor;

void main() {
    vec2 p = gl_FragCoord.xy;
    vec2 axis = Jet.zw - Jet.xy;
    float len2 = dot(axis, axis);
    float t = clamp(dot(p - Jet.xy, axis) / max(len2, 1.0), 0.0, 1.0);
    vec2 radial = (p - Jet.xy - axis*t) / Flow.x;
    float edge = dot(radial, radial);
    if (edge >= 1.0) discard;
    float side = smoothstep(0.0, 2.0, len2/(Flow.x*Flow.x));
    float strength = (1.0-smoothstep(0.02, 1.0, edge)) * (1.0-side*smoothstep(0.24,1.0,t));
    vec2 q = (p-Jet.xy)/Flow.x;
    vec2 dir = axis * inversesqrt(max(len2,1.0));
    vec2 advect = q - dir * (Flow.z*.095);
    // 沿机尾流动的两层折射，不叠加颜色。
    vec2 wobble = sin(advect.xy*vec2(6.7,9.1) + q.yx*3.6 + Flow.z*vec2(.24,-.37));
    wobble += .43*sin(advect.yx*15.3 + wobble*2.1 - Flow.z*.63);
    vec2 offset = wobble * (strength*Flow.y*min(2.3,Flow.x*.09));
    vec2 uv = clamp(p-Region.xy+offset, vec2(.5), Region.zw-.5)*Flow.w;
    fragColor = texture(Scene,uv);
    gl_FragDepth = 0.5 + 0.5*mix(Screen.z,Screen.w,t);
}

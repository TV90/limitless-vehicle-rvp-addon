#version 150
uniform sampler2D Scene;
uniform vec4 Region;
flat in vec4 axisData;
flat in vec3 flowData;
out vec4 fragColor;

void main() {
    vec2 p = gl_FragCoord.xy;
    vec2 axis = axisData.zw - axisData.xy;
    float len2 = dot(axis, axis);
    vec2 delta = p - axisData.xy;
    float t = clamp(dot(delta, axis) / max(len2, 1.0), 0.0, 1.0);
    vec2 radial = (delta - axis*t) / flowData.x;
    float edge = dot(radial, radial);
    if (edge >= 1.0) discard;
    float side = smoothstep(0.0, 2.0, len2/(flowData.x*flowData.x));
    float strength = (1.0-smoothstep(0.02, 1.0, edge)) * (1.0-side*smoothstep(0.24,1.0,t));
    vec2 q = delta/flowData.x;
    vec2 dir = axis * inversesqrt(max(len2,1.0));
    vec2 advect = q - dir * (flowData.z*.095);
    vec2 wobble = sin(advect.xy*vec2(6.7,9.1) + q.yx*3.6 + flowData.z*vec2(.24,-.37));
    wobble += .43*sin(advect.yx*15.3 + wobble*2.1 - flowData.z*.63);
    vec2 offset = wobble * (strength*flowData.y*min(2.3,flowData.x*.09));
    vec2 uv = clamp(p-Region.xy+offset, vec2(.5), Region.zw-.5)/vec2(textureSize(Scene, 0));
    fragColor = texture(Scene, uv);
}

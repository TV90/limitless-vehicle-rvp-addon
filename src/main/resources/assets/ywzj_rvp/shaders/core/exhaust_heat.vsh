#version 150
uniform vec4 Region;
uniform vec4 Screen;
void main() {
    vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));
    vec2 pixel = Region.xy + corner * Region.zw;
    gl_Position = vec4(pixel * 2.0 / Screen.xy - 1.0, 0.0, 1.0);
}

#version 120
varying vec2 texcoord;
uniform sampler2D gtexture;
void main() {
    if (texture2D(gtexture, texcoord).a < 0.1) discard;
    gl_FragData[0] = vec4(1.0);
}

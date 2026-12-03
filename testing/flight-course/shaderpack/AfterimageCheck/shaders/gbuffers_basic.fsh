#version 120
varying vec4 glcolor;
varying vec2 lmcoord;
uniform sampler2D lightmap;
void main() {
/* DRAWBUFFERS:0 */
    gl_FragData[0] = glcolor * texture2D(lightmap, lmcoord);
}

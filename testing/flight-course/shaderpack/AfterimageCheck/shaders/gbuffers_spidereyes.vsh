#version 120
varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;
varying vec4 shadowPos;
varying float facing;
uniform mat4 gbufferModelViewInverse;
uniform mat4 shadowModelView;
uniform mat4 shadowProjection;
uniform vec3 shadowLightPosition;
void main() {
    gl_Position = ftransform();
    texcoord = (gl_TextureMatrix[0] * gl_MultiTexCoord0).xy;
    lmcoord = (gl_TextureMatrix[1] * gl_MultiTexCoord1).xy;
    glcolor = gl_Color;
    vec3 normal = normalize(gl_NormalMatrix * gl_Normal);
    facing = dot(normal, normalize(shadowLightPosition));
    vec4 view = gl_ModelViewMatrix * gl_Vertex;
    vec4 player = gbufferModelViewInverse * view;
    vec4 s = shadowProjection * (shadowModelView * player);
    shadowPos = vec4(s.xyz / s.w * 0.5 + 0.5, 1.0);
}

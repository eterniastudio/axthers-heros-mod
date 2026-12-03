#version 120
varying vec2 texcoord;
varying vec2 lmcoord;
varying vec4 glcolor;
varying vec4 shadowPos;
varying float facing;
uniform sampler2D gtexture;
uniform sampler2D lightmap;
uniform sampler2D shadowtex0;
uniform vec4 entityColor;
void main() {
    vec4 color = texture2D(gtexture, texcoord) * glcolor;
    color.rgb = mix(color.rgb, entityColor.rgb, entityColor.a);
    if (color.a < 0.1) discard;
    float lit = 1.0;
    if (shadowPos.x > 0.0 && shadowPos.x < 1.0 && shadowPos.y > 0.0 && shadowPos.y < 1.0) {
        lit = texture2D(shadowtex0, shadowPos.xy).r + 0.0015 < shadowPos.z ? 0.55 : 1.0;
    }
    lit = min(lit, 0.55 + 0.45 * clamp(facing * 4.0, 0.0, 1.0));
    color.rgb *= texture2D(lightmap, lmcoord).rgb * mix(0.75, 1.0, lit);
/* DRAWBUFFERS:0 */
    gl_FragData[0] = color;
}

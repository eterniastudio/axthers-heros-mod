#version 120
varying vec2 texcoord;
uniform sampler2D colortex0;
void main() {
    vec3 c = texture2D(colortex0, texcoord).rgb;
    // a warm grade and a soft vignette: unmistakably this pack, not vanilla
    c = pow(c, vec3(0.95, 1.0, 1.08));
    float v = smoothstep(0.95, 0.35, length(texcoord - 0.5));
    gl_FragColor = vec4(c * mix(0.78, 1.0, v), 1.0);
}

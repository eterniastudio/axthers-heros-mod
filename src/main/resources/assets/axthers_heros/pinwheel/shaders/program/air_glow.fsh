// Emissive energy core drawn additively into the HDR glow buffer. Colour alpha carries intensity.
in vec4 vaporColor;
in vec2 stroke;
in vec3 viewPoint;

uniform float GameTime;

out vec4 fragColor;

void main() {
    float t = GameTime * 1200.0;
    float across = abs(stroke.y * 2.0 - 1.0);
    float core = exp(-across * across * 11.0);
    float hot = exp(-across * across * 48.0);
    float pulse = 0.82 + 0.18 * sin(stroke.x * 2.7 - t * 22.0);
    float near = smoothstep(0.6, 2.5, length(viewPoint));
    vec3 light = (vaporColor.rgb * core * 1.4 + vec3(1.0) * hot * 0.85) * pulse;
    fragColor = vec4(light * vaporColor.a * 1.25 * near, 0.0);
}

// Soft, turbulent air: stroke.x is distance along the stroke in blocks, stroke.y runs 0..1 across it.
in vec4 vaporColor;
in vec2 stroke;
in vec3 viewPoint;

uniform float GameTime;

out vec4 fragColor;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float noise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + vec2(1.0, 0.0)), u.x),
               mix(hash(i + vec2(0.0, 1.0)), hash(i + vec2(1.0, 1.0)), u.x), u.y);
}

float fbm(vec2 p) {
    float sum = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 4; i++) {
        sum += amp * noise(p);
        p = p * 2.03 + vec2(1.7, 9.2);
        amp *= 0.5;
    }
    return sum;
}

void main() {
    float t = GameTime * 1200.0;
    float across = abs(stroke.y * 2.0 - 1.0);
    vec2 q = vec2(stroke.x * 0.9 - t * 1.4, stroke.y * 2.4);
    float n = fbm(q + vec2(0.0, 1.3 * fbm(q * 0.6 + vec2(t * 0.25, 0.0))));
    // Wispy edges: the noise eats into the sides, never the core.
    float body = 1.0 - smoothstep(0.3 + 0.4 * n, 1.0, across);
    float density = body * (0.5 + 0.8 * n);
    float sheen = pow(1.0 - across, 8.0) * 0.12;
    // Air right in front of the lens thins out instead of fogging the view.
    float near = smoothstep(0.8, 3.0, length(viewPoint));
    float alpha = vaporColor.a * density * near;
    if (alpha < 0.003) discard;
    fragColor = vec4(vaporColor.rgb + sheen, alpha);
}

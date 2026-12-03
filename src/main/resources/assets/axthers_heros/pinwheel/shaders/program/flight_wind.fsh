uniform sampler2D DiffuseSampler0;
uniform float WindAmount;
uniform float WindTime;
uniform float WindBank;
uniform float Boost;
in vec2 texCoord;
out vec4 fragColor;
float noise1(float id) { return fract(sin(id * 91.73 + 2.13) * 4375.37); }
void main() {
    vec2 origin = vec2(0.5 + WindBank * 0.055, 0.5);
    vec2 delta = texCoord - origin;
    vec2 ray = delta * vec2(1.35, 1.0);
    float radius = length(ray);
    float angle = atan(ray.y, ray.x);
    float lane = (angle / 6.2831853 + 0.5) * 96.0;
    float seed = noise1(floor(lane));
    float strand = 1.0 - smoothstep(0.025, 0.18, abs(fract(lane) - (0.20 + 0.60 * seed)));
    float crest = fract(radius * (2.6 + seed) - WindTime * (1.2 + seed) + seed * 12.0);
    float dash = smoothstep(0.10, 0.42, crest) * (1.0 - smoothstep(0.42, 0.74, crest));
    float edge = smoothstep(0.29, 0.72, radius);
    float strength = strand * dash * edge * WindAmount;
    vec4 scene = texture(DiffuseSampler0, texCoord);
    float refraction = edge * Boost * (0.008 + 0.022 * dash * strand);
    vec3 shifted = texture(DiffuseSampler0, clamp(texCoord - delta * (0.008 * strength + refraction), 0.0, 1.0)).rgb;
    fragColor = vec4(mix(shifted, vec3(0.84, 0.90, 0.96), min(0.65, strength * (0.29 + 0.11 * Boost))), scene.a);
}

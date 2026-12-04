// Stage two of the powers pipeline: what shines brighter than white, at half size, for the bloom and the god rays.

uniform sampler2D DiffuseSampler0;

in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec2 px = 0.5 / vec2(textureSize(DiffuseSampler0, 0));
    vec3 c = texture(DiffuseSampler0, texCoord + vec2(-px.x, -px.y)).rgb
           + texture(DiffuseSampler0, texCoord + vec2(px.x, -px.y)).rgb
           + texture(DiffuseSampler0, texCoord + vec2(-px.x, px.y)).rgb
           + texture(DiffuseSampler0, texCoord + vec2(px.x, px.y)).rgb;
    c *= 0.25;
    float peak = max(c.r, max(c.g, c.b));
    // a soft knee just over white: the world's own whites barely glow, magic and fire glow hard
    const float threshold = 1.15, knee = 0.3;
    float soft = clamp(peak - threshold + knee, 0.0, 2.0 * knee);
    soft = soft * soft / (4.0 * knee + 1e-4);
    float keep = max(soft, peak - threshold) / max(peak, 1e-4);
    fragColor = vec4(min(c * keep, vec3(40.0)), 1.0);
}

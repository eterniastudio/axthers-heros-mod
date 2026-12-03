#include veil:space_helper
uniform sampler2D DiffuseSampler0;
uniform sampler2D DiffuseDepthSampler;
uniform vec3 ImpactOrigin;
uniform float ImpactPhase;
uniform float ImpactPower;
in vec2 texCoord;
out vec4 fragColor;

void main() {
    vec4 scene = texture(DiffuseSampler0, texCoord);
    float depth = texture(DiffuseDepthSampler, texCoord).r;
    vec3 offset = screenToLocalSpace(texCoord, depth).xyz - ImpactOrigin;
    float radius = (1.0 - pow(1.0 - ImpactPhase, 2.0)) * (2.0 + 6.0 * ImpactPower);
    float band = 1.0 - smoothstep(0.08, 0.42 + 0.18 * ImpactPower, abs(length(offset.xz) - radius));
    float envelope = band * (1.0 - smoothstep(0.15, 2.2, abs(offset.y))) * (1.0 - ImpactPhase);
    envelope *= (0.28 + 0.72 * ImpactPower) * (1.0 - step(0.99999, depth));
    vec2 slope = clamp(vec2(dFdx(length(offset.xz)), dFdy(length(offset.xz))), vec2(-0.1), vec2(0.1));
    vec3 refracted = texture(DiffuseSampler0, clamp(texCoord + slope * (0.02 * envelope), 0.0, 1.0)).rgb;
    fragColor = vec4(refracted + vec3(0.18, 0.12, 0.06) * envelope, scene.a);
}

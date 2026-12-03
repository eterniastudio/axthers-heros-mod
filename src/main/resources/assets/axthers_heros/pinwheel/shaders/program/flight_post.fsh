#include veil:space_helper

// One pass for everything flight does to the image: shockwave refraction, the HDR glow composite,
// radial speed blur, chromatic aberration, wind streaks, exposure flash and the speed/dive grade.

uniform sampler2D DiffuseSampler0;
uniform sampler2D DiffuseDepthSampler;
uniform sampler2D GlowSampler;
uniform sampler2D GlowBloomSampler;

// xyz: origin relative to the camera, w: current radius in blocks
uniform vec4 Wave0;
uniform vec4 Wave1;
uniform vec4 Wave2;
uniform vec4 Wave3;
uniform vec4 Wave4;
uniform vec4 Wave5;
// x: strength (already faded), y: kind (0 air shell, 1 warm ground ring, 2 cool ground ring), z: thickness, w: age 0..1
uniform vec4 WaveData0;
uniform vec4 WaveData1;
uniform vec4 WaveData2;
uniform vec4 WaveData3;
uniform vec4 WaveData4;
uniform vec4 WaveData5;
uniform int WaveCount;

uniform float Speed;        // 0..1 speed effect
uniform float Boost;        // 0..1 manual boost intensity
uniform float Turn;         // 0..1 g-load in hard turns
uniform float Bank;         // -1..1 screen bank
uniform float Dive;         // 0..1 steep dive
uniform float Flash;        // 0..1 exposure flash
uniform float Streaks;      // 0..1 wind streak strength (first person only)
uniform float FlightTime;         // seconds
uniform vec2 Focus;         // screen point the world streams out of
uniform vec3 WindTint;
uniform float GlowStrength;
uniform float Distortion;
uniform float BlurScale;
uniform float Aberration;

in vec2 texCoord;
out vec4 fragColor;

const float TAU = 6.2831853;

float hash1(float n) { return fract(sin(n * 91.73 + 2.13) * 4375.37); }

float aspect() { return VeilCamera.ProjMat[1][1] / VeilCamera.ProjMat[0][0]; }

vec3 sampleScene(vec2 uv, vec2 caDir, float ca) {
    return vec3(
        texture(DiffuseSampler0, clamp(uv + caDir * ca, 0.0, 1.0)).r,
        texture(DiffuseSampler0, clamp(uv, 0.0, 1.0)).g,
        texture(DiffuseSampler0, clamp(uv - caDir * ca, 0.0, 1.0)).b);
}

void applyWave(vec4 w, vec4 d, vec2 uv, vec3 ray, vec3 local, float sceneDist, bool sky,
               inout vec2 offset, inout vec3 rim, inout float chroma) {
    float strength = d.x * Distortion;
    if (strength <= 0.001) return;
    vec3 c = w.xyz;
    float radius = max(w.w, 0.05);
    float thick = max(d.z, 0.05);
    vec4 cv = VeilCamera.ViewMat * vec4(c, 1.0);
    vec2 cs = viewToScreenSpace(cv).xy;
    vec2 away = (uv - cs) * vec2(aspect(), 1.0);
    float len = length(away);
    vec2 dir = len > 1e-4 ? (away / len) * vec2(1.0 / aspect(), 1.0) : vec2(0.0);

    if (d.y < 0.5) {
        // Expanding spherical shell: strongest where the view grazes it, i.e. along its silhouette.
        float camDist = length(c);
        if (camDist < radius) {
            // The shell is sweeping over the camera: a single full-screen lens pulse.
            float crossing = exp(-pow((radius - camDist) / (thick * 3.0), 2.0));
            offset += (uv - 0.5) * crossing * strength * 0.03;
            chroma += crossing * strength * 0.6;
            return;
        }
        float tc = dot(c, ray);
        if (tc <= 0.0) return;
        float p = length(c - ray * tc);
        float x = (p - radius) / thick;
        float ring = exp(-x * x);
        // A wall between the camera and the shell hides it.
        float open = sky ? 1.0 : smoothstep(tc - radius * 1.1, tc - radius * 0.2, sceneDist);
        float scale = clamp(radius / tc, 0.12, 1.2);
        float k = ring * strength * open;
        offset += dir * (-x * k) * 0.045 * scale;
        rim += vec3(0.85, 0.93, 1.0) * k * k * 0.16 * (1.0 - d.w);
        chroma += k;
    } else {
        // Ring travelling across the terrain from an impact.
        if (sky) return;
        vec3 rel = local - c;
        float horizontal = length(rel.xz);
        float x = (horizontal - radius) / thick;
        float band = exp(-x * x) * (1.0 - smoothstep(0.35, 2.6, abs(rel.y))) * strength;
        if (band <= 0.001) return;
        offset += dir * (-x * band) * 0.022;
        vec3 tint = d.y < 1.5 ? vec3(1.0, 0.72, 0.42) : vec3(0.62, 0.82, 1.0);
        rim += tint * band * 0.22 * (1.0 - d.w);
        chroma += band * 0.5;
    }
}

float windStreaks(vec2 uv, vec2 origin) {
    vec2 ray = (uv - origin) * vec2(aspect() * 0.75, 1.0);
    float radius = length(ray);
    float angle = atan(ray.y, ray.x);
    float lane = (angle / TAU + 0.5) * 110.0;
    float seed = hash1(floor(lane));
    float strand = 1.0 - smoothstep(0.02, 0.16, abs(fract(lane) - (0.2 + 0.6 * seed)));
    float speed = 1.4 + seed * 1.6 + Boost * 2.5;
    float crest = fract(radius * (2.2 + seed * 1.4) - FlightTime * speed + seed * 17.0);
    float dash = smoothstep(0.05, 0.35, crest) * (1.0 - smoothstep(0.35, 0.8, crest));
    float edge = smoothstep(0.28, 0.85, radius);
    // Only a share of lanes are live at any time; the share grows with speed.
    float live = step(seed, 0.35 + 0.55 * Streaks);
    return strand * dash * edge * live;
}

void main() {
    vec2 uv = texCoord;
    float depth = texture(DiffuseDepthSampler, uv).r;
    bool sky = depth >= 0.99999;
    vec3 local = screenToLocalSpace(uv, depth).xyz;
    float sceneDist = sky ? 1e6 : length(local);
    vec3 ray = normalize(screenToLocalSpace(uv, 0.5).xyz);

    vec2 offset = vec2(0.0);
    vec3 rim = vec3(0.0);
    float chroma = 0.0;
    if (WaveCount > 0) applyWave(Wave0, WaveData0, uv, ray, local, sceneDist, sky, offset, rim, chroma);
    if (WaveCount > 1) applyWave(Wave1, WaveData1, uv, ray, local, sceneDist, sky, offset, rim, chroma);
    if (WaveCount > 2) applyWave(Wave2, WaveData2, uv, ray, local, sceneDist, sky, offset, rim, chroma);
    if (WaveCount > 3) applyWave(Wave3, WaveData3, uv, ray, local, sceneDist, sky, offset, rim, chroma);
    if (WaveCount > 4) applyWave(Wave4, WaveData4, uv, ray, local, sceneDist, sky, offset, rim, chroma);
    if (WaveCount > 5) applyWave(Wave5, WaveData5, uv, ray, local, sceneDist, sky, offset, rim, chroma);

    vec2 base = uv + offset;
    vec2 centered = (uv - 0.5) * vec2(aspect(), 1.0);
    float edgeLen = length(centered);
    vec2 caDir = uv - 0.5;
    float ca = Aberration * (0.0035 * min(chroma, 2.0)
            + (Boost * 0.007 + Flash * 0.005 + Speed * 0.0015) * smoothstep(0.15, 0.95, edgeLen));

    // Radial blur toward the point we fly into; the centre of attention stays sharp.
    vec2 fromFocus = base - Focus;
    float focusDist = length(fromFocus * vec2(aspect(), 1.0));
    float blur = BlurScale * (Speed * 0.018 + Boost * 0.03) * smoothstep(0.06, 0.65, focusDist);
    vec3 col;
    if (blur > 0.0005) {
        col = vec3(0.0);
        float jitter = hash1(dot(gl_FragCoord.xy, vec2(0.0713, 0.4199)) + FlightTime) / 10.0;
        for (int i = 0; i < 10; i++) {
            float k = (float(i) / 10.0 + jitter);
            col += sampleScene(base - fromFocus * blur * k, caDir, ca);
        }
        col /= 10.0;
    } else if (ca > 0.0002) {
        col = sampleScene(base, caDir, ca);
    } else {
        col = texture(DiffuseSampler0, clamp(base, 0.0, 1.0)).rgb;
    }

    // HDR glow: the sharp emissive layer plus its blurred bloom.
    if (GlowStrength > 0.0) {
        vec3 glow = texture(GlowSampler, clamp(base, 0.0, 1.0)).rgb;
        vec3 bloom = texture(GlowBloomSampler, clamp(base, 0.0, 1.0)).rgb;
        col += (glow * 0.75 + bloom * 0.85) * GlowStrength;
    }

    col += rim;

    if (Streaks > 0.001) {
        vec2 origin = Focus + vec2(Bank * 0.06, 0.0);
        float s = windStreaks(uv, origin) * Streaks;
        col = mix(col, WindTint, clamp(s * (0.32 + 0.18 * Boost), 0.0, 0.7));
    }

    // Speed, g-load and dive close the view in: desaturate and darken the periphery.
    float tunnel = smoothstep(0.3, 1.05, edgeLen) * clamp(Speed * 0.35 + Boost * 0.3 + Dive * 0.5 + Turn * 0.35, 0.0, 1.0);
    float lum = dot(col, vec3(0.2126, 0.7152, 0.0722));
    col = mix(col, vec3(lum) * vec3(0.9, 0.96, 1.06), tunnel * 0.55);
    col *= 1.0 - tunnel * 0.5;

    // Boost grade: a touch of contrast and a cold shift in the shadows.
    if (Boost > 0.001) {
        vec3 graded = (col - 0.5) * 1.08 + 0.5;
        graded = mix(graded, graded * vec3(0.92, 0.98, 1.08), smoothstep(0.6, 0.0, lum));
        col = mix(col, max(graded, 0.0), Boost * 0.6);
    }

    if (Flash > 0.001) {
        col = col * (1.0 + Flash * 0.45) + vec3(0.85, 0.92, 1.0) * Flash * 0.05;
    }

    fragColor = vec4(col, texture(DiffuseSampler0, uv).a);
}

#include axthers_heros:hero_space

// The last stage of the powers pipeline: bloom, god rays and a lens streak from a blast's light, the exposure flash,
// the tonemap that keeps fire's hue while it burns white, the whiteout, and the anime impact frames.

uniform sampler2D DiffuseSampler0;   // the HDR picture from power_post
uniform sampler2D BloomSampler;      // its bright parts, blurred wide
uniform sampler2D RaySampler;        // its bright parts, a little blurred, for the rays
uniform sampler2D SceneDepth;        // the world's depth, for the ink

uniform vec4 Whiteout;    // rgb, amount
uniform float Exposure;   // a blast's flash: 0 none, 1 blinding
uniform float ScreenHeight;
uniform float PowerTime;
uniform vec4 ImpactPos;   // xyz: where the hit landed, relative to the camera; w: strength (0: none)
uniform vec4 ImpactData;  // x: seconds since the hit (real time, so a hit-stop does not hold it)
uniform vec3 ImpactTint;
uniform vec4 BlastLight;  // xyz: a blast's fireball relative to the camera, w: its light (0: none)
uniform vec4 BlastTint;   // rgb: its colour, w: reach

in vec2 texCoord;
out vec4 fragColor;

const float TAU = 6.2831853;

float hash2(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float luminance(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

float aspect() { return heroAspect(); }

bool project(vec3 c, out vec2 cs) {
    vec4 cv = heroToView(c);
    cs = heroViewToScreen(cv);
    return -cv.z > 0.05;
}

float distAt(vec2 p) {
    float dd = texture(SceneDepth, clamp(p, 0.0, 1.0)).r;
    return dd >= 0.99999 ? 1e4 : length(heroLocal(p, dd));
}

// Ink for an impact frame: silhouettes (depth edges and dark areas) as solid black.
float inkAt(vec2 p, vec3 c) {
    vec2 px = vec2(1.0 / (max(ScreenHeight, 1.0) * aspect()), 1.0 / max(ScreenHeight, 1.0)) * 2.0;
    float d0 = distAt(p);
    float dx = abs(distAt(p + vec2(px.x, 0.0)) - d0) + abs(distAt(p - vec2(px.x, 0.0)) - d0);
    float dy = abs(distAt(p + vec2(0.0, px.y)) - d0) + abs(distAt(p - vec2(0.0, px.y)) - d0);
    float edge = smoothstep(0.05, 0.14, (dx + dy) / max(min(d0, 1e3), 0.5));
    float dark = 1.0 - smoothstep(0.30, 0.42, luminance(c));
    return max(edge, dark);
}

// Manga focus lines radiating from the hit (0..1 coverage), redrawn every frame of animation.
float focusLines(vec2 uv, vec2 ic, float t, float inner) {
    vec2 rel = (uv - ic) * vec2(aspect(), 1.0);
    float r = length(rel);
    float ang = atan(rel.y, rel.x);
    float lane = (ang / TAU + 0.5) * 150.0;
    float cell = floor(lane);
    float frame = floor(t * 24.0);
    float seed = hash2(vec2(cell, frame));
    if (seed < 0.42) return 0.0;
    float w = 0.12 + 0.45 * hash2(vec2(cell * 1.7, frame + 3.0));
    float across = abs(fract(lane) - 0.5) * 2.0;
    float start = inner + 0.35 * hash2(vec2(cell, frame * 1.3 + 7.0));
    float taper = smoothstep(start, start + 0.3, r);
    return (1.0 - smoothstep(w * taper, w * taper + 0.08, across)) * step(start, r);
}

// Bright light keeps its hue and burns toward white the brighter it is; the world under white is left as it was.
vec3 tonemap(vec3 c) {
    float peak = max(c.r, max(c.g, c.b));
    if (peak <= 1.0) return c;
    vec3 hue = c / peak;
    // up to twice white the colour holds (fire stays orange); past that it burns toward white
    float burn = 1.0 - exp(-max(peak - 2.0, 0.0) * 0.35);
    return mix(hue, vec3(1.0), burn * 0.8);
}

void main() {
    vec2 uv = texCoord;
    vec2 asp = vec2(aspect(), 1.0);

    // ---------------------------------------------------------------- the picture, punched toward a hit
    float impactK = ImpactPos.w * (1.0 - smoothstep(0.15, 0.7, ImpactData.x));
    vec2 ic = vec2(0.5);
    if (ImpactPos.w > 0.001) {
        vec2 cs;
        if (project(ImpactPos.xyz, cs)) ic = clamp(cs, vec2(-0.3), vec2(1.3));
    }
    vec3 col;
    float split = impactK * 0.014 + Exposure * 0.006;
    if (impactK > 0.01 || Exposure > 0.02) {
        // a zoom toward the hit, its colours split along the blur
        vec2 dir = uv - ic;
        float zoom = impactK * 0.09;
        vec3 acc = vec3(0.0);
        for (int k = 0; k < 8; k++) {
            float f = float(k) / 8.0;
            vec2 s0 = ic + dir * (1.0 - zoom * f);
            acc.r += texture(DiffuseSampler0, clamp(s0 + dir * split, 0.0, 1.0)).r;
            acc.g += texture(DiffuseSampler0, clamp(s0, 0.0, 1.0)).g;
            acc.b += texture(DiffuseSampler0, clamp(s0 - dir * split, 0.0, 1.0)).b;
        }
        col = acc / 8.0;
    } else {
        col = texture(DiffuseSampler0, uv).rgb;
    }

    // ---------------------------------------------------------------- bloom
    vec3 bloom = texture(BloomSampler, uv).rgb;
    vec3 haze = texture(RaySampler, uv).rgb;
    col += bloom * 0.55 + haze * 0.1;

    // ---------------------------------------------------------------- god rays and a lens streak from the blast
    if (BlastLight.w > 0.001) {
        vec2 ls;
        if (project(BlastLight.xyz, ls)) {
            float strength = clamp(BlastLight.w / 18.0, 0.0, 1.6);
            vec2 delta = (ls - uv) / 40.0;
            vec2 s = uv + delta * hash2(uv * 911.0 + fract(PowerTime));
            float w = 1.0;
            vec3 sum = vec3(0.0);
            for (int i = 0; i < 40; i++) {
                s += delta;
                sum += texture(RaySampler, clamp(s, 0.0, 1.0)).rgb * w;
                w *= 0.962;
            }
            col += sum / 40.0 * strength * 0.8;
            if (ls.x > -0.1 && ls.x < 1.1 && ls.y > -0.1 && ls.y < 1.1) {
                float vis = min(luminance(texture(RaySampler, clamp(ls, 0.0, 1.0)).rgb), 8.0);
                vec2 rel = (uv - ls) * asp;
                float streak = exp(-abs(rel.y) * 110.0) * exp(-abs(rel.x) * 1.6);
                float glare = exp(-length(rel) * 5.0);
                col += mix(BlastTint.rgb, vec3(1.0), 0.35) * (streak * 0.5 + glare * 0.15) * vis * strength;
            }
        }
    }

    // ---------------------------------------------------------------- the flash, the tonemap and the whiteout
    if (Exposure > 0.001) col = col * (1.0 + Exposure * 5.0) + mix(BlastTint.rgb, vec3(1.0), 0.6) * Exposure * 0.6;
    col = tonemap(col);
    if (Whiteout.w > 0.001) col = mix(col, Whiteout.rgb, clamp(Whiteout.w, 0.0, 1.0));

    // ---------------------------------------------------------------- the impact frame
    if (ImpactPos.w > 0.001) {
        float t = ImpactData.x;
        float k = ImpactPos.w;
        bool huge = k > 1.05;
        float frameLen = huge ? 0.05 : 0.048;
        float frames = huge ? 8.0 : 5.0;
        if (k > 0.45 && t < frameLen * frames) {
            // frames of flat ink, flipping: white paper, black paper, the power's colour, ... (a nuke gets eight,
            // one of them the picture's own negative)
            int phase = int(floor(t / frameLen));
            float ink = inkAt(uv, col);
            float lines = focusLines(uv, ic, t, 0.12);
            vec3 paper = vec3(1.0), inkCol = vec3(0.0);
            if (phase == 1 || phase == 7) { paper = vec3(0.0); inkCol = vec3(1.0); }
            else if (phase == 2 || phase == 6) { paper = ImpactTint; inkCol = vec3(0.02, 0.0, 0.02); }
            else if (phase == 3 && huge) { paper = vec3(1.0) - col; inkCol = vec3(0.0); }
            else if (phase == 5 || (phase >= 4 && !huge)) { paper = vec3(0.0); inkCol = ImpactTint; }
            float burst = 1.0 - smoothstep(0.04, 0.2 + 0.12 * min(k, 1.4), length((uv - ic) * asp));
            col = mix(paper, inkCol, max(ink, lines) * (1.0 - burst));
            if (huge && phase < 3) col = mix(col, vec3(1.0), burst);
        } else {
            // (Veil reprints the shader and drops the brackets round a ternary, so it gets its own line)
            float linger = huge ? 1.1 : 0.75;
            float fade = (1.0 - smoothstep(0.2, linger, t)) * min(k, 1.0);
            float lines = focusLines(uv, ic, t, 0.25) * fade;
            col = mix(col, vec3(0.0), lines * 0.6) + ImpactTint * lines * 0.12;
        }
    }

    if (any(isnan(col)) || any(isinf(col))) col = vec3(0.0);
    fragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}

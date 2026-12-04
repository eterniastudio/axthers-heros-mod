#include veil:space_helper

// Every power's set piece, drawn analytically over the scene and tested against its depth: magic circles, black
// holes (lensing the world behind them), suns, molten boulders, light pillars, a raymarched tornado, the stasis
// bubble, a geodesic cage, a horizon blade, and the domain grades that recolour the whole world.

uniform sampler2D DiffuseSampler0;
uniform sampler2D DiffuseDepthSampler;

// Up to eight objects. P: xyz centre relative to the camera, w size. D: x kind, y intensity, z/w per kind.
// C: rgb colour, w per kind.
uniform vec4 P0; uniform vec4 D0; uniform vec4 C0;
uniform vec4 P1; uniform vec4 D1; uniform vec4 C1;
uniform vec4 P2; uniform vec4 D2; uniform vec4 C2;
uniform vec4 P3; uniform vec4 D3; uniform vec4 C3;
uniform vec4 P4; uniform vec4 D4; uniform vec4 C4;
uniform vec4 P5; uniform vec4 D5; uniform vec4 C5;
uniform vec4 P6; uniform vec4 D6; uniform vec4 C6;
uniform vec4 P7; uniform vec4 D7; uniform vec4 C7;
uniform int ObjCount;

uniform vec4 Domain;      // x mode (1 rift, 2 crimson, 4 gold, 5 heat, 6 frost), y amount
uniform vec4 Whiteout;    // rgb, amount
uniform vec4 ScreenRune;  // x amount, y slash progress, z split, w slash angle
uniform float PowerTime;  // seconds
uniform float Shimmer;    // heat haze
uniform float ScreenHeight;
uniform vec4 ImpactPos;   // xyz: where the hit landed, relative to the camera; w: strength (0: none)
uniform vec4 ImpactData;  // x: seconds since the hit (real time, so a hit-stop does not hold it)
uniform vec3 ImpactTint;

in vec2 texCoord;
out vec4 fragColor;

const float TAU = 6.2831853;
const float PI = 3.1415927;
const int SIGIL = 1, HOLE = 2, SUN = 3, BOULDER = 4, PILLAR = 5, TORNADO = 6, SHELL = 7, BLADE = 8, BUBBLE = 9, CAGE = 10;

float aspect() { return VeilCamera.ProjMat[1][1] / VeilCamera.ProjMat[0][0]; }

float hash3(vec3 p) {
    p = fract(p * 0.3183099 + 0.1);
    p *= 17.0;
    return fract(p.x * p.y * p.z * (p.x + p.y + p.z));
}

float hash2(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453); }

float noise3(vec3 x) {
    vec3 i = floor(x);
    vec3 f = fract(x);
    f = f * f * (3.0 - 2.0 * f);
    return mix(mix(mix(hash3(i), hash3(i + vec3(1, 0, 0)), f.x), mix(hash3(i + vec3(0, 1, 0)), hash3(i + vec3(1, 1, 0)), f.x), f.y),
               mix(mix(hash3(i + vec3(0, 0, 1)), hash3(i + vec3(1, 0, 1)), f.x), mix(hash3(i + vec3(0, 1, 1)), hash3(i + vec3(1, 1, 1)), f.x), f.y), f.z);
}

float fbm(vec3 p) {
    float a = 0.5, s = 0.0;
    for (int i = 0; i < 4; i++) {
        s += a * noise3(p);
        p = p * 2.03 + vec3(1.7, 9.2, 3.1);
        a *= 0.5;
    }
    return s;
}

float luminance(vec3 c) { return dot(c, vec3(0.2126, 0.7152, 0.0722)); }

float sq(float x) { return x * x; }

void getObj(int i, out vec4 p, out vec4 d, out vec4 c) {
    if (i == 0) { p = P0; d = D0; c = C0; }
    else if (i == 1) { p = P1; d = D1; c = C1; }
    else if (i == 2) { p = P2; d = D2; c = C2; }
    else if (i == 3) { p = P3; d = D3; c = C3; }
    else if (i == 4) { p = P4; d = D4; c = C4; }
    else if (i == 5) { p = P5; d = D5; c = C5; }
    else if (i == 6) { p = P6; d = D6; c = C6; }
    else { p = P7; d = D7; c = C7; }
}

// Screen position of a camera-relative point; false when behind the camera. depthV: distance along the view.
bool project(vec3 c, out vec2 cs, out float depthV) {
    vec4 cv = VeilCamera.ViewMat * vec4(c, 1.0);
    depthV = -cv.z;
    cs = viewToScreenSpace(cv).xy;
    return depthV > 0.05;
}

float screenRadius(float r, float depthV) { return r / depthV * VeilCamera.ProjMat[1][1] * 0.5; }

vec2 sphereHit(vec3 rd, vec3 c, float r) {
    float b = dot(c, rd);
    float h = b * b - (dot(c, c) - r * r);
    if (h < 0.0) return vec2(-1.0);
    h = sqrt(h);
    return vec2(b - h, b + h);
}

mat2 rot2(float a) { float s = sin(a), k = cos(a); return mat2(k, -s, s, k); }

float lineAA(float x, float w, float aa) { return 1.0 - smoothstep(w, w + aa, abs(x)); }

float segment(vec2 p, vec2 a, vec2 b) {
    vec2 pa = p - a, ba = b - a;
    float h = clamp(dot(pa, ba) / dot(ba, ba), 0.0, 1.0);
    return length(pa - ba * h);
}

// The geodesic net's light where the ray meets the sphere at distance t (0 when it does not show there).
float cageAt(vec3 rd, float t, vec4 p, float width, float pixAng, float sceneDist, float time) {
    if (t <= 0.0 || t > sceneDist) return 0.0;
    vec3 n = normalize(rd * t - p.xyz);
    float k = cos(time * 0.25), s = sin(time * 0.25);
    n = vec3(k * n.x - s * n.z, n.y, s * n.x + k * n.z);
    float aa = clamp(t * pixAng / p.w * 1.5, 0.0005, 0.05);
    float m = 0.0;
    m = max(m, 1.0 - smoothstep(width, width + aa, abs(dot(n, vec3(0.0, 0.5257311, 0.8506508)))));
    m = max(m, 1.0 - smoothstep(width, width + aa, abs(dot(n, vec3(0.0, -0.5257311, 0.8506508)))));
    m = max(m, 1.0 - smoothstep(width, width + aa, abs(dot(n, vec3(0.5257311, 0.8506508, 0.0)))));
    m = max(m, 1.0 - smoothstep(width, width + aa, abs(dot(n, vec3(-0.5257311, 0.8506508, 0.0)))));
    m = max(m, 1.0 - smoothstep(width, width + aa, abs(dot(n, vec3(0.8506508, 0.0, 0.5257311)))));
    m = max(m, 1.0 - smoothstep(width, width + aa, abs(dot(n, vec3(-0.8506508, 0.0, 0.5257311)))));
    return m;
}

// The blade's band where the ray meets the cylinder it sweeps, at distance t.
float bladeBandAt(vec3 rd, float t, vec4 p, float thick, float sceneDist) {
    if (t <= 0.0 || t > sceneDist + 0.3) return 0.0;
    float y = (rd.y * t - p.y) / (thick * 0.9);
    return exp(-y * y);
}

// The bubble's rim and grid where the ray meets it at distance t.
float bubbleAt(vec3 rd, float t, vec4 p, float sceneDist, float time) {
    if (t <= 0.0 || t > sceneDist) return 0.0;
    vec3 n = normalize(rd * t - p.xyz);
    float fres = pow(max(1.0 - abs(dot(n, rd)), 0.0), 3.0);
    float lat = acos(clamp(n.y, -1.0, 1.0));
    float lon = atan(n.z, n.x) + time * 0.15;
    float la = abs(fract(lat / 3.1415927 * 14.0 + 0.5) - 0.5);
    float lo = abs(fract(lon / 6.2831853 * 28.0 + 0.5) - 0.5);
    float grid = max(1.0 - smoothstep(0.02, 0.04, la), 1.0 - smoothstep(0.02, 0.04, lo));
    return fres * 0.9 + grid * 0.18 * (0.4 + fres);
}

float distAt(vec2 p) {
    float dd = texture(DiffuseDepthSampler, clamp(p, 0.0, 1.0)).r;
    return dd >= 0.99999 ? 1e4 : length(screenToLocalSpace(p, dd).xyz);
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

float sdHexagram(vec2 p, float r) {
    const vec4 k = vec4(-0.5, 0.8660254038, 0.5773502692, 1.7320508076);
    p = abs(p);
    p -= 2.0 * min(dot(k.xy, p), 0.0) * k.xy;
    p -= 2.0 * min(dot(k.yx, p), 0.0) * k.yx;
    p -= vec2(clamp(p.x, r * k.z, r * k.w), r);
    return length(p) * sign(p.y);
}

// A rune: three or four strokes between points of a 3x3 grid, chosen from the cell's seed. g is 0..1 in the cell.
float glyph(float seed, vec2 g, float aa) {
    float d = 1e3;
    for (int s = 0; s < 4; s++) {
        float h1 = hash2(vec2(seed, float(s) * 7.13));
        float h2 = hash2(vec2(seed * 1.7, float(s) * 3.71 + 1.0));
        if (s == 3 && h1 < 0.5) break;
        vec2 a = vec2(floor(h1 * 3.0), floor(fract(h1 * 9.7) * 3.0)) * 0.36 + 0.14;
        vec2 b = vec2(floor(h2 * 3.0), floor(fract(h2 * 9.7) * 3.0)) * 0.36 + 0.14;
        if (distance(a, b) < 0.1) b = vec2(1.0) - a;
        d = min(d, segment(g, a, b));
    }
    return lineAA(d, 0.055, aa * 1.5);
}

// The magic circle in its own unit space (rr 1 at the outer ring). style 0 arcane, 1 clock, 2 rune ring only.
float sigilPattern(vec2 q, float style, float aa, float t) {
    float rr = length(q);
    if (rr > 1.15) return 0.0;
    float theta = atan(q.y, q.x);
    float v = 0.0;
    v += lineAA(rr - 1.0, 0.012, aa);
    v += lineAA(rr - 0.965, 0.005, aa) * 0.8;
    v += lineAA(rr - 0.74, 0.008, aa);
    v += lineAA(rr - 0.70, 0.004, aa) * 0.7;
    // the rune band
    if (rr > 0.745 && rr < 0.96) {
        float n = 30.0;
        float cell = floor((theta / TAU + 0.5) * n);
        float u = fract((theta / TAU + 0.5) * n);
        float w = (rr - 0.765) / 0.18;
        if (w > 0.0 && w < 1.0 && u > 0.12 && u < 0.88) v += glyph(cell + floor(style * 31.0), vec2((u - 0.12) / 0.76, w), aa * 6.0) * 0.95;
    }
    if (style < 0.5) {
        v += lineAA(sdHexagram(q, 0.36), 0.008, aa);
        v += lineAA(rr - 0.36, 0.006, aa) * 0.8;
        v += lineAA(rr - 0.12, 0.01, aa);
        float spokes = abs(fract(theta / TAU * 12.0 + 0.5) - 0.5) * rr * TAU / 12.0;
        if (rr > 0.42 && rr < 0.70) v += lineAA(spokes, 0.004, aa) * 0.7;
        // small orbiting circles
        for (int k = 0; k < 6; k++) {
            float a = float(k) * TAU / 6.0 + t * 0.4;
            v += lineAA(length(q - vec2(cos(a), sin(a)) * 0.55) - 0.07, 0.005, aa) * 0.8;
        }
    } else if (style < 1.5) {
        // a clock face: sixty ticks, numerals' notches and two hands
        float tick = abs(fract(theta / TAU * 60.0 + 0.5) - 0.5) * rr * TAU / 60.0;
        float major = step(0.5, 1.0 - abs(fract(theta / TAU * 12.0 + 0.5) - 0.5) * 12.0 * 2.0);
        if (rr > 0.86 && rr < 0.955) v += lineAA(tick, 0.004 + major * 0.004, aa) * (0.6 + 0.4 * major);
        v += lineAA(rr - 0.5, 0.006, aa);
        v += lineAA(rr - 0.1, 0.012, aa);
        for (int h = 0; h < 2; h++) {
            float a = (h == 0 ? -t * 0.35 : -t * 2.4) + PI * 0.5;
            float len = h == 0 ? 0.45 : 0.66;
            v += lineAA(segment(q, vec2(0.0), vec2(cos(a), sin(a)) * len), 0.01 - float(h) * 0.003, aa) * 1.2;
        }
        // inner small dial
        v += lineAA(length(q - vec2(0.0, -0.28)) - 0.11, 0.004, aa) * 0.8;
    }
    // a soft fill so the circle reads as a disc of light
    v += 0.10 * smoothstep(1.0, 0.2, rr);
    return v;
}

void main() {
    vec2 uv = texCoord;
    float depth = texture(DiffuseDepthSampler, uv).r;
    bool sky = depth >= 0.99999;
    vec3 local = screenToLocalSpace(uv, depth).xyz;
    float sceneDist = sky ? 1e6 : length(local);
    vec3 rd = normalize(screenToLocalSpace(uv, 0.5).xyz);
    float pixAng = 2.0 / (VeilCamera.ProjMat[1][1] * max(ScreenHeight, 1.0));
    vec2 asp = vec2(aspect(), 1.0);

    // ---------------------------------------------------------------- pass A: where to read the scene from
    vec2 suv = uv;
    for (int i = 0; i < 8; i++) {
        if (i >= ObjCount) break;
        vec4 p, d, c;
        getObj(i, p, d, c);
        int kind = int(d.x + 0.5);
        float amt = d.y;
        if (amt <= 0.001) continue;
        if (kind == HOLE) {
            vec2 cs; float dv;
            if (!project(p.xyz, cs, dv)) continue;
            if (!sky && sceneDist < dv - p.w * 2.0) continue;
            float rs = screenRadius(p.w, dv);
            vec2 dd = (suv - cs) * asp;
            float dist = length(dd);
            if (dist > rs * 14.0) continue;
            float einstein = rs * (1.4 + d.w);
            float bend = einstein * einstein / max(dist, rs * 0.25) * amt * d.z;
            float swirl = c.w * amt * exp(-dist / (rs * 5.0)) * (1.0 + 0.4 * sin(PowerTime * 0.7));
            vec2 dir = dist > 1e-5 ? dd / dist : vec2(0.0);
            vec2 moved = rot2(swirl) * (dir * max(dist - bend, -dist * 0.95));
            suv = cs + moved / asp;
        } else if (kind == SHELL) {
            vec2 cs; float dv;
            float camDist = length(p.xyz);
            float thick = max(d.z, 0.05);
            if (camDist < p.w) {
                float crossing = exp(-sq((p.w - camDist) / (thick * 3.0)));
                suv += (uv - 0.5) * crossing * amt * 0.03;
                continue;
            }
            float tc = dot(p.xyz, rd);
            if (tc <= 0.0 || !project(p.xyz, cs, dv)) continue;
            float pr = length(p.xyz - rd * tc);
            float x = (pr - p.w) / thick;
            float ring = exp(-x * x) * amt;
            vec2 away = (uv - cs) * asp;
            float len = length(away);
            vec2 dir = len > 1e-4 ? (away / len) / asp : vec2(0.0);
            suv += dir * (-x * ring) * 0.04 * clamp(p.w / tc, 0.12, 1.2);
        } else if (kind == BLADE) {
            if (abs(rd.y) < 1e-4) continue;
            float t = p.y / rd.y;
            if (t <= 0.0 || t > sceneDist + 0.5) continue;
            vec3 hp = rd * t;
            float rr = length(hp.xz - p.xz);
            float x = (rr - p.w) / max(d.z, 0.05);
            suv += vec2(0.0, 1.0) * exp(-x * x) * amt * 0.006 * sign(x);
        }
    }
    if (Shimmer > 0.001 && !sky) {
        float n = noise3(vec3(uv * vec2(38.0, 22.0), PowerTime * 3.0)) - 0.5;
        float m = noise3(vec3(uv * vec2(24.0, 41.0), PowerTime * 2.4 + 5.0)) - 0.5;
        suv += vec2(n, m) * 0.006 * Shimmer;
    }
    // a slash that has cut the screen leaves the two halves offset along the cut
    if (ScreenRune.x > 0.001 && ScreenRune.y >= 0.999 && ScreenRune.z > 0.0) {
        vec2 dir = vec2(cos(ScreenRune.w), sin(ScreenRune.w));
        vec2 rel = (uv - 0.5) * asp;
        float side = sign(dir.x * rel.y - dir.y * rel.x);
        suv += dir / asp * side * ScreenRune.z * 0.012;
    }

    vec3 col;
    float impactK = ImpactPos.w * (1.0 - smoothstep(0.15, 0.7, ImpactData.x));
    vec2 ic = vec2(0.5);
    if (ImpactPos.w > 0.001) {
        vec2 cs; float dv;
        if (project(ImpactPos.xyz, cs, dv)) ic = clamp(cs, vec2(-0.3), vec2(1.3));
    }
    if (impactK > 0.01) {
        // a punch of zoom toward the hit, its colours split along the blur
        vec2 dir = suv - ic;
        float zoom = impactK * 0.09;
        vec3 acc = vec3(0.0);
        for (int k = 0; k < 8; k++) {
            float f = float(k) / 8.0;
            vec2 s0 = ic + dir * (1.0 - zoom * f);
            acc.r += texture(DiffuseSampler0, clamp(s0 + dir * impactK * 0.014, 0.0, 1.0)).r;
            acc.g += texture(DiffuseSampler0, clamp(s0, 0.0, 1.0)).g;
            acc.b += texture(DiffuseSampler0, clamp(s0 - dir * impactK * 0.014, 0.0, 1.0)).b;
        }
        col = acc / 8.0;
    } else {
        col = texture(DiffuseSampler0, clamp(suv, 0.0, 1.0)).rgb;
    }
    float lum = luminance(col);

    // ---------------------------------------------------------------- domains: the world recoloured
    int mode = int(Domain.x + 0.5);
    float dom = Domain.y;
    if (mode > 0 && dom > 0.001) {
        vec3 graded = col;
        if (mode == 1) {
            // two tones, red and black, with red edges: everything inside the rift
            float l1 = luminance(texture(DiffuseSampler0, suv + vec2(1.5, 0.0) / vec2(ScreenHeight * aspect(), ScreenHeight)).rgb);
            float l2 = luminance(texture(DiffuseSampler0, suv + vec2(0.0, 1.5) / vec2(ScreenHeight * aspect(), ScreenHeight)).rgb);
            float edge = smoothstep(0.04, 0.12, abs(l1 - lum) + abs(l2 - lum));
            float band = smoothstep(0.30, 0.46, lum + 0.08 * sin(PowerTime * 3.0));
            graded = mix(vec3(0.025, 0.0, 0.008), vec3(0.92, 0.04, 0.08), band);
            graded = mix(graded, vec3(1.0, 0.18, 0.2), edge * 0.85);
            if (sky) {
                float n = fbm(rd * 3.2 + vec3(PowerTime * 0.05, 0.0, PowerTime * 0.03));
                graded = mix(vec3(0.03, 0.0, 0.005), vec3(0.75, 0.03, 0.07), smoothstep(0.48, 0.72, n));
            }
        } else if (mode == 2) {
            // a crimson world under a black sun
            graded = vec3(lum * 1.35, lum * 0.22, lum * 0.36) + vec3(0.22, 0.0, 0.05);
            if (sky) {
                float n = fbm(vec3(rd.xz * 2.0 / max(rd.y + 0.25, 0.08), PowerTime * 0.08));
                graded = mix(vec3(0.55, 0.05, 0.16), vec3(0.85, 0.22, 0.35), n);
            }
        } else if (mode == 4) {
            graded = vec3(lum) * vec3(1.3, 1.02, 0.62) + vec3(0.07, 0.045, 0.0);
        } else if (mode == 5) {
            graded = col * vec3(1.25, 0.95, 0.68) + vec3(0.14, 0.05, 0.0);
        } else if (mode == 6) {
            graded = vec3(lum) * vec3(0.78, 0.96, 1.22) + vec3(0.02, 0.05, 0.09);
        }
        col = mix(col, graded, clamp(dom, 0.0, 1.0));
        float edgeLen = length((uv - 0.5) * asp);
        col *= 1.0 - smoothstep(0.45, 1.1, edgeLen) * 0.45 * dom;
    }

    // ---------------------------------------------------------------- pass B: the objects
    for (int i = 0; i < 8; i++) {
        if (i >= ObjCount) break;
        vec4 p, d, c;
        getObj(i, p, d, c);
        int kind = int(d.x + 0.5);
        float amt = d.y;
        if (amt <= 0.001) continue;
        vec3 tint = c.rgb;

        if (kind == SIGIL) {
            if (abs(rd.y) < 1e-4) continue;
            float t = p.y / rd.y;
            if (t <= 0.0 || t > 600.0 || t > sceneDist + 0.15) continue;
            vec2 q = rot2(d.z) * ((rd * t).xz - p.xz) / p.w;
            float aa = t * pixAng / (p.w * max(abs(rd.y), 0.06)) * 1.5;
            float v = sigilPattern(q, d.w, clamp(aa, 0.0005, 0.08), PowerTime);
            float halo = exp(-abs(length(q) - 1.0) * 14.0) * 0.3;
            col += tint * ((1.0 - exp(-v * 1.8)) * 1.2 + halo) * amt;
        } else if (kind == HOLE) {
            vec2 cs; float dv;
            if (!project(p.xyz, cs, dv)) continue;
            bool hidden = !sky && sceneDist < dv - p.w;
            float rs = screenRadius(p.w, dv);
            vec2 dd = (uv - cs) * asp;
            float dist = length(dd);
            vec2 hit = sphereHit(rd, p.xyz, p.w);
            // the disc of a singularity, tilted through the centre
            if (d.w > 0.5 && dist < rs * 6.0) {
                float tilt = c.w;
                vec3 n = normalize(vec3(sin(tilt), cos(tilt), 0.3));
                float den = dot(rd, n);
                if (abs(den) > 1e-4) {
                    float t = dot(p.xyz, n) / den;
                    vec3 hp = rd * t - p.xyz;
                    float rr = length(hp) / p.w;
                    bool front = hit.x < 0.0 || t < hit.x;
                    if (t > 0.0 && t < sceneDist && rr > 1.25 && rr < 4.4 && front) {
                        vec3 ax = normalize(cross(n, vec3(0.0, 0.0, 1.0)));
                        float ang = atan(dot(hp, cross(n, ax)), dot(hp, ax));
                        float band = noise3(vec3(rr * 2.6, ang * 3.0 - PowerTime * 5.0 / rr, 1.0));
                        float fall = pow(max(1.0 - (rr - 1.25) / 3.15, 0.0), 1.6);
                        vec3 disc = mix(tint, vec3(1.0, 0.92, 1.0), smoothstep(2.0, 1.25, rr));
                        col += disc * (0.5 + band) * fall * 2.4 * amt;
                    }
                }
            }
            if (!hidden) {
                // the photon ring, a thin white-hot edge, and the long flare of an eclipse
                float ring = exp(-sq((dist - rs * 1.05) / (rs * 0.07)));
                float core = exp(-sq((dist - rs * 1.015) / (rs * 0.022)));
                float flare = exp(-abs(dd.y) / (rs * 0.05)) * exp(-abs(dd.x) / (rs * 3.2)) * step(rs, dist);
                float glow = exp(-max(dist - rs, 0.0) / (rs * 0.45));
                col += tint * (ring * 2.2 + glow * 0.5 + flare * 1.6 * (1.0 - d.w)) * amt + vec3(1.0) * core * 1.6 * amt;
            }
            if (hit.x > 0.0 && hit.x < sceneDist) {
                vec3 nrm = normalize(rd * hit.x - p.xyz);
                float rim = pow(1.0 - max(dot(nrm, -rd), 0.0), 5.0);
                col = mix(col, tint * rim * 0.4, clamp(amt * 1.2, 0.0, 1.0));
            }
        } else if (kind == SUN) {
            vec2 cs; float dv;
            if (!project(p.xyz, cs, dv)) continue;
            float rs = screenRadius(p.w, dv);
            vec2 dd = (uv - cs) * asp;
            float dist = length(dd);
            if (dist > rs * (4.0 + d.w * 4.0)) continue;
            bool hidden = !sky && sceneDist < dv - p.w;
            vec2 hit = sphereHit(rd, p.xyz, p.w);
            float heat = c.w;
            if (hit.x > 0.0 && hit.x < sceneDist) {
                vec3 n = normalize(rd * hit.x - p.xyz);
                vec3 q = n * 3.0 + vec3(0.0, PowerTime * d.z, PowerTime * d.z * 0.4);
                float g = fbm(q + fbm(q * 1.7));
                float spots = smoothstep(0.62, 0.78, fbm(n * 5.0 - vec3(PowerTime * 0.2)));
                vec3 surf = mix(tint * 0.75, vec3(1.0, 0.95, 0.72), g);
                surf = mix(surf, tint * 0.35, spots * 0.6);
                float limb = pow(max(dot(n, -rd), 0.0), 0.35);
                vec3 emit = surf * (0.85 + 0.75 * limb) * (1.0 + 0.35 * heat);
                col = mix(col, emit, clamp(amt, 0.0, 1.0));
            } else if (!hidden) {
                float ang = atan(dd.y, dd.x);
                float flares = 0.55 + 0.45 * noise3(vec3(ang * 5.0, dist / rs * 2.0 - PowerTime * 1.5, PowerTime * 0.3));
                float corona = exp(-max(dist - rs, 0.0) / (rs * (0.25 + d.w))) * flares;
                // a sun filling the sky keeps its corona close, so it does not wash the whole view out
                float near = clamp(0.12 / max(rs, 0.001), 0.2, 1.0);
                col += mix(tint, vec3(1.0, 0.9, 0.6), 0.3) * corona * 1.1 * amt * (1.0 + 0.5 * heat) * near;
            }
        } else if (kind == BOULDER) {
            vec2 hb = sphereHit(rd, p.xyz, p.w * 1.18);
            if (hb.y < 0.0) {
                continue;
            }
            float t = max(hb.x, 0.0);
            bool found = false;
            vec3 pos;
            for (int s = 0; s < 22; s++) {
                pos = rd * t - p.xyz;
                float dn = fbm(normalize(pos) * 2.4 + 3.0);
                float sd = length(pos) - p.w * (0.9 + 0.22 * dn);
                if (sd < p.w * 0.004) { found = true; break; }
                t += sd * 0.8;
                if (t > hb.y || t > sceneDist) break;
            }
            vec2 cs; float dv;
            if (found && t < sceneDist) {
                vec3 n0 = normalize(pos);
                float e = 0.04;
                vec3 tx = normalize(cross(n0, vec3(0.0, 1.0, 0.07)));
                vec3 ty = cross(n0, tx);
                float h0 = fbm(n0 * 2.4 + 3.0);
                float hx = fbm(normalize(n0 + tx * e) * 2.4 + 3.0);
                float hy = fbm(normalize(n0 + ty * e) * 2.4 + 3.0);
                vec3 nrm = normalize(n0 - (tx * (hx - h0) + ty * (hy - h0)) * 4.0);
                float lit = 0.3 + 0.7 * max(dot(nrm, normalize(vec3(0.3, 1.0, 0.2))), 0.0);
                vec3 rock = vec3(0.21, 0.17, 0.15) * lit;
                float crack = 1.0 - smoothstep(0.0, 0.045, abs(fbm(n0 * 4.2) - 0.5));
                float heat = d.z;
                float rimHeat = pow(1.0 - max(dot(nrm, -rd), 0.0), 2.0);
                vec3 surf = rock + tint * crack * (0.4 + 2.6 * heat) + tint * rimHeat * heat * 0.9;
                col = mix(col, surf, clamp(amt, 0.0, 1.0));
            } else if (d.z > 0.05 && project(p.xyz, cs, dv)) {
                float rs = screenRadius(p.w, dv);
                float dist = length((uv - cs) * asp);
                if (sky || sceneDist > dv - p.w) col += tint * exp(-max(dist - rs, 0.0) / (rs * 0.35)) * d.z * amt;
            }
        } else if (kind == PILLAR) {
            float b = rd.y;
            float dd = dot(rd, -p.xyz);
            float e = -p.y;
            float den = 1.0 - b * b;
            if (den < 1e-4) continue;
            float sc = (b * e - dd) / den;
            float tc = (e - b * dd) / den;
            if (sc <= 0.0 || sc > sceneDist + p.w) continue;
            if (tc < -p.w || tc > d.z + p.w) continue;
            vec3 a1 = rd * sc;
            vec3 a2 = p.xyz + vec3(0.0, tc, 0.0);
            float dist = length(a1 - a2);
            float r = max(p.w, sc * pixAng * 1.5);
            float ends = smoothstep(-p.w, 0.0, tc) * smoothstep(d.z + p.w, d.z - p.w * 4.0, tc);
            float pulse = 0.85 + 0.15 * sin(PowerTime * 18.0 - tc * 0.4);
            col += (vec3(1.0) * exp(-sq(dist / r)) * 2.5 + tint * exp(-dist / (r * 3.5)) * 1.3) * ends * pulse * amt;
        } else if (kind == TORNADO) {
            float height = d.z;
            float rTop = p.w * 1.7;
            vec2 o = -p.xz;
            float a = dot(rd.xz, rd.xz);
            float bq = 2.0 * dot(o, rd.xz);
            float cq = dot(o, o) - rTop * rTop;
            float disc = bq * bq - 4.0 * a * cq;
            if (disc < 0.0 || a < 1e-6) continue;
            disc = sqrt(disc);
            float t0 = max((-bq - disc) / (2.0 * a), 0.0);
            float t1 = min((-bq + disc) / (2.0 * a), sceneDist);
            if (t1 <= t0) continue;
            float trans = 1.0;
            vec3 acc = vec3(0.0);
            float stepLen = (t1 - t0) / 28.0;
            for (int s = 0; s < 28; s++) {
                float t = t0 + (float(s) + hash2(uv * 911.0 + float(s))) * stepLen;
                vec3 q = rd * t - p.xyz;
                float h = q.y / height;
                if (h < 0.0 || h > 1.0) continue;
                float radius = p.w * (0.28 + 1.4 * pow(max(h, 0.0), 1.35));
                float rho = length(q.xz);
                float ang = atan(q.z, q.x) + PowerTime * d.w * (2.2 - h) + h * 3.0;
                float n = fbm(vec3(cos(ang) * 1.6, q.y * 0.22 - PowerTime * 1.6, sin(ang) * 1.6) + h);
                float shell = exp(-sq((rho - radius * 0.82) / (radius * 0.38 + 0.25)));
                float dens = shell * (0.25 + 1.1 * n) * smoothstep(0.0, 0.05, h) * smoothstep(1.0, 0.82, h) * 1.4;
                float alpha = 1.0 - exp(-dens * stepLen * 0.55);
                vec3 dust = mix(vec3(0.32, 0.33, 0.36), vec3(0.82, 0.84, 0.88), clamp(h * 0.7 + n * 0.5, 0.0, 1.0)) * tint;
                acc += dust * alpha * trans;
                trans *= 1.0 - alpha;
                if (trans < 0.03) break;
            }
            col = mix(col, acc / max(1.0 - trans, 1e-3), (1.0 - trans) * clamp(amt, 0.0, 1.0));
        } else if (kind == SHELL) {
            float tc = dot(p.xyz, rd);
            if (tc <= 0.0 || length(p.xyz) < p.w) continue;
            float pr = length(p.xyz - rd * tc);
            float x = (pr - p.w) / max(d.z, 0.05);
            float open = sky ? 1.0 : smoothstep(tc - p.w * 1.1, tc - p.w * 0.2, sceneDist);
            col += tint * exp(-x * x) * amt * 0.35 * open;
        } else if (kind == BLADE) {
            float glow = 0.0;
            float thick = max(d.z, 0.05);
            if (abs(rd.y) > 1e-4) {
                float t = p.y / rd.y;
                if (t > 0.0 && t < sceneDist + 0.3) {
                    vec2 q = (rd * t).xz - p.xz;
                    float rr = length(q);
                    float x = (rr - p.w) / thick;
                    float theta = atan(q.y, q.x);
                    float ticks = step(0.9, 1.0 - abs(fract(theta / TAU * 96.0 + 0.5) - 0.5) * 2.0)
                            * step(p.w - thick * 9.0, rr) * step(rr, p.w - thick * 3.0);
                    float trail = exp(-abs(rr - p.w * 0.82) / thick) * 0.25 + exp(-abs(rr - p.w * 0.64) / thick) * 0.12;
                    glow += exp(-x * x) * 3.0 + exp(-abs(rr - p.w) / (thick * 7.0)) * 0.55 + ticks * 0.9 + trail;
                }
            }
            // seen edge-on, the blade is a band at its height on the cylinder it sweeps
            vec2 o = -p.xz;
            float qa = dot(rd.xz, rd.xz);
            float qb = 2.0 * dot(o, rd.xz);
            float qc = dot(o, o) - p.w * p.w;
            float qd = qb * qb - 4.0 * qa * qc;
            if (qd > 0.0 && qa > 1e-6) {
                qd = sqrt(qd);
                float passing = smoothstep(1.0, 6.0, abs(length(p.xz) - p.w));
                float near = bladeBandAt(rd, (-qb - qd) / (2.0 * qa), p, thick, sceneDist);
                float far = bladeBandAt(rd, (-qb + qd) / (2.0 * qa), p, thick, sceneDist);
                glow += (near * 1.8 + far * 0.7) * passing;
            }
            col += mix(tint, vec3(1.0), 0.35) * glow * amt;
        } else if (kind == BUBBLE) {
            vec3 rel = sky ? rd * 1e4 : local;
            bool camIn = length(p.xyz) < p.w;
            bool inside = sky ? camIn : length(rel - p.xyz) < p.w;
            if (inside) {
                float l = luminance(col);
                vec3 frozen = vec3(min(l, 0.8)) * vec3(0.78, 0.72, 1.12) + vec3(0.03, 0.0, 0.07);
                frozen += (hash2(uv * 1300.0 + floor(PowerTime * 24.0)) - 0.5) * 0.05;
                frozen *= 0.92 + 0.08 * sin(uv.y * ScreenHeight * 1.6);
                col = mix(col, frozen, 0.8 * amt);
            }
            vec2 hit = sphereHit(rd, p.xyz, p.w);
            float rim = bubbleAt(rd, hit.x, p, sceneDist, PowerTime) + bubbleAt(rd, hit.y, p, sceneDist, PowerTime) * 0.5;
            col += tint * rim * amt;
        } else if (kind == CAGE) {
            vec2 hit = sphereHit(rd, p.xyz, p.w);
            float width = clamp(d.z, 0.002, 0.05);
            float front = cageAt(rd, hit.x, p, width, pixAng, sceneDist, PowerTime);
            float back = cageAt(rd, hit.y, p, width, pixAng, sceneDist, PowerTime);
            col += tint * (front + back * 0.45) * 1.8 * amt;
        }
    }

    // ---------------------------------------------------------------- the rift's screen-filling circle and its cut
    if (ScreenRune.x > 0.001) {
        vec2 q = (uv - 0.5) * asp / 0.4;
        q = rot2(ScreenRune.z * 0.0 + PowerTime * 0.15) * q;
        float v = sigilPattern(q, 0.0, 2.5 / (ScreenHeight * 0.4), PowerTime);
        col += vec3(1.0, 0.08, 0.1) * (1.0 - exp(-v * 1.8)) * 1.4 * ScreenRune.x;
        if (ScreenRune.y > 0.0) {
            vec2 dir = vec2(cos(ScreenRune.w), sin(ScreenRune.w));
            vec2 rel = (uv - 0.5) * asp;
            vec2 a = -dir * 1.2;
            vec2 b = a + dir * 2.4 * clamp(ScreenRune.y, 0.0, 1.0);
            float dl = segment(rel, a, b);
            col += vec3(1.0, 0.85, 0.85) * exp(-dl * dl / 0.000018) * 2.0 * ScreenRune.x + vec3(1.0, 0.1, 0.12) * exp(-dl / 0.012) * 0.8 * ScreenRune.x;
        }
    }

    // bright light keeps its hue, only whitening a little past full
    float peak = max(col.r, max(col.g, col.b));
    if (peak > 1.0) col = mix(col / peak, vec3(1.0), clamp((peak - 1.0) * 0.2, 0.0, 0.5));

    if (Whiteout.w > 0.001) col = mix(col, Whiteout.rgb, clamp(Whiteout.w, 0.0, 1.0));

    // ---------------------------------------------------------------- the impact frame
    if (ImpactPos.w > 0.001) {
        float t = ImpactData.x;
        float k = ImpactPos.w;
        if (k > 0.45 && t < 0.24) {
            // a few frames of flat ink, flipping: white paper, black paper, the power's colour, white again, black
            int phase = int(floor(t / 0.048));
            float ink = inkAt(uv, col);
            float lines = focusLines(uv, ic, t, 0.12);
            vec3 paper = vec3(1.0), inkCol = vec3(0.0);
            if (phase == 1) { paper = vec3(0.0); inkCol = vec3(1.0); }
            else if (phase == 2) { paper = ImpactTint; inkCol = vec3(0.02, 0.0, 0.02); }
            else if (phase >= 4) { paper = vec3(0.0); inkCol = ImpactTint; }
            float burst = 1.0 - smoothstep(0.04, 0.2 + 0.12 * k, length((uv - ic) * asp));
            col = mix(paper, inkCol, max(ink, lines) * (1.0 - burst));
        } else {
            float fade = (1.0 - smoothstep(0.2, 0.75, t)) * min(k, 1.0);
            float lines = focusLines(uv, ic, t, 0.25) * fade;
            col = mix(col, vec3(0.0), lines * 0.6) + ImpactTint * lines * 0.12;
        }
    }

    if (any(isnan(col)) || any(isinf(col))) col = texture(DiffuseSampler0, uv).rgb;
    fragColor = vec4(col, texture(DiffuseSampler0, uv).a);
}

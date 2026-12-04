#include axthers_heros:hero_space

// Stage one of the powers pipeline, in HDR: every power's set piece drawn analytically over the scene and tested
// against its depth (magic circles, black holes lensing the world behind them, suns, molten boulders, light pillars, a
// raymarched tornado, the stasis bubble, a geodesic cage, a horizon blade, raymarched fireballs and mushroom clouds),
// the domain grades that recolour the whole world, and a blast's light thrown across the terrain with its shadows.
// Bloom, god rays, the tonemap, flashes and the impact frames follow in power_final.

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

uniform vec4 Domain;      // x mode (1 rift, 2 crimson, 4 gold, 5 heat, 6 frost, 7 limit break), y amount
uniform vec4 DomainTint;  // rgb: the colour a limit break darkens the world toward
uniform vec4 ScreenRune;  // x amount, y slash progress, z split, w slash angle
uniform float PowerTime;  // seconds
uniform float Shimmer;    // heat haze
uniform float ScreenHeight;
uniform vec4 BlastLight;  // xyz: a blast's fireball relative to the camera, w: its light (0: none)
uniform vec4 BlastTint;   // rgb: its colour, w: how far the light reaches in blocks
uniform float Ambient;    // daylight 0..1, for the smoke of the clouds

in vec2 texCoord;
out vec4 fragColor;

const float TAU = 6.2831853;
const float PI = 3.1415927;
const int SIGIL = 1, HOLE = 2, SUN = 3, BOULDER = 4, PILLAR = 5, TORNADO = 6, SHELL = 7, BLADE = 8, BUBBLE = 9, CAGE = 10, NUKE = 11, AURA = 12;

float aspect() { return heroAspect(); }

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
    vec4 cv = heroToView(c);
    depthV = -cv.z;
    cs = heroViewToScreen(cv);
    return depthV > 0.05;
}

float screenRadius(float r, float depthV) { return r / depthV * HeroProj[1][1] * 0.5; }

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

// ---------------------------------------------------------------- fireballs and mushroom clouds

// Heat to light: deep red through orange and yellow to white, past 1 brighter than white.
vec3 fireRamp(float t) {
    vec3 c = mix(vec3(0.0), vec3(0.6, 0.05, 0.0), smoothstep(0.0, 0.2, t));
    c = mix(c, vec3(1.0, 0.28, 0.02), smoothstep(0.18, 0.45, t));
    c = mix(c, vec3(1.0, 0.58, 0.1), smoothstep(0.42, 0.72, t));
    c = mix(c, vec3(1.0, 0.86, 0.5), smoothstep(0.7, 0.98, t));
    c = mix(c, vec3(1.0, 0.98, 0.9), smoothstep(0.95, 1.25, t));
    return c * (1.0 + 4.0 * smoothstep(0.85, 1.7, t));
}

float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

// The cloud's shape at normalised time u (see Nukes.java, which mirrors fireballHeight for the light).
struct Cloud { float rf, hc, m, rt, rT, rb, rB, dome; };

Cloud cloudAt(float s, float u, float style) {
    Cloud k;
    k.rf = s * 0.5 * (1.0 - exp(-u * 3.0));
    float mush = step(1.5, style);
    k.hc = k.rf * 0.55 + s * mix(0.35 * smoothstep(0.3, 3.0, u), 2.1 * smoothstep(0.4, 7.0, u), mush);
    k.m = mush * smoothstep(0.8, 3.5, u);
    k.rT = s * (0.42 * k.m + 0.25 * mush * smoothstep(3.0, 12.0, u));
    k.rt = mix(k.rf, s * 0.42 * (1.0 + 0.15 * smoothstep(4.0, 14.0, u)), k.m);
    k.dome = k.m * (k.rT * 0.85 + k.rt * 0.55);
    k.rB = s * mix(0.6, 1.0, mush) * (0.35 + 1.9 * (1.0 - exp(-u * 0.45)));
    k.rb = s * (0.09 + 0.08 * smoothstep(0.0, 6.0, u)) * mix(0.7, 1.0, mush);
    return k;
}

float fbm2(vec3 p) {
    return 0.62 * noise3(p) + 0.38 * noise3(p * 2.07 + vec3(4.1, 1.3, 7.7));
}

// Signed distance in blocks to the cloud's billowing surface at q (relative to ground zero). part: 0 the cap (or the
// fireball), 1 the stem, 2 the dust skirt; core: how deep into the cap; n: its billow noise. fine adds the small billows
// (the shadow probe leaves them out). Far from the cloud no noise is taken at all, and a safe distance comes back.
float cloudSD(vec3 q, Cloud k, float s, float u, float style, bool fine, out float part, out float core, out float n) {
    vec3 c = q - vec3(0.0, k.hc, 0.0);
    float rr = length(c.xz);
    // the cap: a rolling torus under a dome (a plain sphere while the fireball is young)
    float dCap = length(vec2(rr - k.rT, c.y * 1.15)) - k.rt;
    if (k.m > 0.01) dCap = smin(dCap, length(vec3(c.x, (c.y - k.rt * 0.35) * 1.5, c.z)) - k.dome, k.rt * 0.5);
    // the stem, flaring at its foot
    float stemR = s * 0.13 * (1.0 + 1.8 * exp(-max(q.y, 0.0) / (s * 0.3))) * k.m;
    float dS = 1e4;
    if (k.m > 0.01 && q.y > -s * 0.1 && q.y < k.hc - k.rt * 0.3) dS = length(q.xz) - stemR;
    // the skirt of dust rolling out along the ground
    float dK = length(vec2(length(q.xz) - k.rB, (q.y - k.rb * 0.4) * 1.6)) - k.rb;
    float reach = s * 0.36;
    float dMin = min(dCap, min(dS, dK));
    part = dCap <= min(dS, dK) ? 0.0 : (dS <= dK ? 1.0 : 2.0);
    core = 0.0;
    n = 0.5;
    if (dMin > reach) return dMin - reach;
    float dCapN = 1e4, dSN = 1e4, dKN = 1e4;
    if (dCap < dMin + reach * 2.0) {
        // the cap rolls: its billows turn round the tube, up the middle and down the outside
        float th = atan(c.z, c.x);
        vec2 tube = rot2(u * 0.55) * vec2(rr - k.rT, c.y);
        vec3 rolled = vec3(cos(th) * (k.rT + tube.x), tube.y, sin(th) * (k.rT + tube.x));
        vec3 np = mix(c, rolled, k.m) / s * 2.3 + vec3(style * 7.1, -u * 0.2, 0.0);
        n = fbm(np);
        float bil = n - 0.5;
        if (fine) bil += (fbm2(np * 3.3 + 5.3) - 0.5) * 0.42;
        dCapN = dCap + bil * s * 0.62;
        core = clamp(-dCapN / (k.rt * 0.7 + 0.01), 0.0, 1.0);
    }
    if (dS < dMin + reach * 2.0) {
        float sn = fbm2(q / s * vec3(3.2, 1.1, 3.2) + vec3(0.0, -u * 0.9, 0.0));
        if (fine) sn += (noise3(q / s * 9.0 + vec3(0.0, -u * 2.0, 0.0)) - 0.5) * 0.3;
        dSN = dS + (sn - 0.5) * s * 0.24;
    }
    if (dK < dMin + reach * 2.0) {
        float kn = fbm2(q / s * 2.1 + vec3(u * 0.15, 0.0, 0.0) + 11.0);
        if (fine) kn += (noise3(q / s * 7.0 + 3.0) - 0.5) * 0.35;
        dKN = dK + (kn - 0.5) * s * 0.42;
    }
    float d = min(dCapN, min(dSN, dKN));
    part = dCapN <= min(dSN, dKN) ? 0.0 : (dSN <= dKN ? 1.0 : 2.0);
    return d;
}

// Marches a fireball or mushroom cloud: p (ground zero, size), d (kind, amount, seconds, style), tint, heat scale.
vec4 nukeMarch(vec3 rd, vec4 p, vec4 d, vec3 tint, float heatK, float sceneDist, vec2 uv) {
    float s = max(p.w, 0.5);
    float u = d.z / (0.6 + s / 40.0);
    Cloud k = cloudAt(s, u, d.w);
    float rad = max(max(k.rT + k.rt * 1.4, k.rB + k.rb * 2.0), max(k.rf * 1.3, k.dome * 1.2)) + s * 0.4;
    float top = k.hc + k.rt * 1.6 + k.dome + s * 0.4;
    float bottom = -s * 0.3;
    // the vertical cylinder that holds it, cut by its floor and ceiling
    vec2 o = -p.xz;
    float qa = dot(rd.xz, rd.xz);
    if (qa < 1e-6) return vec4(0.0, 0.0, 0.0, 1.0);
    float qb = 2.0 * dot(o, rd.xz);
    float qc = dot(o, o) - rad * rad;
    float disc = qb * qb - 4.0 * qa * qc;
    if (disc < 0.0) return vec4(0.0, 0.0, 0.0, 1.0);
    disc = sqrt(disc);
    float t0 = (-qb - disc) / (2.0 * qa);
    float t1 = (-qb + disc) / (2.0 * qa);
    if (abs(rd.y) > 1e-5) {
        float ya = (p.y + bottom) / rd.y, yb = (p.y + top) / rd.y;
        t0 = max(t0, min(ya, yb));
        t1 = min(t1, max(ya, yb));
    } else if (-p.y < bottom || -p.y > top) {
        return vec4(0.0, 0.0, 0.0, 1.0);
    }
    t0 = max(t0, 0.0);
    t1 = min(t1, sceneDist);
    if (t1 <= t0) return vec4(0.0, 0.0, 0.0, 1.0);
    // through empty air the march leaps (the distance is safe there); inside the cloud it takes even steps
    float stepIn = clamp((t1 - t0) / 56.0, s * 0.025, s * 0.14);
    float t = t0 + hash2(uv * 1733.0 + fract(PowerTime * 7.0)) * stepIn;
    float sigma = 7.0 / s;
    float trans = 1.0;
    vec3 acc = vec3(0.0);
    vec3 warm = mix(vec3(1.0), tint * 1.2, 0.3);
    float day = clamp(Ambient, 0.06, 1.0);
    vec3 sunDir = normalize(vec3(0.4, 0.85, 0.3));
    float cool = exp(-u * 0.22), young = exp(-u * 1.1), flash = 1.6 * exp(-u * 9.0);
    for (int i = 0; i < 72; i++) {
        if (t > t1 || trans < 0.02) break;
        vec3 q = rd * t - p.xyz;
        float part, core, n;
        float sd = cloudSD(q, k, s, u, d.w, true, part, core, n);
        if (sd > stepIn) {
            t += sd * 0.8;
        } else {
            float dens = clamp(-sd / (s * 0.045), 0.0, 1.0);
            if (part > 1.5) dens *= 0.45 * (1.0 - 0.7 * smoothstep(5.0, 14.0, u));
            if (dens > 0.002) {
                float alpha = 1.0 - exp(-dens * sigma * stepIn);
                // how hot: the cap burns white then orange then out; the stem and skirt barely glow
                float T = part < 0.5 ? cool * (0.3 + 0.95 * core) * (0.35 + 1.3 * n) + 0.5 * young * (0.6 + 0.8 * n)
                        : (part < 1.5 ? cool * 0.28 : cool * 0.08);
                T = (T + flash) * heatK;
                // sunlight: how much cloud lies between here and the sky
                float pl, pc, pn;
                float ahead = cloudSD(q + sunDir * s * 0.22, k, s, u, d.w, false, pl, pc, pn);
                float lit = exp(-clamp(-ahead / (s * 0.1), 0.0, 2.0) * 0.85);
                float up = clamp((q.y - k.hc) / max(k.rt, 0.5) * 0.5 + 0.5, 0.0, 1.0);
                vec3 albedo = part > 1.5 ? vec3(0.7, 0.62, 0.5) : vec3(0.74, 0.7, 0.66);
                vec3 smoke = albedo * (0.34 + 0.26 * up + 0.8 * lit) * (0.2 + 0.8 * day);
                // the fire inside lights the smoke round it from below
                smoke += fireRamp(T * 0.85) * smoothstep(0.12, 0.45, T) * (1.0 - up * 0.6) * 0.55;
                vec3 emit = fireRamp(T) * smoothstep(0.25, 0.6, T) * 1.7 * warm;
                float smokeShare = 1.0 - smoothstep(0.2, 0.5, T);
                vec3 c = smoke * smokeShare + emit;
                acc += c * alpha * trans;
                trans *= 1.0 - alpha;
            }
            t += stepIn;
        }
    }
    return vec4(acc, trans);
}

// ---------------------------------------------------------------- the blast's light on the world

vec3 sceneNormal(vec2 uv, vec3 local) {
    vec2 px = vec2(1.0 / (max(ScreenHeight, 1.0) * aspect()), 1.0 / max(ScreenHeight, 1.0));
    vec3 px1 = heroLocal(uv + vec2(px.x, 0.0), texture(DiffuseDepthSampler, uv + vec2(px.x, 0.0)).r);
    vec3 py1 = heroLocal(uv + vec2(0.0, px.y), texture(DiffuseDepthSampler, uv + vec2(0.0, px.y)).r);
    vec3 px0 = heroLocal(uv - vec2(px.x, 0.0), texture(DiffuseDepthSampler, uv - vec2(px.x, 0.0)).r);
    vec3 py0 = heroLocal(uv - vec2(0.0, px.y), texture(DiffuseDepthSampler, uv - vec2(0.0, px.y)).r);
    // the shorter difference on each side keeps edges from smearing across silhouettes
    vec3 dx = length(px1 - local) < length(local - px0) ? px1 - local : local - px0;
    vec3 dy = length(py1 - local) < length(local - py0) ? py1 - local : local - py0;
    vec3 n = normalize(cross(dx, dy));
    return dot(n, local) > 0.0 ? -n : n;
}

// Whether the light reaches a point: a short march toward it through the depth buffer.
float blastShadow(vec3 local, vec3 light, vec2 uv) {
    vec3 dir = light - local;
    float len = length(dir);
    dir /= len;
    float reach = min(len * 0.9, 64.0);
    float jitter = hash2(uv * 977.0 + fract(PowerTime * 3.0));
    for (int i = 1; i <= 14; i++) {
        float f = (float(i) - jitter) / 14.0;
        float t = reach * f * f + 0.35;
        vec3 q = local + dir * t;
        vec4 v = heroToView(q);
        if (-v.z < 0.1) break;
        vec2 sp = heroViewToScreen(v);
        if (sp.x < 0.0 || sp.y < 0.0 || sp.x > 1.0 || sp.y > 1.0) break;
        float sd = texture(DiffuseDepthSampler, sp).r;
        if (sd >= 0.99999) continue;
        float sceneZ = -heroViewPos(sp, sd).z;
        float rayZ = -v.z;
        if (sceneZ < rayZ - 0.3 && sceneZ > rayZ - 4.0 - t * 0.15) return 0.0;
    }
    return 1.0;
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
            float hand = h == 0 ? -t * 0.35 : -t * 2.4;
            float a = hand + PI * 0.5;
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

float sceneDistAt(vec2 p) {
    float dd = texture(DiffuseDepthSampler, clamp(p, 0.0, 1.0)).r;
    return dd >= 0.99999 ? 1e3 : min(length(heroLocal(p, dd)), 1e3);
}

// ---------------------------------------------------------------- the limit-break aura

// Lightning crawling round a point on screen: a few jagged bolts out from the hero, redrawn 14 times a second.
float auraBolts(vec2 rel, float rs, float level, float seed) {
    float frame = floor(PowerTime * 14.0);
    float glow = 0.0;
    for (int i = 0; i < 4; i++) {
        float fi = float(i);
        float h = hash2(vec2(frame + seed, fi * 7.1));
        if (h > 0.25 + 0.65 * level) continue;
        float ang = hash2(vec2(fi * 3.7 + seed, frame)) * TAU;
        float len = rs * (1.2 + 2.6 * level) * (0.6 + 0.6 * hash2(vec2(frame, fi + seed * 1.3)));
        vec2 dir = vec2(cos(ang), sin(ang));
        vec2 nrm = vec2(-dir.y, dir.x);
        vec2 a = dir * rs * 0.35;
        float best = 1e3;
        for (int k = 1; k <= 6; k++) {
            float fk = float(k);
            float off = (hash2(vec2(fi * 13.0 + fk, frame + seed)) - 0.5) * len * 0.35;
            // (Veil drops the brackets round a ternary, so it gets its own line)
            float tipK = fk < 6.0 ? 1.0 : 0.3;
            vec2 b = dir * (rs * 0.35 + len * fk / 6.0) + nrm * off * tipK;
            best = min(best, segment(rel, a, b));
            a = b;
        }
        float w = rs * 0.012 + 0.0008;
        glow += exp(-sq(best / w)) * 2.4 + exp(-best / (w * 7.0)) * 0.45;
    }
    return glow;
}

// The flaming aura round a gathering hero, marched through a cylinder round them: flames licking upward, white at
// the heart, the power's colour at the edges, with lightning over it. Returns the light to add.
vec3 auraVolume(vec3 rd, vec4 p, vec4 d, vec3 tint, float height, float sceneDist, vec2 uv) {
    float level = d.z;
    float R = p.w;
    float top = height * 0.5 + R * 1.6;
    float bottom = -height * 0.55 - 0.2;
    // the ray against the bounding cylinder round the hero's axis
    vec2 o = -p.xz;
    float a = dot(rd.xz, rd.xz);
    float b = 2.0 * dot(o, rd.xz);
    float c = dot(o, o) - R * R * 1.6;
    float disc = b * b - 4.0 * a * c;
    if (disc < 0.0 || a < 1e-6) return vec3(0.0);
    disc = sqrt(disc);
    float t0 = max((-b - disc) / (2.0 * a), 0.0);
    float t1 = min((-b + disc) / (2.0 * a), sceneDist);
    if (t1 <= t0) return vec3(0.0);
    vec3 acc = vec3(0.0);
    float stepLen = (t1 - t0) / 14.0;
    float jitter = hash2(uv * 733.0 + fract(PowerTime * 7.0));
    for (int s = 0; s < 14; s++) {
        float t = t0 + (float(s) + jitter) * stepLen;
        vec3 q = rd * t - p.xyz;
        if (q.y < bottom || q.y > top) continue;
        float rho = length(q.xz);
        float hk = clamp((q.y - bottom) / (top - bottom), 0.0, 1.0);
        // the envelope: full round the body, tapering into tongues of flame above the head
        float env = R * (0.55 + 0.45 * smoothstep(0.0, 0.25, hk)) * (1.0 - 0.75 * smoothstep(0.55, 1.0, hk));
        float ang = atan(q.z, q.x);
        float n = fbm(vec3(cos(ang) * 2.6 + q.x * 0.35, q.y * 1.1 - PowerTime * (3.0 + 3.0 * level), sin(ang) * 2.6 + q.z * 0.35));
        float tongues = n * (0.6 + 0.8 * hk);
        float shell = smoothstep(env * (1.0 + 0.6 * tongues), env * 0.5, rho);
        // licks of flame with gaps between them, not a ball of glow
        float dens = shell * smoothstep(0.48, 0.72, n + 0.18 * (1.0 - hk));
        // white-hot near the body, the power's colour outside
        float heart = smoothstep(env * 0.8, env * 0.2, rho) * (1.0 - hk * 0.6);
        vec3 c = mix(tint * 1.3, vec3(1.0, 0.97, 0.92) * 1.8, heart * (0.3 + 0.5 * level));
        acc += c * dens * stepLen;
    }
    // about the same brightness whatever the aura's size
    return acc * (0.55 + 0.75 * level) / max(R, 0.5);
}

void main() {
    vec2 uv = texCoord;
    float depth = texture(DiffuseDepthSampler, uv).r;
    bool sky = depth >= 0.99999;
    vec3 local = heroLocal(uv, depth);
    float sceneDist = sky ? 1e6 : length(local);
    vec3 rd = heroRay(uv);
    float pixAng = 2.0 / (HeroProj[1][1] * max(ScreenHeight, 1.0));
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
        } else if (kind == AURA) {
            vec2 cs; float dv;
            if (d.w > 0.5 || !project(p.xyz, cs, dv)) continue;
            float rs = screenRadius(p.w, dv);
            vec2 rel = (suv - cs) * asp;
            float dist = length(rel);
            if (dist > rs * 3.5) continue;
            float ripple = sin(dist / max(rs, 1e-4) * 9.0 - PowerTime * 14.0) * exp(-dist / (rs * 1.2));
            suv += (dist > 1e-5 ? rel / dist : vec2(0.0)) / asp * ripple * rs * 0.05 * amt * (0.4 + d.z);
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

    vec3 col = texture(DiffuseSampler0, clamp(suv, 0.0, 1.0)).rgb;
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
        } else if (mode == 7) {
            // limit break: the world drained and dark, its outlines in the power's colour, the sky a storm of it
            // (outlines from depth, so block textures do not sparkle)
            vec2 px = vec2(1.5 / (ScreenHeight * aspect()), 1.5 / ScreenHeight);
            float d0 = min(sceneDist, 1e3);
            float dx = abs(sceneDistAt(suv + vec2(px.x, 0.0)) - d0) + abs(sceneDistAt(suv - vec2(px.x, 0.0)) - d0);
            float dy = abs(sceneDistAt(suv + vec2(0.0, px.y)) - d0) + abs(sceneDistAt(suv - vec2(0.0, px.y)) - d0);
            float edge = sky ? 0.0 : smoothstep(0.06, 0.16, (dx + dy) / max(d0, 0.5));
            graded = vec3(lum * 0.35) * mix(vec3(1.0), DomainTint.rgb, 0.5) + DomainTint.rgb * edge * 0.55;
            if (sky) {
                float n = fbm(vec3(rd.xz * 2.4 / max(rd.y + 0.3, 0.08), PowerTime * 0.25));
                float bolt = smoothstep(0.985, 1.0, noise3(vec3(rd.xz * 9.0 / max(rd.y + 0.3, 0.08), floor(PowerTime * 9.0))));
                graded = mix(vec3(0.02), DomainTint.rgb * 0.45, smoothstep(0.42, 0.75, n)) + vec3(1.0) * bolt * 1.5;
            }
        }
        col = mix(col, graded, clamp(dom, 0.0, 1.0));
        float edgeLen = length((uv - 0.5) * asp);
        col *= 1.0 - smoothstep(0.45, 1.1, edgeLen) * 0.45 * dom;
    }

    // ---------------------------------------------------------------- the blast lights the world, with shadows
    if (BlastLight.w > 0.001 && !sky) {
        vec3 toL = BlastLight.xyz - local;
        float dist = length(toL);
        float fall = 1.0 / (1.0 + sq(dist / max(BlastTint.w, 1.0)));
        float power = BlastLight.w * fall;
        if (power > 0.004) {
            vec3 n = sceneNormal(uv, local);
            float ndl = max(dot(n, toL / dist), 0.0);
            float lit = ndl > 0.0 ? ndl * blastShadow(local, BlastLight.xyz, uv) : 0.0;
            // the world's own colour, lifted so a night scene still catches the light
            vec3 albedo = mix(col, vec3(luminance(col)), 0.15) * 1.3 + 0.05;
            col += albedo * BlastTint.rgb * (lit * 0.9 + 0.1) * power;
        }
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
            // from inside the beam the ray-to-axis distance is all rounding noise
            if (length(p.xz) < max(p.w * 1.5, 0.6)) continue;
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
        } else if (kind == NUKE) {
            vec4 cloud = nukeMarch(rd, p, d, tint, max(c.w, 0.05), sceneDist, uv);
            float a = clamp(amt, 0.0, 1.0);
            col = col * mix(1.0, cloud.a, a) + cloud.rgb * a;
        } else if (kind == AURA) {
            float level = d.z;
            if (d.w > 0.5) {
                // seen from inside: the aura burns in round the edges of the screen, lightning across it
                vec2 rel = (uv - 0.5) * asp;
                float r = length(rel);
                float ang = atan(rel.y, rel.x);
                float n = fbm(vec3(cos(ang) * 2.2, sin(ang) * 2.2 + r * 3.0 - PowerTime * (2.5 + 3.0 * level), PowerTime * 0.6));
                float reach = 0.95 - 0.35 * level;
                float edge = smoothstep(reach, reach + 0.45, r + 0.35 * (n - 0.5));
                vec3 flame = mix(tint * 1.4, vec3(1.0, 0.96, 0.9) * 2.0, smoothstep(0.55, 0.85, n) * edge);
                col = col * (1.0 - edge * 0.3 * amt) + flame * edge * amt * (0.45 + 0.9 * level);
                if (level > 0.3) {
                    float bolts = auraBolts(rel, 0.35, level, 3.0) * smoothstep(0.25, 0.6, r);
                    col += mix(tint, vec3(1.0), 0.6) * bolts * 0.5 * amt * level;
                }
                continue;
            }
            vec3 glow = auraVolume(rd, p, d, tint, c.w, sceneDist, uv);
            col += glow * amt;
            vec2 cs; float dv;
            if (project(p.xyz, cs, dv)) {
                float rs = screenRadius(p.w, dv);
                vec2 rel = (uv - cs) * asp;
                float dist = length(rel);
                bool hidden = !sky && sceneDist < dv - p.w * 1.5;
                if (!hidden && dist < rs * 6.0) {
                    // a halo, and lightning over it
                    col += tint * exp(-max(dist - rs * 0.5, 0.0) / (rs * 0.3)) * 0.12 * amt * (0.3 + level);
                    if (level > 0.2) col += mix(tint, vec3(1.0), 0.65) * auraBolts(rel, rs, level, float(i) * 11.0) * amt * level;
                }
            }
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

    if (any(isnan(col)) || any(isinf(col))) col = texture(DiffuseSampler0, uv).rgb;
    fragColor = vec4(clamp(col, 0.0, 60.0), 1.0);
}

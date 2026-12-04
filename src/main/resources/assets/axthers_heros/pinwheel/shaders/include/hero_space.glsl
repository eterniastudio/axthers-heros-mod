// The camera the level was really drawn with this frame (view bobbing, hurt tilt and every FOV change in the
// projection), sent by HeroCamera. Rays run through the far plane: a ray through a point just in front of the camera
// (as 0.11 built them) swung with the few centimetres the bob moves the eye, and every effect bobbed with it.

uniform mat4 HeroProj;
uniform mat4 HeroIProj;
uniform mat4 HeroView;
uniform mat4 HeroIView;

// Camera-relative world position of a screen point at a depth-buffer value.
vec3 heroLocal(vec2 uv, float depth) {
    vec4 v = HeroIProj * (vec4(uv, depth, 1.0) * 2.0 - 1.0);
    v /= v.w;
    return (HeroIView * v).xyz;
}

// View-space position of a screen point at a depth-buffer value.
vec3 heroViewPos(vec2 uv, float depth) {
    vec4 v = HeroIProj * (vec4(uv, depth, 1.0) * 2.0 - 1.0);
    return v.xyz / v.w;
}

// The view ray through a screen point (toward the far plane, so the small bob translation does not bend it).
vec3 heroRay(vec2 uv) {
    return normalize(heroLocal(uv, 0.9999));
}

vec4 heroToView(vec3 rel) {
    return HeroView * vec4(rel, 1.0);
}

vec2 heroViewToScreen(vec4 view) {
    vec4 c = HeroProj * view;
    return (c.xy / c.w + 1.0) * 0.5;
}

float heroAspect() {
    return HeroProj[1][1] / HeroProj[0][0];
}

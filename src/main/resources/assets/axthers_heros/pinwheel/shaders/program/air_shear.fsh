in vec4 vaporColor;
in vec3 viewPoint;
uniform float GameTime;
out vec4 fragColor;
void main() {
    float t = GameTime * 1200.0;
    float ripple = sin(dot(viewPoint, vec3(2.8, 4.5, 1.4)) - t * 8.0);
    float mist = 0.80 + 0.20 * sin(dot(viewPoint, vec3(4.6, 2.1, 3.2)) + 1.3 * ripple);
    fragColor = vec4(vaporColor.rgb + vec3(0.025, 0.035, 0.05) * ripple, vaporColor.a * mist);
}

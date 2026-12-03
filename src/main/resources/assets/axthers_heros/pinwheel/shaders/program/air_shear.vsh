layout(location = 0) in vec3 Position;
layout(location = 1) in vec2 UV0;
layout(location = 2) in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec4 vaporColor;
out vec2 stroke;
out vec3 viewPoint;

void main() {
    vec4 view = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * view;
    vaporColor = Color;
    stroke = UV0;
    viewPoint = view.xyz;
}

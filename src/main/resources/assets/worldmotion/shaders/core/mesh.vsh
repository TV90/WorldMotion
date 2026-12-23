#version 150
in vec3 Position;
in vec2 UV0;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform sampler2D Sampler2;
uniform vec2 LightUV;
uniform vec2 Flutter;
out vec2 texCoord0;
out vec4 vertexColor;

void main() {
    vec3 p = Position;
    float shade = 1.;
    if (Flutter.x > 0.) {
        // UV.x measures cloth distance from the pinned edge.
        float u = UV0.x;
        float phase = 8.8*u - Flutter.y*4.4 + UV0.y*.92;
        p.z += Flutter.x*u*(sin(phase)+.26*sin(phase*2.3+Flutter.y));
        p.y += Flutter.x*u*(.22*sin(phase+1.4)-.44*u);
        shade -= u*(.12+.12*cos(phase));
    }
    gl_Position = ProjMat * ModelViewMat * vec4(p, 1.0);
    // Beyond the vanilla far plane, draw only at sky depth.
    gl_Position.z = min(gl_Position.z, gl_Position.w);
    texCoord0 = UV0;
    vertexColor = vec4(Color.rgb * shade * texelFetch(Sampler2, ivec2(LightUV), 0).rgb, Color.a);
}
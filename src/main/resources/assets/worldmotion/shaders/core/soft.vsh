#version 150
in vec3 Position;
in vec2 UV0;
in ivec2 UV2;
out vec2 volume;
in vec4 Color;
uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform float HorizonDepth;
out vec2 texCoord0;
out vec4 vertexColor;
out float aboveWater;
uniform vec4 WaterPlane;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    // Match the horizon projection so distant smoke and fire can pass behind buildings.
    if (HorizonDepth>0.) gl_Position.z=min(gl_Position.z,gl_Position.w+.5*ProjMat[3][2]);
    else if (UV0.x < 0.0) gl_Position.z = min(gl_Position.z, gl_Position.w);
    texCoord0 = UV0;
    volume = vec2(float(UV2.x)/4096.-2.,float(UV2.y));
    aboveWater=dot(vec4(Position,1.),WaterPlane);
    vertexColor = Color;
}

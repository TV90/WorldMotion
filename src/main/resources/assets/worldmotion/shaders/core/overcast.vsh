#version 150
in vec3 Position;
out vec3 ray;
uniform mat4 InverseSky;
void main(){
    gl_Position=vec4(Position,1.);
    ray=(InverseSky * gl_Position).xyz;
}
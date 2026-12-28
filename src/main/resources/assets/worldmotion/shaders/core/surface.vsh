#version 150
uniform float ShaderPack;
in vec3 Position;
in vec4 Color;
uniform mat4 ModelViewMat,ProjMat;
uniform sampler2D Sampler2;
uniform vec3 Weather;
uniform float River;
out vec3 world,light;
out vec4 material;
void main(){
    world=Position;
    material=Color;
    light=texelFetch(Sampler2,ivec2(0,15),0).rgb;
    if(Color.a<.1)world.y-=River>0.?.104:.094;
    else if(Color.a<.8){
        vec2 c=Color.rg-.5;
        float seed=Color.b,t=Weather.x;
        float lift=seed<.22?pow(max(0.,sin(t*1.18+seed*141.)),4.):0.;
        float a=seed*23.+lift*3.4;
        vec2 p=c*vec2(.44,.32)*(.6+seed);
        world.xz+=mat2(cos(a),sin(a),-sin(a),cos(a))*p+vec2(1.,-.35)*lift*(1.4+.5*sin(t*3.));
        world.y+=lift*(.7+sin(t*6.+seed*20.)*p.x)+.017*c.x*c.y;
    }
    gl_Position=ProjMat*ModelViewMat*vec4(world,1.);
    gl_Position.z=min(gl_Position.z,gl_Position.w+.5*ProjMat[3][2])-.00011;
    if(ShaderPack>0. && Color.a<.1)gl_Position.z+=.38*ProjMat[3][2];
}

#version 150
uniform float ShaderPack;
in vec3 Position;
in vec4 Color;
uniform mat4 ModelViewMat, ProjMat;
uniform vec2 Range;
uniform vec3 Eye;
uniform sampler2D Sampler2;
uniform vec3 Haze,Transition;
uniform float Extent;
out vec4 tint;
out vec2 worldXZ;
flat out int groundFace,materialId;
out vec2 facade;
flat out ivec2 origin;
out vec3 sky;
flat out float faceLight;
void main(){
    vec4 eye=ModelViewMat*vec4(Position,1.);
    float d=length(eye.xyz);
    float ground=length(Position.xz-Eye.xz);
    int kind=int(Color.a*255.+.5);
    materialId=kind;
    bool building=kind!=0;
    faceLight=kind==6?.13:.92;
    groundFace=kind==0?1:0;
    worldXZ=Position.xz;
    gl_Position=ProjMat*eye;
    gl_Position.z=min(gl_Position.z,gl_Position.w+.5*ProjMat[3][2])+(building?.00012:.00065);
    if(ShaderPack>0.)gl_Position.z+=.38*ProjMat[3][2];
    sky=texelFetch(Sampler2,ivec2(0,15),0).rgb;
    vec3 lit=Color.rgb*(kind==2?vec3(1.):sky);
    if(!building)lit*=1.+.18*Range.y*smoothstep(.45,.72,Color.r)*(1.-smoothstep(400.,900.,d));
    // Match cylindrical block fog when looking down from an aircraft or up at a slope.
    float fog=smoothstep(Range.x*.36,Range.x*1.69,max(ground,abs(Position.y-Eye.y)));
    float air=.34+.66*smoothstep(min(Range.x*.68,350.),1700.,d);
    // Keep the native curve out to the chunk handoff, then ease into distant haze.
    float distant=mix(smoothstep(.36,1.69,1.),1.,smoothstep(Range.x,1700.,d));
    float veil=mix(min(fog,distant),air,building?0.:Range.y);
    if(Extent>0.){
        float day=smoothstep(.36,.81,sky.r);
        float cityFog=.075+.305*smoothstep(520.,3350.,ground);
        veil=min(veil,cityFog)*mix(.51,1.,day);
        if(kind==2)veil*=.24;
    }
    if(Transition.y>0.){
        // Same cylindrical fog as the native blocks, independent of the selected view distance.
        float r=max(ground,abs(Position.y-Eye.y));
        float closeFog=smoothstep(Transition.x,Transition.y,r);
        float distantFog=.125+.26*smoothstep(450.,3350.,r);
        veil=mix(closeFog,distantFog,smoothstep(475.,810.,r));
        if(kind==2)veil*=.42;
    }
    tint=vec4(mix(lit,Haze,veil),veil);
    origin=ivec2(-1);
    facade=vec2(kind==6?Position.z:Position.x,Position.y);
    if(kind>=6)origin=ivec2(Color.bg*255.+.5)*4;
}

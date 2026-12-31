#version 150
uniform sampler2D DistantColor,DistantDepth,SceneDepth;
uniform mat4 Projection;
uniform float PackBias;
out vec4 fragColor;
void main(){
    ivec2 p=ivec2(gl_FragCoord.xy);
    float encoded=texelFetch(DistantDepth,p,0).r;
    if(encoded>=1.)discard;
    float d=max(.01,32768.*encoded);
    float z=min(-Projection[2][2]+Projection[3][2]/d,1.+.5*Projection[3][2]/d);
    if(PackBias>0.){
        float nativeZ=texelFetch(SceneDepth,p,0).r;
        if(nativeZ>0. && nativeZ<1.-2./16777215.)z+=PackBias*Projection[3][2]/d;
    }
    gl_FragDepth=.5+.5*z;
    fragColor=texelFetch(DistantColor,p,0);
}

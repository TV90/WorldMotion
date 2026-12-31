#version 150
uniform float ShaderPack;
uniform float LinearDepth;
uniform mat4 ProjMat;
// A missing depth copy can sample zero. A cleared D24 texel can round just below one.
// Keep the hardware depth test active even when the snapshot is unusable.
bool nativeDepth(float z){
    return z>0. && z<1.-2./16777215.;
}
float nativeDistance(float depth,float radius){
    return radius*gl_FragCoord.w*ProjMat[3][2]/(2.*depth-1.+ProjMat[2][2]);
}
uniform sampler2D Sampler4;
in vec4 tint;
in vec2 worldXZ;
flat in int groundFace;
in vec2 facade;
flat in ivec2 origin;
in vec3 sky;
flat in float faceLight;
uniform sampler2D Sampler0,Sampler1,Sampler3;
uniform vec2 ChunkOrigin;
uniform vec3 Haze;
uniform vec3 Eye;
uniform vec2 Range;
uniform vec3 Transition;
bool nativeSection(vec3 pos){
    vec3 section=floor((pos+.002*sign(pos-Eye))/16.);
    vec3 gap=max(abs(section*16.+8.-Eye)-8.,0.);
    if(dot(gap.xz,gap.xz)>=Range.x*Range.x || gap.y>=Range.x)return false;
    int index=int(section.y-Transition.z);
    ivec2 p=ivec2(section.xz-ChunkOrigin);
    int side=textureSize(Sampler1,0).x;
    if(index<0 || any(lessThan(p,ivec2(0))) || any(greaterThanEqual(p,ivec2(side))))return false;
    if(texelFetch(Sampler1,p,0).r<.5)return false;
    p.y+=side*(1+index/32);
    if(p.y>=textureSize(Sampler1,0).y)return false;
    int flags=int(texelFetch(Sampler1,p,0)[(index/8)%4]*255.+.5);
    return (flags & (1<<(index%8)))!=0;
}
flat in int materialKind;
uniform float Extent;
out vec4 fragColor;
void main(){
    vec3 p3=vec3(worldXZ.x,facade.y,worldXZ.y);
    gl_FragDepth=LinearDepth>0.?(1./gl_FragCoord.w+(groundFace>0?.02:0.))/32768.:gl_FragCoord.z;
    vec2 footprint=fwidth(facade);
    // Ground can be missing even inside received columns. Fill only clear pixels,
    // including at the outer edge of the chunk mask. Keep destroyed props hidden.
    float opacity=1.;
    if(ShaderPack>0.){
        float z=texelFetch(Sampler3,ivec2(gl_FragCoord.xy),0).r;
        float radius=length(p3-Eye);
        if(nativeDepth(z)){
            if(LinearDepth<=0.)gl_FragDepth+=.19*ProjMat[3][2]*gl_FragCoord.w;
            float nativeR=nativeDistance(z,radius);
            // Packs can fade solids completely into their sky at the vanilla
            // far clip. Cross-fade the last few chunks, respecting occluders.
            if(nativeR<.52*Range.x || radius>nativeR*1.06+5.)discard;
            opacity=smoothstep(.52,.80,nativeR/Range.x);
        }else if(groundFace==0 && radius<.52*Range.x && nativeSection(p3))discard;
    }else if(groundFace==0){
        if(nativeSection(p3))discard;
    }else if(nativeDepth(texelFetch(Sampler3,ivec2(gl_FragCoord.xy),0).r))discard;
    vec3 rgb=tint.rgb;
    if(origin.x>=0){
        // The facade repeats in world block coordinates, independent of which quads were merged.
        vec4 avg=texelFetch(Sampler0,origin+ivec2(3),0);
        vec2 p=facade-.5;
        ivec2 u=ivec2(mod(floor(p),3.)), v=(u+1)%3;
        vec2 f=fract(p);
        vec4 a=mix(texelFetch(Sampler0,origin+u,0),texelFetch(Sampler0,origin+ivec2(v.x,u.y),0),f.x);
        vec4 b=mix(texelFetch(Sampler0,origin+ivec2(u.x,v.y),0),texelFetch(Sampler0,origin+v,0),f.x);
        vec4 tex=mix(mix(a,b,f.y),avg,smoothstep(.7,2.6,max(footprint.x,footprint.y)));
        vec3 lit=tex.rgb*mix(sky,vec3(1.),tex.a);
        float strength=Extent>0.?1.-smoothstep(.36,.81,sky.r):0.;
        lit+=strength*tex.rgb*min(.52,tex.a*1.42);
        if(Extent>0.){
            // Reflect warmer light on the upriver faces and cooler sky on shaded glass.
            float side=faceLight;
            float up=smoothstep(60.,425.,facade.y);
            vec3 daylight=mix(vec3(.84,.95,1.07),vec3(1.10,1.04,.93),side);
            lit=mix(lit,lit*daylight+up*vec3(.032,.05,.065),1.-strength);
        }
        rgb=mix(lit,Haze,tint.a*(1.-.65*strength*tex.a));
    }

    if(ShaderPack>0.){
        // Tint the haze slightly with the resolved sky. The input is a
        // snapshot, so overlapping LOD triangles cannot fog each other twice.
        ivec2 pixel=ivec2(gl_FragCoord.xy);
        vec3 air=mix(Haze,texelFetch(Sampler4,pixel,0).rgb,.13);
        float distanceXZ=length(worldXZ-Eye.xz);
        float veil=.11+.55*smoothstep(230.,2800.,distanceXZ);
        if(nativeDepth(texelFetch(Sampler3,pixel,0).r))veil=0.;
        fragColor=vec4(mix(texelFetch(Sampler4,pixel,0).rgb,mix(rgb,air,veil),opacity),1.);
        return;
    }
    vec2 offset=worldXZ-Eye.xz;
    float d=length(offset);
    float east=pow(max(0.,dot(normalize(offset+vec2(.001)),vec2(.955,.296))),3.);
    vec3 mist=mix(vec3(.24,.28,.29),vec3(.44,.365,.298),east);
    float depth=1.-exp(-max(0.,d-115.)*.00077);
    float l=dot(rgb,vec3(.213,.715,.072));
    // Dawn only. The vanilla mesh has sky light and cylindrical fog at the handoff.
    // Don't add the full distant grade until the native surface has actually faded out.
    float edge=max(Range.x,64.);
    float farWeight=smoothstep(edge*.91,edge+620.,d);
    float night=1.-smoothstep(.39,.84,sky.r);
    vec3 original=rgb;
    if(materialKind==0 || materialKind==5){
        float green=smoothstep(-.004,.042,rgb.g-rgb.r);
        vec3 pavement=vec3(.97,.96,1.03);
        vec3 leaf=vec3(.615,.665,.614);
        vec3 soil=vec3(.88,.895,.975);
        vec3 natural=mix(soil,leaf,green);
        float cold=smoothstep(.003,.045,rgb.b-rgb.g);
        original*=mix(vec3(1.),mix(natural,pavement,cold),night);
        float grain=fract(52.982*fract(dot(floor(worldXZ),vec2(.06711056,.00583715))));
        original*=1.+(grain-.5)*.073;
    }
    rgb=mix(rgb,vec3(l),.14)*vec3(1.04,1.,.96);
    rgb=mix(rgb,mist,depth*(.91-.32*smoothstep(.22,.9,l)));
    float ramp=materialKind==0 || materialKind==5 ? farWeight : .46+.54*farWeight;
    fragColor=vec4(mix(original,rgb,ramp),1.);
}

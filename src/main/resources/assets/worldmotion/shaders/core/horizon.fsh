#version 150
uniform float LinearDepth,ShaderPack;
uniform mat4 ProjMat;
float nativeDistance(float depth,float radius){
    return radius*gl_FragCoord.w*ProjMat[3][2]/(2.*depth-1.+ProjMat[2][2]);
}
uniform sampler2D Sampler4;
in vec4 tint;
in vec2 worldXZ;
flat in int groundFace,materialId;
in vec2 facade;
flat in ivec2 origin;
in vec3 sky;
flat in float faceLight;
uniform sampler2D Sampler0,Sampler1,Sampler3;
uniform vec2 ChunkOrigin,Range;
uniform vec3 Transition,Eye;
bool nativeSection(vec3 pos){
    vec3 section=floor((pos+.002*sign(pos-Eye))/16.);
    vec3 gap=max(abs(section*16.+8.-Eye)-8.,0.);
    if(max(length(gap.xz),gap.y)>=Range.x)return false;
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
bool nativeChunk(vec2 xz){
    ivec2 p=ivec2(floor(xz/16.)-ChunkOrigin);
    return all(greaterThanEqual(p,ivec2(0))) && all(lessThan(p,textureSize(Sampler1,0))) &&
           texelFetch(Sampler1,p,0).r>.5;
}
uniform vec3 Haze;
uniform float Extent;
out vec4 fragColor;
float variation(vec3 p){
    vec3 a=fract(p*vec3(.1031,.1030,.0973));
    a+=dot(a,a.yzx+33.33);
    return fract((a.x+a.y)*a.z);
}
void main(){
    vec3 p3=vec3(worldXZ.x,facade.y,worldXZ.y);
    vec3 size=fwidth(p3);
    float scale=max(max(size.x,size.z),size.y);
    vec3 norm=cross(dFdx(p3),dFdy(p3));
    vec2 footprint=fwidth(facade);
    // Ground can be missing even inside received columns. Fill only clear pixels,
    // including at the outer edge of the chunk mask. Keep destroyed props hidden.
    // A single-valued summit must not cover the sky seen through a loaded cave.
    // Keep a handoff band at the edge for incomplete meshes.
    vec3 rel=p3-Eye;
    if(LinearDepth>0. && groundFace!=0 && max(length(rel.xz),abs(rel.y))<.76*Range.x
        && nativeSection(p3))discard;
    gl_FragDepth=LinearDepth>0.?(1./gl_FragCoord.w+(groundFace>0?.02:0.))/32768.:gl_FragCoord.z;
    float opacity=1.;
    if(ShaderPack>0.){
        float z=texelFetch(Sampler3,ivec2(gl_FragCoord.xy),0).r;
        float radius=length(vec3(worldXZ.x,facade.y,worldXZ.y)-Eye);
        if(z<1.){
            float nativeR=nativeDistance(z,radius);
            // Packs can fade solids completely into their sky at the vanilla
            // far clip. Cross-fade the last few chunks, respecting occluders.
            if(nativeR<.52*Range.x || radius>nativeR*1.06+5.)discard;
            opacity=smoothstep(.52,.80,nativeR/Range.x);
        }else if(groundFace==0 && radius<.52*Range.x && nativeChunk(worldXZ))discard;
    }else if(groundFace==0){
        // A cached column may be outside the renderer's range or have only some vertical meshes ready.
        ivec2 maskSize=textureSize(Sampler1,0);
        if(maskSize.y>maskSize.x){
            if(nativeSection(p3))discard;
        }else if(nativeChunk(worldXZ))discard;
    }else if(texelFetch(Sampler3,ivec2(gl_FragCoord.xy),0).r<1.)discard;
    vec3 rgb=tint.rgb;
    if(Transition.y>0. && (materialId==5 || materialId==0)){
        float grain=variation(floor(p3+.01*sign(Eye-p3)))-.5;
        float detail=1.-smoothstep(.46,1.65,scale);
        if(materialId==5){
            // Broken leaf light and sub-block detail, filtered out before subpixel shimmer.
            float fleck=variation(floor((p3+.01*sign(Eye-p3))*3.))-.5;
            float fine=1.-smoothstep(.17,.54,scale);
            rgb*=.87+detail*(grain*.33+fine*fleck*.46);
        }else{
            // Projected area of the exposed voxel risers vs. their horizontal treads.
            // A hill has different visible dirt coverage from the lake and from the air.
            vec3 sight=Eye-p3;
            vec3 n=norm*sign(norm.y);
            float front=max(0.,dot(n.xz,sight.xz));
            float side=front/max(0.000001,front+n.y*abs(sight.y));
            float local=1.-smoothstep(540.,1020.,length(sight));
            float edge=abs(fract(p3.y)-.5);
            float aa=max(.025,.5*size.y);
            float stripe=smoothstep(.5-.5*side-aa,.5-.5*side+aa,edge);
            float cut=mix(side,stripe, (1.-smoothstep(.22,.60,size.y))*smoothstep(.0,.10,side)*(1.-smoothstep(.90,1.,side)));
            float turf=smoothstep(.003,.036,rgb.g-rgb.r)*smoothstep(.028,.072,rgb.g-rgb.b);
            vec3 dark=mix(vec3(.39),vec3(.33,.56,.36),turf);
            rgb*=vec3(1.+detail*grain*.135)-local*cut*dark;
        }
    }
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
        lit+=strength*tex.rgb*min(1.,tex.a*3.1);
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
        if(texelFetch(Sampler3,pixel,0).r<1.)veil=0.;
        fragColor=vec4(mix(texelFetch(Sampler4,pixel,0).rgb,mix(rgb,air,veil),opacity),1.);
        return;
    }
    fragColor=vec4(rgb,1.);
}

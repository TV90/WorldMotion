#version 150
in vec4 tint;
in vec2 worldXZ;
flat in int groundFace;
in vec2 facade;
flat in ivec2 origin;
in vec3 sky;
flat in float faceLight;
uniform sampler2D Sampler0,Sampler1,Sampler3;
uniform vec2 ChunkOrigin;
bool nativeChunk(vec2 xz){
    ivec2 p=ivec2(floor(xz/16.)-ChunkOrigin);
    return all(greaterThanEqual(p,ivec2(0))) && all(lessThan(p,textureSize(Sampler1,0))) &&
           texelFetch(Sampler1,p,0).r>.5;
}
uniform vec3 Haze;
uniform float Extent;
out vec4 fragColor;
void main(){
    vec2 footprint=fwidth(facade);
    // Ground can be missing even inside received columns. Fill only clear pixels,
    // including at the outer edge of the chunk mask. Keep destroyed props hidden.
    if(groundFace==0){
        if(nativeChunk(worldXZ))discard;
    }else if(texelFetch(Sampler3,ivec2(gl_FragCoord.xy),0).r<1.)discard;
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
    fragColor=vec4(rgb,1.);
}

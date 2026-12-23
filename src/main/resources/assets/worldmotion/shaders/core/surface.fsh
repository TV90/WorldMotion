#version 150
uniform vec3 Weather,Eye,Area,Water,Haze,SunDir;
uniform sampler2D Sampler0,Sampler1;
uniform vec2 ChunkOrigin;
bool nativeChunk(vec2 xz){
    ivec2 p=ivec2(floor(xz/16.)-ChunkOrigin);
    return all(greaterThanEqual(p,ivec2(0))) && all(lessThan(p,textureSize(Sampler1,0))) &&
           texelFetch(Sampler1,p,0).r>.5;
}
in vec3 world,light;
in vec4 material;
out vec4 fragColor;
float hash(vec2 p){
    vec3 a=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973));
    a+=dot(a,a.yzx+33.33);
    return fract((a.x+a.y)*a.z);
}
float noise(vec2 p){
    vec2 i=floor(p),u=fract(p);
    u=u*u*(3.-2.*u);
    return mix(mix(hash(i),hash(i+vec2(1,0)),u.x),mix(hash(i+vec2(0,1)),hash(i+1.),u.x),u.y);
}
// A short ray through actual roof heights. Soft, broken edges survive undersampling at a distance.
vec2 reflectCity(vec3 r,vec2 ripple,float d){
    vec2 v=normalize(r.xz+vec2(.00001));
    vec2 start=world.xz+vec2(ripple.x*6.,ripple.y*4.);
    v+=vec2(-v.y,v.x)*ripple.x*.085;
    float slope=max(.001,(-r.y+.018*ripple.y)/max(.01,length(r.xz)));
    float hit=0.,lit=0.;
    float stepSize=5.+.012*d;
    float noiseStep=.16*ripple.y;
    for(int i=0;i<20;i++){
        vec2 uv=(start+stepSize*(1.+noiseStep)*v-Area.xy)/Area.z;
        float top=textureLod(Sampler0,clamp(uv,.001,.999),0.).r*1020.;
        float test=top-world.y-slope*stepSize;
        float shine=smoothstep(-.01,.02,min(min(uv.x,uv.y),min(1.-uv.x,1.-uv.y)));
        float b=shine*smoothstep(-11.,15.,test)*smoothstep(54.,92.,top);
        hit=max(hit,b);
        float source=shine*smoothstep(53.,78.,top)*smoothstep(-48.,12.,test);
        lit=max(lit,source*(.41+.59*smoothstep(80.,560.,top)));
        stepSize=stepSize*1.26+5.;
    }
    return vec2(hit,lit);
}
void main(){
    vec3 delta=world-Eye;
    float d=length(delta.xz),day=Weather.y,t=Weather.x;
    vec3 ray=normalize(delta);
    vec2 p=world.xz;
    float wear=1.-smoothstep(23.,35.,d);
    if(material.a>.8){
        float pool=noise(p*vec2(.46,.28))+.25*noise(p*1.4)+.075*noise(p*7.);
        float wet=smoothstep(.69,.82,pool)*wear;
        float s=pow(max(0.,dot(reflect(ray,vec3(0,1,0)),SunDir)),25.);
        vec3 gloss=mix(vec3(.045,.078,.125),vec3(.56,.625,.65)+s*vec3(.82,.57,.31),day);
        fragColor=vec4(gloss,wet*(.09+.57*pow(1.-abs(ray.y),5.)));return;
    }
    if(material.a>.12){
        vec2 uv=material.rg;
        float ink=step(.24,uv.y)*step(uv.y,.85)*step(.12,uv.x)*step(uv.x,.87)*step(.48,fract(uv.y*8.));
        fragColor=vec4(light*vec3(.91,.88,.81)*(.94-.27*ink-.28*material.b),wear);return;
    }
    if(delta.y>=0. || nativeChunk(world.xz))discard;
    bool city=Area.z>0.;
    float alpha=smoothstep(.25,3.,length(delta));
    vec2 q=mat2(.965,.262,-.262,.965)*p;
    float px=length(fwidth(p));
    float swell=noise(q*vec2(.19,.072)-vec2(t*.42,0.))-.5;
    float chop=noise(q*vec2(1.15,.34)+vec2(t*1.05,swell))-.5;
    chop=mix(chop,.5*swell,smoothstep(1.1,3.2,px));
    float small=(noise(q*vec2(3.8,1.1)-vec2(t*2.1,t*.31))-.5)*(1.-smoothstep(.19,1.4,px));
    vec2 ripple=vec2(swell+.55*chop, .65*chop+.48*small+.32*swell);
    float sky=pow(1.-abs(ray.y),3.);
    vec3 color=material.rgb*light*(.89+.17*sky+.16*ripple.y);
    if(city){
        // Long, low ripples in sheltered water, with a tighter broken glint towards the sun.
        float fold=noise(q*vec2(.38,1.85)+vec2(swell,t*.78))-.5;
        float fine=mix(fold,chop,smoothstep(.28,1.55,px));
        ripple=vec2(.49*swell+.34*chop,.53*fine+.28*small+.23*swell);
        vec2 refl=reflectCity(ray,ripple,d);
        float glitter=pow(clamp(.49+ripple.y,0.,1.),3.85);
        vec3 halfAngle=normalize(SunDir-ray);
        vec2 tilt=vec2(.23*ripple.x,.25*ripple.y);
        float gleam=exp(-130.*dot(halfAngle.xz+tilt,halfAngle.xz+tilt));
        float sheen=pow(max(0.,dot(reflect(ray,vec3(0,1,0)),SunDir)),12.);
        float fresnel=pow(1.-abs(ray.y),2.1);
        vec3 water=mix(Water,vec3(.67,.716,.74),.128+.5*fresnel+.21*ripple.y);
        water=mix(water,Water*vec3(.82,.84,.90),refl.x*(.38+.37*fresnel));
        water+=vec3(1.,.806,.515)*(gleam*.58+sheen*(.065+.37*glitter))*(1.-.65*refl.x);
        water+=vec3(.93,.94,.92)*glitter*(.108+.10*fresnel);
        vec3 night=vec3(.014,.041,.083)+vec3(.07,.18,.30)*(.14+glitter);
        vec3 lights=mix(vec3(.26,.64,1.),vec3(1.,.59,.27),smoothstep(.32,.76,noise(p*.005+ray.xz*9.)));
        float bands=noise(ray.xz*53.+ripple.x*.84);
        float flicker=noise(p*vec2(2.13,.5)+t*.39);
        night+=refl.y*lights*(.058+glitter*1.9+flicker*.135)*(.22+1.13*bands);
        color=mix(night,water,day);
    }
    float fog=city?smoothstep(205.,3440.,d)*.46:smoothstep(Weather.z*.36,1800.,d);
    fragColor=vec4(mix(color,Haze,fog),alpha);
}

#version 150
uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform vec2 Airflow;
in vec2 volume;
uniform sampler2D Sampler2;
uniform float FlowTime;
in vec2 texCoord0;
in vec4 vertexColor;
in float aboveWater;
out vec4 fragColor;

float hash(vec2 p) {
    vec3 q = fract(p.xyx * vec3(.1031, .1030, .0973));
    q += dot(q, q.yzx + 33.33);
    return fract((q.x + q.y) * q.z);
}
float noise2d(vec2 p) {
    vec2 cell = floor(p), w = fract(p);
    w = w*w*(3.-2.*w);
    return mix(mix(hash(cell),hash(cell+vec2(1,0)),w.x),
               mix(hash(cell+vec2(0,1)),hash(cell+vec2(1)),w.x),w.y);
}
vec3 flame(float heat) {
    vec3 hot = vertexColor.rgb;
    vec3 ember = hot * vec3(.53,.028,.009);
    vec3 orange = hot * vec3(1.,.39,.065);
    return mix(mix(ember, orange, smoothstep(.05,.56,heat)),hot,smoothstep(.53,1.,heat));
}
// Two neighbouring z samples in a single filtered fetch. Each octave is advected upwards.
float field(vec3 p){
    vec3 a=floor(p),f=fract(p);
    f=f*f*(3.-2.*f);
    vec2 uv=a.xy+vec2(37.,17.)*a.z+f.xy;
    vec2 pair=textureLod(Sampler1,(mod(uv,256.)+.5)/256.,0.).rg;
    return mix(pair.x,pair.y,f.z);
}
vec4 oil(vec2 uv){
    bool surface=uv.x>16.;
    bool jet=!surface && uv.x>12.;
    float h=surface?0.:uv.y;
    vec2 xz=surface?(uv-vec2(17.5,.5))*2.:vec2(uv.x-(jet?14.:10.),volume.x);
    if(dot(xz,xz)>1.39)discard;
    float t=FlowTime+vertexColor.a*53.;
    float spread=jet?.103+.68*smoothstep(0.,.8,h):.92-.38*h;
    vec2 radial=xz-Airflow*(jet?.013:.033)*h*h;
    if(length(radial)>spread+.28)discard;
    vec3 p=vec3(radial.x,h,radial.y)* (jet?vec3(2.6,8.,2.6):vec3(2.85,5.4,2.85));
    p.x+=vertexColor.a*87.;
    float flow=t*(jet?4.9:1.52);
    p.y-=flow;
    vec3 warp=vec3(field(p*.73),field(p*.66+31.),field(p*.77-17.))-.5;
    p+=warp*vec3(1.43,.93,1.43);
    float large=field(p)-.5;
    p+=vec3(large,-large,large)*.83;
    float mid=field(p*2.16-vec3(.24,.68,-.14)*t)-.5;
    float detail=field(p*4.86+mid-vec3(.0,flow*.59,.0))-.5;
    float fine=field(p*10.8+detail)-.5;
    float roll=large+.57*mid+.39*detail+.18*fine;
    float r=length(radial+warp.xz*(jet?.47*h:.36*h))/spread;
    float fringe=(jet?smoothstep(.04,.47,h):.63+.69*h);
    float fuel=1.04-r*r*.93-h*(jet?.99:1.21)+roll*fringe*1.29;
    float density=smoothstep(-.06,.29,fuel)*(1.-smoothstep(.78,1.,h))*(1.-smoothstep(.98,1.18,length(xz)));
    if(surface)density*=1.-smoothstep(.78,1.,length(xz));
    else if(!jet)density*=smoothstep(0.,.115,h);
    if(density<.005)discard;
    float temp=clamp(fuel*.87+.16+.57*roll-.18*h,0.,1.);
    vec3 col=mix(vec3(.122,.053,.032),vec3(.87,.145,.018),smoothstep(.015,.26,temp));
    col=mix(col,vec3(1.,.503,.072),smoothstep(.23,.61,temp));
    col=mix(col,vertexColor.rgb,smoothstep(.58,.94,temp));
    float soot=smoothstep(.22,.87,h)*(1.-smoothstep(.0,.30,temp));
    col=mix(col,vec3(.084,.071,.069),soot);
    float alpha=surface?density:1.-exp(-density*(jet?13.:9.)/volume.y);
    return vec4(col,alpha);
}
void main() {
    vec2 uv=texCoord0;
    if(uv.x>8.){fragColor=oil(uv);return;}
    if (uv.x<=1.) {
        // White trails and smoke respond to sky light. The second atlas cell is emissive.
        vec4 pixel=texture(Sampler0,abs(uv))*vertexColor;
        if (uv.x<.5){
            pixel.a*=smoothstep(.0,14.,aboveWater);
            pixel.rgb*=texelFetch(Sampler2,ivec2(0,15),0).rgb;
        }
        fragColor=pixel;
        return;
    }
    float t=FlowTime+vertexColor.a*23.;
    if(uv.x>5.5){
        float u=2.*(uv.x-6.5), h=uv.y;
        float jetWidth=.132+.82*smoothstep(.0,.75,h);
        u/=jetWidth;
        vec2 p=vec2(u*2.4+vertexColor.a*29.,h*17.-t*6.9);
        float a=noise2d(p*.41);
        float b=noise2d(p+vec2(a*1.85,.2));
        float edge=abs(u+(a-.5)*h*.76);
        float detail=.28*noise2d(2.53*p)+.18*noise2d(5.19*p-t);
        float hot=1.30-1.36*h-edge*(.75+.26*h)+(.78*b+detail-.62)*(.38+1.39*h);
        float alpha=smoothstep(.0,.36,hot)*(1.-smoothstep(.69,1.,abs(u)))*(1.-smoothstep(.62,1.,h));
        fragColor=vec4(flame(hot-.1),alpha*.78);
        return;
    }
    if(uv.x>3.5){
        vec2 p=(uv-vec2(4.5,.5))*2.;
        float r=length(p);
        float flicker=noise2d(p*5.+vec2(.51,.83)*t)+.44*noise2d(p*13.-t)+.19*noise2d(p*32.+1.5*t);
        fragColor=vec4(flame(.03+.87*flicker-.23*r),1.-smoothstep(.77,1.,r+.16*(.75-flicker)));
        return;
    }
    float h=uv.y;
    float u=2.*(uv.x-2.5);
    // Advect fine curls faster than the broad, rising tongues.
    vec2 p=vec2(u*1.9+vertexColor.a*57.,h*3.9-t*2.6);
    float bend=noise2d(p*.61)-.5;
    p.x+=bend*(.88+1.31*h);
    float twist=noise2d(p*1.81-vec2(0.,t*.78))-.5;
    p+=vec2(.56,-.32)*twist;
    float shape=.52*noise2d(p)+.25*noise2d(p*2.17+vec2(0.,-t))+
                .15*noise2d(p*4.67)+.08*noise2d(p*9.13-t);
    float edge=abs(u+bend*(.31+.68*h)+.23*twist);
    float heat=.96-h*1.07-edge*(.71+.29*h)+(shape-.5)*1.65;
    float alpha=smoothstep(.025,.38,heat)*(1.-smoothstep(.68,.995,abs(u)));
    alpha*=smoothstep(0.,.13+.08*twist,h)*(1.-smoothstep(.74,1.,h));
    fragColor=vec4(flame(heat*.93+.31*(shape-.45)-.12*h),alpha*.91);
}
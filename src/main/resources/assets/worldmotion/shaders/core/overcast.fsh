#version 150
in vec3 ray;
out vec4 fragColor;
uniform vec3 Horizon, Storm, Sun;
uniform vec2 Drift;
uniform float Opacity,Day;
uniform vec3 SunDir;
uniform sampler2D Sampler0;

float hash(vec2 p){
    vec3 a=fract(vec3(p.xyx)*vec3(.1031,.1030,.0973));
    a+=dot(a,a.yzx+33.33);
    return fract((a.x+a.y)*a.z);
}
float cloud(vec2 p){
    vec2 i=floor(p),u=fract(p);
    u=u*u*(3.-2.*u);
    return mix(mix(hash(i),hash(i+vec2(1,0)),u.x),
               mix(hash(i+vec2(0,1)),hash(i+1.),u.x),u.y);
}
void main(){
    if(Opacity< -2.5){
        vec3 src=texelFetch(Sampler0,ivec2(gl_FragCoord.xy),0).rgb;
        float l=dot(src,vec3(.2126,.7152,.0722));
        float hot=smoothstep(.42,.78,src.r)*smoothstep(.24,.58,src.r-src.b);
        vec3 film=mix(vec3(l),src,.34);
        film=pow(max(film,vec3(0.)),vec3(1.19))*.49;
        film+=mix(vec3(.007,.013,.025),vec3(.035,.022,.017),smoothstep(.22,.74,l));
        fragColor=vec4(mix(src,film,Day*(1.-.82*hot)),1.);return;
    }
    if(Opacity< -1.){
        // Split the sunlit stone from the cool shade, without lifting the black point of dark glass.
        vec3 src=texelFetch(Sampler0,ivec2(gl_FragCoord.xy),0).rgb;
        float l=dot(src,vec3(.2126,.7152,.0722));
        float lit=smoothstep(.23,.68,l);
        vec3 film=mix(vec3(l),src,.88);
        film+=.235*(smoothstep(.04,.83,l)-l);
        film+=mix(vec3(-.026,.004,.036),vec3(.098,.049,-.006),lit)*smoothstep(.005,.20,l);
        float rim=pow(max(0.,dot(normalize(ray),SunDir)),9.);
        film+=vec3(.115,.070,.022)*rim*(.17+.83*lit);
        fragColor=vec4(mix(src,film,Day),1.);return;
    }
    if(Opacity<0.){fragColor=vec4(.105,.12,.145,-Opacity);return;}
    vec3 r=normalize(ray);
    vec2 p=r.xz*vec2(2.3,1.6)/max(r.y+.16,.10)-Drift;
    mat2 rot=mat2(1.68,1.27,-1.27,1.68);
    float n=0.;
    float w=.53;
    for(int i=0;i<5;i++){n+=cloud(p)*w; p=rot*p+19.4; w*=.49;}
    if(Opacity>1.){
        float br=max(0.,dot(r,normalize(vec3(-.85,.08,.53))));
        float height=smoothstep(-.055,.63,r.y+.22*(n-.47));
        float cover=smoothstep(.18,.84,n);
        vec3 high=Storm*mix(.80,1.29,1.-cover);
        vec3 low=mix(Horizon*.65,Horizon,.22+.78*pow(br,2.7));
        vec3 sky=mix(low,high,pow(height,.58));
        sky+=Sun*(.16*pow(br,8.)+.09*pow(br,32.))*(1.-cover*.74);
        fragColor=vec4(sky,Opacity-2.);return;
    }
    if(SunDir.y>0.){
        float s=max(0.,dot(r,SunDir));
        float high=smoothstep(-.025,.78,r.y);
        float detail=cloud(p*.19)*.064+cloud(p*.41)*.029;
        float cover=smoothstep(.45,.83,n+detail-.025);
        float edge=smoothstep(.25,.49,n)*(1.-smoothstep(.49,.63,n));
        vec3 blue=mix(Horizon,vec3(.185,.389,.555),pow(high,.65));
        vec3 clouds=mix(vec3(.945,.925,.882),Storm,cover)+detail*.58;
        clouds+=.05*edge+vec3(1.,.91,.75)*pow(s,8.)*.085;
        vec3 noon=mix(blue,clouds,smoothstep(.42,.569,n+detail*.62)*smoothstep(-.06,.29,r.y));
        float halo=.202*pow(s,12.)+.42*pow(s,124.)+1.95*pow(s,4060.);
        float streak=exp(-abs(r.y-SunDir.y)*187.)*pow(s,27.);
        noon+=Sun*(halo+.48*streak)*(1.-cover*.47);
        // Soft shoulder for clouds near the solar disc.
        noon=min(noon,.84)+.16*(1.-exp(-max(noon-.84,0.)*6.25));
        vec3 dark=mix(vec3(.065,.125,.20),vec3(.008,.028,.070),high);
        dark+=vec3(.083,.118,.141)*cover*(.30+.7*high)*smoothstep(-.02,.22,r.y);
        float sea=1.-smoothstep(-.076,.015,r.y);
        noon=mix(noon,vec3(.45,.56,.625),sea);
        dark=mix(dark,vec3(.029,.061,.102),sea);
        fragColor=vec4(mix(dark,noon,Day),Opacity);return;
    }
    float sun=max(0.,dot(r,normalize(vec3(-.75,.25,.73))));
    float veil=smoothstep(.0,.32,r.y);
    float occlusion=smoothstep(.24,.78,n);
    vec3 ash=mix(Horizon*1.04,Storm,.27+.73*occlusion);
    vec3 sky=mix(Horizon,ash,veil);
    sky+=Sun*(.30*pow(sun,7.)+.33*pow(sun,65.)+.8*pow(sun,1200.))*(1.-.71*occlusion)*smoothstep(-.06,.17,r.y);
    fragColor=vec4(sky,Opacity);
}

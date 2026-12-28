package top.tv90.worldmotion;

import java.util.List;
import java.util.HashMap;
import net.minecraft.core.BlockPos;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3d;

/** All vectors are XYZ. A preset can be combined with any placement or route. */
final class Scene {
    static final float[] ZERO={0,0,0};
    String save, server, dimension, sprites, bindings;
    transient Map<String,Binding> links=Map.of();
    int maxVoices=10;
    float[] wind=ZERO;
    Atmosphere atmosphere;
    static final class Atmosphere {
        String horizon, cloud, sun, terrain;
        String shaderProfile="default";
        boolean harbour(){return "harbour".equals(shaderProfile);}
        float shade;
        boolean terrainOnly, seamless, highPrecision;
        float fieldWaterY=32768f;
        float mistFloor=-32768f;
        float[] sunDirection, reflectionBounds;
        String water;
        String[] pavement;
        int streetMinY, streetMaxY;
    }
    Map<String,Model> models=Map.of();
    Map<String,Preset> presets;
    List<Placement> instances;
    List<Screen> screens=List.of();
    static final class Screen {
        String file, sound, block, binding;
        float[] pos, support;
        float yaw, width, height, distance, range, volume=1;
        float[] profile={0,0};
    }
    final transient Map<BlockPos,Panel> panels=new HashMap<>();

    static final class Model {
        String file, texture;
        String[] hide={};
        float[] rotate=ZERO, offset=ZERO;
        float scale=1, flutter;
        int minLight, mipLevels;
        boolean surfaceBias;
    }
    static final class Preset {
        String model;
        float distance, hysteresis;
        boolean anchorToChunk=true, distant;
        float[] spin=ZERO, swing=ZERO;
        float period=1, interval, duration;
        Route route;
        Trail trail;
        Plume plume;
        Fire fire;
        Pulse light;
        Audio sound;
    }
    static final class Placement {
        String type,binding;
        Panel panel;
        float[] pos, support, rotate=ZERO, outlet=ZERO;
        float phase, rate=1;
    }
    static final class Route {
        float[] delta;
        float speed, interval;
        float[][] keys;

        double duration(){return keys==null?length(delta)/speed:keys[keys.length-1][0];}
        void validate(String k){
            if(keys==null){
                vec(delta,k+".delta");
                require(speed>0 && length(delta)>0,k+".speed");
            }else{
                require(delta==null && speed==0 && keys.length>=2,k+".keys");
                for(int i=0;i<keys.length;i++){
                    float[] row=keys[i];
                    require(row!=null && row.length==4,k+".key");
                    for(float f:row)require(Float.isFinite(f) && (i>0 || f==0),k+".key");
                    if(i>0)require(row[0]>keys[i-1][0],k+".time");
                }
            }
            require(interval>=duration(),k+".interval");
        }
        // Time-keyed Hermite animation. Flatten extrema so the curve cannot overshoot a key.
        private double slope(int i,int axis){
            if(i==0)return 0;
            float[] l=keys[i-1],m=keys[i];
            double a=(m[axis]-l[axis])/(m[0]-l[0]);
            if(i==keys.length-1)return a;
            float[] r=keys[i+1];
            double b=(r[axis]-m[axis])/(r[0]-m[0]);
            return a*b<=0?0:2*a*b/(a+b);
        }
        void sample(double t,Vector3d pos,Vector3d vel){
            if(keys==null){
                vel.set(delta[0],delta[1],delta[2]).div(duration());
                pos.set(vel).mul(t);
                return;
            }
            int i=0;
            while(i+2<keys.length && keys[i+1][0]<t)i++;
            float[] a=keys[i],b=keys[i+1];
            double dt=b[0]-a[0],u=(t-a[0])/dt;
            for(int axis=1;axis<=3;axis++){
                double m=slope(i,axis)*dt,n=slope(i+1,axis)*dt,d=b[axis]-a[axis];
                double c=3*d-2*m-n,e=m+n-2*d;
                pos.setComponent(axis-1,a[axis]+u*(m+u*(c+u*e)));
                vel.setComponent(axis-1,(m+u*(2*c+u*3*e))/dt);
            }
        }
    }
    static final class Trail {
        float separation, behind, width, seconds, opacity, mist;
        int segments;
        String color;
    }
    static final class Plume {
        float height, width, seconds, opacity, spread, baseWidth, bend, windScale=1;
        String color, endColor;
        int count;
    }
    static final class Fire {
        float radius, height;
        boolean jet,volume;
        String color;
        int count;
    }
    static final class Pulse {
        float[] offset=ZERO;
        float period, radius, duty, minimum;
        String color;
    }
    static final class Audio {
        String id;
        float volume, range, pitch=1, doppler;
        boolean relative;
    }

    private static void require(boolean ok,String key) {
        if(!ok)throw new IllegalArgumentException("Invalid "+key);
    }
    private static void vec(float[] a,String key){
        require(a!=null && a.length==3 && Float.isFinite(a[0]) && Float.isFinite(a[1]) && Float.isFinite(a[2]),key);
    }
    static int rgb(String color){
        require(color!=null && color.matches("#[0-9a-fA-F]{6}"),"color");
        return Integer.parseInt(color.substring(1),16);
    }
    static double length(float[] a){return Math.hypot(a[0],Math.hypot(a[1],a[2]));}

    void validate(){
        require((save!=null && !save.isBlank()) || (server!=null && !server.isBlank()),"world binding");
        require(ResourceLocation.tryParse(dimension)!=null,"dimension");
        require(maxVoices>=0 && maxVoices<=64,"maxVoices");
        vec(wind,"wind");
        if(atmosphere!=null){
            var a=atmosphere;
            require("default".equals(a.shaderProfile) || a.harbour(),"atmosphere.shaderProfile");
            if(a.sunDirection!=null){
                vec(a.sunDirection,"sunDirection");
                require(a.sunDirection[1]>0,"sunDirection.y");
            }
            if(a.water!=null)rgb(a.water);
            if(a.reflectionBounds!=null){
                vec(a.reflectionBounds,"reflectionBounds");
                require(a.reflectionBounds[2]>0,"reflectionBounds.size");
            }
            if(a.pavement!=null){
                require(a.sunDirection!=null&&a.streetMinY<=a.streetMaxY,"pavement");
                for(String id:a.pavement)require(ResourceLocation.tryParse(id)!=null,"pavement block");
            }
            rgb(atmosphere.horizon);rgb(atmosphere.cloud);rgb(atmosphere.sun);
            require(atmosphere.shade>=0 && atmosphere.shade<=.65f,"atmosphere.shade");
        }
        for(Screen s:screens){
            require(s.binding==null || links.containsKey(s.binding),"screen.binding "+s.binding);
            vec(s.pos,"screen.pos");vec(s.support,"screen.support");
            require(s.profile.length>=2 && s.profile.length<=1025,"screen.profile");
            for(float offset:s.profile)require(Float.isFinite(offset),"screen.profile depth");
            require(ResourceLocation.tryParse(s.file)!=null && ResourceLocation.tryParse(s.sound)!=null
                && ResourceLocation.tryParse(s.block)!=null,"screen resources");
            require(Float.isFinite(s.yaw) && s.width>0 && s.height>0 && s.distance>=s.range
                && s.range>0 && s.volume>=0 && s.volume<=1,"screen scale and audio");
        }
        for(Model m:models.values()){
            require(ResourceLocation.tryParse(m.file)!=null && ResourceLocation.tryParse(m.texture)!=null && m.scale>0,"model");
            require(m.flutter>=0 && m.minLight>=0 && m.minLight<=15 && m.mipLevels>=0 && m.mipLevels<=10,"model appearance");
            vec(m.rotate,"model.rotate"); vec(m.offset,"model.offset");
        }
        for(var entry:presets.entrySet()){
            Preset p=entry.getValue();String k=entry.getKey();
            require(p.distance>0 && p.hysteresis>=0 && p.hysteresis<=p.distance && p.period>0 && (p.model==null || models.containsKey(p.model)),k);
            vec(p.spin,k+".spin");vec(p.swing,k+".swing");
            if(p.plume!=null||p.trail!=null||p.light!=null||p.fire!=null)
                require(sprites!=null&&ResourceLocation.tryParse(sprites)!=null,"sprites");
            if(p.route!=null)p.route.validate(k+".route");
            if(p.interval!=0 || p.duration!=0)
                require(p.route==null && p.duration>0 && p.duration<=p.interval &&
                    (p.plume==null || p.plume.seconds<=p.duration),k+".duration");
            if(p.trail!=null){
                Trail l=p.trail;rgb(l.color);
                require(p.route!=null && l.seconds>0 && l.seconds+p.route.duration()<=p.route.interval && l.mist>=0 && l.mist<=1
                    && l.width>0 && l.segments>=2 && l.segments<=256 && l.opacity>0 && l.opacity<=1,k+".trail");
            }
            if(p.plume!=null){
                Plume f=p.plume;rgb(f.color);rgb(f.endColor);
                require(f.bend>=0 && f.bend<=1 && f.baseWidth>=0 && f.baseWidth<=f.width && f.windScale>=0 && f.count>0 && f.count<=512 && f.width>0 && f.seconds>0 && f.opacity>0 && f.opacity<=1,k+".plume");
            }
            if(p.fire!=null){
                Fire f=p.fire;rgb(f.color);
                require(f.radius>0 && f.height>0 && f.count>0 && f.count<=128,k+".fire");
            }
            if(p.light!=null){
                Pulse l=p.light;vec(l.offset,k+".offset");rgb(l.color);
                require(l.period>0 && l.radius>0 && l.duty>0 && l.duty<=1 && l.minimum>=0 && l.minimum<=1,k+".light");
            }
            if(p.sound!=null){
                Audio a=p.sound;
                require(ResourceLocation.tryParse(a.id)!=null && a.range>0 && a.volume>=0 && a.volume<=1 && a.pitch>0 && a.doppler>=0 && a.doppler<=1,k+".sound");
            }
        }
        for(Placement i:instances){
            require(presets.containsKey(i.type) && i.rate>0 && Float.isFinite(i.phase),i.type);
            if(i.support!=null)vec(i.support,i.type+".support");
            require(i.binding==null || links.containsKey(i.binding),i.type+".binding "+i.binding);
            if(i.panel!=null){
                i.panel.register(panels,i.support);
                i.panel.breakTogether=i.binding==null || "any".equals(links.get(i.binding).removeOn);
            }
            vec(i.outlet,i.type+".outlet");vec(i.pos,i.type+".pos");vec(i.rotate,i.type+".rotate");
        }
    }
}

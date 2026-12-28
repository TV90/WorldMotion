package top.tv90.worldmotion;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;
import static top.tv90.worldmotion.Mesh.rad;

final class Actor {
    final Scene.Preset p;
    final Scene.Placement at;
    final Mesh mesh;
    final BlockPos support;
    final Binding.State binding;
    final int smokeA, smokeB, pulseColor, trailColor, fireColor;
    final double duration,interval;
    final Vector3d offset=new Vector3d(),velocity=new Vector3d();
    double x,y,z,t,age,dist,gain;
    boolean loaded,active,draw;
    // Keep only the current generation of each puff, never a history of seeds.
    final SmokeSeed[] puffs;
    static final class SmokeSeed {
        double seed=Double.NaN,spread,dx,dz,offsetX,offsetY,rise,size;
        void set(double value,boolean burst){
            if(seed==value)return;
            seed=value;
            spread=.25+.45*(.5+.5*Math.sin(seed*2.631));
            dx=Math.cos(seed);dz=Math.sin(seed);
            offsetX=Math.cos(seed*2);offsetY=Math.sin(seed*4);
            if(burst){rise=.55+.45*Math.sin(seed*.79);size=.75+.25*Math.cos(seed*1.51);}
        }
    }
    Voice voice;
    long lastPlay=-100;
    Actor(Scene.Preset preset, Scene.Placement item,Mesh model,Binding.State binding){
        this.binding=binding;
        p=preset;at=item;mesh=model;
        puffs=p.plume==null?null:new SmokeSeed[p.plume.count];
        support=at.support==null?null:BlockPos.containing(at.support[0],at.support[1],at.support[2]);
        duration=p.route==null?p.duration:p.route.duration();
        interval=p.route==null?p.interval:p.route.interval;
        fireColor=p.fire==null?0:Scene.rgb(p.fire.color);
        smokeA=p.plume==null?0:Scene.rgb(p.plume.color);
        smokeB=p.plume==null?0:Scene.rgb(p.plume.endColor);
        pulseColor=p.light==null?0:Scene.rgb(p.light.color);
        trailColor=p.trail==null?0:Scene.rgb(p.trail.color);
    }
    void sample(double time,Vec3 eye,Minecraft mc){
        t=time*at.rate+at.phase;
        age=interval==0?0:t-Math.floor(t/interval)*interval;
        active=interval==0||age<duration;
        if(p.route!=null && (active || p.trail!=null && age<duration+p.trail.seconds))
            p.route.sample(Math.min(age,duration),offset,velocity);
        x=at.pos[0]+offset.x;y=at.pos[1]+offset.y;z=at.pos[2]+offset.z;
        dist=Math.sqrt(eye.distanceToSqr(x,y,z));
        // Sound and drifting particles must not depend on whether their base is in the camera frustum.
        loaded=true;
        // A remote mast has no client chunk. Only trust it when outside the compiled area.
        if(p.distant && support!=null && binding==null && at.panel==null
                && (!mc.level.getChunkSource().hasChunk(support.getX()>>4,support.getZ()>>4)
                    || !mc.levelRenderer.isChunkCompiled(support))){
            double r=16.*Math.max(1,mc.options.getEffectiveRenderDistance()-2);
            loaded=(x-eye.x)*(x-eye.x)+(z-eye.z)*(z-eye.z)>r*r;
            draw=loaded && active && dist<=p.distance+(draw?p.hysteresis:0);
            return;
        }
        if(p.anchorToChunk && !p.distant){
            double limit=16.*Math.max(1,mc.options.getEffectiveRenderDistance()-1);
            double rx=x-eye.x,rz=z-eye.z;
            loaded=rx*rx+rz*rz<limit*limit && mc.level.getChunkSource().hasChunk(((int)Math.floor(x))>>4,((int)Math.floor(z))>>4);
        }
        if(binding!=null)loaded&=binding.visible;
        else if(loaded && support!=null)
            loaded=mc.level.getChunkSource().hasChunk(support.getX()>>4,support.getZ()>>4) && (at.panel==null?!mc.level.isEmptyBlock(support):at.panel.matches(mc.level,support));
        double limit=p.distance+(draw?p.hysteresis:0);
        draw=loaded && active && dist<=limit && (support==null || mc.levelRenderer.isChunkCompiled(support));
    }
    void pose(Matrix4f m, Vec3 eye){
        orientation(m.translate((float)(x-eye.x),(float)(y-eye.y),(float)(z-eye.z)),t,velocity);
    }
    void orientation(Matrix4f m,double t,Vector3d v){
        double vx=v.x,vy=v.y,vz=v.z;
        if(p.route!=null && p.route.keys!=null && v.lengthSquared()==0){
            float[] first=p.route.keys[1];
            vx=first[1];vy=first[2];vz=first[3];
        }
        float yaw=(float)Math.atan2(vx,vz);
        float pitch=(float)-Math.atan2(vy,Math.hypot(vx,vz));
        double w=Math.sin(t*Math.PI*2/p.period);
        m.rotateYXZ(yaw,pitch,0)
            .rotateYXZ(rad(at.rotate[1]),rad(at.rotate[0]),rad(at.rotate[2]))
            .rotateYXZ(rad((p.spin[1]*t)%360+p.swing[1]*w),rad((p.spin[0]*t)%360+p.swing[0]*w),rad((p.spin[2]*t)%360+p.swing[2]*w));
    }
}
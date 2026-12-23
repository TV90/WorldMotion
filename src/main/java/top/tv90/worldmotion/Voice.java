package top.tv90.worldmotion;

import java.util.Comparator;
import java.util.ArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

final class Voice extends AbstractTickableSoundInstance {
    private static final Comparator<Actor> PRIORITY=Comparator.comparingDouble((Actor a)->a.gain).reversed();
    private Voice(Scene.Audio cfg){
        super(SoundEvent.createVariableRangeEvent(ResourceLocation.parse(cfg.id)),SoundSource.AMBIENT,RandomSource.create());
        looping=true;relative=cfg.relative;attenuation=Attenuation.NONE;
    }
    // Only the client tick mutates the audio mix, independently of render FPS.
    public void tick(){}
    static void mix(Minecraft mc,Actor[] actors,ArrayList<Actor> voices,int cap){
        var level=mc.level;var eye=mc.gameRenderer.getMainCamera().getPosition();
        long tick=level.getGameTime();
        voices.clear();
        for(Actor a:actors){
            Scene.Audio cfg=a.p.sound;
            if(cfg==null)continue;
            a.sample(tick/20.,eye,mc);
            double u=cfg.relative?0:a.dist/cfg.range;
            a.gain=a.active&&a.loaded&&u<1?cfg.volume*(1-u)*(1-u):0;
            if(a.gain>.002)voices.add(a);
            else stop(a);
        }
        voices.sort(PRIORITY);
        var manager=mc.getSoundManager();
        for(int i=0;i<voices.size();i++){
            Actor a=voices.get(i);
            if(i>=cap){stop(a);continue;}
            Scene.Audio cfg=a.p.sound;
            if(a.voice!=null && tick-a.lastPlay>20 && !manager.isActive(a.voice))stop(a);
            boolean start=a.voice==null;
            if(start){
                if(tick-a.lastPlay<30 || (a.p.interval>0 && a.age>.25))continue;
                a.lastPlay=tick;
                a.voice=new Voice(cfg);
            }
            var s=a.voice;
            if(!cfg.relative){
                s.x=a.x;s.y=a.y;s.z=a.z;
            }
            var v=a.velocity;
            double speed=a.p.route==null?0:((a.x-eye.x)*v.x+(a.y-eye.y)*v.y+(a.z-eye.z)*v.z)/(Math.max(a.dist,1)*Math.max(.001,v.length()));
            s.pitch=(float)Math.max(.5,Math.min(2,cfg.pitch*(1-cfg.doppler*speed)));
            s.volume+=(a.gain-s.volume)*(start?1:.35);
            if(start)manager.play(s);
        }
    }
    static void stop(Actor a){
        if(a.voice!=null){a.voice.stop();a.voice=null;}
    }
}
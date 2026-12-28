package top.tv90.worldmotion;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3d;

/** One translucent batch. Trail history is evaluated analytically, independent of loaded ticks. */
final class Effects implements AutoCloseable {
    private final BufferBuilder out=new BufferBuilder(262144);
    static ShaderInstance shader;
    private static final Comparator<Actor> BACK_FIRST=Comparator.comparingDouble((Actor a)->a.dist).reversed();
    private final ArrayList<Actor> layers=new ArrayList<>();
    private final VertexBuffer gpu;
    private final ResourceLocation sprites;
    private DynamicTexture noise;
    // A filtered RG pair samples two adjacent depth planes of a periodic 3D noise field.
    private static DynamicTexture noiseTile(){
        var tex=new DynamicTexture(256,256,false);
        var img=tex.getPixels();
        var random=new java.util.Random(6617);
        byte[] samples=new byte[65536];
        random.nextBytes(samples);
        for(int j=0;j<256;j++)for(int i=0;i<256;i++){
            int a=samples[(j<<8)+i]&255,b=samples[(((j+17)&255)<<8)+((i+37)&255)]&255;
            img.setPixelRGBA(i,j,0xff000000|(b<<8)|a);
        }
        tex.upload();tex.setFilter(true,false);
        return tex;
    }

    Effects(ResourceManager resources,String atlas) throws IOException {
        sprites=atlas==null?null:ResourceLocation.parse(atlas);
        if(sprites!=null)resources.getResourceOrThrow(sprites);
        gpu=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
    }
    private final Matrix4f history=new Matrix4f();
    private final Vector3d past=new Vector3d(),velocity=new Vector3d();
    private Matrix4f view;
    private final Matrix4f clip=new Matrix4f();
    private final org.joml.FrustumIntersection sides=new org.joml.FrustumIntersection();
    private Vec3 eye;
    private float[] wind;
    private float x,y,z;

    void render(Actor[] actors,float[] airflow,Vec3 origin,Matrix4f camera,Matrix4f proj,Matrix4f pose,double time,boolean horizon,float floor){
        if(sprites==null||shader==null)return;
        view=camera;eye=origin;wind=airflow;
        // soft.vsh remaps depth at the horizon. Test only the screen edges, never the far plane.
        clip.set(proj).mul(RenderSystem.getModelViewMatrix());
        clip.m02(0).m12(0).m22(0).m32(0);
        sides.set(clip,false);
        out.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX_LIGHTMAP_COLOR);
        // A nearby plume must obscure the fire of any tank behind it.
        layers.clear();
        for(var a:actors){
            if(a.p.trail!=null && a.loaded && a.age<a.duration+a.p.trail.seconds)trail(a);
            if(a.draw && (a.p.plume!=null||a.p.fire!=null||a.p.light!=null))layers.add(a);
        }
        layers.sort(BACK_FIRST);
        for(var a:layers){
            if(a.p.plume!=null)cloud(a,proj);
            if(a.p.fire!=null)fire(a,proj);
            if(a.p.light!=null){
                Scene.Pulse l=a.p.light;
                double u=a.t/l.period;
                double k=(u-Math.floor(u))/l.duty;
                if(k<1||l.minimum>0){
                    a.pose(pose.set(view),eye);
                    pose.translate(l.offset[0],l.offset[1],l.offset[2]);
                    x=pose.m30();y=pose.m31();z=pose.m32();
                    float f=l.minimum+(1-l.minimum)*(float)Math.sin(Math.PI*Math.min(1,k));
                    sprite(l.radius*2.4f,a.pulseColor,.45f*f,.5f);
                    sprite(l.radius,a.pulseColor,f,.5f);
                    sprite(l.radius*.45f,blend(a.pulseColor,0xffffff,.8),f,.5f);
                }
            }
        }
        var data=out.endOrDiscardIfEmpty();
        if(data==null)return;
        RenderSystem.setShaderTexture(0,sprites);
        gpu.bind();gpu.upload(data);
        shader.safeGetUniform("HorizonDepth").set(horizon?1f:0f);
        // Sprite vertices are already in camera space. Transform the horizontal water plane to match.
        float h=(float)eye.y-floor-view.m10()*view.m30()-view.m11()*view.m31()-view.m12()*view.m32();
        shader.safeGetUniform("WaterPlane").set(view.m10(),view.m11(),view.m12(),h);
        shader.safeGetUniform("FlowTime").set((float)(time%4096));
        shader.safeGetUniform("Airflow").set(wind[0],wind[2]);
        int saved=RenderSystem.getShaderTexture(1);
        try{
            if(noise!=null)RenderSystem.setShaderTexture(1,noise.getId());
            gpu.drawWithShader(RenderSystem.getModelViewMatrix(),proj,shader);
        }finally{RenderSystem.setShaderTexture(1,saved);}
    }
    private void point(double u,double v,double w){
        u-=eye.x;v-=eye.y;w-=eye.z;
        x=(float)(view.m00()*u+view.m10()*v+view.m20()*w+view.m30());
        y=(float)(view.m01()*u+view.m11()*v+view.m21()*w+view.m31());
        z=(float)(view.m02()*u+view.m12()*v+view.m22()*w+view.m32());
    }
    private void put(float px,float py,float pz,int rgb,float alpha){
        out.vertex(px,py,pz).uv(-.75f,.5f).uv2(0,0).color(rgb>>16,(rgb>>8)&255,rgb&255,(int)(255*alpha)).endVertex();
    }
    // The two cells of the atlas hold a plume and a glow. The glow's centre is solid white.
    private void sprite(float r,int rgb,float alpha,float u){
        if(z>=0 || alpha<.004 || !sides.testAab(x-r,y-r,z,x+r,y+r,z))return;
        int red=rgb>>16,green=rgb>>8&255,blue=rgb&255,a=(int)(255*alpha);
        out.vertex(x-r,y-r,z).uv(u,1).uv2(0,0).color(red,green,blue,a).endVertex();
        out.vertex(x+r,y-r,z).uv(u+.5f,1).uv2(0,0).color(red,green,blue,a).endVertex();
        out.vertex(x+r,y+r,z).uv(u+.5f,0).uv2(0,0).color(red,green,blue,a).endVertex();
        out.vertex(x-r,y+r,z).uv(u,0).uv2(0,0).color(red,green,blue,a).endVertex();
    }
    private static int blend(int a,int b,double t){
        int v=0;
        for(int k=0;k<=16;k+=8)v|=((int)(((a>>k)&255)*(1-t)+((b>>k)&255)*t))<<k;
        return v;
    }
    private void cloud(Actor a,Matrix4f proj){
        var p=a.p.plume;
        double clock=a.t/p.seconds;
        double lifetime=p.seconds*p.windScale;
        double wx=wind[0]*lifetime,wy=p.height+wind[1]*lifetime,wz=wind[2]*lifetime;
        float[] exit=a.at.outlet;
        double reach=Scene.length(exit);
        point(a.x+(wx+exit[0])*.5,a.y+(wy+exit[1])*.5,a.z+(wz+exit[2])*.5);
        double radius=.5*(reach+Math.sqrt(wx*wx+wy*wy+wz*wz))+p.width*(1.2*p.spread+1.2);
        if(z>radius||(Math.abs(x)-radius)*proj.m00()>radius-z||(Math.abs(y)-radius)*proj.m11()>radius-z)return;
        int stride=a.dist>p.width*44?4:a.dist>p.width*24?2:1;
        double base=p.baseWidth>0?p.baseWidth:.19*p.width;
        double travel=Math.hypot(reach,wy),density=p.opacity*Math.sqrt(stride);
        for(int j=0;j<p.count;j+=stride){
            double u=clock+j/(double)p.count;
            double seed=Math.floor(u)*17+j*67+a.at.pos[2];
            if(a.p.interval>0){
                u=(a.age-(a.duration-p.seconds)*j/p.count)/p.seconds;
                if(u<0 || u>=1)continue;
                seed=j*67+a.at.pos[2];
            }else u-=Math.floor(u);
            // Each puff keeps its launch direction. Only the wind translates the column.
            var puff=a.puffs[j];
            if(puff==null)a.puffs[j]=puff=new Actor.SmokeSeed();
            puff.set(seed,a.p.interval>0);
            // Carry smoke through the opening before buoyancy and wind take over.
            double pass=reach==0?1:Math.min(1,u*travel/reach);
            double advance=pass*(2-pass);
            double rise=u*pass*pass;
            if(a.p.interval>0){
                // A short burst spreads outward in uneven drifting tufts.
                rise*=puff.rise;
            }
            double r=base+(p.width-base)*(reach==0?Math.sqrt(u)*(.78+.22*u):Math.pow(rise,.72));
            double lateral=r*p.spread*puff.spread;
            if(a.p.interval>0){
                lateral*=1+1.6*Math.min(1,u*5);
                r*=puff.size;
            }
            double dx=lateral*puff.dx,dz=lateral*puff.dz;
            // Hot exhaust rises first. The crosswind takes over as the plume cools.
            double bend=p.bend*rise*(1-rise), drift=rise-bend;
            point(a.x+exit[0]*advance+wx*drift+dx,a.y+exit[1]*advance+wy*(rise+bend),a.z+exit[2]*advance+wz*drift+dz);
            // Bound both billboards including the secondary puff's lateral offset.
            float extent=(float)(1.2*r);
            if(z>0 || !sides.testAab(x-extent,y-extent,z,x+extent,y+extent,z))continue;
            float alpha=(float)(Math.min(1,density*Math.min(1,reach==0?10*u+.2:2.7*pass)*Math.pow(1-u,1.16)));
            int c=blend(a.smokeA,a.smokeB,Math.min(1,Math.max(0,u+.19*Math.sin(seed+a.t*.22))));
            sprite((float)(r*(.9+.27*Math.cos(seed*7+u*7))),c,alpha,0);
            if(stride==1){
                x+=.57*r*puff.offsetX; y+=r*.39*puff.offsetY;
                sprite((float)(r*.49),c,alpha*.68f,0);
            }
        }
    }
    // UV ranges 2..3 and 4..5 select upright flame sheets and a horizontal pool in the same batch.
    private void flameVertex(double px,double py,double pz,float u,float v,int color,int phase){
        point(px,py,pz);
        out.vertex(x,y,z).uv(u,v).uv2(0,0).color(color>>16,(color>>8)&255,color&255,phase).endVertex();
    }
    private void fire(Actor a,Matrix4f proj){
        Scene.Fire f=a.p.fire;
        double r=f.radius,h=f.height;
        point(a.x,a.y+h*.5,a.z);
        double bound=r*1.35+h*.5;
        if(z>bound||(Math.abs(x)-bound)*proj.m00()>bound-z||(Math.abs(y)-bound)*proj.m11()>bound-z)return;
        int color=a.fireColor;
        int phase=(int)(a.at.phase*139)&255;
        if(f.volume){
            if(!f.jet){
                // The burning surface shares its noise and coordinates with the rising flame.
                flameVertex(a.x-r,a.y,a.z-r,17,0,color,phase);
                flameVertex(a.x+r,a.y,a.z-r,18,0,color,phase);
                flameVertex(a.x+r,a.y,a.z+r,18,1,color,phase);
                flameVertex(a.x-r,a.y,a.z+r,17,1,color,phase);
            }
            volume(a,phase);
            return;
        }
        if(f.jet){
            // Taper to the nozzle. UV 6..7 carries a fast, narrow plume without a surface disk.
            double vx=view.m00(),vz=view.m20(),norm=Math.max(.001,Math.hypot(vx,vz));
            vx/=norm;vz/=norm;
            for(int j=0;j<f.count;j++){
                double w=r*(1-.48*j/f.count);
                double y=a.y+h*(1+.09*Math.sin(j*7+a.t*3.5)-.25*j/f.count);
                double sway=w*.28*Math.cos(j*5+a.t*1.9);
                int ph=(phase+71*j)&255;
                flameVertex(a.x-w*vx,a.y,a.z-w*vz,6,0,color,ph);
                flameVertex(a.x+w*vx,a.y,a.z+w*vz,7,0,color,ph);
                flameVertex(a.x+(sway+w)*vx,y,a.z+(sway+w)*vz,7,1,color,ph);
                flameVertex(a.x+(sway-w)*vx,y,a.z+(sway-w)*vz,6,1,color,ph);
            }
            return;
        }
        flameVertex(a.x-r,a.y,a.z-r,4,0,color,phase);
        flameVertex(a.x+r,a.y,a.z-r,5,0,color,phase);
        flameVertex(a.x+r,a.y,a.z+r,5,1,color,phase);
        flameVertex(a.x-r,a.y,a.z+r,4,1,color,phase);
        // The sheets stay vertical so they do not tilt into the rim when looking down.
        double rx=view.m00(),rz=view.m20(),len=Math.max(.001,Math.hypot(rx,rz));
        rx/=len;rz/=len;
        for(int i=0;i<f.count;i++){
            double seed=i*2.39996323+a.at.phase;
            double d=Math.sqrt((i+.5)/f.count);
            double px=a.x+.87*r*d*Math.cos(seed),pz=a.z+.87*r*d*Math.sin(seed);
            // Fade on the surface. A buried sheet would be sliced off by the depth buffer.
            double py=a.y;
            double w=r*(.23+.059*Math.cos(seed*3.4));
            double top=py+h*(1.10-.40*d*d)*(.94+.16*Math.sin(3.4*a.t+seed)+.10*Math.sin(6.3*a.t-seed*2.3));
            double dx=w*rx,dz=w*rz;
            int shift=(phase+i*97)&255;
            flameVertex(px-dx,py,pz-dz,2,0,color,shift);
            flameVertex(px+dx,py,pz+dz,3,0,color,shift);
            flameVertex(px+dx,top,pz+dz,3,1,color,shift);
            flameVertex(px-dx,top,pz-dz,2,1,color,shift);
        }
        // Keep the transparent lower edge of the halo on the floor, even from a steep angle.
        double dx=rx*r*1.53,dz=rz*r*1.53,top=a.y+h*1.38;
        int glow=blend(color,0xff560c,.78),strength=(int)(255*(.51+.05*Math.sin(a.t*5.4)));
        flameVertex(a.x-dx,a.y,a.z-dz,.5f,1,glow,strength);
        flameVertex(a.x+dx,a.y,a.z+dz,1,1,glow,strength);
        flameVertex(a.x+dx,top,a.z+dz,1,0,glow,strength);
        flameVertex(a.x-dx,top,a.z-dz,.5f,0,glow,strength);
    }
    private void volumePoint(Actor a,double u,double h,double v,int phase,int layers){
        var f=a.p.fire;
        point(a.x+u*f.radius,a.y+h*f.height,a.z+v*f.radius);
        int c=a.fireColor;
        out.vertex(x,y,z).uv((float)(u+(f.jet?14:10)),(float)h)
            .uv2((int)Math.round((v+2)*4096),layers)
            .color(c>>16,(c>>8)&255,c&255,phase).endVertex();
    }
    // Back-to-front cross sections of one shared flame volume. Depth testing stays per slice.
    private void volume(Actor a,int phase){
        if(noise==null)noise=noiseTile();
        Scene.Fire f=a.p.fire;
        double dx=eye.x-a.x,dz=eye.z-a.z,dy=eye.y-a.y-f.height*.5;
        double distance=Math.max(.001,Math.hypot(dx,dz));
        boolean vertical=Math.abs(dy)*2*f.radius>distance*f.height;
        dx/=distance;dz/=distance;
        int n=Math.max(7,Math.min(40,f.count)/(a.dist>f.radius*34?3:a.dist>f.radius*16?2:1));
        for(int j=0;j<n;j++){
            double s=(j+.5)/n;
            if(vertical){
                double h=dy>=0?s:1-s;
                volumePoint(a,-1.2,h,-1.2,phase,n);
                volumePoint(a,1.2,h,-1.2,phase,n);
                volumePoint(a,1.2,h,1.2,phase,n);
                volumePoint(a,-1.2,h,1.2,phase,n);
            }else{
                double x=(s-.5)*2.4*dx,z=(s-.5)*2.4*dz;
                double u=1.2*dz,v=-1.2*dx;
                volumePoint(a,x-u,0,z-v,phase,n);
                volumePoint(a,x+u,0,z+v,phase,n);
                volumePoint(a,x+u,1,z+v,phase,n);
                volumePoint(a,x-u,1,z-v,phase,n);
            }
        }
    }
    private void trail(Actor a){
        Scene.Trail p=a.p.trail;
        var path=a.p.route;
        double start=Math.max(0,a.age-a.duration),end=Math.min(p.seconds,a.age);
        if(start>=end || path.keys==null && a.dist>a.p.distance+end*path.speed+p.behind)return;
        for(int side=p.separation==0?0:-1;side<=1;side+=2){
            float px=0,py=0,pz=0,pr=0,pa=0,prevX=0,prevY=0;
            for(int j=0;j<=p.segments;j++){
                double seconds=start+(end-start)*j/p.segments;
                double u=seconds/p.seconds;
                double when=a.age-seconds;
                path.sample(when,past,velocity);
                a.orientation(history.identity(),a.t-seconds,velocity);
                double drift=seconds*u;
                double lateral=side*p.separation*.5+Math.sin(when*4.8+side)*u*p.width*(p.mist>0?.10:.26);
                history.translate((float)lateral,0,-p.behind);
                double ax=a.at.pos[0]+past.x+history.m30()+wind[0]*drift;
                double ay=a.at.pos[1]+past.y+history.m31()+Math.sin(when*3.5)*u*p.width*.15+wind[1]*drift;
                double az=a.at.pos[2]+past.z+history.m32()+wind[2]*drift;
                point(ax,ay,az);
                float radius=(float)(p.width*(.08+.92*u));
                double fade=Math.min(1,Math.max(0,8*(1-Math.sqrt(eye.distanceToSqr(ax,ay,az))/a.p.distance)));
                float alpha=(float)(p.opacity*(1-u)*(1-u)*fade);
                // Leave the mist at the time of emission as the moving model turns away.
                if(p.mist>0 && alpha>0){
                    float r=(float)(p.width*(.19+.88*Math.sqrt(u))*(.91+.19*Math.sin(when*31)+.12*Math.cos(when*18)));
                    sprite(r,a.trailColor,(float)(alpha*p.mist*(end-start)/p.seconds),0);
                }
                double tx=view.m00()*velocity.x+view.m10()*velocity.y+view.m20()*velocity.z;
                double ty=view.m01()*velocity.x+view.m11()*velocity.y+view.m21()*velocity.z;
                double mag=Math.hypot(tx,ty);
                float wx=mag<.01?prevX:(float)(-ty/mag),wy=mag<.01?prevY:(float)(tx/mag);
                if(wx*prevX+wy*prevY<0){wx=-wx;wy=-wy;}
                if(j>0 && (pz<0||z<0)){
                    for(int edge=-1;edge<=1;edge+=2){
                        float dx=wx*edge,dy=wy*edge;
                        put(px,py,pz,a.trailColor,pa); put(x,y,z,a.trailColor,alpha);
                        put(x+dx*radius,y+dy*radius,z,a.trailColor,0); put(px+prevX*edge*pr,py+prevY*edge*pr,pz,a.trailColor,0);
                    }
                }
                px=x;py=y;pz=z;pr=radius;pa=alpha;prevX=wx;prevY=wy;
            }
        }
    }
    public void close(){if(noise!=null)noise.close();gpu.close();}
}
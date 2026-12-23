package top.tv90.worldmotion;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.nio.ByteOrder;

/** An indexed JPEG reel. Only decode the current frame, with at most one worker per visible panel. */
final class MovieScreen implements AutoCloseable {
    private final Scene.Screen spec;
    private final Vec3 center,normal;
    private final BlockPos anchor;
    private final Block block;
    private final Binding.State binding;
    private final AABB bounds;
    private final Matrix4f pose=new Matrix4f();
    private final float yaw;
    private Track track;
    private boolean present,failed;
    private long epoch,pause,retry;
    private CompletableFuture<Reel> opening;
    private CompletableFuture<Integer> decoding;
    private Reel reel;
    private int shown=-1;
    private DynamicTexture texture;
    private VertexBuffer face;

    MovieScreen(Scene.Screen s,Binding.State binding){
        this.binding=binding;
        spec=s;
        center=new Vec3(s.pos[0],s.pos[1],s.pos[2]);
        yaw=(float)Math.toRadians(s.yaw);
        normal=new Vec3(Math.sin(yaw),0,Math.cos(yaw));
        anchor=BlockPos.containing(s.support[0],s.support[1],s.support[2]);
        block=BuiltInRegistries.BLOCK.get(ResourceLocation.parse(s.block));
        float depth=.1f;
        for(float z:s.profile)depth=Math.max(depth,Math.abs(z)+.1f);
        bounds=new AABB(center,center).inflate(Math.abs(normal.z)*s.width/2+depth,s.height/2,Math.abs(normal.x)*s.width/2+depth);
    }

    static final class Track extends AbstractTickableSoundInstance {
        volatile long started;
        Track(Scene.Screen s,float gain){
            super(SoundEvent.createVariableRangeEvent(ResourceLocation.parse(s.sound)),SoundSource.AMBIENT,RandomSource.create());
            looping=true;attenuation=Attenuation.NONE;
            x=s.pos[0];y=s.pos[1];z=s.pos[2];volume=gain;
        }
        public void tick(){}
        void gain(float v){volume=v;}
        void end(){stop();}
    }
    void tick(Minecraft mc){
        long now=System.nanoTime();
        if(mc.isPaused()){if(pause==0)pause=now;return;}
        if(pause!=0){epoch+=now-pause;pause=0;}
        if(failed)return;
        var eye=mc.gameRenderer.getMainCamera().getPosition();
        double d=center.distanceTo(eye);
        if(d>spec.distance || !mc.level.getChunkSource().hasChunk(anchor.getX()>>4,anchor.getZ()>>4) ||
                !(binding!=null?binding.visible:mc.level.getBlockState(anchor).is(block))){
            if(present)stop();
            return;
        }
        if(!present){
            present=true;epoch=now;
            if(opening==null){
                var resources=mc.getResourceManager();
                opening=CompletableFuture.supplyAsync(()->new Reel(resources,spec),Util.backgroundExecutor());
            }
        }
        if(reel==null){
            if(!opening.isDone())return;
            try{reel=opening.join();epoch=now;}
            catch(CompletionException e){fail(e);return;}
        }
        var sounds=mc.getSoundManager();
        double u=Math.min(1,d/spec.range);
        float gain=(float)(spec.volume*(1-u*u)*(1-u*u));
        if(eye.subtract(center).dot(normal)<0)gain*=.12f;
        if(track!=null && (gain<.002f || now>=retry && !sounds.isActive(track))){
            track.end();track=null;
        }
        if(track!=null)track.gain(gain);
        else if(gain>=.002f && now>=retry && mc.options.getSoundSourceVolume(SoundSource.AMBIENT)>0
            && mc.options.getSoundSourceVolume(SoundSource.MASTER)>0){
            track=new Track(spec,gain);
            retry=now+2_000_000_000L;
            sounds.play(track);
        }
    }

    void draw(RenderLevelStageEvent event,Matrix4f view,Matrix4f projection){
        if(!present || reel==null || pause!=0 && shown<0 || !event.getFrustum().isVisible(bounds))return;
        Vec3 eye=event.getCamera().getPosition();
        if(eye.subtract(center).dot(normal)<=0)return;
        // Forge signals when the buffered sound has actually started, after the Vorbis decode.
        if(track!=null && track.started!=0){epoch=track.started;track.started=0;}
        long time=Math.max(0,(pause!=0?pause:System.nanoTime())-epoch);
        int frame=(int)((time*reel.fps/1_000_000_000L)%reel.count);
        if(decoding!=null && decoding.isDone()){
            try{shown=decoding.join();}
            catch(CompletionException e){fail(e);return;}
            decoding=null;
            if(texture==null)init();
            texture.bind();
            GL11.glPixelStorei(GL12.GL_UNPACK_ROW_LENGTH,0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_ROWS,0);
            GL11.glPixelStorei(GL12.GL_UNPACK_SKIP_PIXELS,0);
            GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,reel.w,reel.h,GL12.GL_BGRA,GL11.GL_UNSIGNED_BYTE,reel.bgra);
        }
        if(decoding==null && frame!=shown){
            Reel src=reel;
            decoding=CompletableFuture.supplyAsync(()->src.decode(frame),Util.backgroundExecutor());
        }
        if(shown<0)return;
        RenderSystem.setShaderTexture(0,texture.getId());
        pose.set(view).translate((float)(center.x-eye.x),(float)(center.y-eye.y),(float)(center.z-eye.z)).rotateY(yaw);
        face.bind();
        face.drawWithShader(pose,projection,GameRenderer.getPositionTexShader());
    }
    private void init(){
        texture=new DynamicTexture(reel.w,reel.h,false);
        texture.setFilter(true,false);
        float x=spec.width/2,y=spec.height/2;
        var b=new BufferBuilder(80*spec.profile.length);
        b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_TEX);
        // Share the exact edge coordinates and UVs between adjacent strips of the facade.
        int n=spec.profile.length-1;
        for(int i=0;i<n;i++){
            float u=(float)i/n,v=(float)(i+1)/n;
            float a=spec.width*u-x,c=spec.width*v-x;
            float left=spec.profile[i],right=spec.profile[i+1];
            b.vertex(a,y,left).uv(u,0).endVertex();
            b.vertex(a,-y,left).uv(u,1).endVertex();
            b.vertex(c,-y,right).uv(v,1).endVertex();
            b.vertex(c,y,right).uv(v,0).endVertex();
        }
        face=new VertexBuffer(VertexBuffer.Usage.STATIC);
        face.bind();face.upload(b.end());VertexBuffer.unbind();
    }
    void stop(){
        if(track!=null){track.end();track=null;}
        present=false;pause=retry=0;
    }
    private void fail(Throwable cause){
        WorldMotion.LOG.error("Disabling screen {}",spec.file,cause);
        failed=true;close();
    }
    public void close(){
        stop();
        if(texture!=null){texture.close();texture=null;}
        if(face!=null){face.close();face=null;}
        opening=null;reel=null;decoding=null;shown=-1;
    }

    private static final class Reel {
        final int w,h,fps,count;
        final int[] offsets;
        final byte[] data;
        final int[] pixels;
        final ByteBuffer bgra;
        Reel(ResourceManager res,Scene.Screen s){
            try(var in=new DataInputStream(new BufferedInputStream(res.open(ResourceLocation.parse(s.file))))){
                if(in.readInt()!=0x574d5331)throw new IOException("Expected WMS1");
                w=in.readInt();h=in.readInt();fps=in.readInt();count=in.readInt();
                if(w<1||w>1920||h<1||h>1080||fps<1||fps>60||count<1||count>36000
                    || Math.abs(w*s.height-h*s.width)>.001*w*s.height)throw new IOException("Invalid video format or aspect");
                offsets=new int[count+1];
                for(int i=0;i<=count;i++){
                    int v=in.readInt();
                    if((i==0?v!=0:v<=offsets[i-1])||v>128*1024*1024)throw new IOException("Invalid frame index");
                    offsets[i]=v;
                }
                data=new byte[offsets[count]];
                in.readFully(data);
                pixels=new int[w*h];
                bgra=ByteBuffer.allocateDirect(w*h*4).order(ByteOrder.LITTLE_ENDIAN);
            }catch(IOException e){throw new UncheckedIOException(e);}
        }
        int decode(int i){
            // Decode into Java-owned storage. No disk cache, native frame allocation or GL calls here.
            var slice=new ByteArrayInputStream(data,offsets[i],offsets[i+1]-offsets[i]);
            var reader=ImageIO.getImageReadersByFormatName("JPEG").next();
            try(var input=new MemoryCacheImageInputStream(slice)){
                reader.setInput(input,true,true);
                if(reader.getWidth(0)!=w||reader.getHeight(0)!=h)throw new IOException("Invalid frame size");
                var image=reader.read(0);
                image.getRGB(0,0,w,h,pixels,0,w);
                bgra.asIntBuffer().put(pixels);
                return i;
            }catch(IOException e){throw new UncheckedIOException(e);}
            finally{reader.dispose();}
        }
    }
}

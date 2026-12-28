package top.tv90.worldmotion;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexBuffer;
import java.io.IOException;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;

final class Stage implements AutoCloseable {
    private final Scene scene;
    Overcast sky;
    private final BlockPos.MutableBlockPos probe=new BlockPos.MutableBlockPos();
    private final Actor[] actors;
    final Binding.Index index=new Binding.Index();
    private final Map<String,Mesh> meshes=new HashMap<>();
    private final ArrayList<Actor> voices=new ArrayList<>();
    private final Matrix4f local=new Matrix4f(),view=new Matrix4f();
    private final Effects fx;
    private final List<MovieScreen> screens=new ArrayList<>();

    Stage(Minecraft mc,Scene config) throws IOException {
        scene=config;

        fx=new Effects(mc.getResourceManager(),scene.sprites);
        actors=new Actor[scene.instances.size()];
        try{
            sky=config.atmosphere==null?null:new Overcast(config);
            var bindings=new HashMap<String,Binding.State>();
            scene.links.forEach((id,group)->{
                var state=group.new State();
                state.attach(index);
                bindings.put(id,state);
            });
            index.refresh(mc.level,true);
            for(var spec:scene.screens)screens.add(new MovieScreen(spec,bindings.get(spec.binding)));
            Set<String> filtered=new HashSet<>();
            for(int i=0;i<actors.length;i++){
                var at=scene.instances.get(i);
                var p=scene.presets.get(at.type);
                if(p.model!=null&&!meshes.containsKey(p.model)){
                    var model=scene.models.get(p.model);
                    var mesh=new Mesh(mc.getResourceManager(),model);
                    meshes.put(p.model,mesh);
                    if(model.mipLevels>0&&filtered.add(model.texture))mesh.filter(model.mipLevels);
                }
                actors[i]=new Actor(p,at,meshes.get(p.model),bindings.get(at.binding));
            }
        }catch(IOException|RuntimeException e){if(sky!=null)sky.close();fx.close();meshes.values().forEach(Mesh::close);throw e;}
    }

    void render(RenderLevelStageEvent event){
        var mc=Minecraft.getInstance();
        var level=mc.level;
        var eye=event.getCamera().getPosition();
        double time=(level.getGameTime()+(double)event.getPartialTick())/20.;
        var camera=event.getPoseStack().last().pose();
        view.set(RenderSystem.getModelViewMatrix()).mul(camera);
        // World-space fragments must use the same depth mapping as the opaque terrain.
        var projection=event.getProjectionMatrix();
        RenderSystem.enableDepthTest();RenderSystem.disableCull();RenderSystem.disableBlend();
        RenderSystem.setShaderColor(1,1,1,1);
        int savedLight=RenderSystem.getShaderTexture(2);
        try{
            if(sky!=null)sky.shade(event,level);
            mc.gameRenderer.lightTexture().turnOnLightLayer();
            for(Actor a:actors){
                a.sample(time,eye,mc);
                if(!a.draw||a.mesh==null)continue;
                float r=a.mesh.radius;
                double x=a.x-eye.x,y=a.y-eye.y,z=a.z-eye.z;
                double forward=-(view.m02()*x+view.m12()*y+view.m22()*z+view.m32());
                if(forward<-r)continue;
                if(Math.abs(view.m00()*x+view.m10()*y+view.m20()*z)*projection.m00()>forward+r*(1+projection.m00()))continue;
                if(Math.abs(view.m01()*x+view.m11()*y+view.m21()*z)*projection.m11()>forward+r*(1+projection.m11()))continue;
                // One lightmap lookup per rigid instance. The sky row also follows night outside loaded chunks.
                probe.set(a.x,a.y,a.z);
                int block=0, sky=level.dimensionType().hasSkyLight()?15:0;
                if(level.hasChunkAt(probe)){
                    sky=level.getBrightness(LightLayer.SKY,probe);
                    block=level.getBrightness(LightLayer.BLOCK,probe);
                }
                Mesh.shader.safeGetUniform("LightUV").set((float)Math.max(block,a.mesh.minLight),(float)sky);
                Mesh.shader.safeGetUniform("HorizonDepth").set(a.p.distant?1f:0f);
                Mesh.shader.safeGetUniform("Flutter").set(a.mesh.flutter,(float)(a.t%4096));
                a.pose(local.set(view),eye);
                a.mesh.draw(local,projection);
            }
            VertexBuffer.unbind();
            for(var screen:screens)screen.draw(event,view,projection);
            VertexBuffer.unbind();
            RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();RenderSystem.depthMask(false);
            if(ShaderPacks.active()){
                // Pack composites may leave target 0 unblended even though the
                // vanilla state cache still reports blending. Transparent smoke
                // texels must not replace the resolved RGB in the final pass.
                org.lwjgl.opengl.GL11.glEnable(org.lwjgl.opengl.GL11.GL_BLEND);
                org.lwjgl.opengl.GL14.glBlendEquation(org.lwjgl.opengl.GL14.GL_FUNC_ADD);
                org.lwjgl.opengl.GL14.glBlendFuncSeparate(org.lwjgl.opengl.GL11.GL_SRC_ALPHA,
                    org.lwjgl.opengl.GL11.GL_ONE_MINUS_SRC_ALPHA,org.lwjgl.opengl.GL11.GL_ONE,
                    org.lwjgl.opengl.GL11.GL_ZERO);
            }
            fx.render(actors,scene.wind,eye,camera,projection,local,time,scene.atmosphere!=null && scene.atmosphere.terrain!=null,
                scene.atmosphere!=null && scene.atmosphere.seamless ? scene.atmosphere.mistFloor : -32768f);
        }finally{
            RenderSystem.setShaderTexture(2,savedLight);
            VertexBuffer.unbind();
            RenderSystem.depthMask(true);RenderSystem.disableBlend();RenderSystem.enableCull();
            RenderSystem.setShaderColor(1,1,1,1);
        }
    }
    void audio(Minecraft mc){
        if(!mc.isPaused()){
            index.refresh(mc.level,false);
            Voice.mix(mc,actors,voices,scene.maxVoices);
        }
        for(var screen:screens)screen.tick(mc);
    }
    void silence(){for(Actor a:actors)Voice.stop(a);screens.forEach(MovieScreen::stop);}
    public void close(){silence();screens.forEach(MovieScreen::close);if(sky!=null)sky.close();fx.close();meshes.values().forEach(Mesh::close);}
}
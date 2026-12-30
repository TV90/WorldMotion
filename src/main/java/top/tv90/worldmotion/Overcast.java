package top.tv90.worldmotion;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.platform.GlStateManager;
import net.minecraft.client.Minecraft;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.world.level.material.FogType;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ViewportEvent;
import org.lwjgl.opengl.GL11;
import org.joml.Matrix4f;
import org.joml.Vector3f;

final class Overcast {
    static ShaderInstance shader,harbourSky;
    private final boolean harbour;
    private ShaderInstance skyShader(){return harbour?harbourSky:shader;}
    private final int horizon,cloud,sun;
    private final float shade;
    private final boolean terrainOnly;
    private final float[] wind;
    private final Vector3f sunDir=new Vector3f();
    private final boolean city,quay,refinery;
    private int capture=-1,width,height;

    private final Matrix4f inverseSky=new Matrix4f();
    private final Vector3f fogColor=new Vector3f();
    final Horizon terrain;
    Overcast(Scene scene) throws java.io.IOException {
        var s=scene.atmosphere;
        harbour=s.harbour();
        refinery="operation_smoke_screen.gz".equals(s.terrain);
        horizon=Scene.rgb(s.horizon);cloud=Scene.rgb(s.cloud);sun=Scene.rgb(s.sun);
        shade=s.shade;wind=scene.wind;terrainOnly=s.terrainOnly;
        city=s.sunDirection!=null;
        quay=city && "pudong_140.gz".equals(s.terrain);
        if(city)sunDir.set(s.sunDirection).normalize();
        terrain=s.terrain==null?null:new Horizon(s);
    }
    private float daylight(Camera cam,ClientLevel world){
        if(terrainOnly || skyShader()==null || cam.getFluidInCamera()!=FogType.NONE)return 0;
        return Math.min(1,Math.max(0,(world.getSkyDarken(1f)-.36f)*2.2f));
    }
    void fog(ViewportEvent.ComputeFogColor event,ClientLevel world){
        if(ShaderPacks.active()){
            fogColor.set(event.getRed(),event.getGreen(),event.getBlue());
            return;
        }
        float f=.91f*daylight(event.getCamera(),world);
        event.setRed(event.getRed()*(1-f)+f*(horizon>>16)/255f);
        event.setGreen(event.getGreen()*(1-f)+f*(horizon>>8&255)/255f);
        event.setBlue(event.getBlue()*(1-f)+f*(horizon&255)/255f);
        fogColor.set(event.getRed(),event.getGreen(),event.getBlue());
    }
    private void color(String uniform,int c){
        skyShader().safeGetUniform(uniform).set((c>>16)/255f,(c>>8&255)/255f,(c&255)/255f);
    }
    void section(int x,int z,boolean mesh){
        if(terrain!=null)terrain.coverage.section(x,z,mesh);
    }
    void chunk(net.minecraft.world.level.ChunkPos pos,boolean loaded){
        if(terrain!=null)terrain.coverage.change(pos,loaded);
    }
    void sky(RenderLevelStageEvent event,ClientLevel world){
        float f=daylight(event.getCamera(),world);
        var shader=skyShader();
        if(shader==null || event.getCamera().getFluidInCamera()!=FogType.NONE)return;
        // Unproject the far plane through the same view, roll and walking projection as the terrain.
        inverseSky.set(event.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix())
            .mul(event.getPoseStack().last().pose()).invert();
        shader.safeGetUniform("InverseSky").set(inverseSky);
        double t=(world.getGameTime()+event.getPartialTick())/20.;
        shader.safeGetUniform("Drift").set((float)(t*wind[0]/1300),(float)(t*wind[2]/1300));
        shader.safeGetUniform("SunDir").set(sunDir);
        shader.safeGetUniform("Day").set(f);
        color("Horizon",horizon);color("Storm",cloud);color("Sun",sun);
        if(f>0||city)draw(refinery?2+f:city?1:f,GL11.GL_LEQUAL);
    }
    void ground(RenderLevelStageEvent event,ClientLevel world){
        ground(event,world,false);
    }
    int ground(RenderLevelStageEvent event,ClientLevel world,boolean shareDepth){
        if(terrain!=null && event.getCamera().getFluidInCamera()==FogType.NONE){
            boolean pack=ShaderPacks.active();
            if(pack)copyColor(false);
            return terrain.draw(event,fogColor,city?0:daylight(event.getCamera(),world),pack?capture:-1,shareDepth);
        }
        return -1;
    }
    void distance(ViewportEvent.RenderFog e){
        if(terrain==null || terrain.program()==null || e.getCamera().getFluidInCamera()!=FogType.NONE || e.getMode()!=net.minecraft.client.renderer.FogRenderer.FogMode.FOG_TERRAIN)return;
        float d=16f*net.minecraft.client.Minecraft.getInstance().options.getEffectiveRenderDistance();
        if(e.getFarPlaneDistance()<d*.75f)return;
        e.setNearPlaneDistance(terrain.seamless?Horizon.FOG_START:d*.36f);
        e.setFarPlaneDistance(terrain.seamless?Horizon.FOG_END:d*1.69f);
        e.setCanceled(true);
    }
    void close(){
        if(terrain!=null)terrain.close();
        if(capture!=-1){TextureUtil.releaseTextureId(capture);capture=-1;}
    }
    void shade(RenderLevelStageEvent event,ClientLevel world){
        if(event.getCamera().getFluidInCamera()!=FogType.NONE)return;
        float day=daylight(event.getCamera(),world);
        // The distant water does not write depth. Finish the grading before its near/far surface pass.
        boolean pack=ShaderPacks.active();
        if(!pack && day>0 && (quay||refinery))copyColor(true);
        if(terrain!=null)terrain.surfaces(event,fogColor,sunDir,day,(world.getGameTime()%240000+event.getPartialTick())/20f);
        float f=shade*day;
        if(!pack && f>0 && !quay && !refinery)draw(-f,GL11.GL_GREATER);
    }
    // The world is drawn already, but the first-person hand, screen panels and HUD are still absent.
    private void copyColor(boolean grade){
        var target=Minecraft.getInstance().getMainRenderTarget();
        if(target.width<=0 || target.height<=0)return;
        int prev=RenderSystem.getShaderTexture(0);
        int unit=GlStateManager._getActiveTexture();
        RenderSystem.activeTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0);
        try{
            if(capture==-1)capture=TextureUtil.generateTextureId();
            if(target.width!=width || target.height!=height){
                width=target.width;height=target.height;
                TextureUtil.prepareImage(capture,width,height);
            }
            RenderSystem.bindTexture(capture);
            GL11.glCopyTexSubImage2D(GL11.GL_TEXTURE_2D,0,0,0,0,0,width,height);
            if(grade){
                RenderSystem.setShaderTexture(0,capture);
                draw(refinery?-3:-2,GL11.GL_GREATER);
            }
        }finally{
            RenderSystem.setShaderTexture(0,prev);
            RenderSystem.bindTexture(prev);
            RenderSystem.activeTexture(unit);
        }
    }
    private void draw(float opacity,int depth){
        var shader=skyShader();
        RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();
        RenderSystem.enableDepthTest();RenderSystem.depthMask(false);RenderSystem.depthFunc(depth);
        try{
            RenderSystem.setShader(()->shader);
            shader.safeGetUniform("Opacity").set(opacity);
            var b=Tesselator.getInstance().getBuilder();
            b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION);
            b.vertex(-1,-1,1).endVertex();b.vertex(1,-1,1).endVertex();
            b.vertex(1,1,1).endVertex();b.vertex(-1,1,1).endVertex();
            BufferUploader.drawWithShader(b.end());
        }finally{
            RenderSystem.depthFunc(GL11.GL_LEQUAL);RenderSystem.depthMask(true);RenderSystem.disableBlend();
        }
    }
}

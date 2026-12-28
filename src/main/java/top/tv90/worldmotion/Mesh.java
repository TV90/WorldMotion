package top.tv90.worldmotion;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.GsonUtil;
import com.github.mcmodderanchor.simplebedrockmodel.v1.common.resource.pojo.BedrockModelPOJO;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakedBedrockModel;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.baked.BakerOptions;
import com.github.mcmodderanchor.simplebedrockmodel.v2.common.model.runtime.BakedModelInstance;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.*;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Matrix4f;
import java.io.IOException;
import java.util.Set;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.EXTTextureFilterAnisotropic;

/** Bake the bind pose once. Keep the two primitive types separate, including poly_mesh triangles. */
final class Mesh implements AutoCloseable {
    static ShaderInstance shader;
    private final ResourceLocation texture;
    private final VertexBuffer triangles,quads;
    private final Matrix4f transform=new Matrix4f();
    final float radius,flutter;
    final int minLight;
    private final boolean surfaceBias;

    Mesh(ResourceManager resources,Scene.Model m) throws IOException {
        flutter=m.flutter;minLight=m.minLight;surfaceBias=m.surfaceBias;
        texture=ResourceLocation.parse(m.texture);
        var source=ResourceLocation.parse(m.file);
        resources.getResourceOrThrow(texture);
        BakedBedrockModel model;
        try(var in=resources.openAsReader(source)){
            var pojo=GsonUtil.CLIENT_GSON.fromJson(in,BedrockModelPOJO.class);
            model=BakedBedrockModel.bake(pojo,BakerOptions.ofAnimatedBones(Set.of(m.hide)));
        }
        var instance=model.createInstance();
        for(String name:m.hide){
            int i=model.getIndex(name);
            if(i<0)throw new IOException("No bone "+name+" in "+source);
            instance.getBone(i).visible=false;
        }
        var pose=new PoseStack();
        var sink=new Sink();
        triangles=upload(model,instance,pose,sink,false);
        try{quads=upload(model,instance,pose,sink,true);}
        catch(RuntimeException e){if(triangles!=null)triangles.close();throw e;}
        if(triangles==null && quads==null)throw new IOException("Empty model "+source);
        transform.scale(m.scale).rotateYXZ(rad(m.rotate[1]),rad(m.rotate[0]),rad(m.rotate[2]))
            .translate(m.offset[0],m.offset[1],m.offset[2]);
        radius=(float)((Math.sqrt(sink.maxDistSq)+Scene.length(m.offset))*m.scale+flutter*1.5);
        WorldMotion.LOG.info("Baked {} once, {} vertices, bounds {} / {} / {}, radius {}",source,sink.total,
            sink.min[0]+".."+sink.max[0],sink.min[1]+".."+sink.max[1],sink.min[2]+".."+sink.max[2],radius);
    }
    // Standalone atlases bypass the block atlas mip generator. The exporter pads each tile.
    void filter(int levels){
        var tex=Minecraft.getInstance().getTextureManager().getTexture(texture);
        int previous=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try{
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,tex.getId());
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL12.GL_TEXTURE_MAX_LEVEL,levels);
            GL11.glTexParameterf(GL11.GL_TEXTURE_2D,GL12.GL_TEXTURE_MAX_LOD,levels);
            GL30.glGenerateMipmap(GL11.GL_TEXTURE_2D);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MAG_FILTER,GL11.GL_LINEAR);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D,GL11.GL_TEXTURE_MIN_FILTER,GL11.GL_LINEAR_MIPMAP_LINEAR);
            if(GL.getCapabilities().GL_EXT_texture_filter_anisotropic){
                float limit=GL11.glGetFloat(EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT);
                GL11.glTexParameterf(GL11.GL_TEXTURE_2D,EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT,Math.min(8f,limit));
            }
        }finally{
            GL11.glBindTexture(GL11.GL_TEXTURE_2D,previous);
        }
    }
    static float rad(double degrees){return (float)Math.toRadians(degrees);}
    private static VertexBuffer upload(BakedBedrockModel model,BakedModelInstance instance,PoseStack pose,Sink sink,boolean cubes){
        sink.buffer.begin(cubes?VertexFormat.Mode.QUADS:VertexFormat.Mode.TRIANGLES,DefaultVertexFormat.POSITION_TEX_COLOR);
        // Disable view-dependent quad culling when capturing a complete rotating mesh.
        model.renderBoneTree(instance,pose,sink,0xf000f0,0,1,1,1,1,cubes,true);
        var data=sink.buffer.endOrDiscardIfEmpty();
        if(data==null)return null;
        var gpu=new VertexBuffer(VertexBuffer.Usage.STATIC);
        try{gpu.bind();gpu.upload(data);return gpu;}
        catch(RuntimeException e){gpu.close();throw e;}
        finally{VertexBuffer.unbind();}
    }
    void draw(Matrix4f view, Matrix4f projection){
        view.mul(transform);
        RenderSystem.setShaderTexture(0,texture);
        shader.safeGetUniform("SurfaceBias").set(surfaceBias?1f:0f);
        if(triangles!=null)draw(triangles,view,projection);
        if(quads!=null)draw(quads,view,projection);
    }
    private static void draw(VertexBuffer mesh,Matrix4f view,Matrix4f projection){
        mesh.bind();mesh.drawWithShader(view,projection,shader);
    }
    public void close(){
        if(quads!=null)quads.close();
        if(triangles!=null)triangles.close();
    }

    private static final class Sink implements VertexConsumer {
        final BufferBuilder buffer=new BufferBuilder(65536);
        final float[] min={0,0,0},max={0,0,0};
        float x,y,z,u,v,light,maxDistSq;
        int total;
        public VertexConsumer vertex(double x,double y,double z){this.x=(float)x;this.y=(float)y;this.z=(float)z;return this;}
        public VertexConsumer uv(float u,float v){this.u=u;this.v=v;return this;}
        public VertexConsumer normal(float nx,float ny,float nz){
            light=.8f+.14f*ny-.05f*nx+.05f*nz;return this;
        }
        public void endVertex(){
            min[0]=Math.min(min[0],x);min[1]=Math.min(min[1],y);min[2]=Math.min(min[2],z);
            max[0]=Math.max(max[0],x);max[1]=Math.max(max[1],y);max[2]=Math.max(max[2],z);
            maxDistSq=Math.max(maxDistSq,x*x+y*y+z*z);total++;
            buffer.vertex(x,y,z).uv(u,v).color(light,light,light,1f).endVertex();
        }
        public VertexConsumer color(int r,int g,int b,int a){return this;}
        public VertexConsumer overlayCoords(int u,int v){return this;}
        public VertexConsumer uv2(int u,int v){return this;}
        public void defaultColor(int r,int g,int b,int a){}
        public void unsetDefaultColor(){}
    }
}
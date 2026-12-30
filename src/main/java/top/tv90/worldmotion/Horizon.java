package top.tv90.worldmotion;

import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL45;
import com.mojang.blaze3d.vertex.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.zip.GZIPInputStream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

/** A single active map. Version 2 batches exterior surfaces by position and carries a facade atlas. */
final class Horizon implements AutoCloseable {
    private com.mojang.blaze3d.pipeline.TextureTarget distant;
    private final boolean highPrecision;
    private final float fieldWaterY;
    static ShaderInstance resolve;
    static ShaderInstance shader,surface,harbourHorizon,harbourSurface;
    private final boolean harbour;
    final boolean seamless;
    private final boolean sectionCoverage;
    static final float FOG_START=48f,FOG_END=1840f;
    ShaderInstance program(){return harbour?harbourHorizon:shader;}
    private final Matrix4f view=new Matrix4f(),clip=new Matrix4f();
    private final Vector4f[] sides={new Vector4f(),new Vector4f(),new Vector4f(),new Vector4f()};
    private final ArrayList<Tile> tiles=new ArrayList<>();
    private TerrainRay.Index terrain;
    private DynamicTexture atlas,heights;
    final ChunkCoverage coverage=new ChunkCoverage();
    private final Vector3f area=new Vector3f(),waterColor=new Vector3f();
    private Street street;
    private boolean hasWater;
    private int sceneDepth=-1,depthWidth,depthHeight;
    private int depthSource=-1,depthFramebuffer=-1,depthFormat;
    private boolean directDepth,stencil;

    private static final int RES=1024;
    private static final class Tile {
        final Vector3f min=new Vector3f(32767),max=new Vector3f(-32768);
        VertexBuffer mesh,water;
        boolean hasGround;
        boolean visible(Vector4f[] planes,ChunkCoverage coverage){
            if(!hasGround && coverage!=null && coverage.full(min.x,min.z,max.x,max.z))return false;
            // The shader projects past vanilla's far plane. Test only side planes.
            for(var p:planes)if(p.x*(p.x>0?max.x:min.x)+p.y*(p.y>0?max.y:min.y)+p.z*(p.z>0?max.z:min.z)+p.w<-.05f)return false;
            return true;
        }
    }
    private void texture(DataInputStream in,int count)throws IOException{
        if(count<0||count>65536)throw new IOException("Invalid facade table size");
        if(count==0)return;
        atlas=new DynamicTexture(1024,4*((count+255)/256),false);
        var image=atlas.getPixels();
        for(int i=0;i<count;i++){
            int x=(i&255)*4,y=(i>>8)*4,r=0,g=0,b=0,a=0;
            for(int p=0;p<9;p++){
                int c=in.readInt(),red=c>>16&255,green=c>>8&255,blue=c&255;
                int light=(c>>>24)==2?255:(c>>>24)==4?132:0;
                r+=red;g+=green;b+=blue;a+=light;
                image.setPixelRGBA(x+p%3,y+p/3,light<<24|blue<<16|green<<8|red);
            }
            // A separate 1x1 mip avoids bleeding between adjacent patterns.
            image.setPixelRGBA(x+3,y+3,(a/9)<<24|(b/9)<<16|(g/9)<<8|r/9);
        }
        atlas.upload();atlas.setFilter(false,false);
    }
    private static VertexBuffer upload(BufferBuilder builder){
        var data=builder.endOrDiscardIfEmpty();
        if(data==null)return null;
        var gpu=new VertexBuffer(VertexBuffer.Usage.STATIC);
        gpu.bind();gpu.upload(data);
        return gpu;
    }
    // Occupancy for short reflected rays. Use real roof heights, including the unloaded skyline.
    private void roof(ByteBuffer b,int i){
        int x0=b.getShort(i),y=b.getShort(i+2),z0=b.getShort(i+4);
        int x1=b.getShort(i+12),z1=b.getShort(i+16);
        if(x0==x1||z0==z1||y<=0)return;
        if(seamless){
            if(Math.max(Math.abs(x1-x0),Math.abs(z1-z0))>64)return;
            y=(y+b.getShort(i+8)+b.getShort(i+14)+b.getShort(i+20)+2)/4;
        }else if(b.getShort(i+14)!=y)return;
        var image=heights.getPixels();
        float s=RES/area.z;
        int right=Math.min(RES,(int)Math.ceil((Math.max(x0,x1)-area.x)*s));
        int bottom=Math.min(RES,(int)Math.ceil((Math.max(z0,z1)-area.y)*s));
        int h=Math.min(255,(y+2)/4);
        for(int z=Math.max(0,(int)((Math.min(z0,z1)-area.y)*s));z<bottom;z++)
            for(int x=Math.max(0,(int)((Math.min(x0,x1)-area.x)*s));x<right;x++)
                if((image.getPixelRGBA(x,z)&255)<h)image.setPixelRGBA(x,z,0xff000000|h);
    }
    Horizon(Scene.Atmosphere config) throws IOException {
        harbour=config.harbour();
        seamless=config.seamless && !harbour;
        String file=config.terrain;
        // Shanghai uses the city water and fog profile, but hands buildings over per mesh section.
        sectionCoverage=seamless || "pudong_140.gz".equals(file);
        highPrecision=seamless && (config.highPrecision || "silk_road.gz".equals(file) || "silk_road_local_140.gz".equals(file));
        fieldWaterY=config.fieldWaterY;
        if(!file.matches("[a-zA-Z0-9_-]+[.]gz"))throw new IOException("Invalid horizon file");
        var path=WorldMotion.folder().resolve("horizon").resolve(file);
        try(var input=new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(path),65536),65536))){
            if(config.water!=null){
                int rgb=Scene.rgb(config.water);
                waterColor.set(rgb>>16,rgb>>8&255,rgb&255).div(255);
            }
            if(config.reflectionBounds!=null){
                area.set(config.reflectionBounds);
                heights=new DynamicTexture(RES,RES,true);
            }
            if(config.pavement!=null)street=new Street(config);
            int header=input.readInt(),patterns=0,batches=1,budget=262144;
            if(header==-2){
                patterns=input.readInt();
                texture(input,patterns);
                batches=input.readInt();budget=2600000;
                if(batches<1||batches>1024)throw new IOException("Invalid skyline batch count");
            }
            var solid=new BufferBuilder(16384);
            var water=new BufferBuilder(16384);
            short[][] surfaces=new short[batches][];
            byte[] bytes=new byte[0];
            for(int t=0;t<batches;t++){
                int count=header==-2?input.readInt():header;
                if(count<1 || count>262144 || count>budget)throw new IOException("Invalid skyline size");
                budget-=count;
                if(bytes.length<count*28)bytes=new byte[count*28];
                input.readFully(bytes,0,count*28);
                var buf=ByteBuffer.wrap(bytes);
                Tile tile=new Tile();
                int opaque=0;
                for(int i=24;i<count*28;i+=28)if(bytes[i]!=4)opaque++;
                short[] vertices=surfaces[t]=new short[opaque*12];
                int pos=0;
                solid.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
                water.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
                for(int i=0;i<count;i++){
                    int c=buf.getInt(28*i+24),kind=c>>>24;
                    if(kind>7||(kind>=6 && (c&0xffffff)>=patterns))throw new IOException("Invalid horizon material");
                    tile.hasGround|=kind==0;
                    var b=kind==4?water:solid;
                    if(heights!=null && kind!=4 && (kind!=0 || seamless))roof(buf,28*i);
                    for(int j=0;j<4;j++){
                        int offset=28*i+6*j;
                        short x=buf.getShort(offset),y=buf.getShort(offset+2),z=buf.getShort(offset+4);
                        if(kind!=4){
                            vertices[pos++]=x;vertices[pos++]=y;vertices[pos++]=z;
                        }
                        tile.min.x=Math.min(tile.min.x,x);tile.min.y=Math.min(tile.min.y,y);tile.min.z=Math.min(tile.min.z,z);
                        tile.max.x=Math.max(tile.max.x,x);tile.max.y=Math.max(tile.max.y,y);tile.max.z=Math.max(tile.max.z,z);
                        b.vertex(x,y,z).color(c>>16&255,c>>8&255,c&255,kind).endVertex();
                    }
                }
                tiles.add(tile);
                tile.mesh=upload(solid);
                tile.water=upload(water);
                hasWater|=tile.water!=null;
            }
            if(heights!=null){heights.upload();heights.setFilter(true,false);}
            if(input.read()!=-1)throw new IOException("Trailing skyline data");
            terrain=new TerrainRay.Index(surfaces);
        }catch(IOException|RuntimeException e){close();throw e;}
        finally{VertexBuffer.unbind();}
    }
    net.minecraft.world.phys.Vec3 raycast(net.minecraft.client.multiplayer.ClientLevel level,
                                        net.minecraft.world.phys.Vec3 start,net.minecraft.world.phys.Vec3 end){
        var cache=level.getChunkSource();
        double hit=terrain.hit(start.x,start.y,start.z,end.x,end.y,end.z,
            (x,z)->cache.getChunk(x,z,net.minecraft.world.level.chunk.ChunkStatus.FULL,false)==null);
        return hit<=1?start.lerp(end,hit):null;
    }
    Integer surfaceY(net.minecraft.client.multiplayer.ClientLevel level,int x,int z){
        var cache=level.getChunkSource();
        return terrain.surfaceY(x,z,(cx,cz)->cache.getChunk(cx,cz,net.minecraft.world.level.chunk.ChunkStatus.FULL,false)==null);
    }
    // Copy compatible depth textures without converting Forge's packed stencil
    // attachment to D24. Other formats keep the framebuffer fallback.
    private static int depthCopyFormat(int framebuffer,int src,int width,int height){
        if(!GL.getCapabilities().OpenGL45 || src<=0 ||
            GL45.glGetNamedFramebufferAttachmentParameteri(framebuffer,GL30.GL_DEPTH_ATTACHMENT,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE)!=GL30.GL_TEXTURE ||
            GL45.glGetNamedFramebufferAttachmentParameteri(framebuffer,GL30.GL_DEPTH_ATTACHMENT,
                GL30.GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME)!=src)return 0;
        if(GL45.glGetTextureLevelParameteri(src,0,GL30.GL_TEXTURE_WIDTH)!=width ||
            GL45.glGetTextureLevelParameteri(src,0,GL30.GL_TEXTURE_HEIGHT)!=height)return 0;
        int filter=GL45.glGetTextureParameteri(src,GL30.GL_TEXTURE_MIN_FILTER);
        if(filter!=GL30.GL_NEAREST && filter!=GL30.GL_LINEAR)return 0;
        int format=GL45.glGetTextureLevelParameteri(src,0,GL30.GL_TEXTURE_INTERNAL_FORMAT);
        if(format==GL30.GL_DEPTH32F_STENCIL8 || format==GL30.GL_DEPTH_COMPONENT24)return format;
        if(format==GL30.GL_DEPTH_COMPONENT && GL45.glGetTextureLevelParameteri(src,0,GL30.GL_TEXTURE_DEPTH_SIZE)==24)
            return GL30.GL_DEPTH_COMPONENT24;
        return 0;
    }
    // Snapshot before any distant draw. Sampling the live depth attachment would
    // feed earlier LOD triangles back into the coverage test.
    private void captureDepth(com.mojang.blaze3d.pipeline.RenderTarget target){
        int src=target.getDepthTextureId(),framebuffer=target.frameBufferId;
        boolean resized=sceneDepth==-1 || depthWidth!=target.width || depthHeight!=target.height;
        if(resized || framebuffer!=depthFramebuffer || src!=depthSource || stencil!=target.isStencilEnabled()){
            depthFramebuffer=framebuffer;
            depthSource=src;
            stencil=target.isStencilEnabled();
            int format=depthCopyFormat(framebuffer,src,target.width,target.height);
            directDepth=format!=0;
            if(!directDepth)format=GL30.GL_DEPTH_COMPONENT24;
            if(resized || format!=depthFormat){
                depthWidth=target.width;depthHeight=target.height;depthFormat=format;
                allocateDepth();
            }
        }
        if(directDepth){
            GL45.glCopyImageSubData(src,GL30.GL_TEXTURE_2D,0,0,0,0,sceneDepth,GL30.GL_TEXTURE_2D,0,0,0,0,depthWidth,depthHeight,1);
            return;
        }
        int read=GL30.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int unit=GlStateManager._getActiveTexture();
        RenderSystem.activeTexture(GL30.GL_TEXTURE0);
        int bound=GL30.glGetInteger(GL30.GL_TEXTURE_BINDING_2D);
        try{
            RenderSystem.bindTexture(sceneDepth);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,framebuffer);
            GL30.glCopyTexSubImage2D(GL30.GL_TEXTURE_2D,0,0,0,0,0,depthWidth,depthHeight);
        }finally{
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER,read);
            RenderSystem.bindTexture(bound);
            RenderSystem.activeTexture(unit);
        }
    }
    private void allocateDepth(){
        if(sceneDepth==-1)sceneDepth=TextureUtil.generateTextureId();
        int unit=GlStateManager._getActiveTexture();
        RenderSystem.activeTexture(GL30.GL_TEXTURE0);
        int bound=GL30.glGetInteger(GL30.GL_TEXTURE_BINDING_2D);
        try{
            RenderSystem.bindTexture(sceneDepth);
            boolean packed=depthFormat==GL30.GL_DEPTH32F_STENCIL8;
            GL30.glTexImage2D(GL30.GL_TEXTURE_2D,0,depthFormat,depthWidth,depthHeight,0,
                packed?GL30.GL_DEPTH_STENCIL:GL30.GL_DEPTH_COMPONENT,
                packed?GL30.GL_FLOAT_32_UNSIGNED_INT_24_8_REV:GL30.GL_UNSIGNED_INT,0L);
            GL30.glTexParameteri(GL30.GL_TEXTURE_2D,GL30.GL_TEXTURE_MIN_FILTER,GL30.GL_NEAREST);
            GL30.glTexParameteri(GL30.GL_TEXTURE_2D,GL30.GL_TEXTURE_MAG_FILTER,GL30.GL_NEAREST);
        }finally{
            RenderSystem.bindTexture(bound);
            RenderSystem.activeTexture(unit);
        }
    }
    private int packColor=-1;
    private void bindScene(ShaderInstance s){
        s.safeGetUniform("ShaderPack").set(packColor<0?0f:1f);
        s.setSampler("Sampler3",sceneDepth);
        s.setSampler("Sampler4",packColor<0?sceneDepth:packColor);
    }
    // Keep the terrain depth independent from the near camera. Resolve the winning
    // sample only once against the real depth before Minecraft draws water and particles.
    private void beginDistant(int w,int h){
        if(distant==null){
            distant=new com.mojang.blaze3d.pipeline.TextureTarget(w,h,true,Minecraft.ON_OSX);
            distant.setClearColor(0,0,0,0);
        }else if(distant.width!=w || distant.height!=h)distant.resize(w,h,Minecraft.ON_OSX);
        distant.clear(Minecraft.ON_OSX);
        distant.bindWrite(false);
    }
    private void resolveDistant(Matrix4f projection){
        var s=resolve;
        s.setSampler("DistantColor",distant.getColorTextureId());
        s.setSampler("DistantDepth",distant.getDepthTextureId());
        s.safeGetUniform("Projection").set(projection);
        s.safeGetUniform("PackBias").set(packColor<0?0f:.38f);
        RenderSystem.disableBlend();
        RenderSystem.setShader(()->s);
        var b=Tesselator.getInstance().getBuilder();
        b.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION);
        b.vertex(-1,-1,0).endVertex();b.vertex(1,-1,0).endVertex();
        b.vertex(1,1,0).endVertex();b.vertex(-1,1,0).endVertex();
        BufferUploader.drawWithShader(b.end());
    }
    int draw(RenderLevelStageEvent event,Vector3f haze,float strength,int color,boolean shareDepth){
        packColor=color;
        var shader=program();
        if(shader==null)return -1;
        var eye=event.getCamera().getPosition();
        float x=(float)eye.x,z=(float)eye.z;
        var mc=Minecraft.getInstance();
        float range=16f*mc.options.getEffectiveRenderDistance();
        var target=mc.getMainRenderTarget();
        if(target.width<=0 || target.height<=0)return -1;
        captureDepth(target);
        boolean separate=(shareDepth || highPrecision) && resolve!=null;
        shader.safeGetUniform("LinearDepth").set(separate?1f:0f);
        coverage.prepare(mc.level,(int)Math.floor(eye.x)>>4,(int)Math.floor(eye.z)>>4,(int)range,sectionCoverage);
        view.set(RenderSystem.getModelViewMatrix()).mul(event.getPoseStack().last().pose()).translate(-x,(float)-eye.y,-z);
        clip.set(event.getProjectionMatrix()).mul(view);
        for(int i=0;i<4;i++)clip.frustumPlane(i,sides[i]);
        shader.safeGetUniform("Haze").set(haze);
        shader.safeGetUniform("Eye").set(x,(float)eye.y,z);
        shader.safeGetUniform("Range").set(range,strength);
        shader.safeGetUniform("Extent").set(area.z);
        if(!harbour)shader.safeGetUniform("Transition").set(FOG_START,seamless?FOG_END:0f,(float)mc.level.getMinSection());
        RenderSystem.enableDepthTest();RenderSystem.depthMask(true);RenderSystem.disableCull();
        int savedLight=RenderSystem.getShaderTexture(2);
        try{
            Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
            int light=RenderSystem.getShaderTexture(2);
            shader.setSampler("Sampler0",atlas==null?light:atlas.getId());
            coverage.bind(shader);
            bindScene(shader);
            shader.setSampler("Sampler2",light);
            shader.safeGetUniform("ModelViewMat").set(view);
            shader.safeGetUniform("ProjMat").set(event.getProjectionMatrix());
            if(separate)beginDistant(target.width,target.height);
            shader.apply();
            for(var tile:tiles)if(tile.mesh!=null && tile.visible(sides,packColor<0?coverage:null)){
                tile.mesh.bind();tile.mesh.draw();
            }
        }finally{
            if(separate)target.bindWrite(false);
            shader.clear();
            RenderSystem.setShaderTexture(2,savedLight);
            VertexBuffer.unbind();RenderSystem.enableCull();RenderSystem.disableBlend();
        }
        if(separate)resolveDistant(event.getProjectionMatrix());
        return separate?distant.getDepthTextureId():-1;
    }
    // Render after translucent blocks. Water spans both resident and missing chunks.
    void surfaces(RenderLevelStageEvent e,Vector3f haze,Vector3f sun,float daylight,float time){
        var surface=harbour?harbourSurface:Horizon.surface;
        if(surface==null||(!hasWater && street==null))return;
        var mc=Minecraft.getInstance();
        var eye=e.getCamera().getPosition();
        float range=16f*mc.options.getEffectiveRenderDistance();
        var s=surface;
        view.set(RenderSystem.getModelViewMatrix()).mul(e.getPoseStack().last().pose()).translate((float)-eye.x,(float)-eye.y,(float)-eye.z);
        clip.set(e.getProjectionMatrix()).mul(view);
        for(int i=0;i<4;i++)clip.frustumPlane(i,sides[i]);
        if(street!=null)street.update(mc.level,eye);
        int saved=RenderSystem.getShaderTexture(2);
        // Only the solid river surface occludes subsequent mist. Its depth must not
        // depend on whether the native translucent water pass ran below it.
        RenderSystem.enableDepthTest();RenderSystem.depthMask(seamless);RenderSystem.disableCull();
        RenderSystem.enableBlend();RenderSystem.defaultBlendFunc();
        try{
            mc.gameRenderer.lightTexture().turnOnLightLayer();
            int light=RenderSystem.getShaderTexture(2);
            s.setSampler("Sampler0",heights==null?light:heights.getId());
            s.setSampler("Sampler2",light);
            bindScene(s);
            s.safeGetUniform("ModelViewMat").set(view);
            s.safeGetUniform("ProjMat").set(e.getProjectionMatrix());
            s.safeGetUniform("Eye").set((float)eye.x,(float)eye.y,(float)eye.z);
            s.safeGetUniform("Area").set(area);
            s.safeGetUniform("Water").set(waterColor);
            s.safeGetUniform("Haze").set(haze);
            s.safeGetUniform("SunDir").set(sun);
            s.safeGetUniform("Weather").set(time,daylight,range);
            if(!harbour){
                s.safeGetUniform("River").set(seamless?1f:0f);
                s.safeGetUniform("FieldWaterY").set(fieldWaterY);
                coverage.bind(s);
            }
            s.apply();
            for(var tile:tiles)if(tile.water!=null && tile.visible(sides,null)){
                tile.water.bind();tile.water.draw();
            }
            if(street!=null){RenderSystem.depthMask(false);street.draw();}
        }finally{
            s.clear();VertexBuffer.unbind();RenderSystem.setShaderTexture(2,saved);
            RenderSystem.depthMask(true);RenderSystem.disableBlend();
        }
    }
    public void close(){
        terrain=null;
        coverage.close();
        if(distant!=null){distant.destroyBuffers();distant=null;}
        if(sceneDepth!=-1){TextureUtil.releaseTextureId(sceneDepth);sceneDepth=-1;}
        if(heights!=null)heights.close();
        if(street!=null)street.close();
        for(var tile:tiles){
            if(tile.mesh!=null)tile.mesh.close();
            if(tile.water!=null)tile.water.close();
        }
        tiles.clear();
        if(atlas!=null){atlas.close();atlas=null;}
    }
}

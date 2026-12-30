package top.tv90.worldmotion;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.util.HashMap;
import java.util.Map;
import com.mojang.brigadier.Command;
import com.mojang.logging.LogUtils;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.event.AddPackFindersEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import static net.minecraft.commands.Commands.literal;

@Mod(WorldMotion.ID)
public final class WorldMotion {
    static final String ID="worldmotion";
    static final Logger LOG=LogUtils.getLogger();
    static Path folder(){return FMLPaths.CONFIGDIR.get().resolve(ID);}

    @Mod.EventBusSubscriber(modid=ID,bus=Mod.EventBusSubscriber.Bus.MOD,value=Dist.CLIENT)
    public static final class Resources {
        @SubscribeEvent public static void shaders(RegisterShadersEvent event) throws IOException {
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"mesh"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX_COLOR),shader->Mesh.shader=shader);
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"soft"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_TEX_LIGHTMAP_COLOR),shader->Effects.shader=shader);
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"overcast"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION),shader->Overcast.shader=shader);
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"horizon"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR),shader->Horizon.shader=shader);
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"resolve"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION),shader->Horizon.resolve=shader);
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"surface"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR),shader->Horizon.surface=shader);
            // Register once. Each stage selects its own programs without reloading client resources.
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"harbour_overcast"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION),shader->Overcast.harbourSky=shader);
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"harbour_horizon"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR),shader->Horizon.harbourHorizon=shader);
            event.registerShader(new net.minecraft.client.renderer.ShaderInstance(event.getResourceProvider(),
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(ID,"harbour_surface"),
                com.mojang.blaze3d.vertex.DefaultVertexFormat.POSITION_COLOR),shader->Horizon.harbourSurface=shader);
        }
        @SubscribeEvent public static void find(AddPackFindersEvent event){
            if(event.getPackType()!=PackType.CLIENT_RESOURCES)return;
            event.addRepositorySource(accept->{
                var dir=folder().resolve("pack");
                if(!Files.isRegularFile(dir.resolve("pack.mcmeta")))return;
                var pack=Pack.readMetaAndCreate(ID,Component.literal("WorldMotion"),true,
                    id->new PathPackResources(id,dir,false),PackType.CLIENT_RESOURCES,Pack.Position.BOTTOM,PackSource.BUILT_IN);
                if(pack!=null)accept.accept(pack);
            });
        }
        @SubscribeEvent public static void listeners(RegisterClientReloadListenersEvent event){
            event.registerReloadListener((ResourceManagerReloadListener) manager->Client.reload());
        }
    }
    @Mod.EventBusSubscriber(modid=ID,value=Dist.CLIENT)
    public static final class Client {
        static volatile List<Scene> configs=List.of();
        private static net.minecraft.client.multiplayer.ClientLevel level;
        private static Stage stage;
        private static boolean enabled=true;
        private static String status="Idle";

        static void reload(){
            var dir=folder().resolve("scenes");
            var next=new ArrayList<Scene>();
            var catalogs=new HashMap<String,Map<String,Binding>>();
            var gson=new Gson();
            try{
                Files.createDirectories(dir);
                try(var files=Files.list(dir)){
                    for(var file:files.filter(f->f.toString().endsWith(".json")).sorted().toList()){
                        try(var reader=Files.newBufferedReader(file)){
                            var config=gson.fromJson(reader,Scene.class);
                            if(config.bindings!=null){
                                String name=config.bindings;
                                if(!name.matches("[a-zA-Z0-9_-]+[.]json"))throw new IOException("Invalid binding file "+name);
                                if(!catalogs.containsKey(name)){
                                    try(var in=Files.newBufferedReader(folder().resolve("bindings").resolve(name))){
                                        Map<String,Binding> groups=gson.fromJson(in,new TypeToken<Map<String,Binding>>(){}.getType());
                                        groups.forEach((id,group)->group.validate(id));
                                        catalogs.put(name,groups);
                                    }
                                }
                                config.links=catalogs.get(name);
                            }
                            config.validate();
                            next.add(config);
                        }catch(Exception e){
                            LOG.error("Invalid scene {}, keeping previous configuration",file,e);
                            status=file.getFileName()+" · "+e.getMessage();return;
                        }
                    }
                }
            }catch(IOException e){LOG.error("Cannot read {}",dir,e);status=e.toString();return;}
            configs=next;clear();LOG.info("Loaded {} WorldMotion scenes",configs.size());
        }
        static void clear(){
            if(stage!=null)stage.close();
            stage=null;level=null;status="Idle";
        }
        static void select(Minecraft mc){
            clear();
            level=mc.level;
            if(level==null)return;
            var local=mc.getSingleplayerServer();
            var remote=mc.getCurrentServer();
            String save=local==null?null:local.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString();
            String address=remote==null?null:remote.ip;
            for(var c:configs){
                if(!level.dimension().location().toString().equals(c.dimension))continue;
                if(!(save!=null?save.equals(c.save):address!=null&&address.equalsIgnoreCase(c.server)))continue;
                try{
                    stage=new Stage(mc,c);
                    status=c.instances.size()+" instances, "+c.models.size()+" models, "+c.screens.size()+" screens";
                    LOG.info("WorldMotion active: {}",status);
                }catch(Exception e){status=e.toString();LOG.error("Scene not activated",e);}
                return;
            }
            status="No matching scene";
        }
        public static void changed(net.minecraft.client.multiplayer.ClientLevel source,
                net.minecraft.core.BlockPos pos,net.minecraft.world.level.block.state.BlockState after){
            if(source==level && stage!=null){
                stage.index.changed(pos,after);
                if(stage.sky!=null)stage.sky.section(pos.getX()>>4,pos.getZ()>>4,false);
            }
        }
        public static void meshChanged(int x,int z){
            if(stage!=null && stage.sky!=null)stage.sky.section(x,z,true);
        }
        @SubscribeEvent public static void loaded(net.minecraftforge.event.level.ChunkEvent.Load event){
            if(stage!=null && event.getLevel()==level && event.getChunk() instanceof net.minecraft.world.level.chunk.LevelChunk chunk){
                stage.index.loaded(chunk);
                if(stage.sky!=null)stage.sky.chunk(chunk.getPos(),true);
            }
        }
        @SubscribeEvent public static void unloaded(net.minecraftforge.event.level.ChunkEvent.Unload event){
            if(stage!=null && event.getLevel()==level && stage.sky!=null)
                stage.sky.chunk(event.getChunk().getPos(),false);
        }
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event){
            if(event.phase!=TickEvent.Phase.END)return;
            var mc=Minecraft.getInstance();
            if(level!=mc.level)select(mc);
            if(stage!=null && enabled)stage.audio(mc);
        }
        @SubscribeEvent public static void started(net.minecraftforge.client.event.sound.PlaySoundSourceEvent event){
            if(event.getSound() instanceof MovieScreen.Track track)track.started=System.nanoTime();
        }
        @SubscribeEvent public static void distance(ViewportEvent.RenderFog event){
            if(stage!=null && enabled && stage.sky!=null && level==Minecraft.getInstance().level && !ShaderPacks.active())
                stage.sky.distance(event);
        }
        @SubscribeEvent public static void fog(ViewportEvent.ComputeFogColor event){
            if(stage!=null && enabled && stage.sky!=null && level==Minecraft.getInstance().level)
                stage.sky.fog(event,level);
        }
        private static final org.joml.Matrix4f packView=new org.joml.Matrix4f();
        private static boolean haveView;
        private static boolean requested,groundDrawn;
        private static int depth=-1;

        /** Called by remote renderers after the sky pass. Never reuse another camera's depth. */
        public static void requestTerrainDepth(){
            requested=true;
        }
        public static int terrainDepth(){
            return level==Minecraft.getInstance().level && enabled && stage!=null ? depth : -1;
        }
        public static boolean hasTerrain(){
            return enabled && stage!=null && stage.sky!=null && stage.sky.terrain!=null
                    && level==Minecraft.getInstance().level;
        }
        public static net.minecraft.world.phys.Vec3 terrainHit(net.minecraft.world.phys.Vec3 from,net.minecraft.world.phys.Vec3 to){
            return hasTerrain()?stage.sky.terrain.raycast(level,from,to):null;
        }
        /** First air block above the solid LOD at this column, only for missing client chunks. */
        public static Integer terrainSurfaceY(int x,int z){
            return hasTerrain()?stage.sky.terrain.surfaceY(level,x,z):null;
        }
        @SubscribeEvent(priority=net.minecraftforge.eventbus.api.EventPriority.HIGHEST)
        public static void draw(RenderLevelStageEvent event){
            if(event.getStage()==RenderLevelStageEvent.Stage.AFTER_SKY){
                requested=groundDrawn=false;
                depth=-1;
            }
            var mc=Minecraft.getInstance();
            if(stage==null || !enabled || level!=mc.level)return;
            var phase=event.getStage();
            if(ShaderPacks.shadow())return;
            if(ShaderPacks.active()){
                // Oculus resolves the pack at the end of LevelRenderer. Drawing into its
                // G-buffer before that would lose the LOD or contaminate material targets.
                // Forge 1.20.1 passes the projection stack to AFTER_LEVEL. Preserve
                // the earlier world transform, including camera roll, for this frame.
                var stack=event.getPoseStack();
                if(phase!=RenderLevelStageEvent.Stage.AFTER_LEVEL){
                    if(phase==RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES || phase==RenderLevelStageEvent.Stage.AFTER_PARTICLES){
                        packView.set(RenderSystem.getModelViewMatrix()).mul(stack.last().pose());
                        haveView=true;
                    }
                    return;
                }
                mc.getMainRenderTarget().bindWrite(true);
                RenderSystem.depthFunc(org.lwjgl.opengl.GL11.GL_LEQUAL);
                stack.pushPose();
                try{
                    if(!haveView){
                        var camera=event.getCamera();
                        packView.rotationX((float)Math.toRadians(camera.getXRot()))
                            .rotateY((float)Math.toRadians(camera.getYRot()+180));
                    }
                    stack.last().pose().set(RenderSystem.getModelViewMatrix()).invert().mul(packView);
                    if(stage.sky!=null)stage.sky.ground(event,level);
                    stage.render(event);
                }finally{
                    haveView=false;
                    stack.popPose();
                }
                return;
            }
            if(phase==RenderLevelStageEvent.Stage.AFTER_SKY && stage.sky!=null)stage.sky.sky(event,level);
            // Capture solid terrain before vehicles. Some replacement chunk renderers skip the cutout event.
            if(requested && !groundDrawn && hasTerrain() &&
                    (phase==RenderLevelStageEvent.Stage.AFTER_CUTOUT_BLOCKS || phase==RenderLevelStageEvent.Stage.AFTER_ENTITIES)){
                depth=stage.sky.ground(event,level,true);
                groundDrawn=true;
            }
            if(phase==RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES && !groundDrawn && stage.sky!=null)stage.sky.ground(event,level);
            if(phase==RenderLevelStageEvent.Stage.AFTER_PARTICLES)stage.render(event);
        }
        @SubscribeEvent public static void commands(RegisterClientCommandsEvent event){
            Command<net.minecraft.commands.CommandSourceStack> state=ctx->{
                ctx.getSource().sendSuccess(()->Component.literal("WorldMotion · "+(enabled?status:"Off")),false);
                return 1;
            };
            event.getDispatcher().register(literal(ID).executes(state)
                .then(literal("off").executes(ctx->{enabled=false;if(stage!=null)stage.silence();return state.run(ctx);}))
                .then(literal("on").executes(ctx->{enabled=true;return state.run(ctx);}))
                .then(literal("reload").executes(ctx->{
                    reload();
                    if(level==null)select(Minecraft.getInstance());
                    return state.run(ctx);
                })));
        }
    }
}

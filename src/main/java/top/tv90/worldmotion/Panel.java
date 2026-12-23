package top.tv90.worldmotion;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** One physical sign. Both faces share the same rectangular set of vanilla blocks. */
@Mod.EventBusSubscriber(modid=WorldMotion.ID,value=Dist.CLIENT)
final class Panel {
    int[] from,to;
    String[] rows;
    transient boolean breakTogether=true;
    private transient BlockPos min,max;
    private transient Block[] blocks;
    private record Pending(ServerLevel level,Panel panel){}
    private static final Map<Pending,BlockPos> pending=new HashMap<>();

    void register(Map<BlockPos,Panel> index,float[] support){
        if(from==null || to==null || support==null || rows==null || from.length!=3 || to.length!=3)
            throw new IllegalArgumentException("Missing sign bounds or support");
        min=new BlockPos(from[0],from[1],from[2]);
        max=new BlockPos(to[0],to[1],to[2]);
        for(int i=0;i<3;i++)if(to[i]<from[i] || (long)to[i]-from[i]>=32)
            throw new IllegalArgumentException("Invalid sign bounds");
        if(from[0]!=to[0] && from[2]!=to[2] || rows.length!=to[1]-from[1]+1)
            throw new IllegalArgumentException("Sign must be a single vertical plate");
        blocks=new Block[rows.length];
        for(int i=0;i<rows.length;i++){
            blocks[i]=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(rows[i])).orElseThrow();
            if(blocks[i].defaultBlockState().isAir())throw new IllegalArgumentException("Missing sign backing");
        }
        for(BlockPos pos:BlockPos.betweenClosed(min,max))
            if(index.putIfAbsent(pos.immutable(),this)!=null)throw new IllegalArgumentException("Overlapping signs");
        if(index.get(BlockPos.containing(support[0],support[1],support[2]))!=this)
            throw new IllegalArgumentException("Sign anchor outside backing");
    }
    boolean matches(Level level,BlockPos pos){
        return level.getBlockState(pos).is(blocks[pos.getY()-min.getY()]);
    }
    private static Map<BlockPos,Panel> index(ServerLevel level){
        var server=level.getServer();
        if(!server.isSingleplayer())return Map.of();
        String save=server.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString();
        for(Scene s:WorldMotion.Client.configs)
            if(save.equals(s.save)&&level.dimension().location().toString().equals(s.dimension))return s.panels;
        return Map.of();
    }
    private static void queue(ServerLevel level,Map<BlockPos,Panel> signs,BlockPos hit){
        var panel=signs.get(hit);
        if(panel!=null && panel.breakTogether && panel.matches(level,hit))
            pending.putIfAbsent(new Pending(level,panel),hit.immutable());
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void mine(BlockEvent.BreakEvent e){
        if(e.getLevel() instanceof ServerLevel level)queue(level,index(level),e.getPos());
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public static void blast(ExplosionEvent.Detonate e){
        if(e.getLevel() instanceof ServerLevel level){
            var signs=index(level);
            if(!signs.isEmpty())for(BlockPos pos:e.getAffectedBlocks())queue(level,signs,pos);
        }
    }
    @SubscribeEvent public static void end(TickEvent.ServerTickEvent event){
        if(event.phase!=TickEvent.Phase.END || pending.isEmpty())return;
        var jobs=Map.copyOf(pending);
        pending.clear();
        jobs.forEach((job,hit)->{
            var level=job.level;
            var sign=job.panel;
            // A cancelled or failed dig must leave every other cell alone.
            if(!level.hasChunkAt(hit) || sign.matches(level,hit))return;
            for(BlockPos pos:BlockPos.betweenClosed(sign.min,sign.max)){
                if(level.hasChunkAt(pos) && sign.matches(level,pos))level.removeBlock(pos,false);
            }
        });
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent event){pending.clear();}
}

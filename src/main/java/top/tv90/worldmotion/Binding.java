package top.tv90.worldmotion;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.LevelChunk;

/** A group of real map blocks shared by one or more effects. */
final class Binding {
    String removeOn;
    Part[] parts;
    private transient BlockPos[] positions;
    private transient Block[] expected;

    static final class Part {
        int[] from,to;
        String block;
    }

    void validate(String id){
        if(!("any".equals(removeOn)||"all".equals(removeOn)) || parts==null || parts.length==0)
            throw new IllegalArgumentException("Invalid binding "+id);
        var cells=new LinkedHashMap<BlockPos,Block>();
        for(Part p:parts){
            int[] a=p.from,b=p.to==null?a:p.to;
            if(a==null || a.length!=3 || b.length!=3 || p.block==null)
                throw new IllegalArgumentException("Invalid bounds in "+id);
            long count=1;
            for(int k=0;k<3;k++){
                long size=(long)b[k]-a[k]+1;
                if(size<=0 || size>65536 || (count*=size)>65536-cells.size())
                    throw new IllegalArgumentException("Invalid volume in "+id);
            }
            Block block=BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(p.block)).orElseThrow(
                ()->new IllegalArgumentException("Unknown block in "+id+": "+p.block));
            if(block.defaultBlockState().isAir())throw new IllegalArgumentException("Air support in "+id);
            for(var pos:BlockPos.betweenClosed(a[0],a[1],a[2],b[0],b[1],b[2]))
                if(cells.put(pos.immutable(),block)!=null)throw new IllegalArgumentException("Overlapping supports in "+id);
        }
        positions=cells.keySet().toArray(BlockPos[]::new);
        expected=cells.values().toArray(Block[]::new);
    }

    // State belongs to one stage. Do not retain damage across levels or rounds.
    final class State {
        private final boolean[] missing=new boolean[positions.length];
        boolean visible=true;
        private int lost;

        void attach(Index index){
            for(int i=0;i<positions.length;i++) index.add(new Support(this,i,positions[i]));
        }
        void update(int i,BlockState block){
            boolean gone=!block.is(expected[i]);
            if(missing[i]==gone)return;
            missing[i]=gone;
            lost+=gone?1:-1;
            visible="any".equals(removeOn)?lost==0:lost<positions.length;
        }
    }

    private record Support(State state,int slot,BlockPos pos){
        void apply(BlockState block){state.update(slot,block);}
    }

    // The stage owns these indices. No chunk or level objects are retained.
    static final class Index {
        private static final int PERIOD=40;
        private final Long2ObjectOpenHashMap<ArrayList<Support>> blocks=new Long2ObjectOpenHashMap<>();
        private final Long2ObjectOpenHashMap<ArrayList<Support>> chunks=new Long2ObjectOpenHashMap<>();
        private final ArrayList<ArrayList<Support>> groups=new ArrayList<>();
        private int phase;

        private void add(Support item){
            var pos=item.pos();
            blocks.computeIfAbsent(pos.asLong(),k->new ArrayList<>(1)).add(item);
            long key=ChunkPos.asLong(pos.getX()>>4,pos.getZ()>>4);
            var group=chunks.get(key);
            if(group==null){
                group=new ArrayList<>();
                groups.add(group);
                chunks.put(key,group);
            }
            group.add(item);
        }
        void changed(BlockPos pos,BlockState block){
            var items=blocks.get(pos.asLong());
            if(items!=null)for(var item:items)item.apply(block);
        }
        void loaded(LevelChunk chunk){
            var items=chunks.get(chunk.getPos().toLong());
            if(items!=null)read(chunk,items);
        }
        private static void read(LevelChunk chunk,ArrayList<Support> items){
            for(var item:items)item.apply(chunk.getBlockState(item.pos()));
        }
        // Catch bulk replacements that bypass block notifications. Unloaded chunks
        // preserve their last known state and never trigger a fetch.
        void refresh(ClientLevel level,boolean initial){
            for(int i=initial?0:phase;i<groups.size();i+=initial?1:PERIOD){
                var items=groups.get(i);
                var pos=items.get(0).pos();
                var chunk=level.getChunkSource().getChunk(pos.getX()>>4,pos.getZ()>>4,ChunkStatus.FULL,false);
                if(chunk!=null)read(chunk,items);
            }
            if(!initial)phase=(phase+1)%PERIOD;
        }
    }
}

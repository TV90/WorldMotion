package top.tv90.worldmotion;

import java.util.LinkedHashMap;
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
        void update(ClientLevel level){
            int lost=0;
            LevelChunk chunk=null;
            int cx=0,cz=0;
            for(int i=0;i<positions.length;i++){
                var pos=positions[i];
                if(i==0 || cx!=(pos.getX()>>4) || cz!=(pos.getZ()>>4)){
                    cx=pos.getX()>>4;cz=pos.getZ()>>4;
                    chunk=level.getChunkSource().getChunk(cx,cz,ChunkStatus.FULL,false);
                }
                // A chunk outside view gives no new evidence. Never request a load or sample placeholder air.
                if(chunk!=null)missing[i]=!chunk.getBlockState(pos).is(expected[i]);
                if(missing[i])lost++;
            }
            visible="any".equals(removeOn)?lost==0:lost<positions.length;
        }
    }
}
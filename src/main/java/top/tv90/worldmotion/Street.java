package top.tv90.worldmotion;

import com.mojang.blaze3d.vertex.*;
import java.util.HashSet;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/** One small patch of exposed pavement. Only query chunks the client already has. */
final class Street implements AutoCloseable {
    private final HashSet<Block> allowed=new HashSet<>();
    private final int low,high;
    private final BufferBuilder builder=new BufferBuilder(512*1024);
    private final VertexBuffer gpu=new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
    private boolean visible;
    private long next;
    private int cx,cz;

    Street(Scene.Atmosphere a){
        for(String id:a.pavement)allowed.add(BuiltInRegistries.BLOCK.get(ResourceLocation.parse(id)));
        low=a.streetMinY;high=a.streetMaxY;
    }
    void update(ClientLevel level,Vec3 eye){
        if(eye.y<low || eye.y>high+47){visible=false;next=0;return;}
        int x0=(int)Math.floor(eye.x),z0=(int)Math.floor(eye.z);
        if(level.getGameTime()<next && Math.abs(x0-cx)<9 && Math.abs(z0-cz)<9)return;
        cx=x0;cz=z0;next=level.getGameTime()+12;
        var p=new BlockPos.MutableBlockPos();
        builder.begin(VertexFormat.Mode.QUADS,DefaultVertexFormat.POSITION_COLOR);
        for(int z=z0-44;z<=z0+44;z++)for(int x=x0-44;x<=x0+44;x++){
            if(!level.getChunkSource().hasChunk(x>>4,z>>4))continue;
            int y=level.getHeight(Heightmap.Types.MOTION_BLOCKING,x,z);
            if(y-1<low||y-1>high||!allowed.contains(level.getBlockState(p.set(x,y-1,z)).getBlock()))continue;
            for(int k=0;k<4;k++)builder.vertex(x+(k&1^(k>>1)),y+.008,z+(k>>1)).color(0,0,0,255).endVertex();
            int seed=(x*73471 ^ z*113267)*9277;
            seed^=seed>>>16;
            if((seed&15)!=0)continue;
            // Corner indices and a stable fold/animation seed, independent of render distance.
            for(int k=0;k<4;k++)builder.vertex(x+.5,y+.026,z+.5).color((k&1^(k>>1))*255,(k>>1)*255,seed>>8&255,128).endVertex();
        }
        var patch=builder.endOrDiscardIfEmpty();
        visible=patch!=null;
        if(visible){gpu.bind();gpu.upload(patch);VertexBuffer.unbind();}
    }
    void draw(){if(visible){gpu.bind();gpu.draw();}}
    public void close(){gpu.close();}
}

package top.tv90.worldmotion;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkStatus;

/** Each texel represents a 16x16 chunk. Only the client cache can claim a cell.
 * No chunk references, block snapshots or server requests are kept here. */
final class ChunkCoverage implements AutoCloseable {
    private static final int SIZE=128, PITCH=SIZE+1;
    private final boolean[] resident=new boolean[SIZE*SIZE];
    private final int[] prefix=new int[PITCH*PITCH];
    private DynamicTexture mask;
    private final net.minecraft.core.BlockPos.MutableBlockPos probe=new net.minecraft.core.BlockPos.MutableBlockPos();
    private int groups;
    private int left,top,range,scan;
    private boolean dirty;
    private long tick=Long.MIN_VALUE;

    void change(ChunkPos pos,boolean loaded){
        if(mask!=null)put(pos.x-left,pos.z-top,loaded);
    }
    private void put(int x,int z,boolean loaded){
        if(x<0||z<0||x>=SIZE||z>=SIZE||resident[z*SIZE+x]==loaded)return;
        resident[z*SIZE+x]=loaded;
        mask.getPixels().setPixelRGBA(x,z,loaded?0xffffffff:0xff000000);
        dirty=true;
    }
    private void row(ClientLevel level,int z){
        var cache=level.getChunkSource();
        for(int x=0;x<SIZE;x++)
            put(x,z,cache.getChunk(left+x,top+z,ChunkStatus.FULL,false)!=null);
    }
    // A received column may still have missing meshes, especially after a teleport.
    // Pack 32 independent 16-block sections per RGBA texel, below the resident mask.
    private void sections(ClientLevel level,int cx,int cz){
        var renderer=net.minecraft.client.Minecraft.getInstance().levelRenderer;
        var image=mask.getPixels();
        int radius=range/16;
        for(int z=cz-radius;z<=cz+radius;z++)for(int x=cx-radius;x<=cx+radius;x++){
            int u=x-left,v=z-top;
            if(u<0 || v<0 || u>=SIZE || v>=SIZE || !resident[v*SIZE+u])continue;
            var chunk=level.getChunkSource().getChunk(x,z,ChunkStatus.FULL,false);
            if(chunk==null){put(u,v,false);continue;}
            var slices=chunk.getSections();
            for(int g=0;g<groups;g++){
                int bits=0;
                for(int k=32*g;k<Math.min(slices.length,32*g+32);k++){
                    // Empty (including destroyed) sections never need their static proxy.
                    if(slices[k].hasOnlyAir() || renderer.isChunkCompiled(probe.set(x*16,level.getMinBuildHeight()+16*k,z*16)))
                        bits|=1<<(k&31);
                }
                int row=v+(g+1)*SIZE;
                if(image.getPixelRGBA(u,row)!=bits){
                    image.setPixelRGBA(u,row,bits);
                    dirty=true;
                }
            }
        }
    }
    void prepare(ClientLevel level,int cx,int cz,int distance,boolean seamless){
        boolean first=mask==null;
        if(first){
            groups=seamless?(level.getSectionsCount()+31)/32:0;
            mask=new DynamicTexture(SIZE,SIZE*(groups+1),true);
            mask.setFilter(false,false);
            dirty=true;
        }
        // Recenter in large steps. Ordinary movement only changes the cells that
        // arrived or retired. The periodic row covers nonstandard cache swaps.
        if(first||range!=distance||Math.abs(cx-left-SIZE/2)>16||Math.abs(cz-top-SIZE/2)>16){
            left=cx-SIZE/2;top=cz-SIZE/2;
            range=distance;
            for(int z=0;z<SIZE;z++)row(level,z);
        }else if(tick!=level.getGameTime()){
            row(level,scan);
            scan=(scan+1)%SIZE;
        }
        if(groups>0 && (dirty || tick!=level.getGameTime()))sections(level,cx,cz);
        tick=level.getGameTime();
        if(!dirty)return;
        // Summed area allows completely native tiles to skip the draw call.
        for(int z=0;z<SIZE;z++){
            int sum=0;
            for(int x=0;x<SIZE;x++){
                if(resident[z*SIZE+x])sum++;
                prefix[(z+1)*PITCH+x+1]=prefix[z*PITCH+x+1]+sum;
            }
        }
        mask.upload();
        dirty=false;
    }
    boolean full(float minX,float minZ,float maxX,float maxZ){
        if(groups>0)return false;
        int x0=((int)Math.floor(minX)>>4)-left,z0=((int)Math.floor(minZ)>>4)-top;
        int x1=((int)Math.floor(maxX)>>4)-left+1,z1=((int)Math.floor(maxZ)>>4)-top+1;
        if(x0<0||z0<0||x1>SIZE||z1>SIZE)return false;
        return prefix[z1*PITCH+x1]-prefix[z1*PITCH+x0]-prefix[z0*PITCH+x1]+prefix[z0*PITCH+x0]
                ==(x1-x0)*(z1-z0);
    }
    void bind(ShaderInstance shader){
        shader.setSampler("Sampler1",mask.getId());
        shader.safeGetUniform("ChunkOrigin").set((float)left,(float)top);
    }
    @Override public void close(){
        if(mask!=null){mask.close();mask=null;}
    }
}

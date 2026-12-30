package top.tv90.worldmotion;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientChunkCache;
import java.util.BitSet;
import java.lang.reflect.Field;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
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
    private final BitSet pending=new BitSet(SIZE*SIZE);
    private boolean meshEvents;
    private int groups;
    private int left,top,range,scan;
    private boolean dirty;
    private long tick=Long.MIN_VALUE;

    void change(ChunkPos pos,boolean loaded){
        if(mask==null)return;
        put(pos.x-left,pos.z-top,loaded);
        if(loaded)section(pos.x,pos.z,false);
    }
    void section(int x,int z,boolean mesh){
        if(mesh)meshEvents=true;
        int u=x-left,v=z-top;
        if(groups>0 && u>=0 && u<SIZE && v>=0 && v<SIZE)pending.set(v*SIZE+u);
    }
    private void put(int x,int z,boolean loaded){
        if(x<0||z<0||x>=SIZE||z>=SIZE||resident[z*SIZE+x]==loaded)return;
        resident[z*SIZE+x]=loaded;
        if(groups>0)pending.set(z*SIZE+x,loaded);
        mask.getPixels().setPixelRGBA(x,z,loaded?0xffffffff:0xff000000);
        dirty=true;
    }
    private void row(ClientLevel level,int z){
        var cache=level.getChunkSource();
        for(int x=0;x<SIZE;x++)
            put(x,z,cache.getChunk(left+x,top+z,ChunkStatus.FULL,false)!=null);
    }
    // 视距改变时原版会替换 Storage。只缓存字段定义，不持有旧世界或区块对象。
    private static final Field STORAGE=ObfuscationReflectionHelper.findField(ClientChunkCache.class,"f_104410_");
    private static final Field CENTER_X=ObfuscationReflectionHelper.findField(STORAGE.getType(),"f_104469_");
    private static final Field CENTER_Z=ObfuscationReflectionHelper.findField(STORAGE.getType(),"f_104470_");
    private static final Field RADIUS=ObfuscationReflectionHelper.findField(STORAGE.getType(),"f_104467_");
    private int centerX,centerZ,radius;

    // 热缓存的摘除/放回不产生原版加载事件。只记录坐标，等客户端该帧操作全部完成再读真实状态。
    @net.minecraftforge.fml.common.Mod.EventBusSubscriber(modid=WorldMotion.ID,
            value=net.minecraftforge.api.distmarker.Dist.CLIENT,bus=net.minecraftforge.fml.common.Mod.EventBusSubscriber.Bus.MOD)
    public static final class Slots {
        private static final int MAX=1024;
        private static final it.unimi.dsi.fastutil.longs.LongArrayList changed=new it.unimi.dsi.fastutil.longs.LongArrayList();
        @net.minecraftforge.eventbus.api.SubscribeEvent
        public static void enqueue(net.minecraftforge.fml.event.lifecycle.InterModEnqueueEvent event){
            java.util.function.BiConsumer<ClientLevel,ChunkPos> listener=(world,pos)->{
                if(world==net.minecraft.client.Minecraft.getInstance().level && changed.size()<MAX)changed.add(pos.toLong());
            };
            net.minecraftforge.fml.InterModComms.sendTo("bfmc","bfmc:client_chunk_slot",()->listener);
        }
    }

    private void reconcile(ClientLevel level){
        var cache=level.getChunkSource();
        var changed=Slots.changed;
        if(mask!=null){
            if(changed.size()==Slots.MAX){
                for(int z=0;z<SIZE;z++)row(level,z);
                if(groups>0)pending.set(0,SIZE*SIZE);
            }else for(int i=0;i<changed.size();i++){
                long pos=changed.getLong(i);
                int x=ChunkPos.getX(pos),z=ChunkPos.getZ(pos);
                put(x-left,z-top,cache.getChunk(x,z,ChunkStatus.FULL,false)!=null);
                section(x,z,false);
            }
        }
        changed.clear();
        int x,z,r;
        try{
            var storage=STORAGE.get(cache);
            x=CENTER_X.getInt(storage);
            z=CENTER_Z.getInt(storage);
            r=RADIUS.getInt(storage);
        }catch(IllegalAccessException e){
            throw new IllegalStateException("Cannot read client chunk window",e);
        }
        if(x==centerX && z==centerZ && r==radius)return;
        // 移动接收中心时原版环形槽的可读范围也变化，和相机所处区块并不总是一致。
        if(mask!=null && radius>0){
            int x0=Math.max(left,Math.min(x-r,centerX-radius));
            int x1=Math.min(left+SIZE-1,Math.max(x+r,centerX+radius));
            int z0=Math.max(top,Math.min(z-r,centerZ-radius));
            int z1=Math.min(top+SIZE-1,Math.max(z+r,centerZ+radius));
            int commonL=Math.max(x-r,centerX-radius),commonR=Math.min(x+r,centerX+radius);
            for(int v=z0;v<=z1;v++){
                boolean now=Math.abs(z-v)<=r,old=Math.abs(centerZ-v)<=radius;
                for(int u=x0;u<=x1;u++){
                    if(old && now && u==commonL && commonR>=commonL){u=commonR;continue;}
                    if((old && Math.abs(u-centerX)<=radius)==(now && Math.abs(u-x)<=r))continue;
                    put(u-left,v-top,cache.getChunk(u,v,ChunkStatus.FULL,false)!=null);
                }
            }
        }
        centerX=x;centerZ=z;radius=r;
    }

    // 保留桌面版的滚动遮罩，按覆盖方向决定复制顺序，避免覆盖仍需读取的像素。
    private void slide(ClientLevel level,int dx,int dz){
        int offset=dz*SIZE+dx,step=offset>0?1:-1;
        var image=mask.getPixels();
        var cache=level.getChunkSource();
        for(int i=step>0?0:resident.length-1;i>=0&&i<resident.length;i+=step){
            int x=i%SIZE,z=i/SIZE,ox=x+dx,oz=z+dz;
            if(ox>=0&&ox<SIZE&&oz>=0&&oz<SIZE){
                int from=i+offset;
                put(x,z,resident[from]);
                if(resident[i]){
                    pending.set(i,pending.get(from));
                    for(int row=SIZE;row<=groups*SIZE;row+=SIZE)
                        image.setPixelRGBA(x,z+row,image.getPixelRGBA(ox,oz+row));
                }
            }else{
                put(x,z,false);
                put(x,z,cache.getChunk(left+x,top+z,ChunkStatus.FULL,false)!=null);
            }
        }
        dirty=true;
    }
    // A received column may still have missing meshes, especially after a teleport.
    // Pack 32 independent 16-block sections per RGBA texel, below the resident mask.
    private void sections(ClientLevel level){
        var renderer=net.minecraft.client.Minecraft.getInstance().levelRenderer;
        var image=mask.getPixels();
        for(int i=pending.nextSetBit(0);i>=0;i=pending.nextSetBit(i+1)){
            if(!resident[i])continue;
            int u=i%SIZE,v=i/SIZE,x=u+left,z=v+top;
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
        pending.clear();
    }
    void prepare(ClientLevel level,int cx,int cz,int distance,boolean seamless){
        reconcile(level);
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
            int dx=cx-SIZE/2-left,dz=cz-SIZE/2-top;
            boolean reuse=!first && range==distance && groups>0 && meshEvents && Math.abs(dx)<=32 && Math.abs(dz)<=32;
            left=cx-SIZE/2;top=cz-SIZE/2;
            range=distance;
            if(reuse)slide(level,dx,dz);
            else{
                if(groups>0)pending.set(0,SIZE*SIZE);
                for(int z=0;z<SIZE;z++)row(level,z);
            }
        }else if(tick!=level.getGameTime()){
            row(level,scan);
            if(groups>0)pending.set(scan*SIZE,(scan+1)*SIZE);
            scan=(scan+1)%SIZE;
        }
        if(groups>0){
            if(!meshEvents && (dirty || tick!=level.getGameTime()))pending.set(0,SIZE*SIZE);
            if(!pending.isEmpty())sections(level);
        }
        tick=level.getGameTime();
        if(!dirty)return;
        // Summed area allows completely native tiles to skip the draw call.
        if(groups==0)for(int z=0;z<SIZE;z++){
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

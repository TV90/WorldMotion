package top.tv90.worldmotion;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.Comparator;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Read-only optical queries. Only the server thread sees worlds; the worker owns file IO and BVH construction. */
@Mod.EventBusSubscriber(modid=WorldMotion.ID)
public final class OpticalTerrain {
    private OpticalTerrain(){}
    private static final int MAX_MAPS=4;
    private static final WeakHashMap<ServerLevel,Entry> maps=new WeakHashMap<>();
    private static final ThreadPoolExecutor loader=new ThreadPoolExecutor(0,1,15,TimeUnit.SECONDS,
        new LinkedBlockingQueue<>(),task->{
            var thread=new Thread(task,"WorldMotion optical terrain");
            thread.setDaemon(true);
            return thread;
        });

    private static final class Entry {
        long used;
        volatile TerrainRay.Index index;
        final FutureTask<Void> job;
        Entry(String dimension){
            job=new FutureTask<>(()->{
                try{
                    var folder=WorldMotion.folder();
                    var file=TerrainSource.terrain(folder,dimension);
                    if(file!=null)index=TerrainSource.read(folder.resolve("horizon").resolve(file));
                }catch(InterruptedIOException ignored){
                    // The arena was unloaded while reading.
                }catch(IOException|RuntimeException e){
                    WorldMotion.LOG.warn("Cannot load optical terrain for {}",dimension,e);
                }
                return null;
            });
            loader.execute(job);
        }
        void close(){
            job.cancel(true);
            loader.remove(job);
        }
    }

    private static Entry request(ServerLevel level){
        var entry=maps.get(level);
        if(entry==null){
            if(maps.size()>=MAX_MAPS){
                var oldest=maps.entrySet().stream().min(Comparator.comparingLong(e->e.getValue().used)).orElseThrow();
                maps.remove(oldest.getKey()).close();
            }
            entry=new Entry(level.dimension().location().toString());
            maps.put(level,entry);
        }
        entry.used=System.nanoTime();
        return entry;
    }

    @SubscribeEvent public static void login(PlayerEvent.PlayerLoggedInEvent event){
        if(event.getEntity() instanceof ServerPlayer player)request(player.serverLevel());
    }
    @SubscribeEvent public static void enter(PlayerEvent.PlayerChangedDimensionEvent event){
        if(event.getEntity() instanceof ServerPlayer player)request(player.serverLevel());
    }
    @SubscribeEvent public static void unload(LevelEvent.Unload event){
        if(event.getLevel() instanceof ServerLevel level){
            var entry=maps.remove(level);
            if(entry!=null)entry.close();
        }
    }
    @SubscribeEvent public static void stop(ServerStoppedEvent event){
        maps.values().forEach(Entry::close);
        maps.clear();
    }

    /** null when unknown, empty for a clear segment, otherwise the first solid LOD hit in a missing chunk. */
    public static Optional<Vec3> firstHit(ServerLevel level,Vec3 from,Vec3 to){
        if(!level.getServer().isSameThread())return null;
        var index=request(level).index;
        if(index==null)return null;
        var cache=level.getChunkSource();
        double t=index.hit(from.x,from.y,from.z,to.x,to.y,to.z,(x,z)->cache.getChunkNow(x,z)==null);
        return t<=1?Optional.of(from.lerp(to,t)):Optional.empty();
    }
}

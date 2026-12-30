package top.tv90.worldmotion;

import com.google.gson.Gson;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;

/** Server-side reader for Horizon files. Ignore models, textures and local save aliases. */
final class TerrainSource {
    private TerrainSource(){}
    private record SceneKey(String dimension,String server,String save,Atmosphere atmosphere){}
    private record Atmosphere(String terrain){}

    static String terrain(Path folder,String dimension)throws IOException{
        var dir=folder.resolve("scenes");
        if(!Files.isDirectory(dir))return null;
        String selected=null;
        var gson=new Gson();
        try(var files=Files.list(dir)){
            for(var file:files.filter(p->p.toString().endsWith(".json")).toList()){
                SceneKey scene;
                try(var reader=Files.newBufferedReader(file)){
                    scene=gson.fromJson(reader,SceneKey.class);
                }
                if(scene==null || !dimension.equals(scene.dimension) || scene.atmosphere==null
                    || (scene.save!=null && scene.server==null))continue;
                String name=scene.atmosphere.terrain;
                if(name==null)continue;
                if(!name.matches("[a-zA-Z0-9_-]+[.]gz"))throw new IOException("Invalid horizon file");
                // Multiple join addresses can refer to one arena. Never choose between conflicting maps.
                if(selected!=null && !selected.equals(name))throw new IOException("Ambiguous terrain for "+dimension);
                selected=name;
            }
        }
        return selected;
    }

    static TerrainRay.Index read(Path path)throws IOException{
        try(var input=new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(path),65536),65536))){
            int header=input.readInt(),patterns=0,batches=1,budget=262144;
            if(header==-2){
                patterns=input.readInt();
                if(patterns<0||patterns>65536)throw new IOException("Invalid facade table size");
                input.skipNBytes(patterns*36L);
                batches=input.readInt();budget=2600000;
                if(batches<1||batches>1024)throw new IOException("Invalid skyline batch count");
            }
            short[][] surfaces=new short[batches][];
            byte[] bytes=new byte[0];
            for(int t=0;t<batches;t++){
                if(Thread.interrupted())throw new InterruptedIOException();
                int count=header==-2?input.readInt():header;
                if(count<1||count>262144||count>budget)throw new IOException("Invalid skyline size");
                budget-=count;
                if(bytes.length<count*28)bytes=new byte[count*28];
                input.readFully(bytes,0,count*28);
                int opaque=0;
                for(int i=24;i<count*28;i+=28)if(bytes[i]!=4)opaque++;
                var vertices=surfaces[t]=new short[opaque*12];
                var buf=ByteBuffer.wrap(bytes);
                int pos=0;
                for(int offset=0;offset<count*28;offset+=28){
                    int c=buf.getInt(offset+24),kind=c>>>24;
                    if(kind>7||(kind>=6 && (c&0xffffff)>=patterns))throw new IOException("Invalid horizon material");
                    if(kind==4)continue;
                    for(int j=0;j<24;j+=2)vertices[pos++]=buf.getShort(offset+j);
                }
            }
            if(input.read()!=-1)throw new IOException("Trailing skyline data");
            return new TerrainRay.Index(surfaces);
        }
    }
}

package top.tv90.worldmotion;

import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

/** Run without arguments for the wire format or pass a WorldMotion directory and one or more dimension IDs. */
public final class TerrainSourceTest {
    private static void plane(DataOutputStream out,int y,int kind)throws IOException{
        for(int v:new int[]{0,y,0,32,y,0,32,y,32,0,y,32})out.writeShort(v);
        out.writeInt(kind<<24);
    }
    private static void fixture()throws IOException{
        var path=Files.createTempFile("worldmotion-optical-",".gz");
        try{
            for(boolean legacy:new boolean[]{true,false}){
                try(var out=new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(path)))){
                    if(!legacy){
                        out.writeInt(-2);out.writeInt(1);out.write(new byte[36]);out.writeInt(2);
                        out.writeInt(1);plane(out,16,4);
                    }
                    out.writeInt(1);plane(out,8,legacy?0:6);
                }
                var index=TerrainSource.read(path);
                if(index.hit(4,32,4,4,0,4,(x,z)->true)!=.75)throw new AssertionError("missing solid or hit water");
                if(index.hit(4,32,4,4,0,4,(x,z)->false)<=1)throw new AssertionError("hit real chunk");
            }
        }finally{Files.deleteIfExists(path);}
    }
    private static void check(Path root,String dimension)throws IOException{
        long start=System.nanoTime();
        String file=TerrainSource.terrain(root,dimension);
        if(file==null)throw new AssertionError("No scene for "+dimension);
        var index=TerrainSource.read(root.resolve("horizon").resolve(file));
        long ready=System.nanoTime();
        int hits=0;
        for(int x=-4096;x<=4096;x+=64)for(int z=-4096;z<=4096;z+=64){
            var height=index.surfaceY(x,z,(cx,cz)->true);
            if(height==null)continue;
            hits++;
            int realX=x>>4,realZ=z>>4;
            if(index.hit(x+.5,32768,z+.5,x+.5,-32768,z+.5,(cx,cz)->cx!=realX||cz!=realZ)<=1)
                throw new AssertionError("hit over a loaded column");
        }
        if(hits==0)throw new AssertionError("No surface in "+file);
        System.out.println(file+" buildMs="+(ready-start)/1000000+" occupiedColumns="+hits+" scanMs="+(System.nanoTime()-ready)/1000000);
    }
    public static void main(String[] args)throws IOException{
        fixture();
        for(int i=1;i<args.length;i++)check(Path.of(args[0]),args[i]);
        System.out.println("TerrainSource: legacy, batches, facade, water and real chunk priority passed");
    }
}

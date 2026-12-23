import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import net.minecraft.nbt.*;

/** Read the same surface used by the original terrain bake and the biome at the canopy.
 * Output: a UTF-8 biome ID list, plus (X,Z,256 ground IDs,256 canopy IDs,256 material flags) per chunk. */
public final class Surface {
    static final int AIR=0, BED=1, WATER=2, GRASS=3, TREE=4, SOLID=5;
    static int block(String name){
        return switch(name){
            case "minecraft:air","minecraft:void_air","minecraft:cave_air","minecraft:structure_void",
                 "minecraft:barrier","minecraft:light" -> AIR;
            case "minecraft:bedrock" -> BED;
            case "minecraft:water" -> WATER;
            case "minecraft:grass_block" -> GRASS;
            default -> name.endsWith("_leaves") || name.endsWith("_log") || name.endsWith("_wood")
                    || name.endsWith("_roots") ? TREE : SOLID;
        };
    }
    final Map<String,Integer> ids=new LinkedHashMap<>();
    final byte[] blocks=new byte[1344*256], biomes=new byte[1344*4], result=new byte[768];
    final int[] lo=new int[256], hi=new int[256], canopy=new int[256];

    void unpack(CompoundTag tag,boolean biome,int base){
        ListTag entries=tag.getList("palette",biome?Tag.TAG_STRING:Tag.TAG_COMPOUND);
        byte[] lut=new byte[entries.size()];
        for(int i=0;i<lut.length;i++){
            int value=biome?ids.computeIfAbsent(entries.getString(i),k->ids.size()+1)
                           :block(entries.getCompound(i).getString("Name"));
            if(value>255)throw new IllegalArgumentException("too many biomes");
            lut[i]=(byte)value;
        }
        if(lut.length==0 || lut.length==1 && lut[0]==AIR)return;
        int bits=Math.max(biome?1:4,32-Integer.numberOfLeadingZeros(lut.length-1));
        int per=64/bits, mask=(1<<bits)-1;
        long[] packed=tag.getLongArray("data");
        for(int j=0;j<(biome?64:4096);j++){
            byte v=lut[lut.length==1?0:(int)(packed[j/per]>>>(j%per*bits))&mask];
            if(biome){biomes[base*4+j]=v;continue;}
            if(v==AIR)continue;
            int col=j&255, y=base+(j>>8);
            blocks[base*256+j]=v;
            lo[col]=Math.min(lo[col],y);
            hi[col]=Math.max(hi[col],y);
            if(v==TREE)canopy[col]=Math.max(canopy[col],y);
        }
    }
    byte biome(int c,int y){
        return biomes[(y>>2)*16+(c>>6)*4+((c&15)>>2)];
    }
    void chunk(CompoundTag nbt,DataOutputStream out)throws IOException{
        Arrays.fill(lo,1344);Arrays.fill(hi,-1);Arrays.fill(canopy,-1);
        Arrays.fill(biomes,(byte)0);
        ListTag sections=nbt.getList("sections",Tag.TAG_COMPOUND);
        for(int i=0;i<sections.size();i++){
            var sec=sections.getCompound(i);
            int base=(sec.getByte("Y")+4)*16;
            if(base<0 || base>=1344)continue;
            unpack(sec.getCompound("biomes"),true,base);
            unpack(sec.getCompound("block_states"),false,base);
        }
        Arrays.fill(result,(byte)0);
        for(int c=0;c<256;c++){
            int y=lo[c],end=hi[c];
            if(end<0)continue;
            while(y<end && blocks[(y+1)*256+c]==BED)y++;
            int bed=y;
            while(y<end && blocks[(y+1)*256+c]!=AIR && (y<bed+6 || blocks[(y+1)*256+c]==WATER))y++;
            for(int j=end;j>y;j--)if(blocks[j*256+c]==WATER){y=j;break;}
            result[c]=biome(c,y);
            result[c+256]=biome(c,canopy[c]>=0?canopy[c]:y);
            result[c+512]=(byte)((blocks[y*256+c]==GRASS?1:0)|(blocks[end*256+c]==TREE?2:0));
        }
        out.writeInt(nbt.getInt("xPos"));out.writeInt(nbt.getInt("zPos"));out.write(result);
        for(int i=0;i<sections.size();i++){
            int base=(sections.getCompound(i).getByte("Y")+4)*16;
            if(base>=0 && base<1344)Arrays.fill(blocks,base*256,(base+16)*256,(byte)0);
        }
    }
    void region(Path path,DataOutputStream out)throws IOException{
        byte[] data=Files.readAllBytes(path);
        if(data.length==0)return;
        ByteBuffer hdr=ByteBuffer.wrap(data);
        for(int j=0;j<1024;j++){
            int offset=(hdr.getInt(j*4)>>>8)*4096;
            if(offset==0)continue;
            if(data[offset+4]!=2)throw new IOException("Expected zlib MCA "+path);
            var input=new ByteArrayInputStream(data,offset+5,hdr.getInt(offset)-1);
            try(var in=new DataInputStream(new BufferedInputStream(new InflaterInputStream(input)))){
                chunk(NbtIo.read(in),out);
            }
        }
    }
    public static void main(String[] args)throws IOException{
        var reader=new Surface();
        try(var out=new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(Path.of(args[0])))))){
            for(int i=1;i<args.length;i++)reader.region(Path.of(args[i]),out);
        }
        Files.write(Path.of(args[0]+".biomes"),reader.ids.keySet());
    }
}

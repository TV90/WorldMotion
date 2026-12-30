package top.tv90.worldmotion;

import org.joml.Intersectiond;
import org.joml.Vector2d;
import java.util.Arrays;

/** CPU counterpart of the two-sided solid LOD mesh, only for absent client chunks. */
final class TerrainRay {
    interface Missing { boolean at(int chunkX,int chunkZ); }
    private static final int GROUP=16*12;
    private static final double PAD=1e-6;
    private final double x,y,z,dx,dy,dz,x0,y0,z0,x1,y1,z1;
    private final Vector2d interval=new Vector2d();
    private final Missing missing;
    private double fraction=Double.POSITIVE_INFINITY;

    private TerrainRay(double x,double y,double z,double endX,double endY,double endZ,Missing missing){
        this.x=x;this.y=y;this.z=z;
        dx=endX-x;dy=endY-y;dz=endZ-z;
        x0=Math.min(x,endX)-PAD;y0=Math.min(y,endY)-PAD;z0=Math.min(z,endZ)-PAD;
        x1=Math.max(x,endX)+PAD;y1=Math.max(y,endY)+PAD;z1=Math.max(z,endZ)+PAD;
        this.missing=missing;
    }
    // One compact BVH per active map. A Morton key clusters nearby groups, but only
    // the bounds of ALL their vertices determine visibility, even for spanning roofs.
    static final class Index {
        private final short[][] solids;
        private final long[] order;
        private final short[] boxes;
        private final short[] tops=new short[256*256];
        private final long[] columns=new long[256];
        private final Integer[] heights=new Integer[256];

        Index(short[][] solids){
            this.solids=solids;
            int count=0,limit=0;
            for(var v:solids){
                count+=(v.length+GROUP-1)/GROUP;
                limit=Math.max(limit,v.length);
            }
            order=new long[count];
            boxes=new short[count*12];
            Arrays.fill(columns,Long.MIN_VALUE);
            Arrays.fill(tops,Short.MIN_VALUE);
            // Input batches can span the whole map. Reorder only the owned CPU copy,
            // using scratch space bounded by the largest batch, never the whole map.
            long[] keys=new long[limit/12];
            short[] scratch=new short[limit];
            int i=0;
            for(int tile=0;tile<solids.length;tile++){
                var v=solids[tile];
                for(int f=0;f<v.length;f+=12){
                    int key=spread(v[f]) | spread(v[f+2])<<1;
                    keys[f/12]=((long)key<<32)|f;
                }
                Arrays.sort(keys,0,v.length/12);
                System.arraycopy(v,0,scratch,0,v.length);
                for(int f=0;f<v.length;f+=12)System.arraycopy(scratch,(int)keys[f/12],v,f,12);
                for(int start=0;start<v.length;start+=GROUP){
                    // The format caps each batch at 262144 faces, hence <=16384 groups.
                    order[i++]=(keys[start/12]&0xffffffff00000000L)|((long)tile<<16)|start/GROUP;
                }
            }
            Arrays.sort(order);
            // Heap layout: root 1, children 2n and 2n+1, leaves [count,2*count).
            for(i=0;i<count;i++){
                int entry=(int)order[i],off=(i+count)*6;
                short[] v=solids[entry>>>16];
                int start=(entry&65535)*GROUP,end=Math.min(start+GROUP,v.length);
                for(int k=0;k<3;k++){
                    short min=v[start+k],max=min;
                    for(int p=start+k+3;p<end;p+=3){
                        if(v[p]<min)min=v[p];
                        if(v[p]>max)max=v[p];
                    }
                    boxes[off+k]=min;boxes[off+k+3]=max;
                }
            }
            // Conservative maxima over 32-block cells. Aliases only raise the cutoff.
            // A pathological world-sized batch must not make index construction quadratic.
            for(int off=count*6;off<boxes.length;off+=6){
                int ax=boxes[off]>>5,az=boxes[off+2]>>5,bx=boxes[off+3]>>5,bz=boxes[off+5]>>5;
                if((bx-ax+1)*(bz-az+1)>4096){Arrays.fill(tops,Short.MAX_VALUE);break;}
                for(int x=ax;x<=bx;x++)for(int z=az;z<=bz;z++){
                    int k=cell(x,z);
                    if(tops[k]<boxes[off+4])tops[k]=boxes[off+4];
                }
            }
            for(int n=count-1;n>0;n--)for(int k=0;k<3;k++){
                int child=n*12+k;
                boxes[n*6+k]=(short)Math.min(boxes[child],boxes[child+6]);
                boxes[n*6+k+3]=(short)Math.max(boxes[child+3],boxes[child+9]);
            }
        }
        private static int cell(int x,int z){return ((x&255)<<8)|(z&255);}
        private static int spread(short value){
            int x=value+32768;
            x=(x|x<<8)&0x00ff00ff;
            x=(x|x<<4)&0x0f0f0f0f;
            x=(x|x<<2)&0x33333333;
            return (x|x<<1)&0x55555555;
        }
        double hit(double x,double y,double z,double ex,double ey,double ez,Missing missing){
            // High ballistic arcs rarely reach the world envelope. Avoid even a ray allocation.
            double low=Math.min(y,ey)-PAD;
            if(order.length==0 || low>boxes[10] || Math.max(y,ey)<boxes[7]-PAD
                || Math.min(x,ex)>boxes[9]+PAD || Math.max(x,ex)<boxes[6]-PAD
                || Math.min(z,ez)>boxes[11]+PAD || Math.max(z,ez)<boxes[8]-PAD)return Double.POSITIVE_INFINITY;
            int ax=(int)Math.floor(x)>>5,az=(int)Math.floor(z)>>5;
            int bx=(int)Math.floor(ex)>>5,bz=(int)Math.floor(ez)>>5;
            if(Math.abs(bx-ax)<=1 && Math.abs(bz-az)<=1 && low>tops[cell(ax,az)] && low>tops[cell(ax,bz)]
                && low>tops[cell(bx,az)] && low>tops[cell(bx,bz)])return Double.POSITIVE_INFINITY;
            var ray=new TerrainRay(x,y,z,ex,ey,ez,missing);
            trace(ray,1);
            return ray.fraction;
        }
        private void trace(TerrainRay ray,int n){
            if(!ray.intersects(boxes,n*6))return;
            if(n<order.length){
                trace(ray,2*n);
                trace(ray,2*n+1);
            }else{
                int entry=(int)order[n-order.length];
                ray.trace(solids[entry>>>16],(entry&65535)*GROUP);
            }
        }
        Integer surfaceY(int x,int z,Missing missing){
            if(!missing.at(x>>4,z>>4))return null;
            long column=((long)x<<32)|(z&0xffffffffL);
            int slot=(x*31+z)&255;
            if(columns[slot]!=column){
                double t=hit(x+.5,32768,z+.5,x+.5,-32768,z+.5,missing);
                heights[slot]=t<=1?(int)Math.ceil(32768-t*65536-1e-8):null;
                columns[slot]=column;
            }
            return heights[slot];
        }
    }
    private boolean intersects(short[] b,int i){
        // Pad the broad phase for coplanar boxes, parallel rays and exact endpoint hits.
        if(y0>b[i+4] || y1<b[i+1] || x0>b[i+3] || x1<b[i] || z0>b[i+5] || z1<b[i+2])return false;
        double t=Math.min(1,fraction);
        return Intersectiond.intersectLineSegmentAab(x,y,z,x+t*dx,y+t*dy,z+t*dz,
            b[i]-PAD,b[i+1]-PAD,b[i+2]-PAD,b[i+3]+PAD,b[i+4]+PAD,b[i+5]+PAD,interval)!=Intersectiond.OUTSIDE;
    }
    private void trace(short[] v,int start){
        int end=Math.min(start+GROUP,v.length);
        for(int a=start;a<end;a+=12){
            // Minecraft's QUADS indices use the 0-2 diagonal, including nonplanar terrain.
            triangle(v,a,a+3,a+6);
            triangle(v,a,a+6,a+9);
        }
    }
    private void triangle(short[] v,int a,int b,int c){
        double t=Intersectiond.intersectRayTriangle(x,y,z,dx,dy,dz,
            v[a],v[a+1],v[a+2],v[b],v[b+1],v[b+2],v[c],v[c+1],v[c+2],1e-10);
        if(t>=0 && t<=1 && t<fraction){
            // Sample just inside the face, as nativeSection() does at a chunk boundary.
            int cx=(int)Math.floor(x+t*dx+.002*Math.signum(dx))>>4;
            int cz=(int)Math.floor(z+t*dz+.002*Math.signum(dz))>>4;
            if(missing.at(cx,cz))fraction=t;
        }
    }
}

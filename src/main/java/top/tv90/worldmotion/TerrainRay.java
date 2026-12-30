package top.tv90.worldmotion;

import org.joml.Intersectiond;
import org.joml.Vector2d;

/** CPU counterpart of the two-sided solid LOD mesh, only for absent client chunks. */
final class TerrainRay {
    interface Missing { boolean at(int chunkX,int chunkZ); }
    private static final int GROUP=32*12;
    private final double x,y,z,dx,dy,dz;
    private final Vector2d interval=new Vector2d();
    private final Missing missing;
    double fraction=Double.POSITIVE_INFINITY;

    TerrainRay(double x,double y,double z,double endX,double endY,double endZ,Missing missing){
        this.x=x;this.y=y;this.z=z;
        dx=endX-x;dy=endY-y;dz=endZ-z;
        this.missing=missing;
    }
    // Six shorts for every 32 quads. Most rays cross just a few groups in each tile.
    static short[] bounds(short[] v){
        short[] b=new short[((v.length+GROUP-1)/GROUP)*6];
        for(int start=0,i=0;start<v.length;start+=GROUP,i+=6){
            int end=Math.min(start+GROUP,v.length);
            for(int k=0;k<3;k++){
                short min=v[start+k],max=min;
                for(int p=start+k+3;p<end;p+=3){
                    if(v[p]<min)min=v[p];
                    if(v[p]>max)max=v[p];
                }
                b[i+k]=min;b[i+k+3]=max;
            }
        }
        return b;
    }
    boolean intersects(double ax,double ay,double az,double bx,double by,double bz){
        // Pad the broad phase for coplanar boxes, parallel rays and exact endpoint hits.
        double t=Math.min(1,fraction),pad=1e-6;
        return Intersectiond.intersectLineSegmentAab(x,y,z,x+t*dx,y+t*dy,z+t*dz,
            ax-pad,ay-pad,az-pad,bx+pad,by+pad,bz+pad,interval)!=Intersectiond.OUTSIDE;
    }
    void trace(short[] v,short[] boxes){
        for(int start=0,i=0;start<v.length;start+=GROUP,i+=6){
            if(!intersects(boxes[i],boxes[i+1],boxes[i+2],boxes[i+3],boxes[i+4],boxes[i+5]))continue;
            int end=Math.min(start+GROUP,v.length);
            for(int a=start;a<end;a+=12){
                // Minecraft's QUADS indices use the 0-2 diagonal, including nonplanar terrain.
                triangle(v,a,a+3,a+6);
                triangle(v,a,a+6,a+9);
            }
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

package top.tv90.worldmotion;

import java.util.Random;
import org.joml.Intersectiond;

/** Standalone geometry regressions. Requires only the JOML already shipped by Minecraft. */
public final class TerrainRayTest {
    private static void check(double t,double actual){
        if(actual!=t && !(Math.abs(t-actual)<1e-9))throw new AssertionError(actual+" != "+t);
    }
    private static void bruteForce(){
        var rng=new Random(7501);
        short[][] tiles={new short[0],new short[39*12],new short[86*12],new short[3*12]};
        for(var tile:tiles)for(int i=0;i<tile.length;i++)tile[i]=(short)(rng.nextInt(513)-256);
        var index=new TerrainRay.Index(tiles);
        var missing=(TerrainRay.Missing)(cx,cz)->(cx+3*cz)%5!=0;
        for(int n=0;n<1000;n++){
            int x=rng.nextInt(641)-320, y=rng.nextInt(641)-320, z=rng.nextInt(641)-320;
            int dx=n%3==0?0:rng.nextInt(521)-260,dy=rng.nextInt(521)-260,dz=n%4==0?0:rng.nextInt(521)-260;
            double expected=Double.POSITIVE_INFINITY;
            for(var v:tiles)for(int a=0;a<v.length;a+=12)for(int b=a+3;b<a+9;b+=3){
                double t=Intersectiond.intersectRayTriangle(x,y,z,dx,dy,dz,
                    v[a],v[a+1],v[a+2],v[b],v[b+1],v[b+2],v[b+3],v[b+4],v[b+5],1e-10);
                if(t>=0 && t<=1 && t<expected && missing.at((int)Math.floor(x+t*dx+.002*Math.signum(dx))>>4,
                        (int)Math.floor(z+t*dz+.002*Math.signum(dz))>>4))expected=t;
            }
            check(expected,index.hit(x,y,z,x+dx,y+dy,z+dz,missing));
        }
    }
    public static void main(String[] args){
        var all=(TerrainRay.Missing)(x,z)->true;
        // Nonplanar quad, two different slopes, shared diagonal and back face.
        var hill=new TerrainRay.Index(new short[][]{{0,0,0, 8,0,0, 8,8,8, 0,0,8}});
        check(.75,hill.hit(2,8,6,2,0,6,all));
        check(.75,hill.hit(6,8,2,6,0,2,all));
        check(.5,hill.hit(4,0,4,4,8,4,all));
        check(1,hill.hit(4,8,4,4,4,4,all));
        check(Double.POSITIVE_INFINITY,hill.hit(4,8,4,4,5,4,all));
        check(Double.POSITIVE_INFINITY,hill.hit(4,8,4,4,8,4,all));
        check(Double.POSITIVE_INFINITY,hill.hit(4,8,4,4,0,4,(x,z)->false));
        // Farther wall first, nearest wall at the start of a second batch. Empty faces between are degenerate.
        short[] walls=new short[33*12];
        System.arraycopy(new short[]{-32,0,0,-32,8,0,-32,8,8,-32,0,8},0,walls,0,12);
        System.arraycopy(new short[]{-16,0,0,-16,8,0,-16,8,8,-16,0,8},0,walls,32*12,12);
        var wall=new TerrainRay.Index(new short[][]{walls});
        check(.25,wall.hit(0,2,3,-64,2,3,all));
        check(.5,wall.hit(0,2,3,-64,2,3,(x,z)->x==-3 && z==0));
        check(.5,wall.hit(-64,2,3,0,2,3,(x,z)->x==-2 && z==0));
        // The height belongs to this map only. A newly arrived chunk always overrides the cached column.
        var roof=new TerrainRay.Index(new short[][]{{-900,-5,-32,900,-5,-32,900,-5,32,-900,-5,32}});
        check(3,hill.surfaceY(2,6,all));
        check(-5,roof.surfaceY(-17,-1,(cx,cz)->cx==-2 && cz==-1));
        check(-5,roof.surfaceY(899,0,all));
        if(roof.surfaceY(-17,-1,(x,z)->false)!=null || roof.surfaceY(900,0,all)!=null
            || new TerrainRay.Index(new short[][]{{}}).surfaceY(0,0,all)!=null)throw new AssertionError();
        bruteForce();
        System.out.println("TerrainRay: geometry, height, chunk handover and 1000 brute-force comparisons passed");
    }
}

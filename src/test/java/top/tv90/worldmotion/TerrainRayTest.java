package top.tv90.worldmotion;

/** Standalone geometry regressions. Requires only the JOML already shipped by Minecraft. */
public final class TerrainRayTest {
    private static void check(double t,TerrainRay r,short[] faces){
        r.trace(faces,TerrainRay.bounds(faces));
        if(r.fraction!=t && !(Math.abs(t-r.fraction)<1e-9))throw new AssertionError(r.fraction+" != "+t);
    }
    public static void main(String[] args){
        var all=(TerrainRay.Missing)(x,z)->true;
        // Nonplanar quad, two different slopes, shared diagonal and back face.
        short[] hill={0,0,0, 8,0,0, 8,8,8, 0,0,8};
        check(.75,new TerrainRay(2,8,6,2,0,6,all),hill);
        check(.75,new TerrainRay(6,8,2,6,0,2,all),hill);
        check(.5,new TerrainRay(4,0,4,4,8,4,all),hill);
        check(1,new TerrainRay(4,8,4,4,4,4,all),hill);
        check(Double.POSITIVE_INFINITY,new TerrainRay(4,8,4,4,5,4,all),hill);
        check(Double.POSITIVE_INFINITY,new TerrainRay(4,8,4,4,8,4,all),hill);
        check(Double.POSITIVE_INFINITY,new TerrainRay(4,8,4,4,0,4,(x,z)->false),hill);
        // Farther wall first, nearest wall at the start of a second batch. Empty faces between are degenerate.
        short[] walls=new short[33*12];
        System.arraycopy(new short[]{-32,0,0,-32,8,0,-32,8,8,-32,0,8},0,walls,0,12);
        System.arraycopy(new short[]{-16,0,0,-16,8,0,-16,8,8,-16,0,8},0,walls,32*12,12);
        check(.25,new TerrainRay(0,2,3,-64,2,3,all),walls);
        check(.5,new TerrainRay(0,2,3,-64,2,3,(x,z)->x==-3 && z==0),walls);
        check(.5,new TerrainRay(-64,2,3,0,2,3,(x,z)->x==-2 && z==0),walls);
        System.out.println("TerrainRay: 10 checks passed");
    }
}

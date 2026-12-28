package top.tv90.worldmotion;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

// Oculus exposes Iris' public API. Keep the default renderer usable without either mod.
final class ShaderPacks {
    private static MethodHandle inUse,shadows;
    static {
        try{
            Class<?> api=Class.forName("net.irisshaders.iris.api.v0.IrisApi");
            Object instance=api.getMethod("getInstance").invoke(null);
            var lookup=MethodHandles.publicLookup();
            var flag=MethodType.methodType(boolean.class);
            shadows=lookup.findVirtual(api,"isRenderingShadowPass",flag).bindTo(instance);
            inUse=lookup.findVirtual(api,"isShaderPackInUse",flag).bindTo(instance);
        }catch(ClassNotFoundException absent){
            // Optional runtime.
        }catch(ReflectiveOperationException | LinkageError ex){
            WorldMotion.LOG.warn("WorldMotion cannot access the shader pack API",ex);
        }
    }
    static boolean shadow(){return flag(shadows);}
    static boolean active(){return flag(inUse);}
    private static boolean flag(MethodHandle method){
        if(method==null)return false;
        try{
            return (boolean)method.invokeExact();
        }catch(Throwable ex){
            inUse=shadows=null;
            WorldMotion.LOG.warn("WorldMotion shader pack detection failed",ex);
            return false;
        }
    }
}

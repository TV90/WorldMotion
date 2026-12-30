package top.tv90.worldmotion.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.tv90.worldmotion.WorldMotion;

/** 沿用 0.1.26 对 Embeddium 的网格通知。仅使该列的远景遮罩失效。 */
@Pseudo
@Mixin(targets="me.jellysquid.mods.sodium.client.render.chunk.RenderSection",remap=false)
abstract class RenderSectionMixin {
    @Shadow public abstract int getChunkX();
    @Shadow public abstract int getChunkZ();

    @Inject(method={"setInfo","delete"},at=@At("RETURN"),require=0)
    private void worldmotion$sectionChanged(CallbackInfo ci) {
        WorldMotion.Client.meshChanged(getChunkX(),getChunkZ());
    }
}

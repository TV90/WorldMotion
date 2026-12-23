package top.tv90.worldmotion.mixin;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.tv90.worldmotion.WorldMotion;

@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
    @Inject(method="sendBlockUpdated",at=@At("RETURN"))
    private void worldmotion$changed(BlockPos pos,BlockState before,BlockState after,int flags,CallbackInfo ci){
        if(before.getBlock()!=after.getBlock()) WorldMotion.Client.changed((ClientLevel)(Object)this,pos,after);
    }
}

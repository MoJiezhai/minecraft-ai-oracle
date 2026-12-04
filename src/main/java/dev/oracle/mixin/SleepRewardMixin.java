package dev.oracle.mixin;

import dev.oracle.OracleMod;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerLevel.class)
abstract class SleepRewardMixin {
    @Inject(method="wakeUpAllPlayers", at=@At("HEAD"))
    private void rewardCompletedSleep(CallbackInfo ci){
        for(var player:((ServerLevel)(Object)this).players()){
            if(player.isSleepingLongEnough()) OracleMod.completedSleep(player);
        }
    }
}

package dev.oracle.mixin;
import dev.oracle.GeographicEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(ServerPlayer.class)
abstract class GeographyStatMixin {
    @Inject(method="awardStat",at=@At("TAIL"))
    private void oracle$award(Stat<?> stat,int amount,CallbackInfo ci){
        GeographicEvents.award((ServerPlayer)(Object)this,stat,amount);
    }
}

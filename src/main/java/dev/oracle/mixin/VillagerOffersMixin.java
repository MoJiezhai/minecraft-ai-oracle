package dev.oracle.mixin;
import dev.oracle.OracleMod;
import net.minecraft.world.entity.npc.villager.*;
import net.minecraft.world.item.trading.MerchantOffers;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractVillager.class)
abstract class VillagerOffersMixin {
    @Inject(method="getOffers",at=@At("RETURN"))
    private void oracleOffers(CallbackInfoReturnable<MerchantOffers> info){
        if((Object)this instanceof Villager v && !v.level().isClientSide())OracleMod.noviceTrade(v,info.getReturnValue());
    }
}

package dev.oracle.mixin;

import dev.oracle.Goodwill;
import net.minecraft.world.item.trading.*;
import net.minecraft.world.entity.npc.villager.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(Villager.class)
abstract class RestockQuotes {
    @Redirect(method="resendOffersToTradingPlayer",at=@At(value="INVOKE",target="Lnet/minecraft/world/entity/npc/villager/Villager;getOffers()Lnet/minecraft/world/item/trading/MerchantOffers;"))
    private MerchantOffers oracleQuotes(Villager trader){return Goodwill.quotes(trader);}
}

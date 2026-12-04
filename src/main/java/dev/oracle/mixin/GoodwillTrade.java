package dev.oracle.mixin;

import dev.oracle.Goodwill;
import net.minecraft.world.item.trading.*;
import net.minecraft.world.inventory.MerchantResultSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(MerchantResultSlot.class)
abstract class GoodwillTrade {
    @Redirect(method="onTake",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/trading/Merchant;notifyTrade(Lnet/minecraft/world/item/trading/MerchantOffer;)V"))
    private void oracleTrade(Merchant merchant,MerchantOffer offer){Goodwill.traded(merchant,offer);}
}

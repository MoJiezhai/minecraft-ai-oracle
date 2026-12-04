package dev.oracle.mixin;

import dev.oracle.Goodwill;
import net.minecraft.world.item.trading.*;
import net.minecraft.world.inventory.MerchantContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;

@Mixin(MerchantContainer.class)
abstract class PaymentQuotes {
    @Redirect(method="updateSellItem",at=@At(value="INVOKE",target="Lnet/minecraft/world/item/trading/Merchant;getOffers()Lnet/minecraft/world/item/trading/MerchantOffers;"))
    private MerchantOffers oracleQuotes(Merchant trader){return Goodwill.quotes(trader);}
}

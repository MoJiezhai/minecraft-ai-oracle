package dev.oracle.mixin;

import dev.oracle.OracleMod;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ItemStack.class)
abstract class OracleTitleMixin {
    @Inject(method="getCustomName", at=@At("RETURN"), cancellable=true)
    private void showLegacyTitle(CallbackInfoReturnable<Component> result){
        Component current=result.getReturnValue();
        Component title=OracleMod.legacyTitle((ItemStack)(Object)this,current);
        if(title!=current)result.setReturnValue(title);
    }
}

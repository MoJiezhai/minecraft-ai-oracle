package dev.oracle.mixin;
import dev.oracle.OracleMod;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(ResultSlot.class)
abstract class CopyTaken {
    @Shadow @Final private CraftingContainer craftSlots;
    @Inject(method="onTake",at=@At("HEAD"))
    private void oracleCopyTaken(Player player,ItemStack stack,CallbackInfo info){
        if(player instanceof ServerPlayer p)OracleMod.onOracleCraft(p,craftSlots);
    }
}

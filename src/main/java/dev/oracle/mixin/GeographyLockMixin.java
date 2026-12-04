package dev.oracle.mixin;
import dev.oracle.GeographicEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.MapItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(MapItem.class)
abstract class GeographyLockMixin {
    @Inject(method="lockMap",at=@At("RETURN"))
    private static void oracle$locked(ItemStack stack,ServerLevel level,CallbackInfo ci){
        var map=MapItem.getSavedData(stack,level);
        if(map!=null && map.locked)GeographicEvents.mapLabels(map,stack);
    }
}

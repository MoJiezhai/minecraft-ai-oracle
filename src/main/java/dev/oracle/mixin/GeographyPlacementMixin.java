package dev.oracle.mixin;
import dev.oracle.GeographicEvents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
@Mixin(BlockItem.class)
abstract class GeographyPlacementMixin {
    @Inject(method="place",at=@At("RETURN"))
    private void oracle$placed(BlockPlaceContext ctx,CallbackInfoReturnable<InteractionResult> ci){
        if(ci.getReturnValue().consumesAction() && ctx.getPlayer() instanceof ServerPlayer p)
            GeographicEvents.placed(p,ctx.getClickedPos());
    }
}

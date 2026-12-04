package dev.oracle.mixin;

import dev.oracle.DeathBookFlight;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Display.class)
abstract class DeathBookDisplayMixin {
    @Inject(method="tick",at=@At("TAIL"))
    private void animateDeathBook(CallbackInfo callback){
        if((Object)this instanceof Display.ItemDisplay display && display.level() instanceof ServerLevel level)
            DeathBookFlight.tick(display,level);
    }
}

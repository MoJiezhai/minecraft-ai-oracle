package dev.oracle.mixin;

import dev.oracle.OracleMod;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Camera.class)
abstract class SoulCameraMixin {
    @Unique private static final ItemStack oracle$shard = OracleMod.MANA_SHARD.getDefaultInstance();
    @Shadow public abstract float xRot();
    @Shadow public abstract float yRot();
    @Shadow public abstract float getPartialTickTime();
    @Shadow protected abstract void setRotation(float yaw, float pitch);

    @Unique private static float oracle$ease(float value) {
        float t = Math.clamp(value, 0f, 1f);
        return t * t * (3f - 2f * t);
    }
    @Unique private float oracle$remaining() {
        var client = Minecraft.getInstance();
        var player = client.player;
        if (player == null || !player.isAlive() || client.getCameraEntity() != player) return 0;
        return player.getCooldowns().getCooldownPercent(oracle$shard,getPartialTickTime());
    }
    @ModifyVariable(method="setup", at=@At("HEAD"), argsOnly=true, ordinal=0)
    private boolean oracle$detach(boolean normal) {
        return normal || oracle$remaining() > 0;
    }
    // Vanilla has applied the active perspective. Rotate before its collision raycasts.
    @Inject(method="setup", at=@At(value="INVOKE", target="Lnet/minecraft/client/Camera;getMaxZoom(F)F"))
    private void oracle$orbit(CallbackInfo callback) {
        float remaining = oracle$remaining();
        if (remaining <= 0) return;
        float elapsed = 1f - remaining;
        float orbit = oracle$ease((elapsed - 0.1875f) / 0.625f);
        float lift = oracle$ease(Math.min(elapsed, remaining) / 0.1875f);
        setRotation(yRot() + 360f * orbit, xRot() + (15f - xRot()) * lift);
    }
    @ModifyArg(method="setup", at=@At(value="INVOKE", target="Lnet/minecraft/client/Camera;getMaxZoom(F)F"), index=0)
    private float oracle$distance(float normal) {
        float remaining = oracle$remaining();
        if (remaining <= 0) return normal;
        float base = Minecraft.getInstance().options.getCameraType().isFirstPerson() ? 0 : normal;
        float extension = oracle$ease(Math.min(remaining, 1f - remaining) / 0.1875f);
        return base + (Math.max(7f, normal) - base) * extension;
    }
}

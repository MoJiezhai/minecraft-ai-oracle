package dev.oracle.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.oracle.OracleDecomposition;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Player.class)
abstract class OracleDeathMixin {
    @WrapOperation(method="dropEquipment", at=@At(value="INVOKE",
        target="Lnet/minecraft/world/entity/player/Inventory;dropAll()V"))
    private void splitOracles(Inventory inventory, Operation<Void> original) {
        OracleDecomposition.splitDeathInventory(inventory);
        original.call(inventory);
    }
}

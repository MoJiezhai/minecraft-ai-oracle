package dev.oracle.mixin;
import net.minecraft.world.inventory.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
@Mixin(CraftingMenu.class)
public interface CraftAccess {
    @Accessor("access") ContainerLevelAccess oracleAccess();
}

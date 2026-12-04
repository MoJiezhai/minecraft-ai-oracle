package dev.oracle.mixin;

import java.util.*;
import dev.oracle.GeographicEvents;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.saveddata.maps.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;

@Mixin(MapItemSavedData.class)
abstract class GeographyMapMixin {
    @Shadow private void addDecoration(Holder<MapDecorationType> type,LevelAccessor level,String key,double x,double z,double rotation,Component name){throw new AssertionError();}
    @Shadow private void removeDecoration(String key){throw new AssertionError();}
    @Unique private Set<String> oracle$places=new HashSet<>();
    @Unique private long oracle$refresh=Long.MIN_VALUE;
    @Inject(method="tickCarriedBy",at=@At("TAIL"))
    private void oracle$labels(Player viewer,ItemStack stack,CallbackInfo ci){
        if(!(viewer instanceof ServerPlayer player))return;
        long tick=player.level().getGameTime();
        if(tick<oracle$refresh && tick>=oracle$refresh-100)return;
        oracle$refresh=tick+100;
        var current=new HashSet<String>();
        for(var label:GeographicEvents.mapLabels((MapItemSavedData)(Object)this,stack)){
            String key="ai_oracle:"+label.id();current.add(key);
            addDecoration(MapDecorationTypes.WHITE_BANNER,player.level(),key,label.x(),label.z(),0,Component.literal(label.name()));
        }
        for(String key:oracle$places)if(!current.contains(key))removeDecoration(key);
        oracle$places=current;
    }
}

package dev.oracle;

import com.mojang.math.Transformation;
import java.util.List;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Display.ItemDisplay;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class DeathBookFlight {
    private static final String TAG="ai_oracle.death_book";
    private static final int DURATION=120;

    static boolean launch(ServerPlayer player,ItemStack parent,boolean main){
        var display=new ItemDisplay(EntityType.ITEM_DISPLAY,player.level());
        boolean right=main == (player.getMainArm()==HumanoidArm.RIGHT);
        float yaw=player.getYRot()+(right?-55:55);
        Vec3 direction=Vec3.directionFromRotation(0,yaw);
        display.setPos(player.getX()+direction.x*0.3,player.getY()+0.7,player.getZ()+direction.z*0.3);
        display.setYRot(yaw);
        display.setTransformationInterpolationDuration(2);
        display.setItemStack(parent.copy());
        if(OracleMod.game!=null)OracleMod.game.division.prepare(OracleMod.game,parent);
        display.addTag(TAG);
        return player.level().addFreshEntity(display);
    }

    public static void tick(ItemDisplay display,ServerLevel level){
        if(!display.getTags().contains(TAG))return;
        var visual=display.getItemStack();
        var drops=visual.get(OracleMod.FLIGHT_DROPS);

        int age=display.tickCount;
        float rise=Math.min(age/28f,1);
        float ease=rise*(2-rise);
        float y=ease+0.06f*(float)Math.sin(age*0.45)*rise;
        Vec3 point=display.position().add(Vec3.directionFromRotation(0,display.getYRot()).scale(ease*0.85)).add(0,y,0);
        if(age<DURATION){
            // Display-local +Z faces the opposite way to the entity's Minecraft yaw rotation.
            display.setTransformation(new Transformation(new Vector3f(0,y,0.85f*ease),
                new Quaternionf().rotateY(age*0.095f).rotateZ(0.25f*(1-rise)),new Vector3f(0.55f+0.3f*rise),new Quaternionf()));
            display.setTransformationInterpolationDelay(0);
            if(age%2==0)level.sendParticles(age<28?ParticleTypes.END_ROD:ParticleTypes.ENCHANT,
                point.x,point.y,point.z,3,0.14,0.13,0.14,0.02);
            if(age==28 || age==68 || age==104)level.playSound(null,point.x,point.y,point.z,SoundEvents.BOOK_PAGE_TURN,SoundSource.PLAYERS,0.7f,1f);
            return;
        }
        // An older flight or a partially delivered flight already has a committed result.
        if(drops==null)drops=OracleDecomposition.deathDrops(visual,level.getRandom());
        int count=drops.size();
        for(int i=0;i<count;i++){
            double angle=Math.toRadians(display.getYRot())+2*Math.PI*i/count;
            var item=new ItemEntity(level,point.x,point.y,point.z,drops.get(i).copy());
            item.setDeltaMovement(Math.cos(angle)*0.17,0.16,Math.sin(angle)*0.17);
            item.setDefaultPickUpDelay();
            if(!level.addFreshEntity(item)){
                var remaining=visual.copy();
                remaining.set(OracleMod.FLIGHT_DROPS,List.copyOf(drops.subList(i,count)));
                display.setItemStack(remaining);
                return;
            }
        }
        if(count>1){
            level.sendParticles(ParticleTypes.ENCHANT,point.x,point.y,point.z,22,0.3,0.2,0.3,0.12);
            level.playSound(null,point.x,point.y,point.z,SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,0.8f,1.3f);
        }
        display.discard();
    }
}

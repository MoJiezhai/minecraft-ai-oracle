package dev.oracle;

import java.util.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

final class BookMerge {
    private static final int DURATION = 64;
    private record Flight(ServerPlayer owner, InteractionHand hand, ItemEntity flying,
                          ItemEntity target, OracleOrbit orbit, int tick) {}
    private final Map<UUID,Flight> flights = new HashMap<>();

    void start(ServerPlayer owner) {
        var held=owner.getMainHandItem();
        var other=owner.getOffhandItem();
        if (!held.is(OracleMod.WRITTEN) || !other.is(OracleMod.WRITTEN)
                || held.getCount()!=1 || other.getCount()!=1 || flights.containsKey(owner.getUUID())) return;
        double yaw=Math.toRadians(owner.getYRot());
        Vec3 forward=new Vec3(-Math.sin(yaw),0,Math.cos(yaw));
        Vec3 center=owner.getEyePosition().add(forward.scale(1.95));
        Vec3 radius=new Vec3(Math.cos(yaw)*0.65,0,Math.sin(yaw)*0.65);
        var orbit=new OracleOrbit(center,center,radius,new Vec3(-radius.z,0,radius.x));
        Vec3 start=center.add(radius);
        var flying = new ItemEntity(owner.level(),start.x,start.y,start.z,held.copy());
        flying.setDeltaMovement(Vec3.ZERO);
        // Finite delays let both real books return to ordinary drops after a restart.
        flying.setPickUpDelay(DURATION+4);
        Vec3 opposite=center.subtract(radius);
        var target=new ItemEntity(owner.level(),opposite.x,opposite.y,opposite.z,other.copy());
        target.setPickUpDelay(DURATION+4);
        if (!owner.level().addFreshEntity(flying)) return;
        if (!owner.level().addFreshEntity(target)) {
            flying.discard();
            return;
        }
        owner.setItemInHand(InteractionHand.MAIN_HAND,ItemStack.EMPTY);
        owner.setItemInHand(InteractionHand.OFF_HAND,ItemStack.EMPTY);
        orbit.move(flying,target,0);
        flights.put(owner.getUUID(),new Flight(owner,InteractionHand.MAIN_HAND,flying,target,orbit,owner.level().getServer().getTickCount()));
    }
    private static boolean book(ItemEntity entity) {
        return entity.isAlive() && entity.getItem().is(OracleMod.WRITTEN) && entity.getItem().getCount()==1;
    }

    void tick(OracleGame game) {
        var iterator = flights.values().iterator();
        while (iterator.hasNext()) {
            Flight flight = iterator.next();
            var owner = flight.owner();
            var flying = flight.flying();
            var target = flight.target();
            if (!book(flying) || !book(target) || !owner.isAlive() || owner.level()!=target.level()
                    || flying.level()!=target.level() || game.server.getPlayerList().getPlayer(owner.getUUID())!=owner) {
                iterator.remove();
                continue;
            }
            double t = Math.clamp((game.server.getTickCount()-flight.tick())/(double)DURATION,0,1);
            flight.orbit().move(flying,target,t);
            flying.setPickUpDelay(5);
            target.setPickUpDelay(5);
            Vec3 position=flying.position();
            if(game.server.getTickCount()%2==0){
                owner.level().sendParticles(ParticleTypes.REVERSE_PORTAL,position.x,position.y+0.15,position.z,1,0,0,0,0);
                owner.level().sendParticles(ParticleTypes.END_ROD,target.getX(),target.getY()+0.15,target.getZ(),1,0,0,0,0);
            }
            if (t<1) continue;
            boolean handFree=owner.getItemInHand(flight.hand()).isEmpty();
            int freeSlot=owner.getInventory().getFreeSlot();
            iterator.remove();
            var result = flying.getItem().copy();
            result.remove(OracleMod.NODE);
            result.remove(OracleMod.DIVIDED_BOOKS);
            result.remove(OracleMod.INSCRIPTION_BASE);
            result.remove(OracleMod.MEMORY_START);
            var stories = new LinkedHashSet<>(OracleMod.sources(result));
            stories.addAll(OracleMod.sources(target.getItem()));
            if (stories.isEmpty()) continue;
            result.set(OracleMod.FRAGMENTS,List.copyOf(stories));
            result.set(OracleMod.REVISION,UUID.randomUUID().toString());
            if (handFree || freeSlot>=0) {
                if (handFree) owner.setItemInHand(flight.hand(),result);
                else owner.getInventory().setItem(freeSlot,result);
                target.discard();
                game.compose(owner,result);
            } else {
                target.setItem(result);
                target.setNoGravity(false);
                target.setDefaultPickUpDelay();
            }
            flying.discard();
            owner.level().sendParticles(ParticleTypes.EXPLOSION,position.x,position.y+0.25,position.z,1,0,0,0,0);
            OracleMod.rollManaShard(owner);
        }
    }
}

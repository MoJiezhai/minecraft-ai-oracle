package dev.oracle;

import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;

record OracleOrbit(Vec3 origin, Vec3 destination, Vec3 initial, Vec3 tangent) {
    static OracleOrbit between(Vec3 first, Vec3 second, Vec3 destination, Vec3 forward) {
        Vec3 center=first.lerp(second,0.5);
        Vec3 initial=first.subtract(center);
        Vec3 normal=forward.add(0,0.5,0).normalize();
        Vec3 tangent=normal.cross(initial);
        if(tangent.lengthSqr()<1.0e-8) tangent=new Vec3(0,1,0).cross(initial);
        return new OracleOrbit(center,destination,initial,tangent.normalize().scale(initial.length()));
    }

    void move(ItemEntity first,ItemEntity second,double t) {
        double lift=Math.min(1,t*3);
        Vec3 center=origin.lerp(destination,lift*(2-lift));
        double angle=2*Math.PI*(1.5*t+t*t);
        Vec3 offset=initial.scale(Math.cos(angle)).add(tangent.scale(Math.sin(angle))).scale(1-t);
        hover(first,center.add(offset));
        hover(second,center.subtract(offset));
    }

    private static void hover(ItemEntity item,Vec3 position) {
        item.teleportTo(position.x,position.y,position.z);
        item.setDeltaMovement(Vec3.ZERO);
    }
}

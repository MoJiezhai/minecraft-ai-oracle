package dev.oracle;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.*;
import net.minecraft.world.level.block.Blocks;

final class Survey {
    final Archive.Region region;
    final int originY,minX,minZ;
    final List<Archive.Target> candidates=new ArrayList<>();
    int radius=8, edgeIndex;
    boolean missing,done;

    Survey(Archive.Region region,int originY,int minX,int minZ){
        this.region=region;this.originY=originY;this.minX=minX;this.minZ=minZ;
    }

    boolean clear(ServerLevel level, BlockPos pos){
        var state=level.getBlockState(pos);
        return state.getCollisionShape(level,pos).isEmpty() && state.getFluidState().isEmpty() &&
            !state.is(Blocks.FIRE) && !state.is(Blocks.SOUL_FIRE) && !state.is(Blocks.SWEET_BERRY_BUSH) &&
            !state.is(Blocks.POWDER_SNOW);
    }

    String terrain(ServerLevel level,BlockPos p){
        var below=p.below();
        var floor=level.getBlockState(below);
        if(!clear(level,p) || !clear(level,p.above()))return null;
        if(floor.getFluidState().is(FluidTags.WATER))return "水面";
        if(floor.getCollisionShape(level,below).isEmpty() || !floor.getFluidState().isEmpty() ||
           floor.is(Blocks.MAGMA_BLOCK) || floor.is(Blocks.CACTUS) || floor.is(Blocks.CAMPFIRE) ||
           floor.is(Blocks.SOUL_CAMPFIRE) || floor.is(Blocks.POWDER_SNOW))return null;
        if(floor.is(BlockTags.LEAVES))return "树冠上";
        for(Direction d:Direction.Plane.HORIZONTAL){
            var n=p.relative(d);
            if(level.getChunkSource().getChunkNow(n.getX()>>4,n.getZ()>>4)==null)continue;
            if(level.getBlockState(n).is(BlockTags.LOGS))return "紧邻树干的林缘";
            if(level.getFluidState(n.below()).is(FluidTags.WATER))return "紧邻水面的岸边";
        }
        if(level.getBiome(p).is(BiomeTags.IS_MOUNTAIN) && p.getY()>=level.getSeaLevel()+25)
            return "山地高处的落脚点";
        return "可落脚的平台";
    }

    void sample(ServerLevel level,int dx,int dz){
        int x=region.x+dx,z=region.z+dz;
        double distance=Math.hypot(dx,dz);
        if(x<minX || x>=minX+256 || z<minZ || z>=minZ+256 || distance>128 ||
           candidates.stream().anyMatch(t->Math.hypot(t.x()-x,t.z()-z)<=16))return;
        if(level.getChunkSource().getChunkNow(x>>4,z>>4)==null){missing=true;return;}
        int bottom=level.getMinY()+1,top=level.getMaxY()-1;
        int y=Math.clamp(originY,bottom,top);
        for(int i=0;i<=2*Math.max(y-bottom,top-y);i++){
            int height=y+(i%2==0?i/2:-(i+1)/2);
            if(height<bottom || height>top)continue;
            BlockPos p=new BlockPos(x,height,z);
            String fact=terrain(level,p);
            if(fact==null)continue;
            String direction=new String[]{"东","东南","南","西南","西","西北","北","东北"}[
                Math.floorMod((int)Math.round(Math.atan2(dz,dx)*4/Math.PI),8)];
            candidates.add(new Archive.Target("t"+candidates.size(),x,height,z,fact,direction,(int)Math.round(distance)));
            return;
        }
    }

    void step(ServerLevel level,int budget){
        // Sample concentric squares, including columns beyond cliffs and gaps.
        int columns=Math.max(1,budget/16);
        while(!done && columns-->0){
            int sideLength=2*radius/8;
            int offset=-radius+8*(edgeIndex%sideLength);
            switch(edgeIndex/sideLength){
                case 0 -> sample(level,offset,-radius);
                case 1 -> sample(level,radius,offset);
                case 2 -> sample(level,-offset,radius);
                default -> sample(level,-radius,-offset);
            }
            if(++edgeIndex==4*sideLength){radius+=8;edgeIndex=0;}
            done=radius>128 || candidates.size()>=16;
        }
    }
}

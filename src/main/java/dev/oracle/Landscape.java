package dev.oracle;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.Heightmap;

final class Landscape {
    static final int[][] SIDES={{1,0},{-1,0},{0,1},{0,-1}};
    static class Place {
        String kind, dimension, parent, biome;
        List<String> aliases=new ArrayList<>(), formerNames=new ArrayList<>();
        long sumX,sumZ,count;
        int minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE;
        void include(int x,int z,int y){
            count++;sumX+=x;sumZ+=z;minY=Math.min(minY,y);maxY=Math.max(maxY,y);
        }
    }
    static String cell(String dim,int x,int z){return dim+"/"+x+"/"+z;}
    static String root(Archive.World w,String id){
        while(w.merged.containsKey(id))id=w.merged.get(id);
        return id;
    }
    static List<String> members(Archive.World w,String key){
        var result=new ArrayList<String>();
        String primary=w.terrainCells.get(key);
        if(primary!=null)result.add(root(w,primary));
        for(String id:w.overlaps.getOrDefault(key,List.of()))result.add(root(w,id));
        return result;
    }
    static String at(Archive.World w,String dim,int x,int z){
        String id=w.terrainCells.get(cell(dim,x>>4,z>>4));
        return id==null?null:root(w,id);
    }
    static String group(Archive.World w,String id){
        while(w.geography.get(id)!=null && w.geography.get(id).parent!=null)id=w.geography.get(id).parent;
        return id;
    }
    static void migrate(Archive.World w){
        for(var e:w.terrainCells.entrySet()){
            String key=e.getKey(), id=root(w,e.getValue());
            int z=key.lastIndexOf('/'), x=key.lastIndexOf('/',z-1);
            var p=w.geography.computeIfAbsent(id,k->new Place());
            p.dimension=key.substring(0,x);p.kind=id.startsWith("海")?"海":"山";
            p.count++;p.sumX+=16L*Integer.parseInt(key.substring(x+1,z))+8;
            p.sumZ+=16L*Integer.parseInt(key.substring(z+1))+8;
        }
        w.merged.forEach((old,target)->{
            Place p=w.geography.get(root(w,target));
            String name=w.placeNames.get(old);
            if(p!=null && name!=null && !p.aliases.contains(name))p.aliases.add(name);
        });
    }
    static String create(Archive.World w,String kind,String dim,String biome){
        String id=kind+":"+UUID.randomUUID();
        Place p=new Place();p.kind=kind;p.dimension=dim;p.biome=biome;
        w.geography.put(id,p);return id;
    }
    static void connect(Archive.World w,String first,String second){
        String a=group(w,first),b=group(w,second);
        if(a.equals(b))return;
        Place pa=w.geography.get(a);
        String parent;
        if(!a.equals(first))parent=a;
        else if(!b.equals(second))parent=b;
        else parent=create(w,pa.kind.equals("山")?"山脉":pa.kind+"区",pa.dimension,pa.biome);
        for(String child:List.of(a,b)){
            if(child.equals(parent))continue;
            Place part=w.geography.get(child), whole=w.geography.get(parent);
            whole.sumX+=part.sumX;whole.sumZ+=part.sumZ;whole.count+=part.count;
            whole.minY=Math.min(whole.minY,part.minY);whole.maxY=Math.max(whole.maxY,part.maxY);
            part.parent=parent;
        }
    }
    static boolean sample(Archive archive,ServerLevel level,int cx,int cz){
        var w=archive.world;
        String dim=level.dimension().identifier().toString(),key=cell(dim,cx,cz);
        if(w.surveyed.contains(key))return true;
        var chunk=level.getChunkSource().getChunkNow(cx,cz);
        if(chunk==null)return false;
        int x=cx*16+8,z=cz*16+8;
        int y=level.getHeight(Heightmap.Types.WORLD_SURFACE,x,z)-1;
        var biome=level.getBiome(new BlockPos(x,y,z));
        String biomeName=biome.unwrapKey().map(k->k.identifier().toString()).orElse("");
        Map<String,String> kinds=new LinkedHashMap<>();
        var registry=level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
        boolean complete=true;
        for(var entry:chunk.getAllReferences().entrySet()){
            var structure=entry.getKey();
            if(!registry.wrapAsHolder(structure).is(StructureTags.VILLAGE))continue;
            for(long ref:entry.getValue()){
                var origin=level.getChunkSource().getChunkNow(ChunkPos.getX(ref),ChunkPos.getZ(ref));
                if(origin==null){complete=false;continue;}
                var start=origin.getStartForStructure(structure);
                if(start!=null && start.isValid() && start.getBoundingBox().intersects(cx*16,cz*16,cx*16+15,cz*16+15)){
                    kinds.put("村庄","村庄"+cell(dim,ChunkPos.getX(ref),ChunkPos.getZ(ref)));break;
                }
            }
        }
        if(biome.is(BiomeTags.IS_RIVER))kinds.put("河流",null);
        if(biome.is(BiomeTags.IS_OCEAN))kinds.put("海",null);
        if(biome.is(BiomeTags.IS_FOREST)||biome.is(BiomeTags.IS_TAIGA))kinds.put("森林",null);
        if(biome.is(Biomes.DESERT))kinds.put("沙漠",null);
        if(biome.is(Biomes.PLAINS)||biome.is(Biomes.SUNFLOWER_PLAINS)||biome.is(Biomes.SNOWY_PLAINS))kinds.put("平原",null);
        boolean high=y>=level.getSeaLevel()+35;
        int low=y,peak=y;
        if(high)for(int[] direction:SIDES){
            int height=level.getHeight(Heightmap.Types.WORLD_SURFACE,x+7*direction[0],z+7*direction[1])-1;
            low=Math.min(low,height);peak=Math.max(peak,height);
        }
        if(high && (biome.is(BiomeTags.IS_MOUNTAIN)||biome.is(BiomeTags.IS_HILL)||peak-low>=12))kinds.put("山",null);
        List<String> ids=new ArrayList<>(members(w,key));
        for(var entry:kinds.entrySet()){
            String kind=entry.getKey();
            if(ids.stream().anyMatch(id->w.geography.get(id).kind.equals(kind)))continue;
            Set<String> adjacent=new LinkedHashSet<>();
            for(int[] d:SIDES)for(String other:members(w,cell(dim,cx+d[0],cz+d[1])))
                if(kind.equals(w.geography.get(other).kind))adjacent.add(other);
            String id=entry.getValue();
            if(id!=null){
                Place village=w.geography.computeIfAbsent(id,k->new Place());
                village.kind=kind;village.dimension=dim;village.biome=biomeName;
            }else{
                id=adjacent.stream().min(Comparator.comparingDouble(other->{
                    Place p=w.geography.get(other);
                    return Math.hypot(x-(double)p.sumX/p.count,z-(double)p.sumZ/p.count);
                })).orElse(null);
                // A newly observed summit across a lower saddle can remain a named local peak.
                boolean summit=kind.equals("山") && id!=null && y>level.getSeaLevel()+65
                    && Arrays.stream(SIDES).allMatch(d->level.getHeight(Heightmap.Types.WORLD_SURFACE,x+7*d[0],z+7*d[1])-1<y)
                    && Math.hypot(x-(double)w.geography.get(id).sumX/w.geography.get(id).count,
                                  z-(double)w.geography.get(id).sumZ/w.geography.get(id).count)>96;
                if(id==null||summit)id=create(w,kind,dim,biomeName);
                for(String other:adjacent)if(!other.equals(id))connect(w,id,other);
            }
            for(String current=id;current!=null;current=w.geography.get(current).parent)
                w.geography.get(current).include(x,z,y);
            ids.add(id);
        }
        ids.sort(Comparator.comparingInt(id->List.of("村庄","河流","森林","沙漠","平原","山","海").indexOf(w.geography.get(id).kind)));
        if(!ids.isEmpty())w.terrainCells.put(key,ids.getFirst());
        if(ids.size()>1)w.overlaps.put(key,new ArrayList<>(ids.subList(1,ids.size())));
        if(complete)w.surveyed.add(key);
        archive.setDirty();return complete;
    }
    static String describe(Archive.World w,String dim,int x,int z){
        Set<String> here=new LinkedHashSet<>(), nearby=new LinkedHashSet<>();
        int cx=x>>4,cz=z>>4;
        for(String id:members(w,cell(dim,cx,cz))){
            here.add(w.placeNames.getOrDefault(id,"尚未命名的"+w.geography.get(id).kind));
            String parent=group(w,id);
            if(!id.equals(parent))here.add(w.placeNames.getOrDefault(parent,"尚未命名的"+w.geography.get(parent).kind));
        }
        for(int r=1;r<=8;r++)for(int dx=-r;dx<=r;dx++)for(int dz=-r;dz<=r;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))!=r||nearby.size()>=6)continue;
            for(String id:members(w,cell(dim,cx+dx,cz+dz))){
                String name=w.placeNames.get(id);
                if(name!=null&&!here.contains(name))nearby.add(name);
            }
        }
        return "当前位置："+(here.isEmpty()?"尚未识别":String.join("、",here))+"\n附近地名："+(nearby.isEmpty()?"暂无记录":String.join("、",nearby));
    }
}

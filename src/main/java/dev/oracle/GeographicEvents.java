package dev.oracle;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/** Server-side bridge used by vanilla map and player event hooks. */
public final class GeographicEvents {
    public record Label(String id,String name,int x,int z) {}

    static List<Label> labels(Archive.World w,MapItemSavedData map){
        int stride=1<<map.scale;
        String dim=map.dimension.identifier().toString();
        Map<String,Label> best=new TreeMap<>();
        Map<String,Double> distances=new HashMap<>();
        // Select a painted pixel inside each place nearest its surveyed centroid.
        for(int cz=0;cz<128;){
            int wz=map.centerZ+(cz-64)*stride;
            int endZ=Math.min(128,cz+Math.max(1,(16-Math.floorMod(wz,16))/stride));
            for(int cx=0;cx<128;){
                int wx=map.centerX+(cx-64)*stride;
                int endX=Math.min(128,cx+Math.max(1,(16-Math.floorMod(wx,16))/stride));
                var ids=Landscape.members(w,Landscape.cell(dim,wx>>4,wz>>4));
                if(map.scale>=2){
                    var parents=new LinkedHashSet<String>();
                    for(String id:ids)parents.add(Landscape.group(w,id));
                    parents.removeAll(ids);ids.addAll(parents);
                }
                for(String id:ids){
                    String name=w.placeNames.get(id);
                    if(name==null)continue;
                    var p=w.geography.get(id);
                    double tx=(double)p.sumX/p.count,tz=(double)p.sumZ/p.count;
                    double nearest=distances.getOrDefault(id,Double.POSITIVE_INFINITY);
                    for(int px=cx;px<endX;px++)for(int pz=cz;pz<endZ;pz++){
                        if((map.colors[px+pz*128]&255)<4)continue;
                        int x=wx+(px-cx)*stride+stride/2,z=wz+(pz-cz)*stride+stride/2;
                        double d=(x-tx)*(x-tx)+(z-tz)*(z-tz);
                        if(d<nearest){nearest=d;best.put(id,new Label(id,name,x,z));}
                    }
                    distances.put(id,nearest);
                }
                cx=endX;
            }
            cz=endZ;
        }
        List<Label> selected=new ArrayList<>();
        var ordered=new ArrayList<>(best.values());
        ordered.sort(Comparator.comparing((Label l)->!w.geography.get(l.id).kind.equals("村庄"))
            .thenComparing(l->-w.geography.get(l.id).count).thenComparing(Label::id));
        for(Label l:ordered){
            if(selected.size()==16)break;
            if(selected.stream().noneMatch(o->Math.abs(l.x-o.x)<12*stride && Math.abs(l.z-o.z)<8*stride))selected.add(l);
        }
        return selected;
    }
    public static List<Label> mapLabels(MapItemSavedData map,ItemStack stack){
        var game=OracleMod.game;
        if(game==null || game.data.raw!=null)return List.of();
        var id=stack.get(DataComponents.MAP_ID);
        if(!map.locked || id==null)return labels(game.data.world,map);
        var saved=game.data.world.lockedLabels;
        String key=Integer.toString(id.id());
        if(!saved.containsKey(key)){
            saved.put(key,labels(game.data.world,map));game.data.setDirty();
        }
        return saved.get(key);
    }
    static void activity(ServerPlayer player, BlockPos pos,String action,long n){
        var game=OracleMod.game;
        if(game==null || game.data.raw!=null || n<=0)return;
        var w=game.data.world;
        String dim=player.level().dimension().identifier().toString();
        String key=Landscape.cell(dim,pos.getX()>>4,pos.getZ()>>4);
        if(!w.surveyed.contains(key))Landscape.sample(game.data,player.level(),pos.getX()>>4,pos.getZ()>>4);
        String id=w.terrainCells.get(key);
        if(id==null)id="chunk:"+key;
        else id=Landscape.root(w,id);
        var row=w.activities.computeIfAbsent(player.getStringUUID(),k->new HashMap<>())
            .computeIfAbsent(id,k->new TreeMap<>());
        row.merge(action,n,Long::sum);
        if(Set.of("放置","交易","移动厘米","击杀","死亡").contains(action)){
            long count=game.history.state.counters.computeIfAbsent(player.getUUID(),ignored->new HashMap<>()).merge(action,n,Long::sum);
            if(action.equals("交易") || action.equals("放置") && count>=64)game.history.observe(player,action.equals("交易")?"TRADE":"BUILDING_STAGE");
        }
        game.data.setDirty();
    }
    public static void award(ServerPlayer player,Stat<?> stat,int amount){
        if(stat.getType()!=Stats.CUSTOM)return;
        var key=stat.getValue();
        String action=null;
        if(key.equals(Stats.MOB_KILLS))action="击杀";
        else if(key.equals(Stats.DEATHS))action="死亡";
        else if(key.equals(Stats.TRADED_WITH_VILLAGER))action="交易";
        else if(key.toString().endsWith("_one_cm"))action="移动厘米";
        if(action!=null)activity(player,player.blockPosition(),action,amount);
    }
    public static void placed(ServerPlayer player,BlockPos pos){activity(player,pos,"放置",1);}
}

package dev.oracle;
import com.google.gson.*;
import com.mojang.serialization.Codec;
import java.util.*;
import net.minecraft.world.level.saveddata.*;

final class Archive extends SavedData {
    static final Gson JSON = new Gson();
    static final SavedDataType<Archive> TYPE = new SavedDataType<>("ai_oracle", Archive::new,
        Codec.STRING.listOf().xmap(parts -> load(String.join("", parts)), Archive::encode), null);
    private List<String> encode() {
        String source = raw == null ? JSON.toJson(world) : raw;
        List<String> parts = new ArrayList<>();
        // Each UTF-16 code unit needs at most three bytes in NBT modified UTF-8.
        for (int i = 0; i < source.length(); i += 16000)
            parts.add(source.substring(i, Math.min(i + 16000, source.length())));
        return parts;
    }
    World world = new World();
    String raw;
    String migrationSource;
    static class World {
        int version=5;
        Map<UUID,LecternReceipt> lecternReceipts=new HashMap<>();
        Map<UUID,Goodwill.Gift> pendingGifts=new HashMap<>();
        Integer initialIntrusion;
        long runningTicks;
        Map<String,RegionalLevel> intrusionRegions=new HashMap<>();
        Map<UUID,SoulReading.Reading> readings=new HashMap<>();
        LivingHistory.State history=new LivingHistory.State();
        Map<String,List<StoryDivision.Part>> divisions=new HashMap<>();
        Map<String,List<GeographicEvents.Label>> lockedLabels=new HashMap<>();
        Map<String,Landscape.Place> geography=new LinkedHashMap<>();
        Set<String> surveyed=new HashSet<>();
        Map<String,List<String>> overlaps=new HashMap<>();
        Map<String,Map<String,Map<String,Long>>> activities=new HashMap<>();
        Map<String,SoulReading.Profile> souls=new HashMap<>();
        Map<String,String> terrainCells=new HashMap<>();
        Map<String,String> placeNames=new LinkedHashMap<>();
        Map<String,String> merged=new HashMap<>();
        Map<String,Witness> witnesses=new HashMap<>();
        String storyPlace;
        Plot plot;
        Map<String,Discovery> discoveries=new HashMap<>();
        Integer spawnX, spawnZ;
        Map<String,Region> regions=new LinkedHashMap<>();
    }
    record LecternReceipt(String tag,String region) {}
    record RegionalLevel(double value,long updated) {}
    record Plot(String opening,String continuation,String discovery,String testimony,String ending,String title){
        Plot checked(){
            for(String part:List.of(opening,continuation,discovery,testimony,ending))prose(part);
            return this;
        }
        static Plot legacy(String place){
            if(place.startsWith("海"))return new Plot("船已经到了，灯怎么还亮着？","还有一处见证。","守望人说：我亲眼见船靠岸，又把灯点了一回。","祖母说，船回来后灯还亮了很久。","守望人那晚点了两次灯。第一盏引船回岸，第二盏是给出村寻船的人指路。","两盏归灯");
            return new Plot("老人说，一首山歌要分两处才能唱完。","还有一处见证。","引路人说：我只唱到半句，就听见雾里有人回答。","祖母说，另一半山歌要等人来接。","山路原来有两班引路人。上山的人唱前半句，下山的人接后半句，雾里也能知道彼此平安。","雾中的半首山歌");
        }
    }
    record Witness(String name,String place,String occupation) {}
    static class Discovery {
        Set<String> evidence=new HashSet<>();
        Set<String> readStories=new HashSet<>();
        Set<String> exploredPlaces=new HashSet<>();
        boolean told,finished;
        String pendingRegion,pendingTarget;
    }
    record Target(String id,int x,int y,int z,String fact,String direction,int distance) {}
    record Person(String ref,String name,String background) {}
    record Segment(String targetId,List<String> factIds,List<String> personRefs,String intro,String clue,String reveal,String title) {}
    record Batch(String summary,List<Person> people,List<Segment> segments) {}
    static class Progress { int claimed,completed; String leave; }
    static class Region {
        List<MythPursuit.Myth> myths=new ArrayList<>();
        Map<String,MythPursuit.Progress> pursuits=new HashMap<>();
        String dimension;
        int x,z;
        List<Target> targets=new ArrayList<>();
        List<Batch> batches=new ArrayList<>();
        Map<String,Progress> players=new HashMap<>();
        int size(){ return batches.stream().mapToInt(b->b.segments.size()).sum(); }
        Segment segment(int index){
            for(Batch b:batches){
                if(index<b.segments.size()) return b.segments.get(index);
                index-=b.segments.size();
            }
            throw new IndexOutOfBoundsException();
        }
        Target target(String id){return targets.stream().filter(t->t.id.equals(id)).findFirst().orElseThrow();}
    }
    static void require(boolean ok){if(!ok) throw new IllegalArgumentException();}
    static void prose(String s){require(s!=null && !s.isBlank() && s.length()<=4000);}
    static void validate(Region r,Batch b,Set<String> people){
        prose(b.summary);
        for(Person p:b.people){prose(p.ref);prose(p.name);prose(p.background);require(people.add(p.ref));}
        require(b.segments.size()>=2 && b.segments.size()<=r.targets.size());
        Set<String> used=new HashSet<>();
        for(Segment s:b.segments){
            r.target(s.targetId);
            require(used.add(s.targetId) && s.factIds.equals(List.of("fact-"+s.targetId)) && people.containsAll(s.personRefs));
            prose(s.intro);prose(s.clue);prose(s.reveal);
        }
    }
    static Archive load(String input){
        Archive a=new Archive();
        try{
            int version=JsonParser.parseString(input).getAsJsonObject().get("version").getAsInt();
            require(version>=1 && version<=5);
            World w=JSON.fromJson(input,World.class);
            if(version<3)Landscape.migrate(w);
            w.version=5;
            require(w.history!=null);
            if(w.storyPlace!=null && w.plot==null)w.plot=Plot.legacy(w.storyPlace);
            if(w.plot!=null)w.plot.checked();
            require(w.spawnX!=null && w.spawnZ!=null);
            for(Region r:w.regions.values()){
                prose(r.dimension);
                Set<String> ids=new HashSet<>(),people=new HashSet<>();
                for(Target t:r.targets){prose(t.fact);require(ids.add(t.id));}
                for(Batch b:r.batches) validate(r,b,people);
                Set<String> mythIds=new HashSet<>();
                for(var myth:r.myths){
                    require(mythIds.add(myth.id));
                    prose(myth.id); prose(myth.placeId); prose(myth.story.title()); prose(myth.story.ending());
                    var chapters=myth.story.chapters();
                    require(chapters.size()>=2 && chapters.size()<=4);
                    Set<String> targets=new HashSet<>();
                    for(var chapter:chapters){
                        r.target(chapter.targetId());
                        require(targets.add(chapter.targetId()));
                        prose(chapter.text());
                    }
                }
                for(var entry:r.pursuits.entrySet()){
                    var progress=entry.getValue();
                    require(progress.myth>=0 && progress.myth<=r.myths.size() && progress.chapter>=0);
                    if(progress.myth==r.myths.size()){
                        require(progress.chapter==0 && !progress.travelling && progress.pending==null);
                        continue;
                    }
                    var myth=r.myths.get(progress.myth);
                    var chapters=myth.story.chapters();
                    require(progress.chapter<=chapters.size() && (!progress.travelling || progress.chapter<chapters.size()));
                    if(progress.pending!=null){
                        UUID.fromString(progress.pending);
                        require(progress.travelling);
                        var item=chapters.get(progress.chapter).item().replaceFirst("^minecraft:","");
                        require(entry.getKey().equals(myth.discoverers.get(item)));
                    }
                }
                for(Progress p:r.players.values()){
                    require(p.completed>=0 && p.completed<=p.claimed && p.claimed<=r.size());
                    if(p.leave!=null) r.target(p.leave);
                }
            }
            a.world=w;
            if(version<5)a.migrationSource=input;
        }catch(RuntimeException e){a.raw=input;}
        return a;
    }
}

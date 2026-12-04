package dev.oracle;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.*;
import net.minecraft.world.item.ItemStack;

final class SoulReading {
    static final int RITUAL_TICKS = 160;
    private static List<Identifier> counters() { return List.of(Stats.PLAY_TIME, Stats.WALK_ONE_CM,
        Stats.SPRINT_ONE_CM, Stats.BOAT_ONE_CM, Stats.SWIM_ONE_CM, Stats.AVIATE_ONE_CM,
        Stats.MOB_KILLS, Stats.DEATHS, Stats.ANIMALS_BRED, Stats.TRADED_WITH_VILLAGER,
        Stats.TALKED_TO_VILLAGER, Stats.ENCHANT_ITEM, Stats.FISH_CAUGHT); }

    record Snapshot(long time, Map<String,Integer> counts, Set<String> advancements) {}
    static class Chapter {
        long from, to;
        Map<String,Integer> delta = new TreeMap<>();
        Set<String> achievements = new TreeSet<>(), resets = new TreeSet<>();
        Map<String,Map<String,Long>> geography=new LinkedHashMap<>();
        String story, shardName, itemId;
        boolean waitingForSpace;
    }
    static class Profile {
        Snapshot baseline;
        List<Chapter> chapters = new ArrayList<>();
        Map<String,Long> lifetime = new TreeMap<>();
        int next;
    }

    private final OracleGame game;
    private final Map<UUID,CompletableFuture<Generator.Engraving>> pending = new HashMap<>();
    private final Map<UUID,Integer> retryAt = new HashMap<>();
    SoulReading(OracleGame game) { this.game = game; }

    static <T> void collect(Map<String,Integer> counts, ServerStatsCounter stats, StatType<T> type, String prefix) {
        for (Stat<T> stat : type) {
            int count = stats.getValue(stat);
            if (count > 0) counts.put(prefix + type.getRegistry().getKey(stat.getValue()), count);
        }
    }
    Snapshot capture(ServerPlayer player) {
        var counts = new TreeMap<String,Integer>();
        var stats = player.getStats();
        for (var id : counters()) counts.put(id.getPath(), stats.getValue(Stats.CUSTOM, id));
        collect(counts, stats, Stats.BLOCK_MINED, "mined/");
        collect(counts, stats, Stats.ITEM_CRAFTED, "crafted/");
        collect(counts, stats, Stats.ITEM_USED, "used/");
        var done = new TreeSet<String>();
        for (var entry : game.server.getAdvancements().getAllAdvancements()) {
            if (entry.id().getNamespace().equals("minecraft") && entry.value().display().isPresent()
                    && player.getAdvancements().getOrStartProgress(entry).isDone()) done.add(entry.id().toString());
        }
        return new Snapshot(System.currentTimeMillis(), counts, done);
    }
    static boolean append(Profile profile, Snapshot now) {
        Snapshot before = profile.baseline;
        Chapter chapter = new Chapter();
        chapter.from = before == null ? 0 : before.time();
        chapter.to = now.time();
        chapter.achievements.addAll(now.advancements());
        if (before != null) chapter.achievements.removeAll(before.advancements());
        Map<String,Integer> previous = before == null ? Map.of() : before.counts();
        var keys = new TreeSet<>(previous.keySet());
        keys.addAll(now.counts().keySet());
        for (String key : keys) {
            int change = now.counts().getOrDefault(key,0) - previous.getOrDefault(key,0);
            if (change < 0) chapter.resets.add(key);
            if (change > 0) chapter.delta.put(key,change);
        }
        boolean activity = chapter.delta.keySet().stream().anyMatch(key -> !key.equals("play_time"));
        if (!activity && chapter.achievements.isEmpty() && chapter.resets.isEmpty()
                && chapter.delta.getOrDefault("play_time",0) < 1200) return false;
        chapter.delta.forEach((key,value) -> profile.lifetime.merge(key,value.longValue(),Long::sum));
        profile.chapters.add(chapter);
        profile.baseline = now;
        return true;
    }
    record Reading(UUID request, Snapshot snapshot, Chapter chapter, net.minecraft.world.InteractionHand hand,String region) {}
    void use(ServerPlayer player, ItemStack stack) {
        if(game.data.raw!=null || player.getCooldowns().isOnCooldown(stack))return;
        UUID id=player.getUUID();
        if(pending.containsKey(id) || game.data.world.readings.containsKey(id))return;
        var profile=game.data.world.souls.getOrDefault(player.getStringUUID(),new Profile());
        if(profile.next<profile.chapters.size()){game.say(player,"请先领取上一段回顾。");return;}
        var draft=new Profile();
        draft.baseline=profile.baseline;
        draft.lifetime.putAll(profile.lifetime);
        draft.chapters.addAll(profile.chapters);
        draft.next=profile.next;
        var snapshot=capture(player);
        if(!append(draft,snapshot)){game.say(player,"尚无新的经历可供回顾，碎片仍在你手中。");return;}
        var chapter=draft.chapters.getLast();
        var activity=game.data.world.activities.get(player.getStringUUID());
        if(activity!=null)activity.forEach((place,counts)->chapter.geography.put(place,new TreeMap<>(counts)));
        var hand=player.getMainHandItem()==stack?net.minecraft.world.InteractionHand.MAIN_HAND:net.minecraft.world.InteractionHand.OFF_HAND;
        try{
            var region=game.regionKey(player.level(),player.getBlockX(),player.getBlockZ());
            var job=generate(player,draft,chapter);
            pending.put(id,job);
            game.say(player,"正在回顾这段经历，请将魔力碎片留在手中。");
            job.whenComplete((story,error)->game.server.execute(()->{
                pending.remove(id);
                if(game.closed || game.server.getPlayerList().getPlayer(id)!=player)return;
                if(error!=null || !player.getItemInHand(hand).is(OracleMod.MANA_SHARD)){
                    game.say(player,"回顾未完成，碎片和经历已保留。");return;
                }
                chapter.story=story.story();chapter.itemId=story.itemId();chapter.shardName=story.name();
                var reading=new Reading(UUID.randomUUID(),snapshot,chapter,hand,region);
                game.data.world.readings.put(id,reading);
                flushArchive();
                commit(player,reading);
            }));
        }catch(Exception failure){game.say(player,"回顾暂时不可用，碎片和经历已保留。");}
    }
    private void flushArchive(){
        game.data.setDirty();
        game.server.overworld().getDataStorage().saveAndJoin();
    }
    private void savePlayer(ServerPlayer player){
        ((dev.oracle.mixin.PlayerSaveAccess)game.server.getPlayerList()).oracle$savePlayer(player);
    }
    private void commit(ServerPlayer player,Reading reading){
        var id=player.getUUID();
        String receipt="oracle_read_"+reading.request();
        if(!player.getTags().contains(receipt)){
            var stack=player.getItemInHand(reading.hand());
            if(!stack.is(OracleMod.MANA_SHARD) || !player.addTag(receipt)){
                game.data.world.readings.remove(id);flushArchive();return;
            }
            player.getCooldowns().addCooldown(stack,RITUAL_TICKS);
            stack.consume(1,player);

            player.giveExperiencePoints(5);
            savePlayer(player);
        }
        var profile=game.data.world.souls.computeIfAbsent(player.getStringUUID(),ignored->new Profile());
        var chapter=reading.chapter();
        if(reading.region()!=null)game.increase(reading.region(),4);
        profile.chapters.add(chapter);
        profile.baseline=reading.snapshot();
        chapter.delta.forEach((key,value)->profile.lifetime.merge(key,value.longValue(),Long::sum));
        var current=game.data.world.activities.get(player.getStringUUID());
        if(current!=null)chapter.geography.forEach((place,counts)->{
            var row=current.get(place);
            if(row!=null)counts.forEach((key,value)->row.computeIfPresent(key,(k,n)->n>value?n-value:null));
        });
        game.data.world.readings.remove(id);
        flushArchive();
        player.removeTag(receipt);
        player.displayClientMessage(Component.literal("灵魂离体，往事浮现……"),true);
    }
    static Map<String,Object> narrativeFacts(Profile profile) {
        Chapter chapter = profile.chapters.get(profile.next);
        var actions = new TreeMap<String,Integer>();
        var movement = new TreeMap<String,String>();
        chapter.delta.forEach((key, count) -> {
            if (key.endsWith("_one_cm")) {
                movement.put(key.replace("_one_cm",""), count < 3000 ? "短短一程" : count < 100000 ? "一段路" : "很长一程");
            } else if (!key.equals("play_time")) {
                actions.put(key,count);
            }
        });
        Map<String,Object> facts = new LinkedHashMap<>();
        var totals = new TreeMap<>(profile.lifetime);
        for (int i = profile.next + 1; i < profile.chapters.size(); i++)
            profile.chapters.get(i).delta.forEach((key,value) -> totals.merge(key,-value.longValue(),Long::sum));
        var highlights = new ArrayList<String>();
        for (String group : List.of("mined/","crafted/","used/","movement","other")) {
            totals.entrySet().stream().filter(entry -> {
                String key = entry.getKey();
                if (entry.getValue() <= 0 || key.equals("play_time")) return false;
                if (group.equals("movement")) return key.endsWith("_one_cm");
                if (group.equals("other")) return !key.contains("/") && !key.endsWith("_one_cm");
                return key.startsWith(group);
            }).sorted(Map.Entry.<String,Long>comparingByValue().reversed()).limit(3)
              .forEach(entry -> highlights.add(entry.getKey()));
        }
        facts.put("profileHighlights",highlights);
        facts.put("actions",actions);
        facts.put("advancements",chapter.achievements);
        if (actions.isEmpty() && chapter.achievements.isEmpty()) facts.put("movement",movement);
        facts.put("firstReading",profile.next == 0);
        if (profile.next > 0) {
            var preceding = profile.chapters.get(profile.next - 1);
            var recurring = new TreeSet<>(actions.keySet());
            recurring.retainAll(preceding.delta.keySet());
            facts.put("alsoInPreviousChapter",recurring);
        }
        return facts;
    }
    void tick() {
        int tick = game.server.getTickCount();
        if (tick % 20 != 0) return;
        for (ServerPlayer player : game.server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            var reading=game.data.world.readings.get(id);
            if(reading!=null)commit(player,reading);
            Profile profile = game.data.world.souls.get(player.getStringUUID());
            if (profile == null || profile.next >= profile.chapters.size() || pending.containsKey(id)) continue;
            Chapter chapter = profile.chapters.get(profile.next);
            if (player.getCooldowns().isOnCooldown(OracleMod.MANA_SHARD.getDefaultInstance())) continue;
            if (chapter.story != null && chapter.shardName != null) {
                ItemStack shard = OracleMod.ENGRAVED_SHARD.getDefaultInstance();
                shard.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,Component.literal(chapter.shardName));
                shard.set(net.minecraft.core.component.DataComponents.ENCHANTMENT_GLINT_OVERRIDE,true);
                Identifier modelId = chapter.itemId == null ? null : Identifier.tryParse(chapter.itemId);
                if (modelId != null && modelId.getNamespace().equals("minecraft")) {
                    var registry = net.minecraft.core.registries.BuiltInRegistries.ITEM;
                    registry.getOptional(modelId).filter(item -> item != net.minecraft.world.item.Items.AIR)
                        .map(item -> item.getDefaultInstance().get(net.minecraft.core.component.DataComponents.ITEM_MODEL))
                        .ifPresent(model -> shard.set(net.minecraft.core.component.DataComponents.ITEM_MODEL,model));
                }
                shard.set(OracleMod.TEXT,chapter.story);
                shard.set(OracleMod.SOUL_AUTHOR,player.getGameProfile().name());
                var inventory = player.getInventory();
                String delivered="oracle_delivered_"+profile.next;
                if(player.getTags().contains(delivered)){profile.next++;flushArchive();player.removeTag(delivered);continue;}
                int slot = inventory.getFreeSlot();
                if (slot < 0) {
                    if (!chapter.waitingForSpace) {
                        chapter.waitingForSpace = true;
                        game.data.setDirty();
                        game.say(player,"铭刻碎片已完成。腾出一个背包空位后，碎片会自动放入。");
                    }
                    continue;
                }
                if(!player.addTag(delivered))continue;
                inventory.setItem(slot,shard);
                inventory.setChanged();
                savePlayer(player);
                chapter.waitingForSpace = false;
                game.say(player,"灵魂回溯 · 第 " + (profile.next + 1) + " 章\n" + chapter.story);
                profile.next++;
                flushArchive();player.removeTag(delivered);
                continue;
            }
            if (tick < retryAt.getOrDefault(id,0)) continue;
            try {
                var region=game.regionKey(player.level(),player.getBlockX(),player.getBlockZ());
            var job=generate(player,profile,chapter);
                pending.put(id,job);
                job.whenComplete((story,error) -> game.server.execute(() -> {
                    if (game.closed) return;
                    pending.remove(id);
                    if (error != null) failed(id);
                    else {
                        chapter.shardName = story.name();
                        chapter.itemId = story.itemId();
                        if (chapter.story == null) chapter.story = story.story();
                        retryAt.remove(id);
                        game.data.setDirty();
                    }
                }));
            } catch (Exception error) { failed(id); }
        }
    }
    private CompletableFuture<Generator.Engraving> generate(ServerPlayer player,Profile profile,Chapter chapter) throws Exception{
        UUID id=player.getUUID();
                var facts=narrativeFacts(profile);
                List<Object> places=new ArrayList<>();
                chapter.geography.forEach((placeId,activity)->{
                    String resolved=placeId.startsWith("chunk:")?game.data.world.terrainCells.get(placeId.substring(6)):placeId;
                    String name=resolved==null?null:game.data.world.placeNames.get(Landscape.root(game.data.world,resolved));
                    if(name!=null)places.add(Map.of("地名",name,"本阶段活动",activity));
                });
                facts.put("places",places);
                var observations=game.history.state.observations.getOrDefault(id,List.of()).stream()
                    .filter(o->o.capturedAt()>chapter.from && o.capturedAt()<=chapter.to)
                    .sorted(Comparator.comparingLong(LivingHistory.Observation::sequence).reversed()).limit(12).toList();
                facts.put("observations",observations);
                return game.generator.readSoul(facts,game.photos.images(id,observations,6));
    }
    private void failed(UUID id) {
        var player = game.server.getPlayerList().getPlayer(id);
        if (!retryAt.containsKey(id) && player != null) game.say(player,"回溯已记下。神谕暂未回应，稍后会自动重试。");
        retryAt.put(id,game.server.getTickCount()+1200);
    }
    void close() { List.copyOf(pending.values()).forEach(job -> job.cancel(true)); }
}

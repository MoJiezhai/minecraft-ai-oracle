package dev.oracle;

import java.util.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.villager.AbstractVillager;

final class LivingHistory {
    static class State {
        Map<UUID,Map<String,Long>> counters = new HashMap<>();
        Map<UUID,Long> activeSeconds = new HashMap<>();
        Map<UUID, Life> villagers = new HashMap<>();
        Map<UUID, List<Observation>> observations = new HashMap<>();
        Map<UUID, Integer> onlineSeconds = new HashMap<>();
        Map<UUID, Long> lastSleep = new HashMap<>();
        Set<UUID> upload = new HashSet<>();
        Set<UUID> capture = new HashSet<>();
        Map<String, Boolean> storyCandidates = new HashMap<>();
        Map<Long,String> imageStatus=new HashMap<>();
        Map<UUID, List<String>> dreams = new HashMap<>();
        Map<UUID, PublicEvent> publicEvents = new HashMap<>();
        long sequence;
    }
    static class Life {
        Map<UUID,Goodwill.Relation> relationships=new HashMap<>();
        Background background;
        Map<UUID, Knowledge> known = new LinkedHashMap<>();
        Map<UUID,Integer> familiarity=new HashMap<>();
        Map<UUID,List<String>> fragments=new HashMap<>();
        long lastExchange = -1200;
        Map<UUID, List<String>> statements = new HashMap<>();
    }
    record Background(String personality, List<String> concerns, List<String> fragments) {
        boolean valid() {
            return shortText(personality) && validList(concerns, 1, 2) && validList(fragments, 2, 4);
        }
        private static boolean shortText(String text) {
            return text != null && !text.isBlank() && text.length() <= 180;
        }
        private static boolean validList(List<String> values, int min, int max) {
            return values != null && values.size() >= min && values.size() <= max && values.stream().allMatch(Background::shortText);
        }
    }
    record PublicEvent(UUID id, UUID subject, String type, String dimension, long time) {}
    record Knowledge(UUID from, int hops, double confidence) {}
    void witnessedDeath(ServerPlayer player) {
        var level=player.level();
        var nearby=level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class,
            player.getBoundingBox().inflate(12),v->v.hasLineOfSight(player));
        if(nearby.isEmpty())return;
        UUID id=UUID.randomUUID();
        state.publicEvents.put(id,new PublicEvent(id,player.getUUID(),"PLAYER_DEATH",level.dimension().identifier().toString(),level.getGameTime()));
        for(var v:nearby)state.villagers.computeIfAbsent(v.getUUID(),ignored->new Life()).known.put(id,new Knowledge(null,0,1));
        game.data.setDirty();
    }
    void exchange(ServerPlayer player,Set<UUID> visited){
        var level=player.level();
        long now=level.getGameTime();
        var villagers=level.getEntitiesOfClass(net.minecraft.world.entity.npc.villager.Villager.class,
            player.getBoundingBox().inflate(48),v->v.getBrain().isActive(net.minecraft.world.entity.schedule.Activity.MEET));
        for(var sender:villagers){
            if(!visited.add(sender.getUUID()))continue;
            Life life=state.villagers.get(sender.getUUID());
            if(life==null || life.known.isEmpty() || now-life.lastExchange<1200)continue;
            boolean shared=false;
            for(var receiver:villagers){
                if(receiver==sender || receiver.distanceToSqr(sender)>36)continue;
                var peer=state.villagers.computeIfAbsent(receiver.getUUID(),ignored->new Life());
                if(now-peer.lastExchange<1200)continue;
                for(var item:life.known.entrySet()){
                    var previous=item.getValue();
                    if(previous.hops>=3 || peer.known.containsKey(item.getKey()))continue;
                    peer.known.put(item.getKey(),new Knowledge(sender.getUUID(),previous.hops+1,previous.confidence*.8));
                    peer.lastExchange=life.lastExchange=now;
                    game.data.setDirty();
                    shared=true;break;
                }
                if(shared)break;
            }
        }
    }
    record Observation(long sequence, long capturedAt, long gameTime, String dimension, int x, int y, int z, String biome, String reason, String activity, Map<String,Long> statDelta, List<String> nearby, long activeSecond) {}
    final OracleGame game;
    final State state;
    final Set<UUID> generating = new HashSet<>();
    LivingHistory(OracleGame game) {
        this.game = game;
        state = game.data.world.history;
    }
    void meet(AbstractVillager villager, Archive.Witness identity) {
        UUID id = villager.getUUID();
        Life life = state.villagers.computeIfAbsent(id, ignored -> new Life());
        if (life.background != null || !generating.add(id)) return;
        try {
            game.generator.background(identity).whenComplete((background, error) -> game.server.execute(() -> {
                generating.remove(id);
                if (game.closed || error != null || life.background != null) return;
                life.background = background;
                game.data.setDirty();
            }));
        } catch (Exception invalid) {
            generating.remove(id);
        }
    }
    void context(UUID villager, UUID player, Map<String,Object> context) {
        Life life = state.villagers.get(villager);
        if (life == null) return;
        context.put("publicMemories",life.known.entrySet().stream().sorted(Map.Entry.<UUID,Knowledge>comparingByValue(
            Comparator.comparingInt(Knowledge::hops))).limit(8).map(e->Map.of("source",e.getValue().hops==0?"WITNESSED":"HEARSAY",
            "knowledge",e.getValue(),"event",state.publicEvents.get(e.getKey()))).toList());
        if (life.background != null) context.put("GENERATED_BACKGROUND", life.background);
        context.put("personalFragments",List.copyOf(life.fragments.getOrDefault(player,List.of())));
        context.put("familiarity",life.familiarity.getOrDefault(player,0));
        context.put("PLAYER_STATEMENT", List.copyOf(life.statements.getOrDefault(player, List.of())));
    }
    void remember(UUID villager, UUID player, String question,List<String> additions) {
        var life = state.villagers.computeIfAbsent(villager, ignored -> new Life());
        life.familiarity.compute(player,(key,value)->Math.min(100,value==null?1:value+1));
        var fragments=life.fragments.computeIfAbsent(player,ignored->new ArrayList<>());
        if(additions!=null)for(String text:additions.stream().limit(2).toList()){
            if(Background.shortText(text) && !fragments.contains(text))fragments.add(text);
        }
        while(fragments.size()>24)fragments.removeFirst();
        var statements = life.statements.computeIfAbsent(player, ignored -> new ArrayList<>());
        statements.remove(question);
        statements.add(question);
        if (statements.size() > 12) statements.removeFirst();
        game.data.setDirty();
    }
    int intrusion(){return game.server.overworld().getGameRules().get(OracleMod.INTRUSION);}
    final Map<UUID,Integer> lastExtra=new HashMap<>();
    void observe(ServerPlayer player,String reason){
        UUID id=player.getUUID();
        int now=game.server.getTickCount();
        if(!reason.equals("PERIODIC") && now-lastExtra.getOrDefault(id,-600)<600)return;
        lastExtra.put(id,now);
        var point=player.blockPosition();var level=player.level();
        var counters=state.counters.remove(id);
        if(counters==null)counters=Map.of();
        var nearby=level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,player.getBoundingBox().inflate(8),entity->entity!=player)
            .stream().map(entity->net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString()).distinct().sorted().limit(12).toList();
        String activity=counters.containsKey("放置")?"BUILDING":counters.containsKey("交易")?"TRADING":
            counters.containsKey("移动厘米")?"TRAVELLING":"UNKNOWN";
        var observation=new Observation(++state.sequence,System.currentTimeMillis(),level.getGameTime(),
            level.dimension().identifier().toString(),point.getX(),point.getY(),point.getZ(),
            level.getBiome(point).unwrapKey().map(k->k.identifier().toString()).orElse(""),reason,activity,
            counters,nearby,state.activeSeconds.getOrDefault(id,0L));
        var list=state.observations.computeIfAbsent(id,ignored->new ArrayList<>());
        list.add(observation);
        if(list.size()>512)state.imageStatus.remove(list.removeFirst().sequence());
        game.photos.request(player,observation);
        game.data.setDirty();
    }
    void tick() {
        if (game.server.getTickCount() % 20 != 0) return;
        game.photos.pending.values().removeIf(ticket->{
            if(ticket.expires()>=game.server.getTickCount())return false;
            state.imageStatus.put(ticket.sequence(),"TIMEOUT");game.data.setDirty();return true;
        });
        var visited=new HashSet<UUID>();
        for (var player : game.server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            if(game.server.getTickCount()%200==0)exchange(player,visited);
            state.activeSeconds.merge(id,1L,Long::sum);
            int seconds = state.onlineSeconds.merge(id, 1, Integer::sum);
            if (seconds >= 300) {
                state.onlineSeconds.put(id, 0);
                observe(player,"PERIODIC");
            }
            game.data.setDirty();
        }
    }
    void dream(ServerPlayer player) {
        UUID id = player.getUUID();
        long now = player.level().getGameTime();
        if (Objects.equals(state.lastSleep.put(id, now), now)) return;
        game.data.setDirty();
        var observations = state.observations.getOrDefault(id, List.of());
        if (observations.isEmpty() || player.getRandom().nextFloat() >= .35f) return;
        var recent = observations.stream().filter(o -> (now >= o.gameTime && now - o.gameTime <= 72000) || state.activeSeconds.getOrDefault(id,0L)-o.activeSecond<=3600).toList();
        if (recent.isEmpty()) return;
        var level = player.level();
        int started = game.server.getTickCount();
        try {
            game.generator.dream(recent.subList(Math.max(0, recent.size()-12), recent.size()),game.photos.images(id,recent.reversed(),3)).whenComplete((text, error) ->
                game.server.execute(() -> {
                    if (game.closed || error != null || game.server.getTickCount()-started > 400 ||
                        game.server.getPlayerList().getPlayer(id) != player || player.level() != level) return;
                    var dreams=state.dreams.computeIfAbsent(id,ignored->new ArrayList<>());
                    dreams.add(text);if(dreams.size()>64)dreams.removeFirst();
                    game.data.setDirty();
                    player.connection.send(new ClientboundSetTitlesAnimationPacket(10, 60, 15));
                    player.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(text)));
                    player.connection.send(new ClientboundSetTitleTextPacket(Component.literal("梦境")));
                }));
        } catch (Exception unavailable) { /* Sleep and its reward have already completed. */ }
    }
}

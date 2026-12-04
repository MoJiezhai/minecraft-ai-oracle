package dev.oracle;

import java.util.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

final class MythPursuit {
    record Chapter(String targetId,String text,String item,String name,boolean worn,boolean enchanted,List<RelicEnchantment> enchantments) {}
    record RelicEnchantment(String id,int level) {}
    record Story(String title,List<Chapter> chapters,String ending) {}
    static final class Myth {
        String id=UUID.randomUUID().toString();
        String placeId;
        Story story;
        Map<String,String> discoverers=new HashMap<>();
    }
    static final class Progress {
        int myth,chapter;
        boolean travelling;
        String pending;
    }
    private final OracleGame game;
    private final Set<Archive.Region> generating=new HashSet<>();
    MythPursuit(OracleGame game){this.game=game;}

    Generator.Answer pendingChapter(ServerPlayer player){
        for(var region:game.data.world.regions.values()){
            var progress=region.pursuits.get(player.getStringUUID());
            if(progress==null || !progress.travelling)continue;
            var chapter=region.myths.get(progress.myth).story.chapters().get(progress.chapter);
            return new Generator.Answer(region.myths.get(progress.myth).story.title(),
                chapter.text()+"\n"+OracleGame.route(region,region.target(chapter.targetId())));
        }
        return null;
    }

    void issue(ServerPlayer player,Archive.Region region,OracleGame.Flight flight){
        var progress=region.pursuits.computeIfAbsent(player.getStringUUID(),unused->new Progress());
        if(progress.myth==region.myths.size()){
            if(!generating.add(region))return;
            try{
                var targets=new ArrayList<>(region.targets);
                Collections.shuffle(targets);
                int limit=Math.min(4,targets.size());
                var selected=List.copyOf(targets.subList(0,2+player.getRandom().nextInt(limit-1)));
                var context=Map.of("targets",selected,"places",game.chronicle.places(region),
                    "worldTradition",game.data.world.plot==null?"":game.data.world.plot.opening(),
                    "previousTitles",region.myths.stream().map(m->m.story.title()).toList());
                game.generator.myth(context).whenComplete((story,error)->game.server.execute(()->{
                    generating.remove(region);
                    if(game.closed)return;
                    try{
                        if(error!=null)throw new java.util.concurrent.CompletionException(error);
                        Archive.prose(story.title()); Archive.prose(story.ending());
                        Archive.require(story.chapters().size()==selected.size());
                        for(int i=0;i<selected.size();i++){
                            var chapter=story.chapters().get(i);
                            Archive.require(selected.get(i).id().equals(chapter.targetId()));
                            Archive.prose(chapter.text());
                        }
                        var myth=new Myth();
                        myth.story=story;
                        myth.placeId=game.chronicle.place(region,selected.getFirst());
                        if(myth.placeId==null)myth.placeId=flight.key();
                        region.myths.add(myth);
                        game.data.setDirty();
                    }catch(RuntimeException failure){game.status.put(flight.key(),Generator.failureMessage(failure));}
                }));
            }catch(Exception failure){
                generating.remove(region);
                game.status.put(flight.key(),Generator.failureMessage(failure));
            }
            return;
        }
        var story=region.myths.get(progress.myth).story;
        String text,body;
        if(progress.chapter==story.chapters().size()){
            body=story.ending();
            text="终章\n"+body;
            progress.myth++;
            progress.chapter=0;
        }else{
            var chapter=story.chapters().get(progress.chapter);
            body=chapter.text();
            text="第 "+(progress.chapter+1)+" 章\n"+body+"\n"+OracleGame.route(region,region.target(chapter.targetId()));
            progress.travelling=true;
        }
        var book=new ItemStack(OracleMod.WRITTEN);
        OracleMod.nameBook(book,story.title(),body);
        book.set(OracleMod.STORY,body);
        book.set(OracleMod.TEXT,text);
        game.deliver(player,book);
        game.data.setDirty();
    }

    private static void enchantRelic(ServerLevel level,ItemStack stack,Chapter chapter){
        var suggestions=chapter.enchantments();
        if(suggestions==null){
            if(!chapter.enchanted() || !stack.isDamageableItem())return;
            suggestions=List.of(new RelicEnchantment("minecraft:unbreaking",1));
        }
        var registry=level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        boolean book=stack.is(Items.ENCHANTED_BOOK);
        var component=book?DataComponents.STORED_ENCHANTMENTS:DataComponents.ENCHANTMENTS;
        for(var suggestion:suggestions){
            if(suggestion==null || suggestion.id()==null || suggestion.level()<1)continue;
            var id=Identifier.tryParse(suggestion.id());
            if(id==null)continue;
            var holder=registry.get(id).orElse(null);
            if(holder==null)continue;
            var enchant=holder.value();
            if(!book && !enchant.canEnchant(stack))continue;
            var existing=stack.getOrDefault(component,ItemEnchantments.EMPTY);
            if(existing.keySet().stream().anyMatch(other->!other.equals(holder) && !Enchantment.areCompatible(other,holder)))continue;
            int strength=Math.clamp(suggestion.level(),enchant.getMinLevel(),enchant.getMaxLevel());
            if(strength>existing.getLevel(holder))stack.enchant(holder,strength);
        }
    }

    void arrive(ServerPlayer player){
        for(var region:game.data.world.regions.values()){
            var progress=region.pursuits.get(player.getStringUUID());
            if(progress==null || !progress.travelling || !region.dimension.equals(player.level().dimension().identifier().toString()))continue;
            var myth=region.myths.get(progress.myth);
            var chapters=myth.story.chapters();
            var chapter=chapters.get(progress.chapter);
            var target=region.target(chapter.targetId());
            if(!game.guideToTarget(player,target))continue;
            Identifier itemId=chapter.item()==null?null:Identifier.tryParse(chapter.item());
            Item item=itemId!=null && itemId.getNamespace().equals("minecraft")
                ?BuiltInRegistries.ITEM.getOptional(itemId).orElse(Items.AIR):Items.AIR;
            String key=itemId==null?"":itemId.getPath();
            double chance=0.25+0.50*Math.pow((double)progress.chapter/(chapters.size()-1),1.5);
            if(progress.pending==null && item!=Items.AIR && chapter.name()!=null && !chapter.name().isBlank()
                    && chapter.name().length()<=100 && !myth.discoverers.containsKey(key) && player.getRandom().nextDouble()<chance){
                myth.discoverers.put(key,player.getStringUUID());
                progress.pending=UUID.randomUUID().toString();
                game.data.setDirty();
            }
            if(progress.pending!=null){
                var level=player.level();
                var id=UUID.fromString(progress.pending);
                if(level.getEntity(id)==null){
                    var stack=item.getDefaultInstance().copy();
                    var source=new net.minecraft.nbt.CompoundTag();
                    source.putString("myth",myth.id);
                    source.putString("place",myth.placeId);
                    source.putString("relic",key);
                    source.putInt("chapter",progress.chapter+1);
                    stack.set(DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(source));
                    stack.set(DataComponents.CUSTOM_NAME,Component.literal(chapter.name()));
                    stack.set(DataComponents.LORE,new ItemLore(List.of(Component.literal(myth.story.title()+" · 第 "+(progress.chapter+1)+" 章"))));
                    if(stack.isDamageableItem() && chapter.worn())stack.setDamageValue(stack.getMaxDamage()/2);
                    enchantRelic(level,stack,chapter);
                    var drop=new ItemEntity(level,target.x()+0.5,target.y()+0.5,target.z()+0.5,stack);
                    drop.setUUID(id);
                    drop.setDefaultPickUpDelay();
                    if(!level.addFreshEntity(drop))continue;
                }
                progress.pending=null;
            }else{
                game.rollTargetShard(player,target);
            }
            progress.travelling=false;
            progress.chapter++;
            game.data.setDirty();
            game.say(player,"你已抵达传说中的地点。再次请示神谕，即可阅读下一章。");
        }
    }
}

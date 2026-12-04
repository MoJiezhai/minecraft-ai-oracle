package dev.oracle;

import java.util.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.WrittenBookContent;

final class PersonalInscription {
    private static final int DURATION = 80;
    private record Ritual(ServerPlayer owner, InteractionHand bookHand, ItemEntity paper, ItemEntity crystal, OracleOrbit orbit, Vec3 right, boolean keepShard,
                          String author, String story, String region,int start) {}
    private final Map<UUID,Ritual> active = new HashMap<>();

    static InteractionResult interact(Player player) {
        InteractionHand hand = isOracle(player.getMainHandItem()) ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        ItemStack book = player.getItemInHand(hand);
        ItemStack shard = player.getItemInHand(other(hand));
        if (!isOracle(book) || !(shard.is(OracleMod.MANA_SHARD) || shard.is(OracleMod.ENGRAVED_SHARD)))
            return InteractionResult.PASS;
        if (player instanceof ServerPlayer owner && OracleMod.game != null)
            OracleMod.game.inscriptions.start(OracleMod.game,owner,hand,book,shard);
        return InteractionResult.SUCCESS;
    }
    private static boolean isOracle(ItemStack stack) {
        return stack.is(OracleMod.BLANK) || stack.is(OracleMod.WRITTEN);
    }
    private static InteractionHand other(InteractionHand hand) {
        return hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }
    private void start(OracleGame game,ServerPlayer p,InteractionHand hand,ItemStack book,ItemStack shard) {
        if (active.containsKey(p.getUUID())) return;
        if (book.has(OracleMod.REVISION)) {
            game.say(p,"神谕正在合册，待墨迹落定后再铭刻。");
            return;
        }
        String author = shard.getOrDefault(OracleMod.SOUL_AUTHOR,p.getGameProfile().name());
        String story;
        if (shard.is(OracleMod.ENGRAVED_SHARD)) {
            story = shard.getOrDefault(OracleMod.TEXT,"");
        } else {
            var profile = game.data.world.souls.get(p.getStringUUID());
            if (profile != null && profile.chapters.stream().anyMatch(chapter -> chapter.story == null)) {
                game.say(p,"还有一章正在回溯。待它写成，再一起铭刻。");
                return;
            }
            var chapters = new ArrayList<String>();
            if (profile != null) for (var chapter : profile.chapters) chapters.add(chapter.story);
            story = String.join("\n",chapters);
        }
        if (story.isBlank()) {
            game.say(p,"尚无可铭刻的故事。先单独使用魔力碎片，留下一段回顾。");
            return;
        }
        double yaw=Math.toRadians(p.getYRot());
        Vec3 right=new Vec3(-Math.cos(yaw),0,-Math.sin(yaw));
        Vec3 forward=new Vec3(-Math.sin(yaw),0,Math.cos(yaw));
        Vec3 origin=p.getEyePosition().add(0,-0.48,0).add(forward.scale(0.3));
        boolean bookOnRight=(p.getMainArm()==HumanoidArm.RIGHT)==(hand==InteractionHand.MAIN_HAND);
        Vec3 offset=right.scale(bookOnRight ? 0.53 : -0.53);
        ItemEntity paper=offering(p,book,origin.add(offset));
        ItemEntity crystal=offering(p,shard,origin.subtract(offset));
        if (!p.level().addFreshEntity(paper)) return;
        if (!p.level().addFreshEntity(crystal)) {
            paper.discard();
            return;
        }
        book.shrink(1);
        shard.shrink(1);
        active.put(p.getUUID(),new Ritual(p,hand,paper,crystal,OracleOrbit.between(paper.position(),crystal.position(),origin.add(forward.scale(1.65)).add(0,0.7,0),forward),right,p.hasInfiniteMaterials() || crystal.getItem().is(OracleMod.ENGRAVED_SHARD),author,story,game.regionKey(p.level(),p.getBlockX(),p.getBlockZ()),game.server.getTickCount()));
        p.displayClientMessage(Component.literal("神谕铭刻 · 碎片与神谕已浮起"),true);
    }
    private static ItemEntity offering(ServerPlayer owner,ItemStack stack,Vec3 position) {
        var drop=new ItemEntity(owner.level(),position.x,position.y,position.z,stack.copyWithCount(1));
        drop.setDeltaMovement(Vec3.ZERO);
        drop.setTarget(owner.getUUID());
        drop.setPickUpDelay(DURATION+5);
        return drop;
    }
    private static final DustParticleOptions VIOLET = new DustParticleOptions(0xb181ff,0.55f);
    private static final DustParticleOptions GOLD = new DustParticleOptions(0xffdb82,0.55f);

    private static void point(ServerPlayer player, ParticleOptions ink, Vec3 position) {
        player.level().sendParticles(ink,position.x,position.y,position.z,1,0,0,0,0);
    }

    private static void animate(Ritual ritual,int tick) {
        var player=ritual.owner();
        Vec3 right=ritual.right();
        ritual.orbit().move(ritual.paper(),ritual.crystal(),Math.clamp(tick/(double)DURATION,0,1));
        Vec3 book=ritual.paper().position().add(0,0.16,0);
        Vec3 shard=ritual.crystal().position().add(0,0.16,0);
        point(player,GOLD,book);
        point(player,VIOLET,shard);
        if (tick==1 || tick==22 || tick==DURATION) {
            var sound=tick==DURATION ? SoundEvents.ENCHANTMENT_TABLE_USE : SoundEvents.AMETHYST_BLOCK_CHIME;
            player.level().playSound(null,player.getX(),player.getY(),player.getZ(),sound,SoundSource.PLAYERS,0.5f,tick==22 ? 1.4f : 1f);
        }
        if (tick<22) {
            double radius=0.24*(1-tick/26.0);
            for(int arm=0;arm<3;arm++){
                double angle=tick*0.34+arm*2*Math.PI/3;
                point(player,VIOLET,shard.add(right.scale(radius*Math.cos(angle))).add(0,radius*Math.sin(angle),0));
            }
        } else if (tick<54) {
            for(int trail=0;trail<3;trail++){
                double t=Math.clamp((tick-22-trail)/29.0,0,1);
                Vec3 arc=shard.lerp(book,t).add(0,0.28*Math.sin(t*Math.PI),0);
                point(player,trail==0 ? GOLD : VIOLET,arc);
            }
        } else if (tick<DURATION) {
            int stroke=tick-54;
            double x=(stroke%8)/7.0;
            Vec3 nib=book.add(right.scale((x-0.5)*0.30)).add(0,0.13-0.055*(stroke/8),0);
            point(player,GOLD,nib);
            if(stroke%8==0) point(player,ParticleTypes.ENCHANT,nib);
        } else {
            for(int ray=0;ray<16;ray++){
                double angle=ray*Math.PI/8;
                point(player,GOLD,book.add(right.scale(0.19*Math.cos(angle))).add(0,0.19*Math.sin(angle),0));
            }
        }
    }

    void tick(OracleGame game) {
        var iterator = active.values().iterator();
        while (iterator.hasNext()) {
            Ritual ritual = iterator.next();
            ServerPlayer p = ritual.owner();
            if (game.server.getPlayerList().getPlayer(p.getUUID()) != p || !p.isAlive()
                    || p.level()!=ritual.paper().level() || !ritual.paper().isAlive() || !ritual.crystal().isAlive()
                    || ritual.paper().getItem().getCount()!=1 || ritual.crystal().getItem().getCount()!=1) {
                iterator.remove();
                continue;
            }
            int elapsed = game.server.getTickCount() - ritual.start();
            animate(ritual,elapsed);
            if (elapsed < DURATION) continue;
            iterator.remove();
            ItemStack result = ritual.paper().getItem().is(OracleMod.WRITTEN) ? ritual.paper().getItem().copy() : OracleMod.WRITTEN.getDefaultInstance();
            result.remove(OracleMod.NODE);
            result.remove(OracleMod.DIVIDED_BOOKS);
            var pages = new ArrayList<Filterable<Component>>();
            if (ritual.paper().getItem().is(OracleMod.WRITTEN)) {
                OracleMod.preparePages(result);
                pages.addAll(result.get(DataComponents.WRITTEN_BOOK_CONTENT).pages());
            }
            int pagesBefore = pages.size();
            if (pagesBefore>0) {
                result.set(OracleMod.INSCRIPTION_BASE,ritual.paper().getItem().copy());
                result.set(OracleMod.MEMORY_START,pagesBefore);
            }
            if(!result.has(DataComponents.CUSTOM_NAME))
                OracleMod.nameBook(result,null,ritual.story());
            String text = ritual.author()+" · 神谕铭刻\n"+ritual.story();
            var addition = OracleMod.WRITTEN.getDefaultInstance();
            addition.set(OracleMod.TEXT,text);
            OracleMod.preparePages(addition);
            pages.addAll(addition.get(DataComponents.WRITTEN_BOOK_CONTENT).pages());
            result.remove(OracleMod.TEXT);
            result.remove(OracleMod.STORY);
            result.set(DataComponents.WRITTEN_BOOK_CONTENT,new WrittenBookContent(
                Filterable.passThrough(result.getHoverName().getString().length()<=32 ? result.getHoverName().getString() : "神谕"),ritual.author(),0,pages,true));
            var material = new ArrayList<String>();
            if (ritual.paper().getItem().is(OracleMod.WRITTEN)) material.addAll(OracleMod.sources(ritual.paper().getItem()));
            material.add(text);
            result.set(OracleMod.FRAGMENTS,List.copyOf(material));
            result.set(OracleMod.REVISION,"inscribe/"+pagesBefore+"/"+UUID.randomUUID()+"|"+ritual.region());
            ritual.paper().discard();
            ritual.crystal().discard();
            if (ritual.keepShard()) p.getInventory().placeItemBackInInventory(ritual.crystal().getItem().copy());
            if (p.getItemInHand(ritual.bookHand()).isEmpty()) p.setItemInHand(ritual.bookHand(),result);
            else p.getInventory().placeItemBackInInventory(result);
            OracleMod.dropExperience(p, 8);
            game.compose(p,result);
        }
    }
}

package dev.oracle;

import com.mojang.serialization.Codec;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.*;
import net.minecraft.resources.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;

public final class OracleMod implements ModInitializer {
    static Identifier id(String name){return Identifier.fromNamespaceAndPath("ai_oracle",name);}
    static final DataComponentType<ItemStack> INSCRIPTION_BASE=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("inscription_base"),
        DataComponentType.<ItemStack>builder().persistent(ItemStack.CODEC).build());
    static final DataComponentType<Integer> MEMORY_START=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("memory_start"),
        DataComponentType.<Integer>builder().persistent(Codec.INT).build());
    static final DataComponentType<java.util.List<ItemStack>> DIVIDED_BOOKS=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("divided_books"),
        DataComponentType.<java.util.List<ItemStack>>builder().persistent(ItemStack.CODEC.listOf()).build());
    static final DataComponentType<java.util.List<ItemStack>> FLIGHT_DROPS=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("flight_drops"),
        DataComponentType.<java.util.List<ItemStack>>builder().persistent(ItemStack.CODEC.listOf()).build());
    static final DataComponentType<String> NODE=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("decomposition_node"),
        DataComponentType.<String>builder().persistent(Codec.STRING).build());
    static final DataComponentType<String> TEXT=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("inscription"),
        DataComponentType.<String>builder().persistent(Codec.STRING).build());
    static final DataComponentType<String> STORY=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("story"),
        DataComponentType.<String>builder().persistent(Codec.STRING).build());
    static final DataComponentType<java.util.List<String>> FRAGMENTS=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("fragments"),
        DataComponentType.<java.util.List<String>>builder().persistent(Codec.STRING.listOf()).build());
    static final DataComponentType<String> REVISION=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("pending_revision"),
        DataComponentType.<String>builder().persistent(Codec.STRING).build());
    static final DataComponentType<java.util.List<String>> CITATIONS=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("citations"),
        DataComponentType.<java.util.List<String>>builder().persistent(Codec.STRING.listOf()).build());
    static final DataComponentType<String> DOCUMENT=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("document"),
        DataComponentType.<String>builder().persistent(Codec.STRING).build());
    static final DataComponentType<String> SOUL_AUTHOR=Registry.register(BuiltInRegistries.DATA_COMPONENT_TYPE,id("soul_author"),
        DataComponentType.<String>builder().persistent(Codec.STRING).build());
    static final Item BLANK=item("blank_oracle",Rarity.UNCOMMON,64),WRITTEN=item("written_oracle",Rarity.EPIC,1);
    private static final ResourceKey<Item> SHARD_KEY=ResourceKey.create(Registries.ITEM,id("mana_shard"));
    public static final Item MANA_SHARD=Registry.register(BuiltInRegistries.ITEM,SHARD_KEY,new Item(new Item.Properties().setId(SHARD_KEY).rarity(Rarity.RARE)){
        @Override public InteractionResult use(Level level,Player player,InteractionHand hand){
            if(player instanceof ServerPlayer owner && game!=null)game.souls.use(owner,player.getItemInHand(hand));
            return InteractionResult.SUCCESS;
        }
    });

    private static final ResourceKey<Item> ENGRAVED_KEY = ResourceKey.create(Registries.ITEM,id("engraved_shard"));
    static final Item ENGRAVED_SHARD = Registry.register(BuiltInRegistries.ITEM, ENGRAVED_KEY,
        new Item(new Item.Properties().setId(ENGRAVED_KEY).stacksTo(1).rarity(Rarity.RARE)) {
            @Override public InteractionResult use(Level level,Player player,InteractionHand hand) {
                ItemStack shard = player.getItemInHand(hand);
                if (player instanceof ServerPlayer owner && shard.has(TEXT))
                    owner.sendSystemMessage(shard.getHoverName().copy().append("\n").append(shard.get(TEXT)));
                return InteractionResult.SUCCESS;
            }
        });

    static void dropExperience(ServerPlayer player, int points) {
        net.minecraft.world.entity.ExperienceOrb.award(player.level(), player.position().add(0, 0.5, 0), points);
    }

    public static void rollManaShard(ServerPlayer player){
        if(player.getRandom().nextInt(10)==0)
            player.spawnAtLocation(player.level(),MANA_SHARD);
    }
    public static void completedSleep(ServerPlayer player){
        rollManaShard(player);
        if(game!=null && game.data.raw==null)game.history.dream(player);
    }
    static final net.minecraft.world.level.gamerules.GameRule<Integer> INTRUSION =
        net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder.forInteger(25).range(0,100)
            .category(net.minecraft.world.level.gamerules.GameRuleCategory.MISC).buildAndRegister(id("divine_intrusion"));
    static OracleGame game;
    static Item item(String name,Rarity rarity,int stackSize){
        var key=ResourceKey.create(Registries.ITEM,id(name));
        return Registry.register(BuiltInRegistries.ITEM,key,new Item(new Item.Properties().setId(key).stacksTo(stackSize).rarity(rarity)){
            @Override public InteractionResult use(Level level,Player player,InteractionHand hand){
                if(player instanceof ServerPlayer sp){
                    if(this==WRITTEN)openOracle(sp,hand);
                    else if(game!=null)game.use(sp,hand);
                }
                return InteractionResult.SUCCESS;
            }
        });
    }
    public static void onOracleCraft(ServerPlayer p,net.minecraft.world.inventory.CraftingContainer grid){
        if(game==null || !new OracleCopy(net.minecraft.world.item.crafting.CraftingBookCategory.MISC).matches(grid.asCraftInput(),p.level()))return;
        var pos=p.containerMenu instanceof dev.oracle.mixin.CraftAccess table
            ?table.oracleAccess().evaluate((level,at)->at,p.blockPosition()):p.blockPosition();
        game.increase(game.regionKey(p.level(),pos.getX(),pos.getZ()),0.5);
        p.level().sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,pos.getX()+0.5,pos.getY()+1.1,pos.getZ()+0.5,9,0.25,0.1,0.25,0.04);
    }
    public static void noviceTrade(net.minecraft.world.entity.npc.villager.Villager v,net.minecraft.world.item.trading.MerchantOffers offers){
        var data=v.getVillagerData();
        var profession=data.profession();
        if(data.level()!=1 || !(profession.is(net.minecraft.world.entity.npc.villager.VillagerProfession.CLERIC) || profession.is(net.minecraft.world.entity.npc.villager.VillagerProfession.LIBRARIAN)))return;
        if(offers.stream().anyMatch(o->o.getResult().is(BLANK)))return;
        var random=v.getRandom();
        offers.add(new net.minecraft.world.item.trading.MerchantOffer(new net.minecraft.world.item.trading.ItemCost(Items.EMERALD,1+random.nextInt(2)),new ItemStack(BLANK,3+random.nextInt(3)),12,2,0.05f));
    }
    public static boolean isWrittenOracle(ItemStack item){return item.is(WRITTEN);}
    static void openOracle(ServerPlayer player,InteractionHand hand){
        ItemStack item=player.getItemInHand(hand);
        if(!item.has(REVISION))item.remove(FRAGMENTS);
        if(item.has(REVISION) && game!=null)game.compose(player,item);
        preparePages(item);
        player.containerMenu.broadcastChanges();
        player.connection.send(new net.minecraft.network.protocol.game.ClientboundOpenBookPacket(hand));
        if(game!=null && game.data.raw==null && !item.has(REVISION)){
            game.division.prepare(game,item);
            var pages=item.get(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT).pages();
            StringBuilder text=new StringBuilder();
            for(var page:pages)text.append(page.raw().getString());
            String key=java.util.UUID.nameUUIDFromBytes(text.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            if(!text.isEmpty() && game.chronicle.progress(player).readStories.add(key)){
                game.data.setDirty();
                OracleMod.dropExperience(player, 2);
            }
        }
    }
    static void nameBook(ItemStack item,String title,String prose){
        String name=title==null ? "" : title.strip();
        if(placeholder(name))name=excerptTitle(prose);
        name=name.lines().findFirst().orElse("神谕").strip();
        item.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME,Component.literal(bookTitle(name)));
    }
    private static boolean placeholder(String name){
        return name.isBlank() || name.equals("神谕") || name.equals("已使用的神谕") || name.equalsIgnoreCase("Written Oracle");
    }

    private static String excerptTitle(String prose){
        var words=java.util.regex.Pattern.compile("[^，。！？、：\\s]+").matcher(prose.strip());
        if(words.find() && !placeholder(words.group()))return bookTitle(words.group());
        return "无题神谕";
    }

    public static Component legacyTitle(ItemStack item,Component current){
        if(!item.is(WRITTEN) || item.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)
                || current!=null && !placeholder(current.getString()))return current;
        String text=item.getOrDefault(STORY,item.getOrDefault(TEXT,""));
        if(text.isBlank()){
            var book=item.get(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT);
            if(book!=null)for(var page:book.pages()){
                text=page.raw().getString();
                if(!text.isBlank())break;
            }
        }
        return text.isBlank()?current:Component.literal(excerptTitle(text));
    }
    private static String bookTitle(String name){
        if(name.isBlank())return "神谕";
        int limit=Math.min(32,name.length());
        if(Character.isHighSurrogate(name.charAt(limit-1)))limit--;
        return name.substring(0,limit);
    }
    static void preparePages(ItemStack item){
        var content=net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT;
        if(!item.has(content)){
            var pages=new java.util.ArrayList<net.minecraft.server.network.Filterable<Component>>();
            String text=item.getOrDefault(TEXT,"铭文缺失");
            for(String line:text.split("\n")){
                for(int start=0;start<line.length();){
                    int end=line.offsetByCodePoints(start,Math.min(65,line.codePointCount(start,line.length())));
                    pages.add(net.minecraft.server.network.Filterable.passThrough(Component.literal(line.substring(start,end))));
                    start=end;
                }
            }
            item.set(content,new net.minecraft.world.item.component.WrittenBookContent(
                net.minecraft.server.network.Filterable.passThrough(item.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME) ? bookTitle(item.getHoverName().getString()) : "神谕"),"神谕",0,pages,true));
        }
    }
    static void prepareStoryPages(ItemStack item){
        var type=net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT;
        String story=item.get(STORY);
        if(story!=null){
            item.set(TEXT,story);
            item.remove(type);
            preparePages(item);
            return;
        }
        preparePages(item);
        var book=item.get(type);
        var pages=new java.util.ArrayList<net.minecraft.server.network.Filterable<Component>>();
        int skip=0;
        for(var page:book.pages()){
            String line=page.raw().getString();
            if(skip>0){skip--;continue;}
            // Old books split each source line into 65-code-point pages.
            if(line.startsWith("从勘察起点（X ") || line.startsWith("从锚点 (")){
                if(line.codePointCount(0,line.length())==65 && !line.endsWith("。"))skip=1;
                continue;
            }
            if(line.contains(" · 锚点 (") && line.contains(" · 第")){
                skip=0;
                continue;
            }
            if(line.endsWith("神谕记述的往事：") || line.matches("(你正身处(森林|山地|丛林|针叶林)。|你在(一片海域|河流一带)。|你所在的这片区域已经过勘察。|附近[^。]*(步行抵达|已探到)[^。]*。|这一站在「[^」]+」一带。)+"))continue;
            pages.add(page);
        }
        item.set(type,book.withReplacedPages(pages));
    }
    private static InteractionResult interactWithHeldItems(Player player){
        if (!player.getMainHandItem().is(WRITTEN) || !player.getOffhandItem().is(WRITTEN))
            return PersonalInscription.interact(player);
        if (!player.isSpectator() && player instanceof ServerPlayer owner && game!=null)
            game.merges.start(owner);
        return InteractionResult.SUCCESS;
    }
    static java.util.List<String> sources(ItemStack stack){
        if(stack.has(REVISION) && stack.has(FRAGMENTS))return stack.get(FRAGMENTS);
        if(stack.has(STORY))return java.util.List.of(stack.get(STORY));
        var copy=stack.copy();
        prepareStoryPages(copy);
        var pages=copy.get(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT).pages();
        var text=new StringBuilder();
        for(var page:pages){
            String line=page.raw().getString();
            text.append(line);
            if(line.codePointCount(0,line.length())<65)text.append('\n');
        }
        return text.isEmpty()?java.util.List.of():java.util.List.of(text.toString().strip());
    }
    @Override public void onInitialize(){
        OracleCopy.register();
        LecternEditor.register();
        PhotoNetwork.register();
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AFTER_DEATH.register((entity,source)->{
            if(entity instanceof ServerPlayer player && game!=null && game.data.raw==null){game.history.witnessedDeath(player);game.history.observe(player,"DEATH");}
        });
        Photographs.commands();
        net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.AFTER.register((level,player,pos,state,entity)->{
            if(player instanceof ServerPlayer sp)GeographicEvents.activity(sp,pos,"挖掘",1);
        });
        net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.register((p,l,h)->interactWithHeldItems(p));
        net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.register((p,l,h,hit)->interactWithHeldItems(p));
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((p,l,h,e,hit)->interactWithHeldItems(p));
        net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.register((player,level,hand,entity,hit)->{
            if(!(entity instanceof net.minecraft.world.entity.npc.villager.AbstractVillager villager) || !(player.getItemInHand(hand).is(WRITTEN) || player.getItemInHand(hand).is(BLANK)))
                return InteractionResult.PASS;
            if(player instanceof ServerPlayer sp && game!=null)game.chronicle.talk(sp,villager,sp.getItemInHand(hand));
            return InteractionResult.SUCCESS;
        });
        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)->
            dispatcher.register(net.minecraft.commands.Commands.literal("oracle_inscribe")
                .then(net.minecraft.commands.Commands.literal("ask")
                    .executes(ctx->{game.submit(ctx.getSource().getPlayerOrException(),"");return 1;})
                    .then(net.minecraft.commands.Commands.argument("question",com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                        .executes(ctx->{game.submit(ctx.getSource().getPlayerOrException(),
                            com.mojang.brigadier.arguments.StringArgumentType.getString(ctx,"question"));return 1;})))
                .then(net.minecraft.commands.Commands.literal("explore")
                    .executes(ctx->{game.submit(ctx.getSource().getPlayerOrException(),null);return 1;}))
                .then(net.minecraft.commands.Commands.literal("chronicle")
                    .executes(ctx->{game.submit(ctx.getSource().getPlayerOrException(),null);return 1;}))));
        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)->
            dispatcher.register(net.minecraft.commands.Commands.literal("vchat").executes(ctx->{if(game!=null)game.chronicle.ask(ctx.getSource().getPlayerOrException(),"");return 1;}).then(
                net.minecraft.commands.Commands.argument("question",com.mojang.brigadier.arguments.StringArgumentType.greedyString())
                    .executes(ctx->{
                        var player=ctx.getSource().getPlayerOrException();
                        if(game!=null)game.chronicle.ask(player,com.mojang.brigadier.arguments.StringArgumentType.getString(ctx,"question"));
                        return 1;
                    }))));
        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)->
            dispatcher.register(net.minecraft.commands.Commands.literal("vchatleave").executes(ctx->{
                if(game!=null)game.chronicle.chats.remove(ctx.getSource().getPlayerOrException().getUUID());
                return 1;
            })));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler,server)->{
            if(game!=null){game.chronicle.chats.remove(handler.player.getUUID());game.chronicle.lastVisit.remove(handler.player.getUUID());game.chronicle.lastChunk.remove(handler.player.getUUID());}
        });
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, id("oracle"), FabricItemGroup.builder()
            .title(Component.translatable("itemGroup.ai_oracle.oracle"))
            .icon(BLANK::getDefaultInstance)
            .displayItems((parameters, entries) -> {
                entries.accept(BLANK);
                entries.accept(MANA_SHARD);
                OracleDecomposition.samples(entries::accept);
            }).build());
        ServerLifecycleEvents.SERVER_STARTED.register(server->game=new OracleGame(server));
        ServerTickEvents.END_SERVER_TICK.register(server->{if(game!=null)game.tick();});
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{if(game!=null)game.close();game=null;});
    }
}



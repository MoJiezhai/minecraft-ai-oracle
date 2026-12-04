package dev.oracle;

import com.google.gson.*;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.npc.villager.*;
import net.minecraft.world.item.*;
import net.minecraft.world.item.trading.*;
import net.minecraft.world.inventory.MerchantMenu;

/** All mutations run on the server thread. Gift receipts share a player save with the items. */
public final class Goodwill {
    static class Relation {
        double rapport,rate;
        long lastConversation,lastMeaningful,lastReward=-1,expires;
        int uses,revision;
        UUID exchange;
        List<String> topics=new ArrayList<>(),questions=new ArrayList<>();
    }
    record Gift(UUID event,String item,int count,String giver){}
    record Candidate(Item item,String theme){}
    final OracleGame game;
    final Properties config=new Properties();
    final Map<UUID,Villager> shopping=new HashMap<>();
    // Only session quotes are copied. Inventory consumption and villager XP use the original offer.
    final Map<MerchantOffer,MerchantOffer> originals=new WeakHashMap<>();
    Goodwill(OracleGame game){
        this.game=game;
        Path file=FabricLoader.getInstance().getConfigDir().resolve("ai_oracle.properties");
        if(Files.isRegularFile(file))try(var r=Files.newBufferedReader(file)){config.load(r);}
        catch(java.io.IOException failure){throw new java.io.UncheckedIOException(failure);}
    }
    double number(String key,double fallback,double low,double high){
        try{
            double n=Double.parseDouble(config.getProperty("goodwill."+key,Double.toString(fallback)));
            return Double.isFinite(n)?Math.clamp(n,low,high):fallback;
        }catch(NumberFormatException invalid){return fallback;}
    }
    boolean enabled(){return Boolean.parseBoolean(config.getProperty("goodwill.enabled","true"));}
    Relation existing(AbstractVillager v,ServerPlayer p){
        var life=game.history.state.villagers.get(v.getUUID());
        return life==null?null:life.relationships.get(p.getUUID());
    }
    void context(AbstractVillager v,ServerPlayer p,Map<String,Object> context){
        var r=existing(v,p);
        if(enabled() && r!=null){context.put("rapport",r.rapport);context.put("sharedTopics",List.copyOf(r.topics));}
    }
    record Evaluation(boolean meaningful,boolean positive,double quality,double delta,String topic){
        static Evaluation parse(JsonElement el){
            try{
                var o=el.getAsJsonObject();
                for(String k:List.of("meaningful","positive"))if(!o.getAsJsonPrimitive(k).isBoolean())return null;
                for(String k:List.of("quality","delta"))if(!o.getAsJsonPrimitive(k).isNumber())return null;
                double q=o.get("quality").getAsDouble(),d=o.get("delta").getAsDouble();
                if(!Double.isFinite(q)||q<0||q>1||!Double.isFinite(d))return null;
                String topic=o.has("topic") && o.get("topic").isJsonPrimitive()?o.get("topic").getAsString().strip():"";
                return new Evaluation(o.get("meaningful").getAsBoolean(),o.get("positive").getAsBoolean(),q,d,topic.length()<=100?topic:"");
            }catch(RuntimeException invalid){return null;}
        }
    }
    static void remember(List<String> values,String value,int max){
        values.remove(value);values.add(value);
        if(values.size()>max)values.removeFirst();
    }
    static Set<String> pairs(String s){
        Set<String> pairs=new HashSet<>();
        for(int i=1;i<s.length();i++)pairs.add(s.substring(i-1,i+1));
        return pairs;
    }
    static boolean repeated(String a,String b){
        if(a.equals(b))return true;
        var left=pairs(a);var right=pairs(b);
        int total=left.size()+right.size();
        left.retainAll(right);
        return total>0 && 2.0*left.size()/total>=0.82;
    }
    String complete(AbstractVillager trader,ServerPlayer p,UUID event,String question,JsonElement raw){
        if(!enabled() || game.data.raw!=null || !(trader instanceof Villager v))return "";
        var e=Evaluation.parse(raw);
        if(e==null)return "";
        var life=game.history.state.villagers.computeIfAbsent(v.getUUID(),id->new LivingHistory.Life());
        var r=life.relationships.computeIfAbsent(p.getUUID(),id->new Relation());
        if(event.equals(r.exchange))return "";
        r.exchange=event;r.revision++;
        long now=game.data.world.runningTicks;
        r.lastConversation=now;
        game.data.setDirty();
        String normalized=java.text.Normalizer.normalize(question,java.text.Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).replaceAll("[\\p{P}\\p{Z}\\s]+","");
        if(!e.meaningful || normalized.isBlank() || normalized.equals("随便聊聊吧") || r.questions.stream().anyMatch(q->repeated(q,normalized)))return "";
        remember(r.questions,normalized,32);
        r.lastMeaningful=now;
        double limit=number("maxDelta",1,0,10);
        r.rapport=Math.clamp(r.rapport+Math.clamp(e.delta,-limit,e.positive?limit:0),-100,100);
        if(!e.positive || e.quality<0.5 || e.delta<=0)return "";
        if(!e.topic.isBlank())remember(r.topics,e.topic,24);
        if(r.lastReward>=0 && now-r.lastReward<number("cooldownDays",3,0,365)*24000)return "";
        double chance=Math.min(number("maxChance",0.05,0,1),number("baseChance",0.03,0,1)+Math.max(0,r.rapport)/100*number("rapportBonus",0.02,0,1));
        if(p.getRandom().nextDouble()>=chance)return "";
        var pool=pool(v,life.background);
        double giftWeight=pool.isEmpty() || game.data.world.pendingGifts.containsKey(p.getUUID())?0:number("giftWeight",1,0,100);
        double min=number("minRate",0.05,0,1),max=number("maxRate",0.15,min,1);
        double rate=min+p.getRandom().nextDouble()*(max-min);
        double discountWeight=!active(r) && v.getOffers().stream().anyMatch(o->!o.isOutOfStock() && saving(o,rate)>0)?number("discountWeight",1,0,100):0;
        if(giftWeight+discountWeight==0)return "";
        r.lastReward=now;
        if(p.getRandom().nextDouble()*(giftWeight+discountWeight)>=giftWeight){
            r.rate=rate;r.uses=(int)number("maxUses",5,1,100);
            r.expires=now+(long)(number("durationDays",3,0.01,365)*24000);
            flush();
            return " 下次来买东西，我给你留个熟客价。";
        }
        var gift=pool.get(p.getRandom().nextInt(pool.size()));
        String item=BuiltInRegistries.ITEM.getKey(gift.item).toString();
        int maxCount=(int)number("maxGiftCount",3,1,16);
        var pending=new Gift(event,item,1+p.getRandom().nextInt(maxCount),v.getName().getString());
        game.data.world.pendingGifts.put(p.getUUID(),pending);
        flush();
        return deliver(p,pending)?" 这点"+new ItemStack(gift.item).getHoverName().getString()+"你收着吧。":" 我给你留了点东西，等你背包有地方再拿。";
    }
    List<Candidate> pool(Villager v,LivingHistory.Background background){
        String profession=v.getVillagerData().profession().unwrapKey().map(k->k.identifier().getPath()).orElse("");
        String defaults=switch(profession){
            case "farmer"->"wheat:麦,carrot:菜,potato:菜,bread:面包,wheat_seeds:种";
            case "librarian","cartographer"->"paper:纸,book:书,ink_sac:墨,feather:笔";
            case "fisherman"->"cod:河,salmon:鱼,string:网";
            case "toolsmith","weaponsmith","armorer"->"iron_nugget:铁,coal:炉,copper_ingot:矿";
            case "cleric"->"redstone:红石,lapis_lazuli:染,glowstone_dust:光";
            case "shepherd"->"white_wool:羊,string:织";
            case "fletcher"->"flint:箭,feather:羽";
            case "butcher"->"cooked_porkchop:肉";
            case "leatherworker"->"leather:皮";
            case "mason"->"brick:砖,clay_ball:泥";
            default->"";
        };
        var result=new ArrayList<Candidate>();
        String interests=background==null?"":background.toString();
        for(String pair:defaults.split(",")){
            var fields=pair.split(":");
            if(fields.length!=2 || !Boolean.parseBoolean(config.getProperty("goodwill.item."+fields[0],"true")))continue;
            var item=BuiltInRegistries.ITEM.getOptional(Identifier.withDefaultNamespace(fields[0]));
            if(item.isEmpty())continue;
            var c=new Candidate(item.get(),fields[1]);result.add(c);
            if(interests.contains(c.theme))result.add(c);
        }
        return result;
    }
    void flush(){game.data.setDirty();game.server.overworld().getDataStorage().saveAndJoin();}
    boolean deliver(ServerPlayer p,Gift gift){
        String receipt="oracle_gift_"+gift.event;
        if(!p.getTags().contains(receipt)){
            var item=BuiltInRegistries.ITEM.getOptional(Identifier.parse(gift.item));
            if(item.isEmpty())return false;
            var stack=new ItemStack(item.get(),gift.count);
            int room=0;
            for(int i=0;i<36;i++){
                var slot=p.getInventory().getItem(i);
                if(slot.isEmpty())room+=stack.getMaxStackSize();
                else if(ItemStack.isSameItemSameComponents(slot,stack))room+=slot.getMaxStackSize()-slot.getCount();
            }
            if(room<gift.count || !p.addTag(receipt))return false;
            p.getInventory().add(stack);
            ((dev.oracle.mixin.PlayerSaveAccess)game.server.getPlayerList()).oracle$savePlayer(p);
        }
        game.data.world.pendingGifts.remove(p.getUUID());
        flush();p.removeTag(receipt);
        ((dev.oracle.mixin.PlayerSaveAccess)game.server.getPlayerList()).oracle$savePlayer(p);
        return true;
    }
    boolean active(Relation r){return enabled() && r!=null && r.uses>0 && game.data.world.runningTicks<r.expires;}
    static int saving(MerchantOffer o,double rate){
        int price=o.getCostA().getCount();
        return Math.min(price-1,(int)Math.round(price*rate));
    }
    public static MerchantOffers quotes(Merchant merchant){
        var base=merchant.getOffers();
        var game=OracleMod.game;
        if(game==null || game.data.raw!=null || !(merchant instanceof Villager v) || !(v.getTradingPlayer() instanceof ServerPlayer p))return base;
        var service=game.goodwill;
        var r=service.existing(v,p);
        if(!service.active(r))return base;
        service.shopping.put(p.getUUID(),v);
        var quotes=new MerchantOffers();
        for(var original:base){
            int cut=saving(original,r.rate);
            if(cut<=0){quotes.add(original);continue;}
            var copy=original.copy();
            copy.addToSpecialPriceDiff(-cut);
            if(copy.getCostA().getCount()>=original.getCostA().getCount()){quotes.add(original);continue;}
            service.originals.put(copy,original);quotes.add(copy);
        }
        return quotes;
    }
    public static void traded(Merchant merchant,MerchantOffer quote){
        var game=OracleMod.game;
        var original=game==null?null:game.goodwill.originals.remove(quote);
        merchant.notifyTrade(original==null?quote:original);
        if(original==null || !(merchant instanceof Villager v) || !(v.getTradingPlayer() instanceof ServerPlayer p))return;
        var service=game.goodwill;
        var r=service.existing(v,p);
        if(r!=null && r.uses>0){r.uses--;game.data.setDirty();}
        refresh(v,p);
    }
    static void refresh(Villager v,ServerPlayer p){
        if(p.containerMenu instanceof MerchantMenu menu){
            p.sendMerchantOffers(menu.containerId,quotes(v),v.getVillagerData().level(),v.getVillagerXp(),v.showProgressBar(),v.canRestock());
            menu.slotsChanged(null);
        }
    }
    void tick(){
        for(var entry:List.copyOf(shopping.entrySet())){
            var v=entry.getValue();
            var p=game.server.getPlayerList().getPlayer(entry.getKey());
            if(p==null || v.getTradingPlayer()!=p || !v.isAlive()){shopping.remove(entry.getKey());continue;}
            if(!active(existing(v,p))){shopping.remove(entry.getKey());refresh(v,p);}
        }
        if(game.data.world.runningTicks%40!=0 || game.data.world.pendingGifts.isEmpty())return;
        for(var p:game.server.getPlayerList().getPlayers()){
            var gift=game.data.world.pendingGifts.get(p.getUUID());
            if(gift!=null && deliver(p,gift))game.say(p,gift.giver+"留给你的礼物已放进背包。");
        }
    }
}

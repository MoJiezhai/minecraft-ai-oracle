package dev.oracle;

import java.util.*;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.action.*;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.dialog.body.*;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import net.minecraft.world.item.ItemStack;

final class Chronicle {
    final OracleGame game;
    final Archive.World world;
    final Map<UUID,String> lastChunk=new HashMap<>();
    Chronicle(OracleGame game){this.game=game;world=game.data.world;}

    final Map<UUID,String> lastVisit=new HashMap<>();
    void track(ServerPlayer player){
        var id=Landscape.at(world,player.level().dimension().identifier().toString(),player.getBlockX(),player.getBlockZ());
        var previous=lastVisit.put(player.getUUID(),id);
        if(id==null)return;
        var discovered=progress(player).exploredPlaces;
        if(world.placeNames.containsKey(id) && !discovered.contains(id)){
            boolean known=discovered.stream().anyMatch(old->id.equals(Landscape.root(world,old)));
            discovered.add(id);
            game.data.setDirty();
            if(!known){OracleMod.dropExperience(player, 6);game.history.observe(player,"FIRST_VISIT");}
        }
        if(!id.equals(previous)){
            GeographicEvents.activity(player,player.blockPosition(),"到访",1);
            String name=world.placeNames.get(id);
            if(name!=null && !name.isBlank()){
                player.connection.send(new ClientboundSetTitlesAnimationPacket(10,40,15));
                player.connection.send(new ClientboundSetSubtitleTextPacket(Component.empty()));
                player.connection.send(new ClientboundSetTitleTextPacket(Component.literal(name)));
            }
        }
        GeographicEvents.activity(player,player.blockPosition(),"停留刻",10);
        var row=world.activities.get(player.getStringUUID()).get(id);
        long now=game.server.overworld().getGameTime();
        row.putIfAbsent("首次到访刻",now);row.put("最近到访刻",now);
    }
    void observe(ServerPlayer p){
        int cx=p.getBlockX()>>4,cz=p.getBlockZ()>>4;
        String current=Landscape.cell(p.level().dimension().identifier().toString(),cx,cz);
        if(current.equals(lastChunk.put(p.getUUID(),current)) && game.server.getTickCount()%200!=0)return;
        for(int x=cx-2;x<=cx+2;x++)for(int z=cz-2;z<=cz+2;z++)
            Landscape.sample(game.data,p.level(),x,z);
        String dim=p.level().dimension().identifier().toString();
        for(int ring=0;ring<=2;ring++)for(int dx=-ring;dx<=ring;dx++)for(int dz=-ring;dz<=ring;dz++){
            if(Math.max(Math.abs(dx),Math.abs(dz))!=ring)continue;
            for(String id:Landscape.members(world,Landscape.cell(dim,cx+dx,cz+dz))){
                if(ring==0 || world.geography.get(id).count>=3){name(id,p);name(Landscape.group(world,id),p);}
            }
        }
    }
    final Set<String> naming=new HashSet<>();
    final Map<String,Integer> retry=new HashMap<>();
    void name(String id,ServerPlayer player){
        if(id==null || world.placeNames.containsKey(id) || naming.size()>=2 || naming.contains(id)
                || game.server.getTickCount()<retry.getOrDefault(id,0))return;
        var place=world.geography.get(id);
        try{
            Map<String,Object> facts=new LinkedHashMap<>();
            facts.put("类型",place.kind);facts.put("群系",place.biome);
            if(place.minY<=place.maxY)facts.put("已测海拔范围",List.of(place.minY,place.maxY));
            facts.put("附近环境",Landscape.describe(world,place.dimension,player.getBlockX(),player.getBlockZ()));
            var request=game.generator.placeName(facts);
            naming.add(id);
            request.whenComplete((name,error)->game.server.execute(()->{
                naming.remove(id);
                if(game.closed)return;
                if(error!=null || world.placeNames.containsValue(name)){retry.put(id,game.server.getTickCount()+1200);return;}
                world.placeNames.put(id,name);retry.remove(id);game.data.setDirty();
            }));
        }catch(Exception invalid){retry.put(id,game.server.getTickCount()+1200);}
    }
    String place(Archive.Region r,Archive.Target t){
        if(world.storyPlace!=null){
            String story=Landscape.root(world,world.storyPlace);
            if(Landscape.members(world,Landscape.cell(r.dimension,t.x()>>4,t.z()>>4)).contains(story))return story;
        }
        return Landscape.at(world,r.dimension,t.x(),t.z());
    }
    Map<String,String> places(Archive.Region r){
        Map<String,String> result=new HashMap<>();
        for(var t:r.targets){
            String id=place(r,t);
            if(world.placeNames.containsKey(id))result.put(t.id(),world.placeNames.get(id));
        }
        return result;
    }
    Archive.Discovery progress(ServerPlayer p){
        return world.discoveries.computeIfAbsent(p.getStringUUID(),k->new Archive.Discovery());
    }
    String title(){return world.placeNames.get(Landscape.root(world,world.storyPlace));}
    java.util.concurrent.CompletableFuture<Archive.Plot> pending;
    final Set<String> waiting=new HashSet<>();
    void start(String key,String id,Archive.Region region){
        waiting.add(key);
        if(pending==null){
            try{
                var facts=region.targets.stream().filter(t->id.equals(place(region,t))).toList();
                pending=game.generator.plot(world.placeNames.get(id),world.geography.get(id).kind,facts);
                pending.whenComplete((plot,error)->game.server.execute(()->{
                    pending=null;
                    if(game.closed)return;
                    if(error!=null){for(String regionKey:waiting)game.status.put(regionKey,Generator.failureMessage(error));waiting.clear();return;}
                    waiting.clear();
                    world.plot=plot;
                    world.storyPlace=id;
                    game.data.setDirty();
                }));
            }catch(Exception invalid){game.status.put(key,"请检查服务端 AI 接口配置。");waiting.remove(key);}
        }
    }
    boolean issue(ServerPlayer p,String key,Archive.Region r){
        var known=world.discoveries.get(p.getStringUUID());
        if(known!=null && known.finished)return false;
        if(known!=null && known.pendingTarget!=null){
            var source=world.regions.get(known.pendingRegion);
            var t=source.target(known.pendingTarget);
            p.displayClientMessage(Component.literal(OracleGame.route(source,t)),true);
            return true;
        }
        for(var t:r.targets){
            String id=place(r,t);
            if(!world.placeNames.containsKey(id) || world.storyPlace!=null && !Landscape.root(world,world.storyPlace).equals(id))continue;
            if(world.storyPlace==null){
                long count=r.targets.stream().filter(other->id.equals(place(r,other))).count();
                if(count<2)continue;
                boolean allowed=world.history.storyCandidates.computeIfAbsent(id,ignored->{
                    double strength=game.concentration(key)/100.0;
                    game.data.setDirty();
                    return p.getRandom().nextDouble()<0.02+0.78*strength*strength;
                });
                if(!allowed)continue;
                start(key,id,r);
                return true;
            }
            var d=progress(p);
            if(d.evidence.contains(key+"/"+t.id()))continue;
            String intro=d.evidence.isEmpty()?world.plot.opening():world.plot.continuation();
            String text=game.overview(p,r,t)+"\n"+intro+"\n"+OracleGame.route(r,t);
            ItemStack item=new ItemStack(OracleMod.WRITTEN);
            OracleMod.nameBook(item,world.plot.title(),world.plot.opening());
            item.set(OracleMod.TEXT,text);
            item.set(OracleMod.STORY,intro);
            game.deliver(p,item);
            d.pendingRegion=key;d.pendingTarget=t.id();game.data.setDirty();

            return true;
        }
        return false;
    }
    void arrive(ServerPlayer p){
        var d=world.discoveries.get(p.getStringUUID());
        if(d==null || d.pendingTarget==null)return;
        var r=world.regions.get(d.pendingRegion);
        if(!p.level().dimension().identifier().toString().equals(r.dimension)||!game.guideToTarget(p,r.target(d.pendingTarget)))return;
        if(d.evidence.add(d.pendingRegion+"/"+d.pendingTarget)){
            game.rollTargetShard(p,r.target(d.pendingTarget));
            OracleMod.dropExperience(p, 10);
        }
        d.pendingRegion=null;d.pendingTarget=null;
        d.finished=d.evidence.size()>=2 || d.told;
        game.say(p,d.finished?world.plot.ending():world.plot.discovery()+" 再寻一处见证，或带神谕拜访当地村民。");
        game.data.setDirty();
    }
    private static final String[] NAME_START = {"阿","青","禾","松","云","石","江","白","林","柳","秋","蒲","苏","陆","叶","孟"};
    private static final String[] NAME_END = {"芦","舟","生","枝","渡","满","川","苇","棠","竹","泉","溪","帆","谷","枫","岚"};

    Archive.Witness witness(AbstractVillager speaker){
        String id=speaker.getStringUUID();
        var known=world.witnesses.get(id);
        String name=speaker.hasCustomName() ? speaker.getName().getString() : known!=null ? known.name()
            : NAME_START[speaker.getRandom().nextInt(NAME_START.length)] + NAME_END[speaker.getRandom().nextInt(NAME_END.length)];
        String place=known==null ? null : known.place();
        if(place==null || speaker instanceof WanderingTrader)
            place=Landscape.at(world,speaker.level().dimension().identifier().toString(),speaker.getBlockX(),speaker.getBlockZ());
        String occupation=speaker instanceof Villager villager
            ? villager.getVillagerData().profession().unwrapKey().map(k->k.identifier().getPath()).orElse("none")
            : "wandering_trader";
        var witness=new Archive.Witness(name,place,occupation);
        if(!speaker.hasCustomName())speaker.setCustomName(Component.literal(name));
        if(!witness.equals(known)){
            world.witnesses.put(id,witness);
            game.data.setDirty();
        }
        return witness;
    }

    static final class Chat {
        final UUID villager;
        final Archive.Witness witness;
        final List<String> history=new ArrayList<>();
        boolean waiting;
        final String oracleText;
        Chat(AbstractVillager v,Archive.Witness w,String oracleText){
            villager=v.getUUID();witness=w;this.oracleText=oracleText;
        }
    }
    final Map<UUID,Chat> chats=new HashMap<>();

    private static final AttributeModifier CHAT_PAUSE = new AttributeModifier(
        OracleMod.id("conversation_pause"), -1.0, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    private final Set<AbstractVillager> pausedSpeakers = new HashSet<>();

    private void pauseSpeaker(AbstractVillager speaker){
        if(pausedSpeakers.add(speaker)){
            var speed=speaker.getAttribute(Attributes.MOVEMENT_SPEED);
            if(speed!=null)speed.addOrUpdateTransientModifier(CHAT_PAUSE);
            speaker.getNavigation().stop();
        }
    }

    void updateSpeakers(){
        if(chats.isEmpty() && pausedSpeakers.isEmpty())return;
        Set<AbstractVillager> active=new HashSet<>();
        chats.entrySet().removeIf(entry->{
            var player=game.server.getPlayerList().getPlayer(entry.getKey());
            if(player==null || !player.isAlive() ||
                !(player.level().getEntity(entry.getValue().villager) instanceof AbstractVillager speaker) ||
                !speaker.isAlive() || speaker.distanceToSqr(player)>64)return true;
            active.add(speaker);
            return false;
        });
        pausedSpeakers.removeIf(speaker->{
            if(active.contains(speaker))return false;
            var speed=speaker.getAttribute(Attributes.MOVEMENT_SPEED);
            if(speed!=null)speed.removeModifier(CHAT_PAUSE.id());
            return true;
        });
    }

    static ActionButton button(String label,String command){
        if(!command.contains("$("))return new ActionButton(new CommonButtonData(Component.literal(label),100),Optional.of(new StaticAction(new net.minecraft.network.chat.ClickEvent.RunCommand(command))));
        var template=ParsedTemplate.CODEC.parse(com.mojang.serialization.JsonOps.INSTANCE,
            new com.google.gson.JsonPrimitive(command)).getOrThrow();
        return new ActionButton(new CommonButtonData(Component.literal(label),100),Optional.of(new CommandTemplate(template)));
    }

    void show(ServerPlayer p,Chat chat,String status,String draft){
        List<DialogBody> body=new ArrayList<>();
        for(String line:chat.history)body.add(new PlainMessage(Component.literal(line),310));
        if(!status.isEmpty())body.add(new PlainMessage(Component.literal(status),310));
        var input=new Input("question",new TextInput(300,Component.literal("你想说什么？"),true,draft,200,Optional.empty()));
        var data=new CommonDialogData(Component.literal("与"+chat.witness.name()+"交谈"),Optional.empty(),true,false,
            DialogAction.CLOSE,body,chat.waiting?List.of():List.of(input));
        var leave=button("结束交谈","/vchatleave");
        var actions=chat.waiting?List.of(leave):List.of(button("发送","/vchat $(question)"),button("闲聊","/vchat 随便聊聊吧。"),leave);
        var dialog=new MultiActionDialog(data,actions,Optional.of(leave),2);
        p.connection.send(new net.minecraft.network.protocol.common.ClientboundShowDialogPacket(Holder.direct(dialog)));
    }

    void talk(ServerPlayer p,AbstractVillager v,ItemStack oracle){
        if(game.data.raw!=null)return;
        Chat chat=chats.get(p.getUUID());
        String text="";
        if(oracle.is(OracleMod.WRITTEN)){
            ItemStack copy=oracle.copy();
            OracleMod.preparePages(copy);
            var pages=copy.get(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT).pages();
            var bookText=new StringBuilder();
            for(var page:pages){
                String line=page.raw().getString();
                bookText.append(line);
                if(line.codePointCount(0,line.length())<65)bookText.append('\n');
            }
            text=bookText.toString().strip();
        }
        if(chat==null || !chat.villager.equals(v.getUUID()) || !chat.oracleText.equals(text)){
            var identity=witness(v);
            game.history.meet(v,identity);
            chat=new Chat(v,identity,text);
            chats.put(p.getUUID(),chat);
        }
        pauseSpeaker(v);
        show(p,chat,chat.waiting?chat.witness.name()+"正在想怎么回答……":"","");
    }

    void ask(ServerPlayer p,String question){
        Chat chat=chats.get(p.getUUID());
        if(chat==null)return;
        if(!(p.level().getEntity(chat.villager) instanceof AbstractVillager v) || !v.isAlive() || v.distanceToSqr(p)>64){
            chats.remove(p.getUUID());
            game.say(p,chat.witness.name()+"已经走远了。");return;
        }
        if(chat.waiting)return;
        if(question.isBlank() || question.length()>200){show(p,chat,"请输入 1 至 200 个字符。","");return;}
        var w=chat.witness;
        var context=new LinkedHashMap<String,Object>();
        context.put("geography",Landscape.describe(world,p.level().dimension().identifier().toString(),v.getBlockX(),v.getBlockZ()));
        context.put("name",w.name());context.put("role",v instanceof WanderingTrader?"流浪商人":"村民");context.put("occupation",w.occupation());
        String location=v instanceof WanderingTrader ? Landscape.at(world,v.level().dimension().identifier().toString(),v.getBlockX(),v.getBlockZ()) : w.place();
        String place=location==null?null:Landscape.root(world,location);
        if(place!=null)context.put("place",world.placeNames.get(place));
        var d=progress(p);
        var region=world.regions.get(d.pendingRegion);
        if(region!=null && d.pendingTarget!=null)context.put("route",OracleGame.route(region,region.target(d.pendingTarget)));
        boolean local=place!=null && world.storyPlace!=null && place.equals(Landscape.root(world,world.storyPlace));
        if(world.plot!=null && (local || world.storyPlace!=null && world.geography.containsKey(Landscape.root(world,world.storyPlace)) && world.geography.get(Landscape.root(world,world.storyPlace)).dimension.equals(p.level().dimension().identifier().toString()))){
            context.put("worldLegend",world.plot.opening());
        }
        var localRegion=world.regions.get(game.regionKey(p.level(),v.getBlockX(),v.getBlockZ()));
        if(localRegion!=null && !localRegion.batches.isEmpty()){
            var visit=localRegion.players.get(p.getStringUUID());
            int chapter=visit==null?0:Math.min(visit.completed,localRegion.size()-1);
            var segment=localRegion.segment(chapter);
            context.put("regionalLegend",segment.intro());
            if(visit!=null && visit.completed>0)
                context.put("knownDiscovery",localRegion.segment(visit.completed-1).reveal());
        }
        if(localRegion!=null){
            var pursuit=localRegion.pursuits.get(p.getStringUUID());
            if(pursuit!=null){
                boolean current=pursuit.travelling || pursuit.chapter>0;
                int index=current?pursuit.myth:pursuit.myth-1;
                if(index>=0 && index<localRegion.myths.size()){
                    var story=localRegion.myths.get(index).story;
                    int read=pursuit.chapter+(pursuit.travelling?1:0);
                    context.put("regionalLegend",current?story.chapters().get(read-1).text():story.ending());
                    context.remove("knownDiscovery");
                }
            }
        }
        boolean hasEvidence=!d.evidence.isEmpty();
        if(local)context.put("clue",hasEvidence || d.finished?world.plot.ending():world.plot.testimony());
        context.put("conversation",List.copyOf(chat.history));
        if(!chat.oracleText.isEmpty())context.put("presentedOracle",chat.oracleText);
        boolean asksLegend=!chat.oracleText.isEmpty() || question.matches(".*(神谕|神话|传说|线索|见证|英雄|传奇|故事的后续).*");
        if(!asksLegend) for(String key:List.of("worldLegend","regionalLegend","knownDiscovery","clue","route"))context.remove(key);
        game.history.context(v.getUUID(),p.getUUID(),context);
        context.put("divineIntrusion",game.concentration(game.regionKey(p.level(),v.getBlockX(),v.getBlockZ())));
        context.put("question",question);
        try{
            game.goodwill.context(v,p,context);
            UUID exchange=UUID.randomUUID();
            var future=game.generator.dialogue(context);
            chat.waiting=true;
            show(p,chat,"你："+question+"\n"+w.name()+"正在想怎么回答……","");
            future.whenComplete((answer,error)->game.server.execute(()->{
                chat.waiting=false;
                if(game.closed || chats.get(p.getUUID())!=chat || game.server.getPlayerList().getPlayer(p.getUUID())!=p)return;
                if(v.level()!=p.level() || !v.isAlive() || v.distanceToSqr(p)>64){
                    chats.remove(p.getUUID());game.say(p,chat.witness.name()+"已经走远了。");return;
                }
                if(error!=null){show(p,chat,Generator.failureMessage(error),question);return;}
                String goodwill=game.goodwill.complete(v,p,exchange,question,answer.evaluation());
                game.history.remember(v.getUUID(),p.getUUID(),question,answer.newMemories());
                chat.history.add("你："+question);
                chat.history.add(w.name()+"："+answer.reply()+goodwill);
                if(chat.history.size()>12)chat.history.subList(0,2).clear();
                if(context.containsKey("clue") && answer.sharedClue() && !d.finished){
                    d.told=true;
                    if(!d.evidence.isEmpty()){d.finished=true;d.pendingRegion=null;d.pendingTarget=null;}
                    game.data.setDirty();
                }
                show(p,chat,"","");
            }));
        }catch(Exception invalid){chat.waiting=false;show(p,chat,"请检查服务端 AI 接口配置后重试。",question);}
    }
}


package dev.oracle;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

final class OracleGame {
    final MinecraftServer server;
    final Archive data;
    final Chronicle chronicle;
    final Goodwill goodwill;
    final LivingHistory history;
    final Photographs photos;
    final StoryDivision division=new StoryDivision();
    final Generator generator=new Generator();
    final SoulReading souls=new SoulReading(this);
    final Map<String,Survey> jobs=new LinkedHashMap<>();
    final Map<String,ServerLevel> levels=new HashMap<>();
    final Map<String,String> status=new HashMap<>();
    boolean closed;
    OracleGame(MinecraftServer server){
        this.server=server;
        var level=server.overworld();
        data=level.getDataStorage().computeIfAbsent(Archive.TYPE);
        if(data.migrationSource!=null){
            try{
                var directory=java.nio.file.Files.createDirectories(server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).resolve("ai_oracle/backups"));
                var backup=java.nio.file.Files.createTempFile(directory,"before-v020-",".tmp");
                java.nio.file.Files.writeString(backup,data.migrationSource);
                java.nio.file.Files.move(backup,backup.resolveSibling(backup.getFileName()+".json"),java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                data.migrationSource=null;data.setDirty();
            }catch(java.io.IOException failure){data.raw=data.migrationSource;}
        }
        history=new LivingHistory(this);
        goodwill=new Goodwill(this);
        photos=new Photographs(this);
        if(data.raw==null)history.state.imageStatus.replaceAll((key,status)->"PENDING".equals(status)?"TIMEOUT":status);
        chronicle=new Chronicle(this);
        if(data.raw!=null)return;
        if(data.world.initialIntrusion==null){
            data.world.initialIntrusion=history.intrusion();
            data.setDirty();
        }
        BlockPos spawn=level.getLevelData().getRespawnData().pos();
        if(data.world.spawnX==null){
            data.world.spawnX=spawn.getX();data.world.spawnZ=spawn.getZ();data.setDirty();
        }
        region(level,data.world.spawnX,spawn.getY(),data.world.spawnZ);
    }
    String regionKey(ServerLevel l,int x,int z){
        String dim=l.dimension().identifier().toString();
        int ox=l==server.overworld()?data.world.spawnX:0, oz=l==server.overworld()?data.world.spawnZ:0;
        int gx=Math.floorDiv(x-ox+128,256), gz=Math.floorDiv(z-oz+128,256);
        return dim+"/"+gx+"/"+gz;
    }
    String region(ServerLevel l,int x,int y,int z){
        String dim=l.dimension().identifier().toString();
        String key=regionKey(l,x,z);
        int ox=l==server.overworld()?data.world.spawnX:0, oz=l==server.overworld()?data.world.spawnZ:0;
        var r=data.world.regions.computeIfAbsent(key,k->{
            var row=new Archive.Region();row.dimension=dim;row.x=x;row.z=z;data.setDirty();return row;
        });
        if(r.targets.isEmpty() && !jobs.containsKey(key)){
            if(r.x!=x || r.z!=z){
                r.x=x;r.z=z;data.setDirty();
            }
            jobs.put(key,new Survey(r,y,x-Math.floorMod(x-ox+128,256),z-Math.floorMod(z-oz+128,256)));levels.put(key,l);
        }
        return key;
    }
    void use(ServerPlayer p,InteractionHand hand){
        if(flights.containsKey(p.getUUID()))return;
        dialogHands.put(p.getUUID(),hand);
        var input=new net.minecraft.server.dialog.Input("question",new net.minecraft.server.dialog.input.TextInput(
            300,Component.literal("想问什么？"),true,"",200,Optional.empty()));
        var dialogData=new net.minecraft.server.dialog.CommonDialogData(Component.literal("请示神谕"),Optional.empty(),
            true,false,net.minecraft.server.dialog.DialogAction.CLOSE,
            List.of(new net.minecraft.server.dialog.body.PlainMessage(Component.literal("写下问题，或留空了解此地的地理背景。"),300)),List.of(input));
        var dialog=new net.minecraft.server.dialog.MultiActionDialog(dialogData,List.of(
            Chronicle.button("生成神谕","/oracle_inscribe ask $(question)"),
            Chronicle.button("当地背景","/oracle_inscribe ask"),
            Chronicle.button("追寻当地神话","/oracle_inscribe explore")),Optional.empty(),3);
        p.connection.send(new net.minecraft.network.protocol.common.ClientboundShowDialogPacket(net.minecraft.core.Holder.direct(dialog)));
    }
    final Map<UUID,InteractionHand> dialogHands=new HashMap<>();
    final MythPursuit myths=new MythPursuit(this);
    void submit(ServerPlayer p,String question){
        InteractionHand hand=dialogHands.remove(p.getUUID());
        if(hand==null || !p.getItemInHand(hand).is(OracleMod.BLANK))return;
        if(data.raw!=null){say(p,"神谕存档版本未知或记录损坏，已保留原记录。");return;}
        if(flights.containsKey(p.getUUID()))return;
        String key=region(p.level(),p.getBlockX(),p.getBlockY(),p.getBlockZ());
        var r=data.world.regions.get(key);
        Generator.Answer pending=question==null?pendingChapter(p,r):null;
        var stack=p.getItemInHand(hand);
        if(!stack.is(OracleMod.BLANK))return;
        var look=p.getLookAngle();
        var paper=new ItemEntity(p.level(),p.getX(),p.getEyeY()-0.2,p.getZ(),stack.copyWithCount(1));
        paper.setDeltaMovement(look.x*0.22,0.15,look.z*0.22);
        paper.setTarget(p.getUUID());
        paper.setPickUpDelay(40);
        if(!p.level().addFreshEntity(paper))return;
        stack.shrink(1);
        var flight=new Flight(key,paper,server.getTickCount());
        flights.put(p.getUUID(),flight);
        if(pending!=null){
            flight.reissued=true;
            flight.answer=CompletableFuture.completedFuture(pending);
        }else if(question!=null){
            try{
                chronicle.observe(p);
                var context=new LinkedHashMap<String,Object>();
                context.put("divineIntrusion",concentration(key));
                context.put("question",question.strip());
                context.put("biome",p.level().getBiome(p.blockPosition()).unwrapKey().map(k->k.identifier().toString()).orElse(""));
                context.put("dimension",r.dimension);
                context.put("height",p.getBlockY());
                context.put("seaLevel",p.level().getSeaLevel());
                context.put("survey",r.targets);
                context.put("places",chronicle.places(r));
                String geography=Landscape.describe(data.world,r.dimension,p.getBlockX(),p.getBlockZ());
                context.put("geography",geography);
                flight.answer=generator.answer(context).thenApply(answer->new Generator.Answer(answer.title(),question.isBlank()?geography+"\n\n"+answer.text():"问："+question.strip()+"\n\n"+answer.text()));
            }catch(Exception invalid){
                flight.answer=CompletableFuture.failedFuture(invalid);
            }
        }
        if(question==null)status.remove(key);
        p.displayClientMessage(Component.literal(question!=null?"神谕正在显字…":r.targets.isEmpty()?"神谕正在勘察附近地形…":"神谕正在显字…"),true);
    }
    static final class Flight{
        final String key;
        final ItemEntity paper;
        final int launched;
        boolean reissued;
        CompletableFuture<Generator.Answer> answer;
        Flight(String key,ItemEntity paper,int launched){this.key=key;this.paper=paper;this.launched=launched;}
        String key(){return key;}
        ItemEntity paper(){return paper;}
        int launched(){return launched;}
    }
    final Map<UUID,Flight> flights=new HashMap<>();
    private Generator.Answer pendingChapter(ServerPlayer p,Archive.Region current){
        var myth=myths.pendingChapter(p);
        if(myth!=null)return myth;
        var discovery=data.world.discoveries.get(p.getStringUUID());
        if(discovery!=null && discovery.pendingTarget!=null){
            var region=data.world.regions.get(discovery.pendingRegion);
            var plot=data.world.plot;
            String body=discovery.evidence.isEmpty()?plot.opening():plot.continuation();
            return new Generator.Answer(plot.title(),body+"\n"+route(region,region.target(discovery.pendingTarget)));
        }
        var progress=current.players.get(p.getStringUUID());
        if(progress!=null && progress.completed<progress.claimed){
            var segment=current.segment(progress.completed);
            return new Generator.Answer(segment.title(),segment.intro()+"\n"+route(current,current.target(segment.targetId())));
        }
        return null;
    }
    void release(ItemEntity paper){
        paper.setDeltaMovement(0,-0.04,0);
        paper.setDefaultPickUpDelay();
    }
    void deliver(ServerPlayer p,ItemStack item){
        var flight=flights.remove(p.getUUID());
        var paper=flight.paper();
        division.prepare(this,item);
        paper.setItem(item);
        increase(flight.key,3);
        if(!flight.reissued){
            OracleMod.dropExperience(p, 4);
            OracleMod.rollManaShard(p);
        }
        release(paper);
        p.level().sendParticles(ParticleTypes.END_ROD,paper.getX(),paper.getY(),paper.getZ(),14,0.22,0.2,0.22,0.04);
        p.displayClientMessage(Component.literal("神谕已落下，拾起即可阅读。"),true);
    }
    void advance(ServerPlayer p,Flight flight){
        if(flight.answer!=null){
            if(!flight.answer.isDone())return;
            try{
                var answer=flight.answer.join();
                String text=answer.text();
                var written=new ItemStack(OracleMod.WRITTEN);
                OracleMod.nameBook(written,answer.title(),text);
                written.set(OracleMod.TEXT,text);
                written.set(OracleMod.STORY,text);
                deliver(p,written);
            }catch(java.util.concurrent.CompletionException error){
                flights.remove(p.getUUID());release(flight.paper());
                say(p,Generator.failureMessage(error)+" 空白神谕已落下，可拾起重试。");
            }
            return;
        }
        String key=flight.key();
        var r=data.world.regions.get(key);
        if(r.targets.isEmpty())return;
        var progress=r.players.getOrDefault(p.getStringUUID(),new Archive.Progress());
        var pursuit=r.pursuits.get(p.getStringUUID());
        if(progress.claimed>=r.size()){
            boolean betweenStories=pursuit==null || pursuit.chapter==0 && !pursuit.travelling;
            if(betweenStories && chronicle.issue(p,key,r))return;
            myths.issue(p,r,flight);
            return;
        }
        var s=r.segment(progress.claimed);
        var target=r.target(s.targetId());
        String setting=progress.claimed==0?overview(p,r,target):"";
        String text=setting+"当地流传着这样一段传说：\n"+s.intro()+"\n"+route(r,target);
        ItemStack written=new ItemStack(OracleMod.WRITTEN);written.set(OracleMod.TEXT,text);
        OracleMod.nameBook(written,s.title(),s.intro());
        written.set(OracleMod.STORY,s.intro());
        deliver(p,written);progress.claimed++;r.players.put(p.getStringUUID(),progress);data.setDirty();
    }
    final PersonalInscription inscriptions = new PersonalInscription();
    final BookMerge merges = new BookMerge();
    double concentration(String key){
        var world=data.world;
        var record=world.intrusionRegions.get(key);
        double base=record==null?Objects.requireNonNullElse(world.initialIntrusion,25):record.value();
        long since=record==null?0:record.updated();
        return Math.max(0,base-Math.max(0,world.runningTicks-since)/24000.0);
    }
    void increase(String key,double amount){
        if(data.raw!=null)return;
        data.world.intrusionRegions.put(key,new Archive.RegionalLevel(Math.min(100,concentration(key)+amount),data.world.runningTicks));
        data.setDirty();
    }
    void tick(){
        chronicle.updateSpeakers();
        if(data.raw==null){data.world.runningTicks++;data.setDirty();}
        merges.tick(this);
        inscriptions.tick(this);
        if(data.raw==null){souls.tick();goodwill.tick();}
        if(data.raw!=null)return;
        history.tick();
        if(!jobs.isEmpty()){
            String key=jobs.keySet().iterator().next();
            Survey job=jobs.remove(key);
            job.step(levels.get(key),64);
            if(!job.done)jobs.put(key,job);
            else if(job.candidates.size()>=2){
                job.region.targets=List.copyOf(job.candidates);levels.remove(key);status.remove(key);data.setDirty();
            }else{
                status.put(key,job.missing?"部分区块未加载。":"附近仅找到 "+job.candidates.size()+" 个地标，需要 2 个。请向开阔处移动后重试。");
                levels.remove(key);
            }
        }
        for(var entry:List.copyOf(flights.entrySet())){
            Flight f=entry.getValue();
            ItemEntity paper=f.paper();
            ServerPlayer p=server.getPlayerList().getPlayer(entry.getKey());
            if(p==null || !p.isAlive() || !paper.isAlive() || p.level()!=paper.level() ||
                !p.level().isPositionEntityTicking(paper.blockPosition())){
                release(paper);flights.remove(entry.getKey());continue;
            }
            String error=f.answer==null?status.get(f.key()):null;
            if(error!=null){
                release(paper);flights.remove(entry.getKey());say(p,error+" 空白神谕已落下，可拾起重试。");continue;
            }
            int age=server.getTickCount()-f.launched();
            paper.setPickUpDelay(40);
            if(age>6)paper.setDeltaMovement(0,0.04+0.012*Math.sin(age*0.15),0);
            if(age%4==0)p.level().sendParticles(ParticleTypes.ENCHANT,paper.getX(),paper.getY()+0.12,paper.getZ(),4,0.16,0.16,0.16,0.05);
            if(age>=20 && age%5==0)advance(p,f);
        }
        if(server.getTickCount()%10!=0)return;
        for(var player:server.getPlayerList().getPlayers()){
            myths.arrive(player);
            chronicle.observe(player);
            chronicle.track(player);
            chronicle.arrive(player);
        }
        for(var p:server.getPlayerList().getPlayers())for(var r:data.world.regions.values()){
            var progress=r.players.get(p.getUUID().toString());
            if(progress==null)continue;
            boolean same=r.dimension.equals(p.level().dimension().identifier().toString());
            if(progress.leave!=null){
                if(same && near(p,r.target(progress.leave)))continue;
                progress.leave=null;data.setDirty();
            }
            if(!same || progress.completed>=progress.claimed)continue;
            var segment=r.segment(progress.completed);
            if(guideToTarget(p,r.target(segment.targetId()))){
                rollTargetShard(p,r.target(segment.targetId()));
                progress.completed++;OracleMod.dropExperience(p, 10);progress.leave=segment.targetId();data.setDirty();say(p,"此地的传说又揭开一段：\n"+segment.reveal());
            }
        }
    }
    String overview(ServerPlayer player,Archive.Region region,Archive.Target target){
        var biome=player.level().getBiome(player.blockPosition());
        String scene;
        if(biome.is(BiomeTags.IS_FOREST))scene="你正身处森林。";
        else if(biome.is(BiomeTags.IS_JUNGLE))scene="你正身处丛林。";
        else if(biome.is(BiomeTags.IS_TAIGA))scene="你正身处针叶林。";
        else if(biome.is(BiomeTags.IS_OCEAN))scene="你在一片海域。";
        else if(biome.is(BiomeTags.IS_MOUNTAIN))scene="你正身处山地。";
        else if(biome.is(BiomeTags.IS_RIVER))scene="你在河流一带。";
        else scene="";
        String id=chronicle.place(region,target);
        String place=!data.world.placeNames.containsKey(id)?"":"这一站在「"+data.world.placeNames.get(id)+"」一带。";
        return scene+place;
    }
    static String route(Archive.Region region,Archive.Target target){
        return "从勘察起点（X "+region.x+"，Z "+region.z+"）向"+target.direction()+"约"+target.distance()+
            "格。目的地："+switch(target.fact()){
                case "紧邻水面的岸边" -> "水岸";
                case "紧邻树干的林缘" -> "林缘";
                case "山地高处的落脚点" -> "山地高处";
                default -> target.fact();
            }+"（X "+target.x()+"，Y "+target.y()+"，Z "+target.z()+"）。";
    }
    private static final net.minecraft.core.particles.DustParticleOptions BEAM_COLOR =
        new net.minecraft.core.particles.DustParticleOptions(0xFF149D, 2.4f);

    void rollTargetShard(ServerPlayer player,Archive.Target target){
        if(player.getRandom().nextInt(5)!=0)return;
        var level=player.level();
        var shard=new ItemEntity(level,target.x()+0.5,target.y()+0.5,target.z()+0.5,new ItemStack(OracleMod.MANA_SHARD));
        shard.setDefaultPickUpDelay();
        level.addFreshEntity(shard);
    }

    boolean guideToTarget(ServerPlayer player,Archive.Target target){
        if(near(player,target))return true;
        double x=target.x()+0.5,z=target.z()+0.5;
        // Each burst covers a short section of the column with full-bright particles.
        for(int height=1;height<=48;height+=2){
            var particle=height%8==1?ParticleTypes.END_ROD:BEAM_COLOR;
            player.level().sendParticles(player,particle,true,true,
                x,target.y()+height,z,7,0.12,0.65,0.12,0);
        }
        return false;
    }
    boolean near(ServerPlayer p,Archive.Target t){return p.distanceToSqr(t.x()+0.5,t.y()+0.5,t.z()+0.5)<=36;}
    void say(ServerPlayer p,String text){p.sendSystemMessage(Component.literal(text));}
    final Set<String> composing=new HashSet<>();
    void compose(ServerPlayer player,ItemStack book){
        String revision=book.get(OracleMod.REVISION);
        if(revision==null || !composing.add(revision))return;
        try{
            var owner=player.getUUID();
            var material=book.get(OracleMod.FRAGMENTS);
            var content=net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT;
            boolean personal=revision.startsWith("inscribe/");
            var original=book.get(content);
            var request=personal ? generator.inscribeStory(original.author(),material.getLast()) : generator.composeBook(material);
            request.whenComplete((story,error)->server.execute(()->{
                composing.remove(revision);
                if(closed)return;
                var reader=server.getPlayerList().getPlayer(owner);
                if(reader==null)return;
                var inventory=reader.getInventory();
                for(int slot=0;slot<inventory.getContainerSize();slot++){
                    var current=inventory.getItem(slot);
                    if(!revision.equals(current.get(OracleMod.REVISION)))continue;
                    if(error!=null){
                        say(reader,Generator.failureMessage(error)+" 原文已保存，打开合册可重试。");return;
                    }
                    current.set(OracleMod.TEXT,story);
                    current.remove(OracleMod.STORY);
                    current.remove(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT);
                    current.remove(OracleMod.REVISION);
                    current.remove(OracleMod.FRAGMENTS);
                    OracleMod.preparePages(current);
                    if(personal){
                        int boundary=revision.indexOf('|');
                        if(boundary>=0)increase(revision.substring(boundary+1),5);
                        int prefix=Integer.parseInt(revision.split("/")[1]);
                        var pages=new ArrayList<>(original.pages().subList(0,prefix));
                        pages.addAll(current.get(content).pages());
                        current.set(content,original.withReplacedPages(pages));
                    }
                    current.remove(OracleMod.TEXT);
                    division.prepare(this,current);
                    inventory.setChanged();
                    reader.containerMenu.broadcastChanges();
                    reader.displayClientMessage(Component.literal("神谕已编成一篇故事，可以翻阅了。"),true);
                    return;
                }
            }));
        }catch(Exception invalid){
            composing.remove(revision);
            say(player,"无法开始编写，请检查 AI 配置。原文已保存，打开合册可重试。");
        }
    }
    void close(){closed=true;chronicle.chats.clear();chronicle.updateSpeakers();photos.io.shutdown();generator.close();souls.close();flights.values().forEach(f->release(f.paper()));flights.clear();}
}


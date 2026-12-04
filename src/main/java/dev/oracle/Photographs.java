package dev.oracle;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import static net.minecraft.commands.Commands.*;
import static com.mojang.brigadier.arguments.IntegerArgumentType.*;

final class Photographs {
    record Ticket(UUID nonce, long sequence, String dimension, long expires) {}
    final OracleGame game;
    final Map<UUID,Ticket> pending=new HashMap<>();
    final ThreadPoolExecutor io=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(64),
        Thread.ofPlatform().daemon().name("oracle-photo-",0).factory());
    final Path root;
    Photographs(OracleGame game){
        this.game=game;
        root=game.server.getWorldPath(LevelResource.ROOT).resolve("ai_oracle/photos");
    }
    final Map<UUID,java.util.concurrent.atomic.AtomicBoolean> grants=new HashMap<>();
    record Images(List<Path> paths,java.util.concurrent.atomic.AtomicBoolean grant){}
    Images images(UUID id,List<LivingHistory.Observation> observations,int limit){
        if(!game.history.state.upload.contains(id))return null;
        var grant=grants.computeIfAbsent(id,ignored->new java.util.concurrent.atomic.AtomicBoolean(true));
        var paths=observations.stream().limit(limit).map(o->root.resolve(id.toString()).resolve(o.sequence()+".jpg")).toList();
        return new Images(paths,grant);
    }
    void revoke(UUID id){
        game.history.state.upload.remove(id);
        var grant=grants.remove(id);
        if(grant!=null)grant.set(false);
    }
    void request(ServerPlayer player,LivingHistory.Observation observation){
        game.history.state.imageStatus.put(observation.sequence(),"DISABLED");
        if(!game.history.state.capture.contains(player.getUUID()))return;
        var old=pending.remove(player.getUUID());
        if(old!=null)game.history.state.imageStatus.put(old.sequence,"TIMEOUT");
        UUID nonce=UUID.randomUUID();
        game.history.state.imageStatus.put(observation.sequence(),"UNAVAILABLE");
        if(PhotoNetwork.request(player,nonce)){game.history.state.imageStatus.put(observation.sequence(),"PENDING");pending.put(player.getUUID(),new Ticket(nonce,observation.sequence(),
            observation.dimension(),game.server.getTickCount()+200));}
    }
    void receive(ServerPlayer player,PhotoNetwork.Reply reply){
        var id=player.getUUID();
        var ticket=pending.get(id);
        if(ticket==null || !ticket.nonce.equals(reply.nonce()))return;
        pending.remove(id);
        if(!game.history.state.capture.contains(id) || ticket.expires<game.server.getTickCount() ||
            !ticket.dimension.equals(player.level().dimension().identifier().toString()))return;
        game.history.state.imageStatus.put(ticket.sequence,"FAILED");
        try{io.execute(()->save(id,ticket,reply.jpeg()));}catch(RejectedExecutionException full){}
    }
    private void save(UUID id,Ticket ticket,byte[] bytes){
        try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))){
            var readers=ImageIO.getImageReadersByFormatName("JPEG");
            var reader=readers.next();
            try{
                reader.setInput(input);
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(width>960 || height>960 || width<1 || height<1)return;
                var clean=reader.read(0);
                Path dir=Files.createDirectories(root.resolve(id.toString()));
                Path temp=Files.createTempFile(dir,"capture-",".tmp");
                try{
                    ImageIO.write(clean,"jpeg",temp.toFile());
                    Files.move(temp,dir.resolve(ticket.sequence+".jpg"),StandardCopyOption.ATOMIC_MOVE);
                }finally{Files.deleteIfExists(temp);}
                game.server.execute(()->{if(!game.closed && game.history.state.imageStatus.replace(ticket.sequence,"SAVED")!=null)game.data.setDirty();});
                try(var files=Files.list(dir)){
                    var photos=files.filter(p->p.toString().endsWith(".jpg")).sorted(Comparator.comparingLong((Path p)->p.toFile().lastModified()).reversed()).toList();
                    long total=0,cutoff=System.currentTimeMillis()-2592000000L;
                    for(Path photo:photos){
                        total+=Files.size(photo);
                        if(total>268435456L || photo.toFile().lastModified()<cutoff){
                            Files.deleteIfExists(photo);
                            long sequence=Long.parseLong(photo.getFileName().toString().replace(".jpg",""));
                            game.server.execute(()->{if(!game.closed && game.history.state.imageStatus.replace(sequence,"EXPIRED")!=null)game.data.setDirty();});
                        }
                    }
                }
            }finally{reader.dispose();}
        }catch(IOException | RuntimeException invalid){}
    }
    int view(ServerPlayer player,long sequence){
        if(!net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(player,PhotoNetwork.Preview.TYPE))return 0;
        var id=player.getUUID();
        try{io.execute(()->{
            try{
                var dir=root.resolve(id.toString());
                Path path=dir.resolve(sequence+".jpg");
                if(sequence==0)try(var files=Files.list(dir)){
                    path=files.filter(p->p.getFileName().toString().matches("[0-9]+\\.jpg"))
                        .max(Comparator.comparingLong(p->p.toFile().lastModified())).orElseThrow();
                }
                if(Files.size(path)>524288 || path.toFile().lastModified()<System.currentTimeMillis()-2592000000L)throw new IOException();
                var bytes=Files.readAllBytes(path);
                game.server.execute(()->{
                    if(!game.closed && game.server.getPlayerList().getPlayer(id)==player)
                        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,new PhotoNetwork.Preview(bytes));
                });
            }catch(IOException|NoSuchElementException missing){game.server.execute(()->{if(!game.closed)game.say(player,"没有可查看的照片。");});}
        });}catch(RejectedExecutionException full){return 0;}
        return 1;
    }
    static void commands(){
        net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)->{
            var observation=literal("observation");
            for(String action:List.of("on","off","status"))observation.then(literal(action).executes(ctx->{
                var p=ctx.getSource().getPlayerOrException();var game=OracleMod.game;
                if(game==null || game.data.raw!=null)return 0;
                var capture=game.history.state.capture;
                if(action.equals("on"))capture.add(p.getUUID());
                if(action.equals("off")){capture.remove(p.getUUID());game.photos.pending.remove(p.getUUID());}
                game.data.setDirty();
                game.say(p,capture.contains(p.getUUID())?"服务器允许归档照片。客户端须用 /oraclecamera on 授权本次连接。":"摄影已关闭。");
                return 1;
            }));
            var upload=literal("upload");
            for(String action:List.of("on","off"))upload.then(literal(action).executes(ctx->{
                var p=ctx.getSource().getPlayerOrException();var g=OracleMod.game;
                if(g==null || g.data.raw!=null)return 0;
                if(action.equals("on"))g.history.state.upload.add(p.getUUID());else g.photos.revoke(p.getUUID());
                g.data.setDirty();g.say(p,action.equals("on")?"已允许梦境和回顾向配置的视觉模型发送本人照片。":"照片外发授权已关闭。");return 1;
            }));
            observation.then(upload);
            var view=literal("view");
            view.executes(ctx->{var p=ctx.getSource().getPlayerOrException();return OracleMod.game.photos.view(p,0);});
            view.then(argument("sequence",com.mojang.brigadier.arguments.LongArgumentType.longArg(1)).executes(ctx->{
                var p=ctx.getSource().getPlayerOrException();
                return OracleMod.game.photos.view(p,com.mojang.brigadier.arguments.LongArgumentType.getLong(ctx,"sequence"));
            }));
            observation.then(view);
            observation.then(literal("delete").executes(ctx->{
                ctx.getSource().sendSuccess(()->net.minecraft.network.chat.Component.literal("输入 /oracle observation delete confirm 删除本人全部归档照片并关闭摄影和外发。"),false);return 1;
            }).then(literal("confirm").executes(ctx->{
                var p=ctx.getSource().getPlayerOrException();var g=OracleMod.game;
                if(g==null || g.data.raw!=null)return 0;
                UUID id=p.getUUID();
                g.photos.pending.remove(id);g.photos.revoke(id);g.history.state.capture.remove(id);g.data.setDirty();
                try{g.photos.io.execute(()->{
                    Path directory=g.photos.root.resolve(id.toString());
                    try{
                        if(Files.isDirectory(directory))try(var files=Files.list(directory)){
                            for(Path file:files.filter(f->f.getFileName().toString().matches("[0-9]+\\.jpg")).toList())Files.deleteIfExists(file);
                        }
                        g.server.execute(()->{if(!g.closed){
                            for(var o:g.history.state.observations.getOrDefault(id,List.of()))g.history.state.imageStatus.put(o.sequence(),"DELETED");
                            g.data.setDirty();g.say(p,"本人归档照片已删除。");
                        }});
                    }catch(IOException failure){g.server.execute(()->{if(!g.closed)g.say(p,"删除未完成，请重试。");});}
                });}catch(RejectedExecutionException busy){g.say(p,"存储队列繁忙，请重试删除。");return 0;}
                return 1;
            })));
            dispatcher.register(literal("oracle").then(observation).then(literal("intrusion")
                .then(literal("get").executes(ctx->{
                    var game=OracleMod.game;if(game==null || game.data.raw!=null)return 0;
                    var p=ctx.getSource().getPosition();
                    var region=game.regionKey(ctx.getSource().getLevel(),(int)Math.floor(p.x),(int)Math.floor(p.z));
                    ctx.getSource().sendSuccess(()->net.minecraft.network.chat.Component.literal("天意侵蚀："+game.concentration(region)),false);return 1;
                })).then(literal("set").requires(hasPermission(LEVEL_ADMINS)).then(argument("value",integer(0,100)).executes(ctx->{
                    var game=OracleMod.game;if(game==null || game.data.raw!=null)return 0;
                    var p=ctx.getSource().getPosition();
                    var region=game.regionKey(ctx.getSource().getLevel(),(int)Math.floor(p.x),(int)Math.floor(p.z));
                    game.data.world.intrusionRegions.put(region,new Archive.RegionalLevel(getInteger(ctx,"value"),game.data.world.runningTicks));game.data.setDirty();return 1;
                })))));
        });
    }
}

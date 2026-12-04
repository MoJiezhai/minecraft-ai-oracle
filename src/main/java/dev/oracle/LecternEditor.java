package dev.oracle;

import java.util.*;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundShowDialogPacket;
import net.minecraft.server.dialog.*;
import net.minecraft.server.dialog.body.*;
import net.minecraft.server.level.*;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;

final class LecternEditor {
    private static final Map<UUID,LecternEditor> sessions=new HashMap<>();
    final UUID token=UUID.randomUUID();
    final ServerLevel level;
    final BlockPos pos;
    final OracleGame game;
    final LinkedHashMap<Integer,ItemStack> selected=new LinkedHashMap<>();
    List<ItemStack> result=List.of();
    boolean busy,merge;
    String status="选择背包中的文献，再选择操作。";
    LecternEditor(ServerPlayer p,BlockPos pos){
        level=p.level();
        this.pos=pos.immutable();
        game=OracleMod.game;
    }
    static void register(){
        UseBlockCallback.EVENT.register((p,l,h,hit)->{
            var held=p.getItemInHand(h);
            if(!l.getBlockState(hit.getBlockPos()).is(Blocks.LECTERN) || held.isEmpty() || held.is(Items.WRITTEN_BOOK) || p.isSpectator())return InteractionResult.PASS;
            if(p instanceof ServerPlayer player && OracleMod.game!=null && OracleMod.game.data.raw==null){
                var editor=new LecternEditor(player,hit.getBlockPos());
                var prior=sessions.get(p.getUUID());
                if(prior!=null && prior.pos.equals(editor.pos) && prior.valid(player))editor=prior;
                sessions.put(p.getUUID(),editor);
                editor.show(player);
            }
            return InteractionResult.SUCCESS;
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server)->sessions.remove(handler.player.getUUID()));
        ServerPlayConnectionEvents.JOIN.register((handler,sender,server)->{
            if(OracleMod.game!=null)recover(OracleMod.game,handler.player);
        });
        CommandRegistrationCallback.EVENT.register((d,r,e)->d.register(Commands.literal("oracle_edit")
            .then(Commands.argument("session",StringArgumentType.word()).then(Commands.argument("action",StringArgumentType.word()).executes(c->{
                var p=c.getSource().getPlayerOrException();
                var editor=sessions.get(p.getUUID());
                if(editor!=null && editor.token.toString().equals(StringArgumentType.getString(c,"session")) && editor.valid(p))
                    editor.act(p,StringArgumentType.getString(c,"action"));
                return 1;
            })))));
    }
    boolean valid(ServerPlayer p){
        return !game.closed && sessions.get(p.getUUID())==this && p.isAlive() && !p.isSpectator() && p.level()==level && pos.distToCenterSqr(p.position())<=64 && level.getBlockState(pos).is(Blocks.LECTERN);
    }
    ActionButton button(String label,String action){return Chronicle.button(label,"/oracle_edit "+token+" "+action);}
    static boolean readable(ItemStack s){return (s.is(OracleMod.WRITTEN)||s.is(Items.WRITTEN_BOOK)) && !s.has(OracleMod.REVISION);}
    void show(ServerPlayer p){
        var body=new ArrayList<DialogBody>();
        body.add(new PlainMessage(Component.literal(status),300));
        for(var s:selected.values())body.add(new PlainMessage(Component.literal("› "+s.getHoverName().getString()),300));
        var buttons=new ArrayList<ActionButton>();
        if(!busy && result.isEmpty()){
            for(int i=0;i<p.getInventory().getContainerSize();i++){
                var stack=p.getInventory().getItem(i);
                if(readable(stack))buttons.add(button((selected.containsKey(i)?"移除 ":"添加 ")+stack.getHoverName().getString(),Integer.toString(i)));
            }
            if(selected.size()>1)buttons.add(button("生成合并稿","merge"));
            if(selected.size()==1){
                if(selected.values().iterator().next().is(Items.WRITTEN_BOOK))buttons.add(button("原文转为神谕","convert"));
                else{
                    buttons.add(button("按原文拆解","split"));
                    buttons.add(button("篡改","rewrite"));
                }
            }
        }
        if(!result.isEmpty())buttons.add(button("消耗原件并领取","take"));
        var cancel=button("取消","cancel");
        buttons.add(cancel);
        var data=new CommonDialogData(Component.literal("讲台编纂"),Optional.empty(),true,false,DialogAction.CLOSE,body,List.of());
        p.connection.send(new ClientboundShowDialogPacket(Holder.direct(new MultiActionDialog(data,buttons,Optional.of(cancel),2))));
    }
    void act(ServerPlayer p,String action){
        if(action.equals("cancel")){sessions.remove(p.getUUID());return;}
        if(busy)return;
        if(!result.isEmpty()){
            if(action.equals("take"))commit(p);
            return;
        }
        if(!Set.of("merge","split","convert","rewrite").contains(action)){
            try{
                int i=Integer.parseInt(action);
                if(i<0 || i>=p.getInventory().getContainerSize())return;
                var stack=p.getInventory().getItem(i);
                if(selected.remove(i)==null && readable(stack))selected.put(i,stack.copyWithCount(1));
            }catch(NumberFormatException ignored){return;}
            show(p);return;
        }
        if(selected.isEmpty())return;
        merge=action.equals("merge");
        var first=selected.values().iterator().next();
        boolean rewrite=action.equals("rewrite");
        if(merge && selected.size()<2)return;
        if(rewrite && (selected.size()!=1 || !first.is(OracleMod.WRITTEN)))return;
        if(action.equals("convert")){
            if(selected.size()!=1 || !first.is(Items.WRITTEN_BOOK))return;
            var content=first.get(DataComponents.WRITTEN_BOOK_CONTENT);
            if(content==null){status="成书缺少原始书页。";show(p);return;}
            var out=new ItemStack(OracleMod.WRITTEN);
            out.set(DataComponents.WRITTEN_BOOK_CONTENT,content);
            out.set(DataComponents.CUSTOM_NAME,first.getHoverName().copy());
            out.set(OracleMod.DOCUMENT,token.toString());
            result=List.of(out);
            status="《"+content.title().raw()+"》 · "+content.author()+" · 共 "+content.pages().size()+" 页";
            show(p);return;
        }
        if(action.equals("split")){
            if(selected.size()!=1 || !first.is(OracleMod.WRITTEN))return;
            result=OracleDecomposition.deathDrops(first,level.getRandom());
            if(result.size()<2){
                result=List.of();
                status="这份神谕无法拆成两份残篇，原件已保留。";
            }else{
                String parent=first.getOrDefault(OracleMod.DOCUMENT,token.toString());
                for(var child:result){
                    child.set(OracleMod.DOCUMENT,UUID.randomUUID().toString());
                    var refs=new ArrayList<>(first.getOrDefault(OracleMod.CITATIONS,List.of()));
                    refs.add(parent);child.set(OracleMod.CITATIONS,List.copyOf(refs));
                }
                status="拆解完成，可领取 "+result.size()+" 份。";
            }
            show(p);return;
        }
        var entries=new ArrayList<String>();
        var refs=new ArrayList<String>();
        int length=0;
        for(var book:selected.values()){
            var content=book.get(DataComponents.WRITTEN_BOOK_CONTENT);
            String author=content==null?"神谕":content.author();
            String title=book.getHoverName().getString();
            String prose=rewrite?StoryDivision.source(book):book.is(Items.WRITTEN_BOOK) && content!=null?String.join("\n",content.pages().stream().map(pg->pg.raw().getString()).toList()):String.join("\n",OracleMod.sources(book));
            if(rewrite && prose.isBlank()){status="神谕没有可篡改的正文。";show(p);return;}
            String entry=title+"（"+author+"）\n"+prose;
            length+=entry.length();
            if(length>32000){status="文献超过本次编纂的 32000 字符预算。请分批合并。";show(p);return;}
            entries.add(entry);
            refs.addAll(book.getOrDefault(OracleMod.CITATIONS,List.of()));
            refs.add(title+"（"+author+"） "+book.getOrDefault(OracleMod.DOCUMENT,""));
        }
        try{
            double concentration=game.concentration(game.regionKey(level,pos.getX(),pos.getZ()));
            String title=first.getHoverName().getString();
            var future=rewrite?game.generator.rewrite(title,StoryDivision.source(first),concentration)
                :game.generator.composeBook(entries,concentration).thenApply(text->new Generator.Answer(title+"·合编",text));
            busy=true;status="正在编纂，原件仍在背包中。";show(p);
            future.whenComplete((draft,error)->game.server.execute(()->{
                if(!valid(p)){sessions.remove(p.getUUID(),this);return;}
                busy=false;
                if(error!=null){status="生成失败，可重试。";show(p);return;}
                String story=draft.text();
                var out=new ItemStack(OracleMod.WRITTEN);
                out.set(OracleMod.TEXT,story);
                OracleMod.nameBook(out,draft.title(),story);
                OracleMod.preparePages(out);
                out.set(OracleMod.DOCUMENT,token.toString());
                out.set(OracleMod.CITATIONS,List.copyOf(refs));
                result=List.of(out);
                status="《"+draft.title()+"》\n"+story.substring(0,Math.min(160,story.length()));
                show(p);
            }));
        }catch(Exception failure){status="无法发起编纂，请检查 AI 配置。";show(p);}
    }
    static void recover(OracleGame game,ServerPlayer player){
        if(game.data.raw!=null)return;
        var receipt=game.data.world.lecternReceipts.remove(player.getUUID());
        if(receipt==null)return;
        if(player.getTags().contains(receipt.tag()))game.increase(receipt.region(),2);
        game.data.setDirty();
        game.server.overworld().getDataStorage().saveAndJoin();
        player.removeTag(receipt.tag());
    }
    void commit(ServerPlayer p){
        var inv=p.getInventory();
        int space=0;
        for(int i=0;i<36;i++)if(inv.getItem(i).isEmpty())space++;
        for(var e:selected.entrySet()){
            var current=inv.getItem(e.getKey());
            if(current.isEmpty() || !ItemStack.isSameItemSameComponents(current,e.getValue())){
                sessions.remove(p.getUUID());game.say(p,"所选文献已变动，请重新选择。");return;
            }
            if(e.getKey()<36 && current.getCount()==1)space++;
        }
        if(space<result.size()){status="背包空间不足。原件保留，请腾出空间后领取。";show(p);return;}
        String tag="oracle_edit_"+token;
        if(!p.addTag(tag))return;
        var region=game.regionKey(level,pos.getX(),pos.getZ());
        game.data.world.lecternReceipts.put(p.getUUID(),new Archive.LecternReceipt(tag,region));
        game.data.setDirty();
        game.server.overworld().getDataStorage().saveAndJoin();
        sessions.remove(p.getUUID());
        for(int slot:selected.keySet())inv.removeItem(slot,1);
        for(var book:result)inv.add(book.copy());
        if(merge && p.getRandom().nextInt(10)==0)p.getInventory().placeItemBackInInventory(new ItemStack(OracleMod.MANA_SHARD));
        ((dev.oracle.mixin.PlayerSaveAccess)game.server.getPlayerList()).oracle$savePlayer(p);
        recover(game,p);
        for(int i=0;i<24;i++){
            double angle=2*Math.PI*i/12;
            double r=(merge?24-i:i+1)/28.0;
            level.sendParticles(merge?(i%2==0?ParticleTypes.REVERSE_PORTAL:ParticleTypes.END_ROD):ParticleTypes.ENCHANT,pos.getX()+0.5+r*Math.cos(angle),pos.getY()+1+i/60.0,pos.getZ()+0.5+r*Math.sin(angle),1,0,0,0,0);
        }
        if(merge)level.sendParticles(ParticleTypes.EXPLOSION,pos.getX()+0.5,pos.getY()+1.4,pos.getZ()+0.5,1,0,0,0,0);
    }
}

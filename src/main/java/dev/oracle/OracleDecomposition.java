package dev.oracle;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

public final class OracleDecomposition {
    private record Node(String id, String title, String story, List<Node> children) {
        ItemStack book() {
            ItemStack stack = new ItemStack(OracleMod.WRITTEN);
            stack.set(OracleMod.NODE, id);
            stack.set(OracleMod.STORY, story);
            stack.set(OracleMod.TEXT, story);
            stack.set(DataComponents.CUSTOM_NAME, Component.literal(title));
            OracleMod.preparePages(stack);
            return stack;
        }
    }

    private static Node leaf(String id, String title, String story) {
        return new Node(id, title, story, List.of());
    }

    private static Node branch(String id, String title, Node... children) {
        String story = String.join("\n", java.util.Arrays.stream(children)
            .map(Node::story).toList());
        return new Node(id, title, story, List.of(children));
    }

    private static final Node FIRE = branch("fire", "盗火者",
        leaf("ember", "窃取天火", "长夜里，盗火者把天火藏进空心芦苇。等追兵越过山脊，他才吹亮第一户人家的炉膛。"),
        leaf("ashes", "灰烬的赠礼", "晚年的盗火者把最后一捧炉灰交给学徒。学徒拨开冷灰，发现他留给村子的火种仍在呼吸。"));
    private static final Node SKY = leaf("sky", "承天者", "承天者将倾斜的天穹托了一夜。清晨，山峰从他脚下长起，他才第一次松开双手。");
    private static final Node DAWN = branch("dawn", "诸神的黎明", SKY, FIRE);
    private static final Node BRIDGE = leaf("bridge", "同守一桥", "洪水卷走桥墩时，守桥人握紧绳头，摆渡人划入急流系住另一端。最后一个孩子沿绳上岸，两人才一同松手。");
    private static final Map<String, Node> BRANCHES = Map.of(DAWN.id(), DAWN, FIRE.id(), FIRE);

    static void samples(Consumer<ItemStack> output) {
        for (Node node : List.of(DAWN, FIRE, BRIDGE)) output.accept(node.book());
    }

    static List<ItemStack> children(ItemStack stack) {
        if (!stack.is(OracleMod.WRITTEN) || stack.getCount()!=1) return List.of();
        var content=stack.get(DataComponents.WRITTEN_BOOK_CONTENT);
        String revision=stack.getOrDefault(OracleMod.REVISION,"");
        int start=stack.getOrDefault(OracleMod.MEMORY_START,0);
        if (start==0 && revision.startsWith("inscribe/")) {
            // Older pending inscriptions already record the original page count.
            try { start=Integer.parseInt(revision.split("/",-1)[1]); }
            catch (NumberFormatException invalid) { return List.of(); }
        }
        if (start>0 && content!=null && start<content.pages().size()) {
            ItemStack base=stack.get(OracleMod.INSCRIPTION_BASE);
            if (base==null) {
                base=new ItemStack(OracleMod.WRITTEN);
                base.set(DataComponents.WRITTEN_BOOK_CONTENT,content.withReplacedPages(List.copyOf(content.pages().subList(0,start))));
                if(stack.has(DataComponents.CUSTOM_NAME))base.set(DataComponents.CUSTOM_NAME,stack.get(DataComponents.CUSTOM_NAME));
            } else base=base.copy();
            ItemStack memory=new ItemStack(OracleMod.WRITTEN);
            var pages=List.copyOf(content.pages().subList(start,content.pages().size()));
            OracleMod.nameBook(memory,content.author()+"的铭刻",content.author());
            memory.set(DataComponents.WRITTEN_BOOK_CONTENT,new net.minecraft.world.item.component.WrittenBookContent(
                net.minecraft.server.network.Filterable.passThrough(memory.getHoverName().getString()),content.author(),0,pages,content.resolved()));
            var fragments=stack.get(OracleMod.FRAGMENTS);
            if(revision.startsWith("inscribe/") && fragments!=null && !fragments.isEmpty()){
                memory.set(OracleMod.FRAGMENTS,List.of(fragments.getLast()));
                memory.set(OracleMod.REVISION,"inscribe/0/"+java.util.UUID.randomUUID());
            }
            return List.of(base,memory);
        }
        if (!revision.isEmpty()) return List.of();
        var prepared=stack.get(OracleMod.DIVIDED_BOOKS);
        if(prepared!=null)return prepared.stream().map(ItemStack::copy).toList();
        if(!stack.has(OracleMod.NODE))return StoryDivision.children(OracleMod.game,stack);
        Node node=BRANCHES.get(stack.getOrDefault(OracleMod.NODE,""));
        if(node==null || !node.story().equals(stack.get(OracleMod.STORY))) return List.of();
        return node.children().stream().map(Node::book).toList();
    }

    static List<ItemStack> deathDrops(ItemStack stack,net.minecraft.util.RandomSource random){
        var planned=children(stack);
        if(planned.size()>=2)return planned;
        if(stack.has(OracleMod.REVISION) || stack.has(OracleMod.INSCRIPTION_BASE))return List.of(stack.copy());
        String text=StoryDivision.source(stack);
        // UTF-16 offsets of visible code points keep surrogate pairs and original spacing intact.
        int[] offsets=new int[text.length()+1];
        int visible=0;
        for(int i=0;i<text.length();){
            int cp=text.codePointAt(i);
            if(!Character.isWhitespace(cp) && !Character.isSpaceChar(cp))offsets[visible++]=i;
            i+=Character.charCount(cp);
        }
        final int minLength=24;
        int maximum=Math.min(4,visible/minLength);
        if(maximum<2)return List.of(stack.copy());
        int count=2+random.nextInt(maximum-1);
        var result=new java.util.ArrayList<ItemStack>(count);
        int start=0, used=0;
        for(int part=1;part<=count;part++){
            int end=text.length();
            if(part<count){
                int first=used+minLength;
                int last=visible-(count-part)*minLength;
                int chosen=first+random.nextInt(last-first+1);
                // Prefer a nearby sentence or clause ending when it still fits the remaining parts.
                int best=chosen,distance=9;
                for(int j=Math.max(first,chosen-8);j<=Math.min(last,chosen+8);j++){
                    if(Math.abs(j-chosen)<distance && "。！？；，、.!?;,".indexOf(text.codePointAt(offsets[j-1]))>=0){
                        best=j;
                        distance=Math.abs(j-chosen);
                    }
                }
                used=best;
                end=offsets[used];
            }
            result.add(excerpt(stack.getHoverName().getString(),"残篇 "+part,text.substring(start,end)));
            start=end;
        }
        return result;
    }

    private static String shortTitle(String title){
        int end=Math.min(24,title.length());
        if(end>0 && Character.isHighSurrogate(title.charAt(end-1)))end--;
        return title.substring(0,end);
    }

    private static ItemStack excerpt(String title,String part,String text){
        var book=new ItemStack(OracleMod.WRITTEN);
        book.set(OracleMod.TEXT,text);
        book.set(OracleMod.STORY,text);
        OracleMod.nameBook(book,shortTitle(title)+" · "+part,text);
        OracleMod.preparePages(book);
        return book;
    }

    public static void splitDeathInventory(Inventory inventory) {
        if (!(inventory.player instanceof ServerPlayer player)) return;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            ItemStack stack = inventory.getItem(slot);
            if(!stack.is(OracleMod.WRITTEN)) continue;
            boolean main=slot==inventory.getSelectedSlot();
            if(main || slot==Inventory.SLOT_OFFHAND){
                if(DeathBookFlight.launch(player,stack,main)){
                    inventory.setItem(slot,ItemStack.EMPTY);
                    continue;
                }
            }
            List<ItemStack> children=deathDrops(stack,player.getRandom());
            if(children.size()<2) continue;
            inventory.setItem(slot,children.getFirst());
            for(int i=1;i<children.size();i++) player.drop(children.get(i),true,false);
            player.level().sendParticles(ParticleTypes.ENCHANT, player.getX(), player.getY()+0.7,
                player.getZ(), 24, 0.35, 0.25, 0.35, 0.12);
        }
    }
}

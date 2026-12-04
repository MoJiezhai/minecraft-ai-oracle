package dev.oracle;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.world.item.ItemStack;

/** The model assigns source passages to named stories. Only the server copies text. */
final class StoryDivision {
    record Part(String title,List<Integer> passages,List<Part> children) {}
    private static final java.util.regex.Pattern PASSAGE=java.util.regex.Pattern.compile(
        ".+?(?:[。！？]+[”’」』]*|\\n+|\\z)",java.util.regex.Pattern.DOTALL);
    final Set<String> pending=new HashSet<>();

    static List<String> passages(String text){
        return PASSAGE.matcher(text).results().map(m->m.group()).toList();
    }

    static String source(ItemStack book){
        String text=book.get(OracleMod.TEXT);
        if(text!=null)return text;
        var content=book.get(net.minecraft.core.component.DataComponents.WRITTEN_BOOK_CONTENT);
        if(content==null)return book.getOrDefault(OracleMod.STORY,"");
        StringBuilder body=new StringBuilder();
        for(var page:content.pages()){
            String line=page.raw().getString();
            body.append(line);
            if(line.codePointCount(0,line.length())<65)body.append('\n');
        }
        return body.toString().stripTrailing();
    }

    static String key(String text){
        return UUID.nameUUIDFromBytes(text.getBytes(StandardCharsets.UTF_8)).toString();
    }

    static boolean eligible(ItemStack book){
        return book.is(OracleMod.WRITTEN) && !book.has(OracleMod.REVISION)
            && !book.has(OracleMod.DIVIDED_BOOKS) && !book.has(OracleMod.NODE) && !book.has(OracleMod.MEMORY_START);
    }

    void prepare(OracleGame game,ItemStack book){
        if(game.data.raw!=null || !eligible(book))return;
        String text=source(book);
        if(text.length()>32000)return;
        String id=key(text);
        if(game.data.world.divisions.containsKey(id) || pending.contains(id))return;
        var passages=passages(text);
        if(passages.size()<2 || passages.size()>256)return;
        try{
            var request=game.generator.divide(passages);
            pending.add(id);
            request.whenComplete((parts,error)->game.server.execute(()->{
                pending.remove(id);
                if(game.closed || error!=null || parts==null)return;
                var all=new LinkedHashSet<Integer>();
                for(int i=0;i<passages.size();i++)all.add(i);
                if(!valid(parts,all,0))return;
                game.data.world.divisions.put(id,parts);
                game.data.setDirty();
            }));
        }catch(Exception unavailable){ /* Reading remains available; opening the book retries. */ }
    }

    static boolean valid(List<Part> parts,Set<Integer> allowed,int depth){
        if(parts.isEmpty())return true;
        if(depth>=2 || parts.size()<2 || parts.size()>12)return false;
        Set<Integer> seen=new HashSet<>();
        for(var part:parts){
            if(part==null || part.title()==null || part.title().isBlank() || part.title().length()>32
                    || part.passages()==null || part.passages().isEmpty())return false;
            int previous=-1;
            for(Integer i:part.passages()){
                if(i==null || i<=previous || !allowed.contains(i) || !seen.add(i))return false;
                previous=i;
            }
            if(part.children()!=null && !valid(part.children(),new HashSet<>(part.passages()),depth+1))return false;
        }
        return seen.equals(allowed);
    }

    static List<ItemStack> children(OracleGame game,ItemStack book){
        if(game==null || !eligible(book))return List.of();
        String text=source(book);
        var parts=game.data.world.divisions.get(key(text));
        if(parts==null || parts.isEmpty())return List.of();
        var passages=passages(text);
        Set<Integer> all=new HashSet<>();
        for(int i=0;i<passages.size();i++)all.add(i);
        if(!valid(parts,all,0))return List.of();
        return parts.stream().map(p->makeBook(p,passages)).toList();
    }

    private static ItemStack makeBook(Part part,List<String> passages){
        String story=part.passages().stream().map(passages::get).collect(java.util.stream.Collectors.joining());
        ItemStack book=new ItemStack(OracleMod.WRITTEN);
        book.set(OracleMod.STORY,story);
        book.set(OracleMod.TEXT,story);
        OracleMod.nameBook(book,part.title(),story);
        if(part.children()==null || part.children().isEmpty())book.set(OracleMod.NODE,"story_leaf");
        else book.set(OracleMod.DIVIDED_BOOKS,part.children().stream().map(p->makeBook(p,passages)).toList());
        OracleMod.preparePages(book);
        return book;
    }
}

package dev.oracle;

import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;

final class OracleCopy extends CustomRecipe {
    static final Serializer<OracleCopy> TYPE=new Serializer<>(OracleCopy::new);
    OracleCopy(CraftingBookCategory category){super(category);}
    static void register(){Registry.register(BuiltInRegistries.RECIPE_SERIALIZER,OracleMod.id("oracle_copy"),TYPE);}
    public RecipeSerializer<OracleCopy> getSerializer(){return TYPE;}
    private ItemStack result(CraftingInput input){
        ItemStack source=ItemStack.EMPTY;
        int blanks=0;
        for(var stack:input.items()){
            if(stack.isEmpty())continue;
            if(stack.is(OracleMod.BLANK))blanks++;
            else if(stack.is(OracleMod.WRITTEN) && source.isEmpty() && !stack.has(OracleMod.REVISION))source=stack;
            else return ItemStack.EMPTY;
        }
        if(source.isEmpty() || blanks==0)return ItemStack.EMPTY;
        var pages=source.copyWithCount(1);
        OracleMod.preparePages(pages);
        var content=pages.get(DataComponents.WRITTEN_BOOK_CONTENT).tryCraftCopy();
        if(content==null)return ItemStack.EMPTY;
        var copy=new ItemStack(OracleMod.WRITTEN,blanks);
        copy.set(DataComponents.MAX_STACK_SIZE,16);
        copy.set(DataComponents.WRITTEN_BOOK_CONTENT,content);
        for(var type:java.util.List.of(OracleMod.TEXT,OracleMod.STORY,OracleMod.DOCUMENT,OracleMod.NODE)){
            if(source.has(type))copy.set(type,source.get(type));
        }
        if(source.has(OracleMod.CITATIONS))copy.set(OracleMod.CITATIONS,source.get(OracleMod.CITATIONS));
        if(source.has(DataComponents.CUSTOM_NAME))copy.set(DataComponents.CUSTOM_NAME,source.get(DataComponents.CUSTOM_NAME));
        return copy;
    }
    public boolean matches(CraftingInput input,Level level){return !result(input).isEmpty();}
    public ItemStack assemble(CraftingInput input,HolderLookup.Provider provider){return result(input);}
    public NonNullList<ItemStack> getRemainingItems(CraftingInput input){
        var remaining=NonNullList.withSize(input.size(),ItemStack.EMPTY);
        for(int i=0;i<input.size();i++)if(input.getItem(i).is(OracleMod.WRITTEN))remaining.set(i,input.getItem(i).copyWithCount(1));
        return remaining;
    }
}

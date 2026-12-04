package dev.oracle.mixin;

import dev.oracle.OracleMod;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.BookViewScreen.BookAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(BookAccess.class)
abstract class OracleBookViewMixin {
    @Inject(method="fromItem",at=@At("RETURN"),cancellable=true)
    private static void paginateOracle(ItemStack item,CallbackInfoReturnable<BookAccess> result){
        BookAccess book=result.getReturnValue();
        if(book==null || !OracleMod.isWrittenOracle(item))return;
        StringBuilder text=new StringBuilder();
        for(Component stored:book.pages()){
            String part=stored.getString();
            text.append(part);
            // The storage format slices paragraphs at 65 code points.
            if(part.codePointCount(0,part.length())<65)text.append('\n');
        }
        var font=Minecraft.getInstance().font;
        var lines=font.getSplitter().splitLines(text.toString().stripTrailing(),114,Style.EMPTY);
        int capacity=128/font.lineHeight;
        List<Component> pages=new ArrayList<>();
        for(int start=0;start<lines.size();start+=capacity){
            String page=String.join("\n",lines.subList(start,Math.min(start+capacity,lines.size()))
                .stream().map(FormattedText::getString).toList());
            pages.add(Component.literal(page));
        }
        result.setReturnValue(new BookAccess(pages));
    }
}

package dev.oracle;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.ByteArrayInputStream;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

final class PhotoPreview extends Screen {
    private final Identifier texture=OracleMod.id("own_photo");
    private final int photoWidth,photoHeight;
    PhotoPreview(Minecraft client,NativeImage pixels){
        super(Component.literal("本人归档照片"));
        photoWidth=pixels.getWidth();photoHeight=pixels.getHeight();
        client.getTextureManager().register(texture,new DynamicTexture(()->"Oracle photograph",pixels));
    }
    static void open(Minecraft client,byte[] jpeg){
        var connection=client.getConnection();
        CompletableFuture.supplyAsync(()->{
            try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(jpeg))){
                var reader=ImageIO.getImageReadersByFormatName("JPEG").next();
                try{
                    reader.setInput(input);
                    int w=reader.getWidth(0),h=reader.getHeight(0);
                    if(w>960 || h>960 || w<1 || h<1)return null;
                    var decoded=reader.read(0);
                    var image=new NativeImage(w,h,false);
                    for(int y=0;y<h;y++)for(int x=0;x<w;x++)image.setPixel(x,y,decoded.getRGB(x,y));
                    return image;
                }finally{reader.dispose();}
            }catch(Exception invalid){return null;}
        }).thenAccept(image->client.execute(()->{
            if(image==null)return;
            if(connection!=client.getConnection()){image.close();return;}
            if(client.screen instanceof PhotoPreview)client.setScreen(null);
            client.setScreen(new PhotoPreview(client,image));
        }));
    }
    @Override public void render(GuiGraphics graphics,int mouseX,int mouseY,float partialTick){
        double scale=Math.min((double)width/photoWidth,(double)height/photoHeight);
        int w=(int)(photoWidth*scale),h=(int)(photoHeight*scale);
        graphics.blit(texture,(width-w)/2,(height-h)/2,(width+w)/2,(height+h)/2,0,1,0,1);
    }
    @Override public void removed(){minecraft.getTextureManager().release(texture);}
}

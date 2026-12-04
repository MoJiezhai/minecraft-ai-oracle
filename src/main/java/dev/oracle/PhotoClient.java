package dev.oracle;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.command.v2.*;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

final class PhotoClient {
    private static boolean enabled, busy;
    private static UUID pending;
    private static int generation;
    static void register(){
        ClientCommandRegistrationCallback.EVENT.register((dispatcher,registry)->dispatcher.register(
            ClientCommandManager.literal("oraclecamera")
                .then(ClientCommandManager.literal("on").executes(ctx->toggle(true)))
                .then(ClientCommandManager.literal("off").executes(ctx->toggle(false)))));
        ClientPlayConnectionEvents.DISCONNECT.register((handler,client)->{enabled=false;pending=null;generation++;});
        ClientPlayNetworking.registerGlobalReceiver(PhotoNetwork.Request.TYPE,(request,context)->{
            if(enabled && !busy)pending=request.nonce();
        });
        ClientPlayNetworking.registerGlobalReceiver(PhotoNetwork.Preview.TYPE,(packet,context)->PhotoPreview.open(context.client(),packet.jpeg()));
        WorldRenderEvents.END_MAIN.register(context->capture());
    }
    private static int toggle(boolean value){
        var client=Minecraft.getInstance();
        enabled=value;pending=null;generation++;
        client.getConnection().sendCommand("oracle observation "+(value?"on":"off"));
        return 1;
    }
    private static void capture(){
        var client=Minecraft.getInstance();
        if(pending==null || busy || client.screen!=null)return;
        UUID nonce=pending;pending=null;busy=true;
        int session=generation;
        var level=client.level;
        Screenshot.takeScreenshot(client.getMainRenderTarget(),image->
            CompletableFuture.supplyAsync(()->{
                try(image){
                    for(int max:new int[]{640,480,320,160}){
                        double factor=Math.min(1d,(double)max/Math.max(image.getWidth(),image.getHeight()));
                        int w=Math.max(1,(int)(image.getWidth()*factor)), h=Math.max(1,(int)(image.getHeight()*factor));
                        var output=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
                        for(int y=0;y<h;y++)for(int x=0;x<w;x++)output.setRGB(x,y,image.getPixel((int)(x/factor),(int)(y/factor)));
                        var bytes=new ByteArrayOutputStream();
                        ImageIO.write(output,"jpeg",bytes);
                        if(bytes.size()<=30000)return bytes.toByteArray();
                    }
                }catch(Exception unavailable){}
                return new byte[0];
            }).whenComplete((bytes,error)->client.execute(()->{
                busy=false;
                if(enabled && generation==session && client.level==level && error==null && bytes.length>0 &&
                    ClientPlayNetworking.canSend(PhotoNetwork.Reply.TYPE))ClientPlayNetworking.send(new PhotoNetwork.Reply(nonce,bytes));
            })));
    }
}

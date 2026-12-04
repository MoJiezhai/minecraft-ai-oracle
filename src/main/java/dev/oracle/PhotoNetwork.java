package dev.oracle;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

final class PhotoNetwork {
    record Request(UUID nonce) implements CustomPacketPayload {
        static final Type<Request> TYPE=new Type<>(OracleMod.id("capture"));
        static final StreamCodec<RegistryFriendlyByteBuf,Request> CODEC=StreamCodec.of(
            (buf,value)->buf.writeUUID(value.nonce),buf->new Request(buf.readUUID()));
        public Type<Request> type(){return TYPE;}
    }
    record Reply(UUID nonce,byte[] jpeg) implements CustomPacketPayload {
        static final Type<Reply> TYPE=new Type<>(OracleMod.id("photograph"));
        static final StreamCodec<RegistryFriendlyByteBuf,Reply> CODEC=StreamCodec.of(
            (buf,value)->{buf.writeUUID(value.nonce);buf.writeByteArray(value.jpeg);},
            buf->new Reply(buf.readUUID(),buf.readByteArray(30000)));
        public Type<Reply> type(){return TYPE;}
    }
    record Preview(byte[] jpeg) implements CustomPacketPayload{
        static final Type<Preview> TYPE=new Type<>(OracleMod.id("preview"));
        static final StreamCodec<RegistryFriendlyByteBuf,Preview> CODEC=StreamCodec.of(
            (buf,value)->buf.writeByteArray(value.jpeg),buf->new Preview(buf.readByteArray(524288)));
        public Type<Preview> type(){return TYPE;}
    }
    static void register(){
        PayloadTypeRegistry.playS2C().register(Preview.TYPE,Preview.CODEC);
        PayloadTypeRegistry.playS2C().register(Request.TYPE,Request.CODEC);
        PayloadTypeRegistry.playC2S().register(Reply.TYPE,Reply.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Reply.TYPE,(reply,context)->{
            var game=OracleMod.game;
            if(game!=null && !game.closed && game.data.raw==null)game.photos.receive(context.player(),reply);
        });
    }
    static boolean request(ServerPlayer player, UUID nonce){
        if(!ServerPlayNetworking.canSend(player, Request.TYPE))return false;
        ServerPlayNetworking.send(player,new Request(nonce));
        return true;
    }
}

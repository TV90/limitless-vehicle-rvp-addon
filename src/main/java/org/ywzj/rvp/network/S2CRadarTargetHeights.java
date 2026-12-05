package org.ywzj.rvp.network;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

/** 供本机相控阵使用的服务端载具高度。只发送目标 ID 和包围盒中心离地高度。 */
public record S2CRadarTargetHeights(ResourceLocation dimension, int observerId, Map<Integer, Float> heights) {
    public static final int INTERVAL_TICKS = 5;

    public S2CRadarTargetHeights {
        heights = Map.copyOf(heights);
    }

    public static void encode(S2CRadarTargetHeights message, FriendlyByteBuf buffer) {
        buffer.writeResourceLocation(message.dimension());
        buffer.writeVarInt(message.observerId());
        buffer.writeVarInt(message.heights().size());
        message.heights().forEach((id, height) -> {
            buffer.writeVarInt(id);
            buffer.writeFloat(height);
        });
    }

    public static S2CRadarTargetHeights decode(FriendlyByteBuf buffer) {
        ResourceLocation dimension = buffer.readResourceLocation();
        int observerId = buffer.readVarInt();
        int count = buffer.readVarInt();
        if (count < 0 || count > buffer.readableBytes() / (1 + Float.BYTES)) {
            throw new DecoderException("Invalid radar height count: " + count);
        }
        Map<Integer, Float> heights = new HashMap<>();
        for (int i = 0; i < count; i++) {
            int targetId = buffer.readVarInt();
            float height = buffer.readFloat();
            if (targetId < 0 || !Float.isFinite(height) || heights.putIfAbsent(targetId, height) != null) {
                throw new DecoderException("Invalid radar height for target " + targetId);
            }
        }
        return new S2CRadarTargetHeights(dimension, observerId, heights);
    }

    public static void handle(S2CRadarTargetHeights message, Supplier<NetworkEvent.Context> context) {
        context.get().setPacketHandled(true);
        org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.acceptRadarTargetHeights(message);
    }
}

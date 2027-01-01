package org.ywzj.rvp.network;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** 服务端下发的本车各雷达当前被方块遮挡的目标 ID 名单。 */
public record S2CRadarOcclusion(ResourceLocation dimension, int observerId, Map<String, Set<Integer>> occludedByRadar) {
    public static final int INTERVAL_TICKS = 10;
    /** 单份快照支持的接收通道上限，含当前反辐射预选。 */
    public static final int MAX_RADARS = 64;

    /** 预选接收机的遮挡名单按辐射源索引分开，沿用现有名单格式，无需更改网络协议。 */
    public static String armReceiverKey(int emitterIndex) {
        return "@rvp:arm/" + emitterIndex;
    }

    public S2CRadarOcclusion {
        Map<String, Set<Integer>> copy = new HashMap<>();
        occludedByRadar.forEach((radarId, ids) -> copy.put(radarId, Set.copyOf(ids)));
        occludedByRadar = Map.copyOf(copy);
    }

    public static void encode(S2CRadarOcclusion message, FriendlyByteBuf buffer) {
        buffer.writeResourceLocation(message.dimension());
        buffer.writeVarInt(message.observerId());
        buffer.writeVarInt(message.occludedByRadar().size());
        message.occludedByRadar().forEach((radarId, ids) -> {
            buffer.writeUtf(radarId, 128);
            buffer.writeVarInt(ids.size());
            for (int id : ids) {
                buffer.writeVarInt(id);
            }
        });
    }

    public static S2CRadarOcclusion decode(FriendlyByteBuf buffer) {
        ResourceLocation dimension = buffer.readResourceLocation();
        int observerId = buffer.readVarInt();
        int radarCount = buffer.readVarInt();
        if (observerId < 0 || radarCount < 0 || radarCount > MAX_RADARS) {
            throw new DecoderException("Invalid radar occlusion header");
        }
        Map<String, Set<Integer>> result = new HashMap<>();
        for (int i = 0; i < radarCount; i++) {
            String radarId = buffer.readUtf(128);
            if (radarId.isBlank() || result.containsKey(radarId)) {
                throw new DecoderException("Invalid radar occlusion radar id");
            }
            int targetCount = buffer.readVarInt();
            if (targetCount < 0 || targetCount > buffer.readableBytes()) {
                throw new DecoderException("Invalid radar occlusion count: " + targetCount);
            }
            Set<Integer> ids = new HashSet<>();
            for (int j = 0; j < targetCount; j++) {
                int targetId = buffer.readVarInt();
                if (targetId < 0 || !ids.add(targetId)) {
                    throw new DecoderException("Invalid radar occlusion target: " + targetId);
                }
            }
            result.put(radarId, Set.copyOf(ids));
        }
        return new S2CRadarOcclusion(dimension, observerId, result);
    }

    public static void handle(S2CRadarOcclusion message, Supplier<NetworkEvent.Context> context) {
        context.get().setPacketHandled(true);
        org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.acceptRadarOcclusion(message);
    }
}

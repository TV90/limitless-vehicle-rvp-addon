package org.ywzj.rvp.network;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.NetworkEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 本车雷达共用的服务端目标快照。高度只供相控阵使用，朝向和舱门供所有扫描模式使用。
 * 两张表独立编码，缺少地形高度不会吞掉开舱或关舱事件。
 * @param dimension 当前世界
 * @param observerId 雷达载具实体编号
 * @param heights 目标实体编号到包围盒中心离地高度（格）
 * @param aspects 具有 RCS 配置的目标实体编号到本轮完整状态
 */
public record S2CRadarTargetHeights(ResourceLocation dimension, int observerId, Map<Integer, Float> heights,
                                    Map<Integer, Aspect> aspects) {
    /** 随原有高度采样发送，不另开广播循环。 */
    public static final int INTERVAL_TICKS = 5;

    /** 车型用于核对广播副本，航向单位为度。开启的弹舱用部件索引表示，空表代表全关。 */
    public record Aspect(ResourceLocation vehicleId, float yaw, List<Integer> openBays) {
        public Aspect {
            openBays = List.copyOf(openBays);
        }
    }

    public S2CRadarTargetHeights {
        heights = Map.copyOf(heights);
        aspects = Map.copyOf(aspects);
    }

    public static void encode(S2CRadarTargetHeights message, FriendlyByteBuf buffer) {
        buffer.writeResourceLocation(message.dimension());
        buffer.writeVarInt(message.observerId());
        buffer.writeVarInt(message.heights().size());
        message.heights().forEach((id, height) -> {
            buffer.writeVarInt(id);
            buffer.writeFloat(height);
        });
        buffer.writeVarInt(message.aspects().size());
        message.aspects().forEach((id, state) -> {
            buffer.writeVarInt(id);
            buffer.writeResourceLocation(state.vehicleId());
            buffer.writeFloat(state.yaw());
            buffer.writeVarInt(state.openBays().size());
            for (int index : state.openBays()) buffer.writeVarInt(index);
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
        int n = buffer.readVarInt();
        // 每个目标至少需要编号、车型长度、朝向和开舱数量，不能按不可信计数直接分配。
        if (n < 0 || n > buffer.readableBytes() / (3 + Float.BYTES)) {
            throw new DecoderException("Invalid radar aspect count: " + n);
        }
        Map<Integer, Aspect> aspects = new HashMap<>();
        for (int i = 0; i < n; i++) {
            int id = buffer.readVarInt();
            ResourceLocation vehicleId = buffer.readResourceLocation();
            float yaw = buffer.readFloat();
            int size = buffer.readVarInt();
            if (id < 0 || aspects.containsKey(id) || !Float.isFinite(yaw)
                    || size < 0 || size > buffer.readableBytes()) {
                throw new DecoderException("Invalid radar aspect for target " + id);
            }
            var bays = new java.util.ArrayList<Integer>();
            for (int j = 0; j < size; j++) {
                int index = buffer.readVarInt();
                if (index < 0) throw new DecoderException("Invalid radar bay index: " + index);
                bays.add(index);
            }
            aspects.put(id, new Aspect(vehicleId, yaw, bays));
        }
        return new S2CRadarTargetHeights(dimension, observerId, heights, aspects);
    }

    public static void handle(S2CRadarTargetHeights message, Supplier<NetworkEvent.Context> context) {
        context.get().setPacketHandled(true);
        org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess.acceptRadarTargetHeights(message);
    }
}

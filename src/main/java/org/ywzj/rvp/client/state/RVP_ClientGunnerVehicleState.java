package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.entity.gunner.ai.profile.RVP_EnumGunnerFaction;
import org.ywzj.rvp.network.S2CGunnerVehicleSync;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.LinkedHashMap;
import java.util.Map;

/** 远距 Gunner 载具航向同步，只有独立环境读取配置阵营。 */
public final class RVP_ClientGunnerVehicleState {
    /** 阵营缓存所属维度。 */
    @Nullable
    private static ResourceLocation dimension;
    /** 仅保留独立环境已加载实体的配置阵营。 */
    private static final Map<Integer, RVP_EnumGunnerFaction> ENTRIES = new LinkedHashMap<>();

    private RVP_ClientGunnerVehicleState() {}

    public static void applySnapshot(S2CGunnerVehicleSync msg) {
        var level = Minecraft.getInstance().level;
        // 局内只应用本批航向，阵营从观察者战术快照读取。
        if (!RVP_ClientIff.accept(level, msg.dimension, msg.scope)) return;
        dimension = msg.dimension;
        ENTRIES.clear();
        for (S2CGunnerVehicleSync.Entry entry : msg.entries) {
            if (!msg.scope.managed()) ENTRIES.put(entry.entityId(), entry.faction());
            Entity entity = level.getEntity(entry.entityId());
            if (entity instanceof AbstractVehicle vehicle) {
                vehicle.setYRot(entry.yRot());
                vehicle.setXRot(entry.xRot());
                vehicle.yRotO = entry.yRot();
                vehicle.xRotO = entry.xRot();
            }
        }
    }

    /**
     * 查询远程载具的 Gunner 阵营；非远程 / 未知返回 null。
     */
    @Nullable
    public static RVP_EnumGunnerFaction getFaction(AbstractVehicle vehicle) {
        return ENTRIES.get(vehicle.getId());
    }

    public static void clientTick() {
        Minecraft mc = Minecraft.getInstance();
        Level level = mc.level;
        if (level == null) {
            clear();
            return;
        }
        ResourceLocation current = level.dimension().location();
        if (dimension != null && !dimension.equals(current)) {
            clear();
            return;
        }
        // 清理已不存在的实体条目，避免残留过期阵营
        ENTRIES.keySet().removeIf(entityId -> level.getEntity(entityId) == null);
    }

    public static void clear() {
        dimension = null;
        ENTRIES.clear();
    }
}

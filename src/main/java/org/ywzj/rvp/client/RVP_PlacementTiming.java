package org.ywzj.rvp.client;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.slf4j.Logger;
import org.ywzj.vehicle.api.entity.ICustomVehicle;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.item.FigureBoxItem;
import org.ywzj.vehicle.item.VehicleSpawnItem;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** 可选的客户端放置计时。只观察本地操作与已有渲染标记，不触发模型读取、不发包。 */
public final class RVP_PlacementTiming {
    // 只在启用诊断时输出逐次样本。
    private static final Logger LOGGER = LogUtils.getLogger();
    // 失配或一直在视野外的放置单独报告，不混入成功样本。
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(10);
    // 只在客户端线程访问，退出世界清空。
    private final List<Sample> pending = new ArrayList<>();

    // Forge 在 readSpawnData 之前派发入场事件，必须等到帧末再按配置 ID 配对。
    private final List<Arrival> arrivals = new ArrayList<>();

    /** 接收时间及尚待填充生成数据的客户端实体。 */
    private record Arrival(long received, AbstractVehicle vehicle) {}

    private static final class Sample {
        // 右键时刻、载具配置 ID 和玩家位置，用来配对附近新生成的同型载具。
        final long start = System.nanoTime();
        final ResourceLocation type;
        final Vec3 origin;
        // 入场事件早于模型构建，时间差包含生成数据解析与绘制。
        long joined;
        AbstractVehicle vehicle;

        Sample(ResourceLocation type, Vec3 origin) {
            this.type = type;
            this.origin = origin;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onUse(PlayerInteractEvent.RightClickItem event) {
        if (!event.getLevel().isClientSide() || event.getEntity() != Minecraft.getInstance().player) return;
        var type = heldType(event.getItemStack());
        if (type != null) pending.add(new Sample(type, event.getEntity().position()));
    }

    /** 计时和预加载统一读取放置道具标记，避免修改物品 NBT。 */
    public static @Nullable ResourceLocation heldType(ItemStack stack) {
        return heldId(stack, false);
    }

    /** 手办箱若保存了涂装，应保护并预热对应的显示资源。放置计时仍按车型匹配实体。 */
    public static @Nullable ResourceLocation heldDisplay(ItemStack stack) {
        return heldId(stack, true);
    }

    private static @Nullable ResourceLocation heldId(ItemStack stack, boolean display) {
        var tag = stack.getTag();
        if (tag == null) return null;
        // 放置道具和手办箱分别保存直接 ID 和完整实体数据。
        if (stack.getItem() instanceof FigureBoxItem) tag = tag.getCompound(FigureBoxItem.ENTITY_DATA);
        else if (!(stack.getItem() instanceof VehicleSpawnItem)) return null;
        if (display && tag.contains(ICustomVehicle.TAG_VEHICLE_DISPLAY_ID)) {
            var variant = ResourceLocation.tryParse(tag.getString(ICustomVehicle.TAG_VEHICLE_DISPLAY_ID));
            if (variant != null) return variant;
        }
        if (!tag.contains(ICustomVehicle.TAG_VEHICLE_ID)) return null;
        return ResourceLocation.tryParse(tag.getString(ICustomVehicle.TAG_VEHICLE_ID));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onJoin(EntityJoinLevelEvent event) {
        if (!event.getLevel().isClientSide() || !(event.getEntity() instanceof AbstractVehicle vehicle)
                || event.getLevel() != Minecraft.getInstance().level) return;
        if (!pending.isEmpty()) arrivals.add(new Arrival(System.nanoTime(), vehicle));
    }

    private void match(Arrival arrival) {
        // 无服务端请求号，优先匹配最近一次点击。联机同时同地放同型号时仅供估算。
        long now = arrival.received();
        AbstractVehicle vehicle = arrival.vehicle();
        for (int i = pending.size() - 1; i >= 0; i--) {
            Sample sample = pending.get(i);
            if (sample.vehicle == null && now >= sample.start && now - sample.start < TIMEOUT
                    && sample.type.equals(vehicle.getVehicleId()) && sample.origin.distanceToSqr(vehicle.position()) <= 100) {
                sample.joined = now;
                sample.vehicle = vehicle;
                return;
            }
        }
    }

    @SubscribeEvent
    public void onFrame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || pending.isEmpty()) return;
        long now = System.nanoTime();
        arrivals.forEach(this::match);
        arrivals.clear();
        pending.removeIf(sample -> {
            // 本体 VehicleRender 在模型、部件提交成功后才写入 lastRenderTime。
            if (sample.vehicle != null && sample.vehicle.lastRenderTime > 0) {
                LOGGER.info("RVP placement {} entity={} joinMs={} frameMs={} totalMs={}", sample.type,
                        sample.vehicle.getId(), TimeUnit.NANOSECONDS.toMillis(sample.joined - sample.start),
                        TimeUnit.NANOSECONDS.toMillis(now - sample.joined), TimeUnit.NANOSECONDS.toMillis(now - sample.start));
                return true;
            }
            if (now - sample.start < TIMEOUT) return false;
            LOGGER.info("RVP placement {} timeout joined={}", sample.type, sample.vehicle != null);
            return true;
        });
    }

    @SubscribeEvent
    public void onUnload(LevelEvent.Unload event) {
        if (event.getLevel().isClientSide()) {
            pending.clear();
            arrivals.clear();
        }
    }
}

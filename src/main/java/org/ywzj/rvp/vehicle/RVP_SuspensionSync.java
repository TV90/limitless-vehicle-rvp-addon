package org.ywzj.rvp.vehicle;

import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.network.PacketDistributor;
import org.ywzj.rvp.config.RVP_CommonConfig;
import org.ywzj.rvp.drive.RVP_DriveServer;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CSuspensionFrame;
import org.ywzj.rvp.mixin.accessor.BaseVehicleDataAccessor;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.part.PartUnitEntry;
import org.ywzj.vehicle.custom.part.PartUnitType;
import org.ywzj.vehicle.custom.part.PartUnitTypes;
import org.ywzj.vehicle.custom.part.data.SuspensionUnitData;
import org.ywzj.vehicle.custom.sync.PartUnitSyncData;
import org.ywzj.vehicle.custom.sync.SyncDataEntry;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.network.Channel;
import org.ywzj.vehicle.network.message.ServerEntityDataUpdate;
import org.ywzj.vehicle.vehicle.part.SuspensionUnit;

import java.util.ArrayList;
import java.util.List;

/** 首次跟踪保留本体全量。共享出口驾驶时只合并同车同刻的标准悬挂字段。 */
public final class RVP_SuspensionSync extends PartUnitSyncData {
    /** 保留本体构造时注册的全部字段及其版本。 */
    private final PartUnitSyncData original;
    /** 读取本轮所属车辆的物理刻和当前驾驶关系。 */
    private final AbstractVehicle car;
    /** 基准只属于当前轮，部件重建即失效。 */
    private final RVP_SuspensionDelta delta = new RVP_SuspensionDelta();
    /** 上一轮增量是否启用了过滤。 */
    private boolean enabled;

    private RVP_SuspensionSync(SuspensionUnit<?> wheel, PartUnitSyncData original) {
        super(wheel);
        this.original = original;
        this.car = wheel.getVehicle();
    }

    /** 只替换本体标准悬挂的创建入口，保留原 ID、数据和部件索引。 */
    public static void install(Iterable<ResourceLocation> vehicles) {
        var base = PartUnitTypes.SUSPENSION;
        var type = new PartUnitType<>(base.id(), base.dataSerializer(),
                (int index, AbstractVehicle car, SuspensionUnitData data) -> car.level().isClientSide()
                        ? base.factory().create(index, car, data) : new ServerWheel(index, car, data));
        for (var id : vehicles) {
            // 从当前资源索引读取模板，重复重载时不再包装替换过的工厂。
            var vehicle = CommonAssetsManager.vehicleDataManager().getVehicleData(id).orElse(null);
            if (vehicle == null) continue;
            var parts = ((BaseVehicleDataAccessor) (Object) vehicle).ywzj_rvp$getParts();
            for (int i = 0; i < parts.size(); i++) {
                var part = parts.get(i);
                if (part.type() == base && part.data() instanceof SuspensionUnitData data)
                    parts.set(i, new PartUnitEntry<>(type, data));
            }
        }
    }

    private static final class ServerWheel extends SuspensionUnit<SuspensionUnitData> {
        ServerWheel(int index, AbstractVehicle car, SuspensionUnitData data) {
            super(index, car, data);
            // 悬挂构造已完成五个字段的注册，保留原容器作为唯一取值来源。
            syncData = new RVP_SuspensionSync(this, syncData);
        }
    }

    @Override public void tick() {
        var wheels = car.getSuspensionUnits();
        // 0.6.3 按 partUnits 顺序逐轮 simulate 后调用 tick，末轮才具备所有本刻样本。
        if (wheels.size() < 2 || wheels.size() > S2CSuspensionFrame.MAX_WHEELS
                || !RVP_CommonConfig.filterSuspensionTravel() || !RVP_DriveServer.sharingMotion(car)
                || !(wheels.get(wheels.size() - 1).getSyncData() instanceof RVP_SuspensionSync last)) {
            super.tick();
            return;
        }
        if (last != this) return;
        var updates = new ArrayList<S2CSuspensionFrame.Wheel>();
        var target = PacketDistributor.TRACKING_ENTITY.with(() -> car);
        for (var wheel : wheels) {
            if (!(wheel.getSyncData() instanceof RVP_SuspensionSync sync)) continue;
            // 逐轮只消费一次脏标记，保留实际接地变化及原始版本。
            var fields = sync.packDirty(false);
            if (fields.isEmpty()) continue;
            if (fields.get(0).index() == 3 && (fields.size() == 1 || fields.size() == 2 && fields.get(1).index() == 4)) {
                updates.add(new S2CSuspensionFrame.Wheel(wheel.getIndex(), fields.get(0),
                        fields.size() == 2 ? fields.get(1) : null));
            } else {
                // 损伤、脱离、全量及其他字段一律保留本体消息。
                Channel.CHANNEL.send(target, new ServerEntityDataUpdate(car.getId(), wheel.getIndex(), fields));
            }
        }
        if (updates.size() == 1) {
            var w = updates.get(0);
            Channel.CHANNEL.send(target, new ServerEntityDataUpdate(car.getId(), w.part(), w.fields()));
        } else if (!updates.isEmpty()) {
            RVP_Network.CHANNEL.send(target, new S2CSuspensionFrame(car.getId(), car.getUUID(), updates));
        }
    }

    @Override
    public List<SyncDataEntry<?>> packDirty(boolean force) {
        // 单人全量不会消费本体的脏标记，也不能替其他观察者确认行程。
        var entries = original.packDirty(force);
        if (force) {
            if (enabled) delta.includeFull(entries);
            return entries;
        }
        boolean filter = RVP_CommonConfig.filterSuspensionTravel();
        if (enabled != filter) {
            // 两个方向切换都用当前完整状态重新建基准，不能沿用关闭期间的旧行程。
            enabled = filter;
            delta.reset();
            entries = original.packDirty(true);
        }
        if (enabled) {
            // 只对当前共享出口的驾驶车辆合并纯行程。未配对或离座时立即按原规则交付。
            delta.filter(entries, car.tickCount, RVP_DriveServer.sharingMotion(car));
        }
        return entries;
    }
}

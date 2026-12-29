package org.ywzj.rvp.vehicle;

import com.google.gson.JsonElement;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.config.RVP_CommonConfig;
import org.ywzj.rvp.mixin.accessor.BaseVehicleDataAccessor;
import org.ywzj.vehicle.api.event.VehicleFireEvent;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.part.PartUnitEntry;
import org.ywzj.vehicle.custom.part.PartUnitType;
import org.ywzj.vehicle.custom.part.PartUnitTypes;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.sync.PartUnitSyncData;
import org.ywzj.vehicle.custom.sync.SyncDataEntry;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.List;
import java.util.Map;

/** 沿用本体广播和首次跟踪全量，只在编码前筛选标准武器站的两个目标角。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID)
public final class RVP_AimSync extends PartUnitSyncData {
    // 原容器保留装配时注册的武器、弹药和角度字段及版本。
    private final PartUnitSyncData original;
    // 以服务端载具刻限定校正时间。
    private final AbstractVehicle car;
    // 每站各自维护两个独立的广播基准，父子站不能共用。
    private final RVP_AimDelta pitch = new RVP_AimDelta(3);
    private final RVP_AimDelta yaw = new RVP_AimDelta(4);
    // 新观察者拿到单人全量后，下一次公共增量需对齐所有人。
    private boolean align = true;

    private RVP_AimSync(WeaponUnit unit, PartUnitSyncData original) {
        super(unit);
        this.original = original;
        this.car = unit.getVehicle();
    }

    public static void install(Map<ResourceLocation, JsonElement> resources) {
        // 保留原 ID 和数据解析器，自动武器站及其他自定义工厂不变。
        var base = PartUnitTypes.WEAPON;
        var factory = new PartUnitType<>(base.id(), base.dataSerializer(),
                (int index, AbstractVehicle car, WeaponUnitData data) -> car.level().isClientSide()
                        ? base.factory().create(index, car, data) : new SyncedWeapon(index, car, data));
        for (var id : resources.keySet()) {
            // 复用重载已发布的模板，按实际装配创建独立状态。
            var vehicle = CommonAssetsManager.vehicleDataManager().getVehicleData(id).orElse(null);
            if (vehicle == null) continue;
            // 按子站 ID 读取接管席位，原所属席位由本体装配关系确定。
            var fallback = RVP_FallbackWeaponUnit.bindings(resources.get(id));
            var parts = ((BaseVehicleDataAccessor) (Object) vehicle).ywzj_rvp$getParts();
            for (int i = 0; i < parts.size(); i++) {
                var part = parts.get(i);
                if (part.type() != base || !(part.data() instanceof WeaponUnitData data)) continue;
                String seat = fallback.get(data.getId());
                if (seat != null && !data.isSeat()) {
                    // 只为显式配置的非座位部件创建接管站。
                    var type = new PartUnitType<>(base.id(), base.dataSerializer(),
                            (int index, AbstractVehicle car, WeaponUnitData unit) ->
                                    new RVP_FallbackWeaponUnit(index, car, unit, seat));
                    parts.set(i, new PartUnitEntry<>(type, data));
                } else {
                    parts.set(i, new PartUnitEntry<>(factory, data));
                }
            }
        }
    }

    static class SyncedWeapon extends WeaponUnit {
        SyncedWeapon(int index, AbstractVehicle vehicle, WeaponUnitData data) {
            super(index, vehicle, data);
        }

        @Override public void combineAndInit(Map<String, PartUnit<?>> parts, AbstractVehicle vehicle) {
            // 必须等本体及 RVP 分组武器注册完字段再包装。
            super.combineAndInit(parts, vehicle);
            if (!vehicle.level().isClientSide()) syncData = new RVP_AimSync(this, syncData);
        }

        @Override public void setOwner(LivingEntity owner) {
            // 本体负责席位归属。移交时结清本武器站和关联子站的微差。
            super.setOwner(owner);
            alignStations(this);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void beforeFire(VehicleFireEvent.Pre event) {
        // 在方向机限位和开火资格检查之后、实际射击之前刷新观察者角度。
        if (!event.isClientSide()) alignStations(event.getWeapon().getWeaponUnit().getRootParentWeaponUnit());
    }

    private static void alignStations(WeaponUnit root) {
        alignNow(root);
        for (var child : root.getSubWeaponUnits()) alignNow(child);
    }

    private static void alignNow(WeaponUnit unit) {
        if (unit.getSyncData() instanceof RVP_AimSync sync) {
            sync.align = true;
            // 沿用本体当前跟踪集合。无变化且无待补角度时不会产生额外消息。
            sync.tick();
        }
    }

    @Override public List<SyncDataEntry<?>> packDirty(boolean force) {
        var entries = original.packDirty(force);
        if (force) {
            // 首次和重新跟踪取当前真值，不消费其他接收者尚未获得的更新。
            align = true;
            return entries;
        }
        boolean flush = align || !RVP_CommonConfig.filterWeaponAim();
        pitch.update(entries, car.tickCount, flush);
        yaw.update(entries, car.tickCount, flush);
        align = false;
        return entries;
    }
}

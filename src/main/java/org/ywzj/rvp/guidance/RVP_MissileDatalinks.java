package org.ywzj.rvp.guidance;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.entity.projectile.RVP_MissileEntity;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 每辆发射载具的同一武器共用链路，实弹和虚拟飞行沿用同一份分配。 */
@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_MissileDatalinks {
    private static final String NBT_KEY = "rvpMissileDatalink";
    private static final Map<ServerLevel, LevelLinks> LEVELS = new IdentityHashMap<>();

    private RVP_MissileDatalinks() {}

    /** 只读查询物理弹与虚拟弹共享的计数。未配置限额时返回 -1，供武器栏隐藏该行。 */
    public static int remaining(ServerLevel level, UUID source, RVP_WeaponData weapon) {
        // 与登记时使用相同的载具实例和弹种 ID，查看 HUD 不创建空池。
        int limit = weapon.getGuidanceData().getDatalinkLimit();
        if (limit <= 0 || weapon.getWeaponId() == null) return -1;
        LevelLinks links = LEVELS.get(level);
        if (links == null || links.pools.isEmpty()) return limit;
        Pool pool = links.pools.get(new PoolKey(source, weapon.getWeaponId()));
        return pool == null ? limit : pool.remaining();
    }

    public static void registerLaunch(RVP_BaseBullet missile) {
        register(missile, true);
    }

    public static void registerExisting(RVP_BaseBullet missile) {
        register(missile, false);
    }

    private static void register(RVP_BaseBullet bullet, boolean newLaunch) {
        if (!(bullet instanceof RVP_MissileEntity missile) ||
                !(missile.level() instanceof ServerLevel level) || missile.getRvpData() == null) return;
        var weapon = missile.getRvpData();
        var guidance = weapon.getGuidanceData();
        int limit = guidance.getDatalinkLimit();
        if (limit == 0) return;

        Flight flight = missile.datalinkFlight();
        if (flight.pool != null || flight.role == Role.RELEASED) return;
        var type = guidance.getGuidanceType();
        if (missile.hasTerminalSeekerCaptured()
                || ((type == RVP_EnumGuidanceType.ARH || type == RVP_EnumGuidanceType.AIR)
                && missile.hasAutonomousSeekerCatch())
                || (newLaunch && type == RVP_EnumGuidanceType.ARH && !missile.rvp$hasActiveSeekerDesignation())
                || (newLaunch && type == RVP_EnumGuidanceType.AIR
                && !missile.rvp$hasActiveSeekerSupportForDesignatedTarget())) {
            flight.role = Role.RELEASED;
            return;
        }
        ResourceLocation weaponId = weapon.getWeaponId();
        if (weaponId == null) weaponId = missile.getWeaponId();
        if (weaponId == null) return;
        LevelLinks links = LEVELS.computeIfAbsent(level, ignored -> new LevelLinks());
        if (flight.source == null) {
            Entity launcher = missile.getShooterVehicle();
            if (launcher == null) launcher = missile.getOwner();
            if (launcher == null) return;
            flight.source = launcher.getUUID();
            flight.launchTick = level.getGameTime() - (newLaunch ? 0 : missile.getFlightTickCount());
            flight.launchOrder = ++links.lastLaunchOrder;
            flight.role = Role.PRIMARY;
        } else {
            links.lastLaunchOrder = Math.max(links.lastLaunchOrder, flight.launchOrder);
        }
        PoolKey key = new PoolKey(flight.source, weaponId);
        flight.level = level;
        flight.key = key;
        links.pools.computeIfAbsent(key, ignored -> new Pool(limit)).add(flight);
    }

    public static void releaseToSeeker(RVP_BaseBullet bullet) {
        if (!(bullet instanceof RVP_MissileEntity) || bullet.level().isClientSide()
                || bullet.getRvpData() == null || bullet.getRvpData().getGuidanceData().getDatalinkLimit() == 0) return;
        Flight flight = bullet.datalinkFlight();
        flight.role = Role.RELEASED;
        unregister(bullet);
    }

    public static void unregister(RVP_BaseBullet bullet) {
        if (bullet == null) return;
        Flight flight = bullet.datalinkFlight();
        Pool pool = flight.pool;
        if (pool == null) return;
        pool.remove(flight);
        LevelLinks links = LEVELS.get(flight.level);
        if (links != null && pool.flights.isEmpty()) links.pools.remove(flight.key, pool);
        flight.level = null;
        flight.key = null;
    }

    /** 配置重载或轨迹重建时替换计算对象，避免同一发弹短暂占用两条链路。 */
    public static void replaceVirtualEntity(RVP_MissileEntity previous, RVP_MissileEntity replacement) {
        Flight oldFlight = previous.datalinkFlight();
        Flight newFlight = replacement.datalinkFlight();
        int limit = replacement.getRvpData().getGuidanceData().getDatalinkLimit();
        Pool pool = oldFlight.pool;
        if (pool == null || limit == 0) {
            unregister(previous);
            if (limit == 0) newFlight.role = Role.PRIMARY;
            registerExisting(replacement);
            return;
        }
        newFlight.level = oldFlight.level;
        newFlight.key = oldFlight.key;
        newFlight.role = oldFlight.role;
        oldFlight.level = null;
        oldFlight.key = null;
        pool.replace(oldFlight, newFlight, limit);
    }

    @SubscribeEvent
    public static void onLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getEntity() instanceof RVP_MissileEntity missile && !missile.isVirtualizingMidcourse()) {
            unregister(missile);
        }
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() instanceof ServerLevel level) LEVELS.remove(level);
    }

    enum Role { PRIMARY, RESERVE, WAITING, RELEASED }

    private record PoolKey(UUID source, ResourceLocation weapon) {}

    private static final class LevelLinks {
        final Map<PoolKey, Pool> pools = new HashMap<>();
        long lastLaunchOrder;
    }

    static final class Pool {
        private static final Comparator<Flight> PRIORITY = Comparator
                .comparing((Flight flight) -> flight.role)
                .thenComparing(Comparator.comparingLong((Flight flight) -> flight.launchTick).reversed())
                .thenComparing(Comparator.comparingLong((Flight flight) -> flight.launchOrder).reversed());

        private int limit;
        private final List<Flight> flights = new ArrayList<>();

        Pool(int limit) {
            this.limit = limit;
        }

        /** 等待中的条目排在占用者之后，队列再长也只显示零条空闲。 */
        int remaining() {
            return Math.max(0, limit - flights.size());
        }

        void add(Flight flight) {
            flights.add(flight);
            flight.pool = this;
            allocate();
        }

        void remove(Flight flight) {
            flights.remove(flight);
            flight.pool = null;
            allocate();
        }

        void replace(Flight previous, Flight replacement, int limit) {
            flights.set(flights.indexOf(previous), replacement);
            previous.pool = null;
            replacement.pool = this;
            this.limit = limit;
            allocate();
        }

        private void allocate() {
            flights.sort(PRIORITY);
            for (int index = 0; index < flights.size(); index++) {
                Flight flight = flights.get(index);
                if (index >= limit) {
                    flight.role = Role.WAITING;
                } else if (flight.role == Role.WAITING) {
                    flight.role = Role.RESERVE;
                }
            }
        }
    }

    public static final class Flight {
        private UUID source;
        private long launchTick;
        long launchOrder;
        Role role = Role.PRIMARY;
        private ServerLevel level;
        private PoolKey key;
        private Pool pool;

        public boolean isWaiting() {
            return role == Role.WAITING;
        }

        public boolean allowsRelay() {
            return role != Role.WAITING && role != Role.RELEASED;
        }

        public void save(CompoundTag tag) {
            if (source == null && role != Role.RELEASED) return;
            CompoundTag state = new CompoundTag();
            if (source != null) state.putUUID("source", source);
            state.putLong("launchTick", launchTick);
            state.putLong("launchOrder", launchOrder);
            state.putString("role", role.name());
            tag.put(NBT_KEY, state);
        }

        public void load(CompoundTag tag) {
            if (pool != null || !tag.contains(NBT_KEY, CompoundTag.TAG_COMPOUND)) return;
            CompoundTag state = tag.getCompound(NBT_KEY);
            source = state.hasUUID("source") ? state.getUUID("source") : null;
            launchTick = state.getLong("launchTick");
            launchOrder = state.getLong("launchOrder");
            try {
                role = Role.valueOf(state.getString("role"));
            } catch (IllegalArgumentException ignored) {
                role = Role.PRIMARY;
            }
        }
    }
}

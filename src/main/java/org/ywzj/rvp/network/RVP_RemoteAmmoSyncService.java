package org.ywzj.rvp.network;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.iff.RVP_IffService;
import org.ywzj.rvp.iff.RVP_TacticalVisibility;
import org.ywzj.rvp.iff.api.RVP_EnumIffRelation;
import org.ywzj.rvp.iff.api.RVP_IffApi;
import org.ywzj.rvp.iff.api.RVP_IffIdentity;
import org.ywzj.rvp.iff.api.RVP_IffMatch;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

import java.util.ArrayList;
import java.util.List;

@Mod.EventBusSubscriber(modid = RVP_MOD.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class RVP_RemoteAmmoSyncService {

    private static final double SYNC_RANGE = 6144.0;
    private static final int SYNC_INTERVAL_TICKS = 5;

    private RVP_RemoteAmmoSyncService() {}

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        if (event.getServer().getTickCount() % SYNC_INTERVAL_TICKS != 0) {
            return;
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            if (level.players().isEmpty()) continue;
            // 同一世界只收集一次身份，不为每位观察者重复枚举大范围区块。
            var match = RVP_IffApi.findMatch(level);
            var candidates = collect(level, match);
            for (ServerPlayer player : level.players()) {
                if (player.isSpectator()) continue;
                var msg = buildSnapshot(player, match, candidates);
                RVP_Network.CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), msg);
            }
        }
    }

    /** @param bullet 本批已加载对象 @param identity 对局确认的历史身份，独立环境为空 */
    private record Candidate(RVP_BaseBullet bullet, RVP_IffIdentity identity) {}

    private static List<Candidate> collect(ServerLevel level, RVP_IffMatch match) {
        List<Candidate> candidates = new ArrayList<>();
        for (Entity entity : level.getEntities().getAll()) {
            if (entity instanceof RVP_BaseBullet bullet && !bullet.isRemoved() && shouldSync(bullet)) {
                // 保持原有类型范围，身份只在本次同步内复用。
                candidates.add(new Candidate(bullet, RVP_IffApi.identityOf(match, bullet)));
            }
        }
        // 虚拟中段沿用原弹编号和权威计算对象，不从纯视觉包推导战术位置。
        for (var missile : org.ywzj.rvp.virtualflight.server.RVP_VirtualMissileManager.targets(level)) {
            if (shouldSync(missile)) candidates.add(new Candidate(missile, RVP_IffApi.identityOf(match, missile)));
        }
        return candidates;
    }

    /** 单观察者取样，与定时发布使用相同的坐标过滤。 */
    public static S2CRemoteAmmoSnapshot buildSnapshot(ServerPlayer player) {
        var match = RVP_IffApi.findMatch(player.serverLevel());
        return buildSnapshot(player, match, collect(player.serverLevel(), match));
    }

    private static S2CRemoteAmmoSnapshot buildSnapshot(ServerPlayer player, RVP_IffMatch match, List<Candidate> candidates) {
        S2CRemoteAmmoSnapshot msg = new S2CRemoteAmmoSnapshot();
        msg.dimension = player.serverLevel().dimension().location();
        // 在组装带坐标的条目前一次性收集该观察者的有效情报。
        var access = RVP_TacticalVisibility.forViewer(player, match);
        msg.scope = RVP_TacticalRevealSyncService.scope(player, access.viewer());
        AABB rangeBox = player.getBoundingBox().inflate(SYNC_RANGE);
        List<S2CRemoteAmmoSnapshot.Entry> entries = new ArrayList<>();
        for (var candidate : candidates) {
            var bullet = candidate.bullet();
            if (!rangeBox.intersects(bullet.getBoundingBox())) continue;
            // 过滤和分类复用同一次解析，绝不发送未获授权的坐标。
            var relation = match == null ? null : RVP_IffService.relation(player, access.viewer(), bullet, candidate.identity());
            if (!access.canSee(bullet, relation)) continue;
            var affiliation = classify(player, bullet, relation);
            // 虚拟中段只补本人弹药，不扩大其他观察者原有地图范围。
            if (bullet.isVirtualMidcourseTarget() && affiliation != S2CRemoteAmmoSnapshot.Affiliation.OWN) continue;
            entries.add(toEntry(access, bullet, affiliation));
        }
        msg.entries = entries;
        return msg;
    }

    private static boolean shouldSync(RVP_BaseBullet bullet) {
        RVP_EnumWeaponKind kind = bullet.getWeaponKind();
        return kind == RVP_EnumWeaponKind.MISSILE
                || kind == RVP_EnumWeaponKind.ROCKET
                || kind == RVP_EnumWeaponKind.BOMB;
    }

    private static S2CRemoteAmmoSnapshot.Entry toEntry(RVP_TacticalVisibility.Access access, RVP_BaseBullet bullet,
                                                        S2CRemoteAmmoSnapshot.Affiliation affiliation) {
        // 只读取本弹真实跟踪对象，不能把发射站新锁或失锁前指定的目标当作正在跟踪。
        Entity target = bullet.getTargetEntity();
        boolean tracking = target != null && target.isAlive();
        boolean own = affiliation == S2CRemoteAmmoSnapshot.Affiliation.OWN;
        // 对在跟目标单独核对位置权限，拒绝时同时隐藏编号和制导坐标。
        boolean visible = own && (!tracking || access.canSee(target));
        Vec3 guidancePos = visible ? bullet.getTargetPos() : null;
        if (visible && guidancePos == null) guidancePos = bullet.getLastGuidancePos();
        return new S2CRemoteAmmoSnapshot.Entry(
                bullet.getId(),
                bullet.getWeaponId(),
                resolveDisplayName(bullet),
                bullet.getWeaponKind(),
                affiliation,
                isGPSAmmo(bullet),
                bullet.getCurrentSpeed() * 72.0,
                bullet.getX(),
                bullet.getY(),
                bullet.getZ(),
                bullet.getYRot(),
                guidancePos,
                visible && tracking ? target.getId() : null,
                visible && tracking && bullet.isActiveRadarCatch()
        );
    }

    private static S2CRemoteAmmoSnapshot.Affiliation classify(ServerPlayer player, RVP_BaseBullet bullet, @Nullable RVP_EnumIffRelation relation) {
        // 对局身份包含历史归属，未知不能由原版队伍或本地来源覆盖。
        if (relation != null) return switch (relation) {
            case OWN -> S2CRemoteAmmoSnapshot.Affiliation.OWN;
            case FRIENDLY -> S2CRemoteAmmoSnapshot.Affiliation.FRIEND;
            case HOSTILE -> S2CRemoteAmmoSnapshot.Affiliation.HOSTILE;
            case UNKNOWN -> S2CRemoteAmmoSnapshot.Affiliation.UNKNOWN;
        };
        AbstractVehicle playerVehicle = player.getVehicle() instanceof AbstractVehicle vehicle ? vehicle : null;
        if (bullet.getOwner() == player || (playerVehicle != null && bullet.getShooterVehicle() == playerVehicle)) {
            return S2CRemoteAmmoSnapshot.Affiliation.OWN;
        }
        Entity owner = bullet.getOwner();
        if (isAllied(player, owner != null ? owner.getTeam() : bullet.getTeam())) {
            return S2CRemoteAmmoSnapshot.Affiliation.FRIEND;
        }
        return S2CRemoteAmmoSnapshot.Affiliation.HOSTILE;
    }

    private static boolean isAllied(Player player, @Nullable net.minecraft.world.scores.Team team) {
        return player.getTeam() != null && team != null && team.isAlliedTo(player.getTeam());
    }

    private static boolean isGPSAmmo(RVP_BaseBullet bullet) {
        if (bullet.getWeaponId() == null) {
            return false;
        }
        return CommonAssetsManager.vehicleWeaponManager().getIndex(bullet.getWeaponId())
                .map(index -> index.data() instanceof RVP_WeaponData weaponData
                        && weaponData.usesGuidanceType(RVP_EnumGuidanceType.GPS))
                .orElse(false);
    }

    private static String resolveDisplayName(RVP_BaseBullet bullet) {
        if (bullet.getWeaponId() == null) {
            return bullet.getType().getDescription().getString();
        }
        return CommonAssetsManager.vehicleWeaponManager().getIndex(bullet.getWeaponId())
                .map(index -> index.data().getName())
                .filter(name -> name != null && !name.isBlank())
                .orElse(bullet.getWeaponId().toString());
    }
}

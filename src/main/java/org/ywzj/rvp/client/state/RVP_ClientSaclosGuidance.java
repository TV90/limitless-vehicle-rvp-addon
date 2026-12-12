package org.ywzj.rvp.client.state;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.entity.projectile.RVP_BaseBullet;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
import org.ywzj.rvp.guidance.RVP_GuidanceActiveConfig;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;

/** 操作者 HUD 使用本地弹体的生效段，再按显示支持的类型及飞行刻范围判断。 */
public final class RVP_ClientSaclosGuidance {

    private RVP_ClientSaclosGuidance() {}

    public static boolean isOperatorGuiding(LocalPlayer player, Level level) {
        return findGuidingMissile(player, level) != null;
    }

    @Nullable
    public static RVP_BaseBullet findGuidingMissile(LocalPlayer player, Level level) {
        if (player == null || player.getVehicle() == null || player.level() != level
                || !(level instanceof net.minecraft.client.multiplayer.ClientLevel clientLevel)) {
            return null;
        }
        // O(实体) 遍历客户端已加载实体，替代 ±4096 立方体 getEntitiesOfClass（8192³，客户端掉帧）
        for (Entity entity : clientLevel.entitiesForRendering()) {
            if (!(entity instanceof RVP_BaseBullet bullet)
                    || !bullet.isAlive()
                    || bullet.position().distanceToSqr(player.position()) > 4096.0 * 4096.0) {
                continue;
            }
            // 普通生成包同步操作者，远距快照还可能提供载具。归属不明时等待同步。
            if (matchesOperator(player, player.getVehicle(), bullet.getOwner(), bullet.getShooterVehicle())
                    && isInSaclosPhase(bullet)) {
                return bullet;
            }
        }
        return null;
    }

    public static boolean isInSaclosPhase(RVP_BaseBullet bullet) {
        RVP_WeaponData data = resolveWeaponData(bullet);
        if (data == null) {
            return false;
        }
        // 普通弹体与显示代理都按本地交接标志读取操纵段，等待捕获时继续检查主段范围。
        RVP_GuidanceActiveConfig config = bullet.getGuidancePhaseState()
                .resolveEffectiveConfig(data, bullet.hasTerminalSeekerCaptured());
        if (config.tickRange() != null && !config.tickRange().contains(bullet.getFlightTickCount())) {
            return false;
        }
        RVP_EnumGuidanceType active = config.guidanceType();
        return active == RVP_EnumGuidanceType.LH
                || active == RVP_EnumGuidanceType.SALH
                || active == RVP_EnumGuidanceType.LBR;
    }

    /** 同车也可能有多名玩家。只有本人的实体引用才能建立本地 HUD 归属。 */
    static boolean matchesOperator(Entity player, @Nullable Entity vehicle, @Nullable Entity owner,
                                   @Nullable Entity sourceVehicle) {
        return player != null && vehicle != null && owner == player
                && (sourceVehicle == null || sourceVehicle == vehicle);
    }

    @Nullable
    public static RVP_WeaponData resolveWeaponData(RVP_BaseBullet bullet) {
        // 复用弹体的只读入口，客户端缺少发射配置时按同步的武器 ID 查索引。
        return bullet.getResolvedWeaponConfig();
    }
}

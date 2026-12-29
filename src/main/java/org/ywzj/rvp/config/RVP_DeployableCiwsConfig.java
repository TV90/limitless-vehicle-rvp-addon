package org.ywzj.rvp.config;

import com.google.gson.JsonObject;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.GsonHelper;

/**
 * 单个辅助载具候选的自动近防参数。未启用时部署快照中没有此项。
 * @param weaponUnitId 子车炮塔部件 ID
 * @param radius 以子车为圆心的水平半径（格）
 * @param burstTicks 点射持续刻数
 * @param cooldownTicks 点射间的停火刻数
 * @param toleranceDeg 炮口与预瞄点的最大偏角（度）
 */
public record RVP_DeployableCiwsConfig(String weaponUnitId, double radius, int burstTicks,
                                       int cooldownTicks, double toleranceDeg) {
    private static RVP_DeployableCiwsConfig checked(String id, double radius, int burst, int cooldown, double tolerance) {
        if (id.isBlank() || !Double.isFinite(radius) || radius <= 0 || burst <= 0 || cooldown < 0
                || !Double.isFinite(tolerance) || tolerance <= 0 || tolerance > 90) return null;
        return new RVP_DeployableCiwsConfig(id.trim(), radius, burst, cooldown, tolerance);
    }

    /** 显式启用，坏配置仅停用此功能。 */
    public static RVP_DeployableCiwsConfig parse(JsonObject option) {
        if (!option.has("auto_ciws") || !option.get("auto_ciws").isJsonObject()) return null;
        JsonObject c = option.getAsJsonObject("auto_ciws");
        try {
            if (!GsonHelper.getAsBoolean(c, "enabled", false)) return null;
            return checked(GsonHelper.getAsString(c, "weapon_unit_id", "turret"),
                    GsonHelper.getAsDouble(c, "radius", 384), GsonHelper.getAsInt(c, "burst_ticks", 20),
                    GsonHelper.getAsInt(c, "cooldown_ticks", 40), GsonHelper.getAsDouble(c, "aim_tolerance_deg", 2));
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    /** 不引入高度限值，进入边界即允许点射。 */
    public boolean contains(double dx, double dz) {
        return dx * dx + dz * dz <= radius * radius;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        tag.putString("unit", weaponUnitId);
        tag.putDouble("radius", radius);
        tag.putInt("burst", burstTicks);
        tag.putInt("cooldown", cooldownTicks);
        tag.putDouble("tolerance", toleranceDeg);
        return tag;
    }

    public static RVP_DeployableCiwsConfig load(CompoundTag tag) {
        return checked(tag.getString("unit"), tag.getDouble("radius"), tag.getInt("burst"),
                tag.getInt("cooldown"), tag.getDouble("tolerance"));
    }
}

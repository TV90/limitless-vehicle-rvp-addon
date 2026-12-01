package org.ywzj.rvp.weapon.data;

import com.google.gson.annotations.SerializedName;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;

/**
 * MCH {@code DispenseItem} / {@code DispenseRange} parity. Any weapon with {@code dispenser_data}
 * may place/use items on impact; {@code rvp:dispenser} uses placement-only when configured.
 */
public class RVP_DispenserPayloadData {

    /** 待布撒或使用的物品资源 ID，无单位，默认空串；空白时不布撒，可省略 minecraft 命名空间，必须解析到有效物品。 */
    @SerializedName("item")
    private String item = "";

    /** 布撒物品的伤害/耐久值，无单位，默认 0，读取时最小为 0；创建布撒物品栈时生效，不代表实体伤害。 */
    @SerializedName("damage")
    private int damage = 0;

    /** 物品布撒的水平主半径，单位格，默认 1，读取时限制为 1～24；存在有效 item 且触发布撒时生效。 */
    @SerializedName("place_radius")
    private int placeRadius = 1;

    /** 布撒形状的竖直半高，单位格，默认 -1；球体、立方体和菱形始终使用主半径，其他形状显式非负值限制为 0～24，未指定时圆柱使用主半径、平面形状使用 0。 */
    @SerializedName("y_radius")
    private int yRadius = -1;

    /** 候选布撒位置的采样密度，无单位，默认 100，读取时限制为 1～100；有效物品布撒时与 distribution 一起决定位置采样。 */
    @SerializedName("density")
    private int density = 100;

    /** 布撒形状名，无单位，默认 circle；有效物品布撒时生效，使用 RVP_EnumSpreadShape 接受的形状，非法值回退 circle。 */
    @SerializedName("shape")
    private String shape = RVP_EnumSpreadShape.CIRCLE.getSerializedName();

    /** 布撒位置的采样分布名，无单位，默认 uniform；有效物品布撒时生效，非法值回退 uniform。 */
    @SerializedName("distribution")
    private String distribution = RVP_EnumSpreadDistribution.UNIFORM.getSerializedName();

    /** 命中时布撒物品的开关，无单位，默认 true；存在有效 item 且发生对应命中时生效，false 不进入物品布撒路径。 */
    @SerializedName("place_on_impact")
    private boolean placeOnImpact = true;

    /** 仅在上方为空气的表面位置布撒开关，无单位，默认 false；有效物品布撒时过滤候选位置。 */
    @SerializedName("surface_only")
    private boolean surfaceOnly = false;

    public boolean hasItem() {
        return item != null && !item.isBlank();
    }

    @Nullable
    public ResourceLocation itemId() {
        if (!hasItem()) {
            return null;
        }
        String raw = item.trim();
        if (raw.contains(":")) {
            return ResourceLocation.tryParse(raw);
        }
        return new ResourceLocation("minecraft", raw);
    }

    public int getDamage() {
        return Math.max(damage, 0);
    }

    public int getPlaceRadius() {
        return getSpreadRadius();
    }

    public int getSpreadRadius() {
        return Mth.clamp(placeRadius, 1, 24);
    }

    public int resolveYRadius() {
        RVP_EnumSpreadShape spreadShape = getSpreadShape();
        if (spreadShape == RVP_EnumSpreadShape.SPHERE
                || spreadShape == RVP_EnumSpreadShape.CUBE
                || spreadShape == RVP_EnumSpreadShape.DIAMOND) {
            return getSpreadRadius();
        }
        if (yRadius >= 0) {
            return Mth.clamp(yRadius, 0, 24);
        }
        if (spreadShape == RVP_EnumSpreadShape.CYLINDER) {
            return getSpreadRadius();
        }
        return 0;
    }

    public int getDensity() {
        return Mth.clamp(density, 1, 100);
    }

    public RVP_EnumSpreadShape getSpreadShape() {
        return RVP_EnumSpreadShape.fromString(shape);
    }

    public RVP_EnumSpreadDistribution getDistribution() {
        return RVP_EnumSpreadDistribution.fromString(distribution);
    }

    public boolean isPlaceOnImpact() {
        return placeOnImpact;
    }

    public boolean isSurfaceOnly() {
        return surfaceOnly;
    }
}

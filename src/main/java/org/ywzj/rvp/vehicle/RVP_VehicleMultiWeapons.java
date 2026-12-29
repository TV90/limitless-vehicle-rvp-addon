package org.ywzj.rvp.vehicle;

import net.minecraft.resources.ResourceLocation;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;

import java.util.List;

/**
 * RVP 多弹种武器实现：在 {@link VehicleMultiWeapons} 基础上修复嵌套多弹种切换弹种后的装填行为。
 *
 * <p>载具 JSON 中 `modding_only_multi`（内层 multi）+ `merge_into_previous_slot`（合并进外层）
 * 会形成嵌套 {@link VehicleMultiWeapons}。本体 {@code VehicleMultiWeapons.cycleSubWeapon}
 * 仅对当前选中的叶子武器执行 {@code setRemainAmmo(0)} / {@code startReload()}，
 * 当选中/切出的武器是嵌套 multi 时（{@code getRemainAmmo} 委托子武器），清零与装填全部失效，
 * 表现为切换弹种后直接满弹可打。本类在切换后递归清零所有叶子武器弹药并开始装填
 * （对所有子弹种生效，与本体"切换时清零旧弹种"的行为一致）。
 */
public class RVP_VehicleMultiWeapons extends VehicleMultiWeapons {

    /** 此合并槽两组可以使用的弹药组合约束。 */
    private final List<RVP_GroupedAmmoCompatibility.Exclusion> ammoExclusions;

    public RVP_VehicleMultiWeapons(AbstractVehicle vehicle, WeaponUnit weaponUnit, int index,
                                   List<AbstractVehicleWeapon<?>> subWeapons, String serializeId) {
        this(vehicle, weaponUnit, index, subWeapons, serializeId, List.of());
    }

    public RVP_VehicleMultiWeapons(AbstractVehicle vehicle, WeaponUnit weaponUnit, int index,
                                   List<AbstractVehicleWeapon<?>> subWeapons, String serializeId,
                                   List<RVP_GroupedAmmoCompatibility.Exclusion> ammoExclusions) {
        super(vehicle, weaponUnit, index, subWeapons, serializeId);
        this.ammoExclusions = List.copyOf(ammoExclusions);
    }

    public boolean hasAmmoExclusions() {
        return !ammoExclusions.isEmpty() && getSubWeapons().size() == 2
                && getSubWeapons().get(0) instanceof VehicleMultiWeapons
                && getSubWeapons().get(1) instanceof VehicleMultiWeapons;
    }

    /** 改装申请先求得两组的兼容解，再调用本体卸弹和弹种选中逻辑提交。 */
    public void selectCompatibleAmmo(int groupIndex, int subWeaponIndex) {
        if (!hasAmmoExclusions() || groupIndex < 0 || groupIndex >= getSubWeapons().size()) {
            return;
        }
        // 调用现有外层索引读取两个子组，保留原本的组间 F 键及同步结构。
        VehicleMultiWeapons group = (VehicleMultiWeapons) getSubWeapons().get(groupIndex);
        if (subWeaponIndex < 0 || subWeaponIndex >= group.getSubWeapons().size()) {
            return;
        }
        VehicleMultiWeapons partner = (VehicleMultiWeapons) getSubWeapons().get(1 - groupIndex);
        int compatible = findCompatible(group, subWeaponIndex, partner);
        if (compatible < 0) {
            return;
        }
        selectVariant(group, subWeaponIndex);
        selectVariant(partner, compatible);
        selectVariant(this, groupIndex);
    }

    /** 从旧存档或默认弹种读取后保证两组相容，优先保留当前激活组的弹药。 */
    void repairSavedAmmoSelection() {
        if (!hasAmmoExclusions()) {
            return;
        }
        VehicleMultiWeapons group = (VehicleMultiWeapons) getSelectedWeapon();
        VehicleMultiWeapons partner = (VehicleMultiWeapons) getSubWeapons().get(1 - getSelectedIndex());
        int selected = group.getSelectedIndex();
        int compatible = findCompatible(group, selected, partner);
        if (compatible >= 0) {
            // 读档修复只调整索引，沿用本体读取的存量弹药和同步字段。
            partner.setSelectedIndex(compatible);
            return;
        }
        for (int i = 0; i < group.getSubWeapons().size(); i++) {
            compatible = findCompatible(group, i, partner);
            if (compatible >= 0) {
                group.setSelectedIndex(i);
                partner.setSelectedIndex(compatible);
                return;
            }
        }
    }

    private int findCompatible(VehicleMultiWeapons group, int index, VehicleMultiWeapons partner) {
        // 调用本体武器数据入口，用资源 ID 匹配，避免受弹种排序或存档槽序号变化影响。
        ResourceLocation requested = group.getSubWeapons().get(index).getData().getWeaponId();
        List<ResourceLocation> alternatives = partner.getSubWeapons().stream()
                .map(weapon -> weapon.getData().getWeaponId()).toList();
        // 调用同一套配对规则处理手动改装和读档修复。
        return RVP_GroupedAmmoCompatibility.compatibleIndex(ammoExclusions, requested,
                alternatives, partner.getSelectedIndex());
    }

    /** 使用本体顺序切换逻辑，复用原有退弹、装填状态和同步行为。 */
    public static void selectVariant(VehicleMultiWeapons multi, int targetIndex) {
        int remaining = multi.getSubWeapons().size();
        while (multi.getSelectedIndex() != targetIndex && remaining-- > 0) {
            multi.cycleSubWeapon(true);
        }
    }

    @Override
    public void tick() {
        // 本体 Multi 在客户端直接返回，不会运行 RVP 叶子武器的限速收尾；必须在包装层补齐。
        // 此时武器站刚完成稳定器和结构组更新，先约束真实姿态，再允许测距、瞄准和炮口效果读取。
        org.ywzj.rvp.event.RVP_TurretTraverseHandler.constrain(getWeaponUnit());
        super.tick();
    }

    @Override
    public void cycleSubWeapon(boolean next) {
        // 在本体清空、退弹之前，交接同一物理弹架的弹膛和计时。
        int count = getSubWeapons().size();
        int target = count == 0 ? 0 : Math.floorMod(getSelectedIndex() + (next ? 1 : -1), count);
        if (count > 1 && getSelectedWeapon() instanceof org.ywzj.rvp.weapon.core.RVP_WeaponBase old
                && getSubWeapons().get(target) instanceof org.ywzj.rvp.weapon.core.RVP_WeaponBase selected
                && old.handOffRack(selected)) {
            setSelectedIndex(target);
            return;
        }
        super.cycleSubWeapon(next);
        for (AbstractVehicleWeapon<?> sub : getSubWeapons()) {
            resetLeaves(sub);
        }
    }

    private static void resetLeaves(AbstractVehicleWeapon<?> weapon) {
        if (weapon instanceof VehicleMultiWeapons multi) {
            for (AbstractVehicleWeapon<?> sub : multi.getSubWeapons()) {
                resetLeaves(sub);
            }
        } else {
            weapon.setRemainAmmo(0);
            weapon.startReload();
        }
    }
}

package org.ywzj.rvp.vehicle;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.config.RVP_VehicleExtendedConfigManager;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.vehicle.part.PartUnit;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.WeaponBayUnit;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.pojo.WeaponInfo;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;
import org.ywzj.vehicle.vehicle.weapon.VehicleWeaponAgent;
import org.ywzj.vehicle.custom.weapon.VehicleWeaponIndex;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class RVP_GroupedWeaponSlotAssembler {

    private RVP_GroupedWeaponSlotAssembler() {}

    /** 旧存档还没有新增的默认穿燃弹时，用原弹种存档键校验并迁移选中索引。 */
    public static CompoundTag migrateIncendiaryDefaults(WeaponUnit unit, CompoundTag saved) {
        CompoundTag updated = saved;
        for (var weapon : unit.getIndexedWeapons()) {
            if (!(weapon instanceof VehicleMultiWeapons multi) || multi.getSerializeId() == null) {
                continue;
            }
            String slot = multi.getSerializeId();
            CompoundTag group = saved.getCompound("WeaponTag").getCompound(slot);
            CompoundTag migrated = migrateAmmoGroup(multi, group);
            if (migrated == group) {
                continue;
            }
            if (updated == saved) {
                updated = saved.copy();
            }
            updated.getCompound("WeaponTag").put(slot, migrated);
        }
        return updated;
    }

    private static CompoundTag migrateAmmoGroup(VehicleMultiWeapons multi, CompoundTag saved) {
        if (!saved.contains("SelectedIndex", Tag.TAG_INT) || multi.getSubWeapons().isEmpty()) {
            return saved;
        }
        CompoundTag updated = saved;
        var subWeapons = multi.getSubWeapons();
        var first = subWeapons.get(0);
        int selected = saved.getInt("SelectedIndex");
        if (!(first instanceof VehicleMultiWeapons) && first.getData() instanceof RVP_WeaponData data
                && data.getCollisionData().getIncendiaryData() != null
                && selected >= 0 && selected < subWeapons.size() - 1
                && !saved.contains(first.getSerializeId(), Tag.TAG_COMPOUND)
                && saved.contains(subWeapons.get(selected + 1).getSerializeId(), Tag.TAG_COMPOUND)) {
            updated = saved.copy();
            updated.putInt("SelectedIndex", selected + 1);
        }
        // 主炮的穿甲和榴弹组可以包在同一个外层武器槽中。
        for (var sub : subWeapons) {
            if (!(sub instanceof VehicleMultiWeapons nested) || sub.getSerializeId() == null) {
                continue;
            }
            String key = sub.getSerializeId();
            CompoundTag group = saved.getCompound(key);
            CompoundTag migrated = migrateAmmoGroup(nested, group);
            if (migrated != group) {
                if (updated == saved) {
                    updated = saved.copy();
                }
                updated.put(key, migrated);
            }
        }
        return updated;
    }

    public static boolean shouldHandle(WeaponUnit weaponUnit) {
        if (weaponUnit == null || weaponUnit.getData() == null) {
            return false;
        }
        // 沿用 RVP 分组配置，也接管以子武器站为来源的副武器槽。
        if (RVP_VehicleExtendedConfigManager.INSTANCE.hasGroupedWeaponSlots(weaponUnit.getVehicle(), weaponUnit.getId())) {
            return true;
        }
        // 根据本体解析后的武器条目识别关联槽，适用于没有主武器合并组的配置。
        List<WeaponInfo> infos = weaponUnit.getData().getWeapons();
        return infos != null && infos.stream().anyMatch(RVP_GroupedWeaponSlotAssembler::isLinkedSecondary);
    }

    private static boolean isLinkedSecondary(@Nullable WeaponInfo info) {
        // 弹舱门控绑定在原槽索引，带弹舱的条目沿用现有发包路径。
        return info != null && info.secondary && info.partUnitId != null && info.weaponBayUnitId == null
                && info.id == null && (info.ids == null || info.ids.isEmpty());
    }

    public static void assemble(WeaponUnit weaponUnit, Map<String, PartUnit<?>> partUnitsView, AbstractVehicle vehicle) {
        weaponUnit.weapons.clear();
        weaponUnit.secondaryWeapons.clear();
        weaponUnit.independentWeapons.clear();
        weaponUnit.indexedWeapons.clear();
        weaponUnit.weaponBayUnits.clear();
        // 普通武器站第一次接入这个装配器时，延续本体独立槽的齐射配置。
        boolean standalone = !RVP_VehicleExtendedConfigManager.INSTANCE.hasGroupedWeaponSlots(
                weaponUnit.getVehicle(), weaponUnit.getId());
        if (standalone) {
            weaponUnit.fullSalvoWeapons.clear();
        }

        linkSubParts(weaponUnit, partUnitsView);

        List<SlotBlueprint> slots = buildBlueprints(weaponUnit);
        int topLevelIndex = 0;
        for (SlotBlueprint slot : slots) {
            BuiltWeapon built = buildSlot(weaponUnit, vehicle, partUnitsView, slot, topLevelIndex);
            if (built == null || built.weapon() == null) {
                continue;
            }
            built.weapon().defineSyncData(weaponUnit.getSyncData());
            if (built.independent()) {
                weaponUnit.independentWeapons.add(built.weapon());
            } else if (built.secondary()) {
                weaponUnit.secondaryWeapons.add(built.weapon());
            } else {
                weaponUnit.weapons.add(built.weapon());
            }
            weaponUnit.indexedWeapons.add(built.weapon());
            if (standalone && slot.primary().fullSalvo) {
                weaponUnit.fullSalvoWeapons.add(built.weapon());
            }
            if (built.weaponBayUnit() != null) {
                weaponUnit.weaponBayUnits.put(built.weapon(), built.weaponBayUnit());
            }
            topLevelIndex++;
        }
    }

    private static void linkSubParts(WeaponUnit weaponUnit, Map<String, PartUnit<?>> partUnitsView) {
        WeaponUnitData data = weaponUnit.getData();
        if (data == null) {
            return;
        }
        for (String subPartUnitId : data.getSubPartUnitIds()) {
            PartUnit<?> subPartUnit = partUnitsView.get(subPartUnitId);
            if (subPartUnit == null) {
                continue;
            }
            if (!weaponUnit.getSubPartUnits().contains(subPartUnit)) {
                weaponUnit.addSubPartUnit(subPartUnit);
            }
            subPartUnit.setParentPartUnit(weaponUnit);
            if (subPartUnit instanceof RadarUnit radarUnit && !weaponUnit.getRadarUnits().contains(radarUnit)) {
                weaponUnit.getRadarUnits().add(radarUnit);
            }
        }
    }

    private static List<SlotBlueprint> buildBlueprints(WeaponUnit weaponUnit) {
        List<SlotBlueprint> slots = new ArrayList<>();
        List<WeaponInfo> infos = weaponUnit.getData().getWeapons();
        if (infos == null || infos.isEmpty()) {
            return slots;
        }
        for (int i = 0; i < infos.size(); i++) {
            WeaponInfo current = infos.get(i);
            if (current == null) {
                continue;
            }
            boolean mergeCurrent = RVP_VehicleExtendedConfigManager.INSTANCE.isMergeIntoPreviousSlot(
                    weaponUnit.getVehicle(), weaponUnit.getId(), i);
            if (mergeCurrent) {
                continue;
            }

            if (i + 1 < infos.size()
                    && RVP_VehicleExtendedConfigManager.INSTANCE.isMergeIntoPreviousSlot(
                    weaponUnit.getVehicle(), weaponUnit.getId(), i + 1)) {
                WeaponInfo next = infos.get(i + 1);
                if (next != null
                        && current.secondary == next.secondary
                        && !isIndependentWeaponEntry(current)
                        && !isIndependentWeaponEntry(next)) {
                    // 调用载具扩展配置，按合并槽首项的原始序号读取弹药互斥规则。
                    var exclusions = RVP_VehicleExtendedConfigManager.INSTANCE.get(weaponUnit.getVehicle())
                            .ammoExclusions(weaponUnit.getId(), i);
                    slots.add(SlotBlueprint.grouped(current, next, exclusions));
                    i++;
                    continue;
                }
            }

            slots.add(SlotBlueprint.single(current));
        }
        return slots;
    }

    @Nullable
    private static BuiltWeapon buildSlot(WeaponUnit root, AbstractVehicle vehicle,
                                         Map<String, PartUnit<?>> partUnitsView,
                                         SlotBlueprint slot, int topLevelIndex) {
        if (!slot.grouped()) {
            return buildWeaponEntry(root, vehicle, partUnitsView, slot.primary(), topLevelIndex);
        }

        BuiltWeapon leftBuilt = buildWeaponEntry(root, vehicle, partUnitsView, slot.primary(), 0);
        BuiltWeapon rightBuilt = buildWeaponEntry(root, vehicle, partUnitsView, slot.linked(), 1);
        if (leftBuilt == null || leftBuilt.weapon() == null || rightBuilt == null || rightBuilt.weapon() == null) {
            return leftBuilt != null ? leftBuilt : rightBuilt;
        }

        String outerSaveId = normalizedSaveId(slot.primary().saveId, "weapon_slot_" + topLevelIndex) + "_slot";
        // 两组同装在子站时，F 键合并壳也使用该站挂点，不能借用母站主炮的炮口。
        WeaponUnit leftMount = leftBuilt.weapon().getWeaponUnit();
        WeaponUnit mount = leftMount != null && leftMount == rightBuilt.weapon().getWeaponUnit() ? leftMount : root;
        VehicleMultiWeapons outer = new RVP_VehicleMultiWeapons(
                vehicle,
                mount,
                topLevelIndex,
                List.of(leftBuilt.weapon(), rightBuilt.weapon()),
                outerSaveId,
                slot.ammoExclusions()
        );

        WeaponBayUnit bayUnit = leftBuilt.weaponBayUnit() != null ? leftBuilt.weaponBayUnit() : rightBuilt.weaponBayUnit();
        return new BuiltWeapon(outer, bayUnit, slot.secondary(), false);
    }

    @Nullable
    private static BuiltWeapon buildWeaponEntry(WeaponUnit root, AbstractVehicle vehicle,
                                                Map<String, PartUnit<?>> partUnitsView,
                                                WeaponInfo info, int index) {
        if (info == null) {
            return null;
        }

        WeaponUnit mountUnit = resolveMountUnit(root, partUnitsView, info);
        WeaponBayUnit weaponBayUnit = resolveWeaponBayUnit(partUnitsView, info);
        boolean independent = isIndependentWeaponEntry(info);

        if (info.ids != null && !info.ids.isEmpty()) {
            List<AbstractVehicleWeapon<?>> subWeapons = new ArrayList<>();
            for (ResourceLocation id : info.ids) {
                VehicleWeaponIndex<?, ?> subIndex = CommonAssetsManager.vehicleWeaponManager().getIndex(id).orElse(null);
                if (subIndex == null) {
                    continue;
                }
                String subSaveId = normalizedSaveId(info.saveId, "weapon_" + index) + "_" + id.toString().replace(':', '_');
                AbstractVehicleWeapon<?> sub = subIndex.create(vehicle, mountUnit, subWeapons.size(), subSaveId);
                subWeapons.add(sub);
            }
            if (subWeapons.isEmpty()) {
                return null;
            }
            VehicleMultiWeapons multi = new RVP_VehicleMultiWeapons(
                    vehicle,
                    mountUnit,
                    index,
                    subWeapons,
                    normalizedSaveId(info.saveId, "weapon_" + index)
            );
            return new BuiltWeapon(multi, weaponBayUnit, info.secondary, independent);
        }

        if (info.id == null) {
            if (mountUnit == root) {
                return null;
            }
            // resolveMountUnit 已建立母子关系。副槽使用可转发开火的代理，主槽沿用本体代理。
            VehicleWeaponAgent agent = isLinkedSecondary(info)
                    ? new RVP_LinkedSecondaryWeapon(vehicle, mountUnit, index)
                    : new VehicleWeaponAgent(vehicle, mountUnit, index);
            return new BuiltWeapon(agent, weaponBayUnit, info.secondary, false);
        }

        VehicleWeaponIndex<?, ?> weaponIndex = CommonAssetsManager.vehicleWeaponManager().getIndex(info.id).orElse(null);
        if (weaponIndex == null) {
            return null;
        }
        AbstractVehicleWeapon<?> weapon = weaponIndex.create(
                vehicle,
                mountUnit,
                index,
                normalizedSaveId(info.saveId, info.id.toString().replace(':', '_'))
        );
        return new BuiltWeapon(weapon, weaponBayUnit, info.secondary, weaponIndex.data().independent);
    }

    private static WeaponUnit resolveMountUnit(WeaponUnit root, Map<String, PartUnit<?>> partUnitsView, WeaponInfo info) {
        if (info.partUnitId != null
                && partUnitsView.get(info.partUnitId) instanceof WeaponUnit subWeaponUnit
                && subWeaponUnit != root) {
            if (subWeaponUnit.getParentWeaponUnit() == null) {
                subWeaponUnit.setParentWeaponUnit(root);
            }
            root.addSubWeaponUnit(subWeaponUnit);
            return subWeaponUnit;
        }
        return root;
    }

    @Nullable
    private static WeaponBayUnit resolveWeaponBayUnit(Map<String, PartUnit<?>> partUnitsView, WeaponInfo info) {
        if (info.weaponBayUnitId != null
                && partUnitsView.get(info.weaponBayUnitId) instanceof WeaponBayUnit weaponBayUnit) {
            return weaponBayUnit;
        }
        return null;
    }

    private static boolean isIndependentWeaponEntry(WeaponInfo info) {
        ResourceLocation firstId = firstWeaponId(info);
        if (firstId == null) {
            return false;
        }
        return CommonAssetsManager.vehicleWeaponManager()
                .getIndex(firstId)
                .map(index -> index.data().independent)
                .orElse(false);
    }

    @Nullable
    private static ResourceLocation firstWeaponId(WeaponInfo info) {
        if (info == null) {
            return null;
        }
        if (info.id != null) {
            return info.id;
        }
        if (info.ids != null && !info.ids.isEmpty()) {
            return info.ids.get(0);
        }
        return null;
    }

    private static String normalizedSaveId(@Nullable String saveId, String fallback) {
        return saveId == null || saveId.isBlank() ? fallback : saveId;
    }

    private record SlotBlueprint(
            WeaponInfo primary,
            WeaponInfo linked,
            boolean grouped,
            boolean secondary,
            /** 两个子组之间的弹药互斥关系。普通武器槽为空。 */
            List<RVP_GroupedAmmoCompatibility.Exclusion> ammoExclusions
    ) {
        static SlotBlueprint single(WeaponInfo info) {
            return new SlotBlueprint(info, null, false, info.secondary, List.of());
        }

        static SlotBlueprint grouped(WeaponInfo primary, WeaponInfo linked,
                                     List<RVP_GroupedAmmoCompatibility.Exclusion> exclusions) {
            return new SlotBlueprint(primary, linked, true, primary.secondary, exclusions);
        }
    }

    private record BuiltWeapon(
            AbstractVehicleWeapon<?> weapon,
            WeaponBayUnit weaponBayUnit,
            boolean secondary,
            boolean independent
    ) {}
}

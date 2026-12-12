package org.ywzj.rvp.vehicle;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap;
import org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationLevel;
import org.ywzj.vehicle.custom.weapon.data.BaseVehicleWeaponData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.pojo.AimContext;
import org.ywzj.vehicle.vehicle.weapon.AbstractVehicleWeapon;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RVP_VehicleMultiWeaponsTest {
    @BeforeAll
    static void initializeRegistry() {
        // 先准备注册表，防止单独运行改装槽测试时 Level 的静态初始化早于模拟世界工厂。
        RVP_ProjectileSimulationBootstrap.initialize();
    }

    @Test
    void changingEitherGroupPairsBothAndFKeyKeepsTheInstalledChoices() {
        var fixture = new Fixture();
        fixture.outer.selectCompatibleAmmo(0, 1);
        fixture.assertSelection(0, 1, 1);
        // 调用 F 键使用的同一外层循环入口，检查换组时不更换安装的弹种。
        fixture.outer.cycleSubWeapon(true);
        fixture.assertSelection(1, 1, 1);
        fixture.outer.selectCompatibleAmmo(1, 0);
        fixture.assertSelection(1, 0, 0);
    }

    @Test
    void oldSavedConflictFollowsTheActiveGroupOnRepair() {
        var fixture = new Fixture();
        fixture.antiPersonnel.setSelectedIndex(1);
        fixture.outer.setSelectedIndex(1);
        CompoundTag oldSave = fixture.outer.serializeNBT();

        var restored = new Fixture();
        restored.outer.deserializeNBT(oldSave);
        restored.outer.repairSavedAmmoSelection();
        restored.assertSelection(1, 1, 1);
    }

    private static final class Fixture {
        /** 反装甲改装组。 */
        private final VehicleMultiWeapons antiArmor;
        /** 反步兵改装组。 */
        private final VehicleMultiWeapons antiPersonnel;
        /** 供 F 键切换的外层合并槽。 */
        private final RVP_VehicleMultiWeapons outer;

        private Fixture() {
            var level = RVP_ProjectileSimulationLevel.create(0, null);
            var vehicle = RVP_ProjectileSimulationBootstrap.environment(WheeledVehicle.class);
            RVP_ProjectileSimulationBootstrap.write(Entity.class, vehicle, "level", level);
            var ap120 = ResourceLocation.tryParse("test:ap_120");
            var ap140 = ResourceLocation.tryParse("test:ap_140");
            var he120 = ResourceLocation.tryParse("test:he_120");
            var he140 = ResourceLocation.tryParse("test:he_140");
            antiArmor = new RVP_VehicleMultiWeapons(vehicle, null, 0,
                    List.of(new TestWeapon(vehicle, ap120, 0), new TestWeapon(vehicle, ap140, 1)), "ap");
            antiPersonnel = new RVP_VehicleMultiWeapons(vehicle, null, 1,
                    List.of(new TestWeapon(vehicle, he120, 0), new TestWeapon(vehicle, he140, 1)), "he");
            outer = new RVP_VehicleMultiWeapons(vehicle, null, 0, List.of(antiArmor, antiPersonnel), "main", List.of(
                    new RVP_GroupedAmmoCompatibility.Exclusion(Set.of(ap120), Set.of(he140)),
                    new RVP_GroupedAmmoCompatibility.Exclusion(Set.of(ap140), Set.of(he120))));
        }

        private void assertSelection(int activeGroup, int ap, int he) {
            assertEquals(activeGroup, outer.getSelectedIndex());
            assertEquals(ap, antiArmor.getSelectedIndex());
            assertEquals(he, antiPersonnel.getSelectedIndex());
        }
    }

    private static final class TestWeapon extends AbstractVehicleWeapon<BaseVehicleWeaponData> {
        private TestWeapon(AbstractVehicle vehicle, ResourceLocation id, int index) {
            super(vehicle, null, index, new BaseVehicleWeaponData(), id.getPath());
            getData().setWeaponId(id);
        }

        @Override
        public boolean shoot(List<AimContext> contexts, LivingEntity shooter) {
            return false;
        }
    }
}

package org.ywzj.rvp.weapon.core;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitPojo;
import org.ywzj.vehicle.custom.serialize.GsonUtil;
import org.ywzj.vehicle.entity.vehicle.TrackedVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.vehicle.weapon.VehicleMultiWeapons;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.environment;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.initialize;
import static org.ywzj.rvp.entity.projectile.RVP_ProjectileSimulationBootstrap.write;

class RVP_WeaponSwitchSyncHelperTest {
    @BeforeAll
    static void bootstrap() {
        initialize();
    }

    @Test
    void mainMissileKeepsSeekerWithCoaxAndClosesAfterSwitchingToShell() {
        var level = environment(ClientLevel.class);
        var vehicle = environment(TrackedVehicle.class);
        write(Entity.class, vehicle, "level", level);
        var pojo = new WeaponUnitPojo();
        pojo.id = "turret";
        var station = new WeaponUnit(0, vehicle, new WeaponUnitData(pojo));
        var missileData = GsonUtil.GSON.fromJson("""
                {"guidance_data": {"guidance_type": "IR"}}
                """, RVP_WeaponData.class);
        missileData.setWeaponKind(RVP_EnumWeaponKind.MISSILE);
        var missile = new RVP_ProjectileWeapon(vehicle, station, 0, missileData, "missile", null);
        var shell = new RVP_ProjectileWeapon(vehicle, station, 1, new RVP_WeaponData(), "shell", null);
        var coax = new RVP_ProjectileWeapon(vehicle, station, 2, new RVP_WeaponData(), "coax", null);
        var main = new VehicleMultiWeapons(vehicle, station, 0, List.of(missile, shell), "main");
        station.weapons.add(main);
        station.secondaryWeapons.add(coax);
        station.setCurrentWeaponIndex(0);
        station.setCurrentSecondaryWeaponIndex(0);
        missile.setRemainAmmo(1);

        // 武器站就绪后切到客户端世界侧，避免在无窗口测试中初始化客户端锁定音效。
        write(Level.class, level, "isClientSide", true);
        station.toggleSeeker(true);
        assertTrue(station.isSeekerOn());
        RVP_WeaponSwitchSyncHelper.tick(station);
        assertTrue(station.isSeekerOn());

        main.setSelectedIndex(1);
        vehicle.tickCount++;
        RVP_WeaponSwitchSyncHelper.tick(station);
        assertFalse(station.isSeekerOn());
    }
}

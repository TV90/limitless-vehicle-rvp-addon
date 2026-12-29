package org.ywzj.rvp.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.gametest.RVP_SuspensionGameTests.Observer;
import org.ywzj.rvp.vehicle.RVP_FallbackWeaponUnit;
import org.ywzj.vehicle.api.event.VehicleFireEvent;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.network.message.ClientVehicleAction;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

import java.util.ArrayList;
import java.util.List;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_FallbackWeaponGameTests {
    @GameTest(template = "empty", batch = "rvp_helicopter_fallback")
    public static void mi28Fallback(GameTestHelper h) {
        // 用该机型的实际机炮子站验证控制权交接。
        verifyFallback(h, "mi28", "auto_cannon");
    }

    @GameTest(template = "empty", batch = "rvp_helicopter_fallback")
    public static void ah64Fallback(GameTestHelper h) {
        // 用该机型的实际机炮子站验证控制权交接。
        verifyFallback(h, "ah64", "auto_cannon");
    }

    @GameTest(template = "empty", batch = "rvp_helicopter_fallback")
    public static void ah1zFallback(GameTestHelper h) {
        // 用该机型的实际机炮子站验证控制权交接。
        verifyFallback(h, "ah1z", "weapon0");
    }

    @GameTest(template = "empty", batch = "rvp_helicopter_fallback")
    public static void z10Fallback(GameTestHelper h) {
        // 用该机型的实际机炮子站验证控制权交接。
        verifyFallback(h, "z10", "weapon0");
    }

    private static void verifyFallback(GameTestHelper h, String model, String station) {
        // 使用权威包的整车装配和本体座位分配，验证接管前后的索引及实际扣弹。
        var level = h.getLevel();
        var data = CommonAssetsManager.vehicleDataManager().getVehicleData(ResourceLocation.parse("rvp:" + model)).orElseThrow();
        var car = data.construct(level, h.absoluteVec(new Vec3(1, 12, 1)), 0, 0);
        if (car.seats.isEmpty()) car.initData();
        h.assertTrue(level.addFreshEntity(car), model + " 未入世");
        var pilot = (WeaponUnit) car.seats.get(0).partUnit;
        var gunner = (WeaponUnit) car.seats.get(1).partUnit;
        try (var a = new Observer(level, pilot, model + "_a"); var b = new Observer(level, gunner, model + "_b")) {
            var original = List.copyOf(pilot.weapons);
            var gun = gunner.weapons.get(0);
            var barrel = gun.getWeaponUnit();
            h.assertTrue(barrel instanceof RVP_FallbackWeaponUnit && barrel.getId().equals(station), "未接入机炮子站");
            h.assertTrue(a.player.startRiding(car, true), "主驾未上座");
            pilot.setCurrentWeaponIndex(1);
            // 推进子站以处理占座，随后走本体正常选武及原站射击入口。
            barrel.tick();
            h.assertTrue(pilot.weapons.size() == original.size() + 1 && !pilot.indexedWeapons.contains(gun)
                    && barrel.getRootParentWeaponUnit() == pilot && pilot.getSubWeaponUnits().contains(barrel)
                    && !gunner.getSubWeaponUnits().contains(barrel), "主驾未独占瞄准或重复注册武器");
            h.assertTrue(MinecraftForge.EVENT_BUS.post(new VehicleFireEvent.Pre(car, gun, a.player)),
                    "主驾未选择机炮时不应获准开火");
            pilot.switchWeapon(false, true, false);
            h.assertTrue(pilot.getCurrentWeapon().orElseThrow() == gun, "未选中同一门炮");
            gun.setRemainAmmo(30);
            car.shoot(gunner.getIndex(), gun.getIndex(), new ArrayList<>(List.of(barrel.aimContext())), a.player);
            h.assertTrue(gun.getRemainAmmo() == 29, "主驾未能通过原索引开火");
            // 副驾上座后、下一刻之前，迟到的主驾请求也必须被取消。
            h.assertTrue(b.player.startRiding(car, true) && gunner.getOwner() == b.player, "副驾未上座");
            h.assertTrue(MinecraftForge.EVENT_BUS.post(new VehicleFireEvent.Pre(car, gun, a.player)),
                    "迟到的主驾射击未被拦截");
            // 通过本体转角包入口验证换人后只有副驾可以转炮。
            var rotation = new ClientVehicleAction();
            rotation.partUnitIndex = barrel.getIndex();
            rotation.yAimRot = 15;
            barrel.onClientMessageReceived(rotation, b.player);
            rotation.yAimRot = 30;
            barrel.onClientMessageReceived(rotation, a.player);
            h.assertTrue(barrel.getYAimRot() == 15, "副驾转角被迟到的主驾操作覆盖");
            h.assertTrue(!MinecraftForge.EVENT_BUS.post(new VehicleFireEvent.Pre(car, gun, b.player)),
                    "交还时副驾无法开火");
            barrel.tick();
            h.assertTrue(pilot.weapons.equals(original) && pilot.getCurrentWeaponIndex() == 1
                    && barrel.getOwner() == b.player && gunner.getSubWeaponUnits().contains(barrel)
                    && !pilot.getSubWeaponUnits().contains(barrel) && gun.getRemainAmmo() == 29, "交还后武器状态异常");
            b.player.stopRiding();
            barrel.tick();
            h.assertTrue(pilot.weapons.size() == original.size() + 1 && pilot.getCurrentWeaponIndex() == 1
                    && barrel.getOwner() == a.player, "再次接管时强制切武或重复添加");
        } finally {
            car.discard();
        }
        h.succeed();
    }
}

package org.ywzj.rvp.gametest;

import com.google.gson.Gson;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.uav.RVP_LinkedUavStateTable;
import org.ywzj.rvp.weapon.data.RVP_DamageFactor;
import org.ywzj.rvp.weapon.effects.RVP_ExplosionDamageFactor;
import org.ywzj.vehicle.all.AllConfigs;
import org.ywzj.vehicle.all.AllDamageTypes;
import org.ywzj.vehicle.custom.CommonAssetsManager;
import org.ywzj.vehicle.util.VehicleExplosion;

import java.util.ArrayList;
import java.util.List;

/** 经本体真实击毁路径检查强制离座、乘员伤害和范围爆炸。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_DestroyedCrewGameTests {
    /** 记录进入原版 hurt 的次数，避免无敌帧掩盖重复调用。 */
    public static class Attacks {
        /** 本次同步击毁触发的生物受击事件。 */
        final List<LivingAttackEvent> events = new ArrayList<>();

        @SubscribeEvent
        public void record(LivingAttackEvent event) {
            events.add(event);
        }

        List<LivingAttackEvent> hits(LivingEntity entity) {
            return events.stream().filter(e -> e.getEntity() == entity).toList();
        }
    }

    @GameTest(template = "empty", batch = "rvp_crew")
    public static void fixedLauncher(GameTestHelper h) {
        // 保留天雷原生下车位置，直接覆盖小型发射架漏伤。
        destroy(h, "rvp_fixed_weapons:tl-4", false, false);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "rvp_crew")
    public static void multipleSeats(GameTestHelper h) {
        // 同车内外两个下车点与一名旁观步兵同时结算。
        destroy(h, "rvp:lav25", false, false);
        h.succeed();
    }

    @GameTest(template = "empty", batch = "rvp_crew")
    public static void remoteOperators(GameTestHelper h) {
        // 分别模拟本体无人机及没有原生 uav 标记的部署实例。
        destroy(h, "rvp_fixed_weapons:tl-4", true, false);
        destroy(h, "rvp_fixed_weapons:tl-4", false, true);
        h.succeed();
    }

    private static void destroy(GameTestHelper h, String model, boolean nativeUav, boolean deployed) {
        var level = h.getLevel();
        var center = h.absoluteVec(new Vec3(1, 16, 1));
        // 使用载具包的真实座位和碰撞盒，在同一服务端刻内完成登乘及击毁。
        var data = CommonAssetsManager.vehicleDataManager().getVehicleData(ResourceLocation.parse(model)).orElseThrow();
        var car = data.construct(level, center, 0, 0);
        if (car.seats.isEmpty()) car.initData();
        boolean multiple = car.seats.size() > 1;
        if (multiple) {
            // 只设置本次实例的下车点，确保第一人进入范围爆炸、第二人远离爆心。
            car.seats.get(0).partUnit.setDismountOffset(Vec3.ZERO);
            car.seats.get(1).partUnit.setDismountOffset(new Vec3(12, 0, 0));
        }
        car.protectPassenger = multiple;
        car.uav = nativeUav;
        // 使用生产回传标记区分部署子车。
        if (deployed) RVP_LinkedUavStateTable.setDeployableUavInstance(car, true);
        var driver = EntityType.VILLAGER.create(level);
        var rider = h.makeMockSurvivalPlayer();
        var infantry = EntityType.VILLAGER.create(level);
        var attacker = EntityType.VILLAGER.create(level);
        var probe = new Attacks();
        MinecraftForge.EVENT_BUS.register(probe);
        try {
            h.assertTrue(level.addFreshEntity(car), "载具入世失败");
            for (var unit : List.of(driver, infantry, attacker)) {
                unit.setPos(center);
                // 保证默认 512 点伤害后仍存活，能观察范围爆炸是否再次尝试伤害。
                unit.getAttribute(Attributes.MAX_HEALTH).setBaseValue(1024);
                unit.setHealth(unit.getMaxHealth());
                h.assertTrue(level.addFreshEntity(unit), "测试生物入世失败");
            }
            attacker.setPos(center.add(8, 0, 0));
            // 生存玩家保留默认血量，用于验证实际致死和死亡来源。
            rider.setPos(center.add(9, 0, 0));
            h.assertTrue(driver.startRiding(car) && (!multiple || rider.startRiding(car)), "乘员登乘失败");
            // 先非致命受击，再在外层弹药倍率窗口内击毁，乘员值不应乘上该倍率。
            var source = level.damageSources().mobAttack(attacker);
            car.hurt(source, 1);
            h.assertTrue(!car.isDestroyed() && probe.hits(driver).isEmpty(), "未击毁就结算乘员");
            var factor = new Gson().fromJson("{\"living\":0.5,\"player\":0.5}", RVP_DamageFactor.class);
            RVP_ExplosionDamageFactor.run(factor, () -> car.hurt(source, 1000000));
            h.assertTrue(car.isDestroyed() && !driver.isPassenger(), "未进入本体击毁流程");
            // 以本体实际主盒验证场景覆盖的范围边界。
            double radius = car.getMainCubeOBB().depth / 2;
            h.assertTrue((driver.position().distanceTo(center) <= radius) == multiple, "驾驶员下车位置不符");
            float damage = AllConfigs.common.vehicleExplosionHurtPassengerDamage.get().floatValue();
            for (var passenger : multiple ? List.of(driver, rider) : List.of(driver)) {
                var hits = probe.hits(passenger);
                if (nativeUav || deployed || damage == 0) {
                    h.assertTrue(hits.isEmpty(), "遥控操作员或零伤害配置收到额外伤害");
                } else {
                    h.assertTrue(hits.size() == 1, "乘员受击次数 " + hits.size());
                    var hit = hits.get(0);
                    h.assertTrue(hit.getAmount() == damage && hit.getSource().is(AllDamageTypes.EXPLOSION)
                            && hit.getSource().getDirectEntity() == car && hit.getSource().getEntity() == attacker,
                            "击毁伤害值或 BFMC 归属所需的来源不符");
                    h.assertTrue(passenger.getHealth() == Math.max(0, passenger.getMaxHealth() - damage),
                            "乘员扣血错误 " + passenger.getHealth());
                }
            }
            h.assertTrue(damage == 0 || probe.hits(infantry).size() == 1, "附近步兵范围爆炸被误拦");
            if (multiple && damage >= rider.getMaxHealth()) {
                h.assertTrue(rider.isDeadOrDying() && rider.getLastDamageSource() == probe.hits(rider).get(0).getSource(),
                        "生存玩家未按击毁来源死亡");
            }
            if (!nativeUav && !deployed && driver.isAlive()) {
                // 同刻、同车、同攻击者和爆心的另一场爆炸仍须独立进入 hurt，不依赖无敌帧判重。
                int before = probe.hits(driver).size();
                new VehicleExplosion(level, attacker, car, center, 5, 1, false, false).explode(List.of(car));
                h.assertTrue(probe.hits(driver).size() == before + 1, "同刻独立爆炸被误拦");
            }
        } finally {
            MinecraftForge.EVENT_BUS.unregister(probe);
            // 撤销测试部署标记并清理全部测试实体。
            if (deployed) RVP_LinkedUavStateTable.setDeployableUavInstance(car, false);
            for (var unit : List.of(driver, rider, infantry, attacker)) unit.discard();
            car.discard();
        }
    }
}

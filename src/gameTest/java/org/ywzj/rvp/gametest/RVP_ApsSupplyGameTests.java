package org.ywzj.rvp.gametest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.supply.api.RVP_VehicleSupplyApi;
import org.ywzj.rvp.vehicle.RVP_ApsRuntimeManager;
import org.ywzj.rvp.vehicle.RVP_ApsStateSavedData;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 在空车断电时由服务端 END 事件推进计时，独立批次只接管本车的补给许可。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_ApsSupplyGameTests {
    /** 当前批次唯一的测试车，断言失败时也由批次结束回调移除。 */
    private static AbstractVehicle car;
    /** 仅替代 BFMC 返回的资格，进度和冷却均由生产逻辑维护。 */
    private static RVP_VehicleSupplyApi.Decision permit;
    /** 其他车辆与补给类型一律沿用原规则。 */
    private static final RVP_VehicleSupplyApi.Provider PROVIDER = (vehicle, type) ->
            vehicle == car && type == RVP_VehicleSupplyApi.Type.APS ? permit : RVP_VehicleSupplyApi.PASS;

    @GameTest(template = "empty", batch = "rvp_aps_supply", timeoutTicks = 30)
    public static void pauseAcrossReloadAndResumeOnLastTick(GameTestHelper helper) {
        var level = helper.getLevel();
        // 复用已注册并加入真实服务端世界的固定车辆，加载专用补给配置。
        car = RVP_MissileAlertGameTests.spawnTargetVehicle(level, helper.absoluteVec(new Vec3(1, 2, 1)));
        car.setVehicleId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_aps"));
        car.setPower(0);
        permit = RVP_VehicleSupplyApi.OUTSIDE;
        // 在首次初始化前限制补给，验证新车即使在点外也能按配置满仓。
        RVP_VehicleSupplyApi.register(PROVIDER);
        helper.startSequence().thenExecuteAfter(1, () -> {
            checkpoint(helper, 4, 0, 0);
            // 从保存过的半仓状态开始，仅差两刻即可补一发，独立冷却还剩八刻。
            RVP_ApsStateSavedData.get(level).writeEntry(car.getUUID(), new int[]{2, 598, 8, 0});
            RVP_ApsRuntimeManager.onVehicleJoin(car, level);
            permit = RVP_VehicleSupplyApi.ALLOW;
        }).thenExecuteAfter(1, () -> {
            // 补给与冷却并行，离点时仅余一刻。
            checkpoint(helper, 2, 599, 7);
            permit = RVP_VehicleSupplyApi.OUTSIDE;
        }).thenExecuteAfter(2, () -> {
            // 重新载入点外存档，随后据点争夺仍需暂停。
            checkpoint(helper, 2, 599, 5);
            permit = RVP_VehicleSupplyApi.CONTESTED;
        }).thenExecuteAfter(2, () -> {
            checkpoint(helper, 2, 599, 3);
            permit = RVP_VehicleSupplyApi.ALLOW;
        }).thenExecuteAfter(1, () -> {
            // 重返合格区域后正好补一发。
            checkpoint(helper, 3, 0, 2);
            permit = RVP_VehicleSupplyApi.PASS;
        }).thenExecuteAfter(1, () -> {
            // 离开受限对局后恢复 RVP 独立计时。
            checkpoint(helper, 3, 1, 1);
        }).thenSucceed();
    }

    /** 使用生产离开、加入回调读回同一维度的状态，避免访问运行时私有侧表。 */
    private static void checkpoint(GameTestHelper helper, int ammo, int progress, int cooldown) {
        var level = helper.getLevel();
        // 写回并移除运行时状态，后续只能通过本次存档恢复。
        RVP_ApsRuntimeManager.onVehicleLeave(car, level);
        int[] saved = RVP_ApsStateSavedData.get(level).readEntry(car.getUUID());
        // 旧四项记录读入时默认开启，回写需保留第五项电源状态。
        int[] expected = {ammo, progress, cooldown, 0, 1};
        helper.assertTrue(Arrays.equals(saved, expected), "APS 存档预期 " + Arrays.toString(expected)
                + "，实际 " + Arrays.toString(saved));
        // 下一阶段必须按新的补给资格处理读回的余弹与进度。
        RVP_ApsRuntimeManager.onVehicleJoin(car, level);
    }

    @AfterBatch(batch = "rvp_aps_supply")
    public static void clearSupplyFixture(ServerLevel level) {
        // 即使测试超时或断言失败也解除许可接管，再清除实体离开时写入的记录。
        RVP_VehicleSupplyApi.unregister(PROVIDER);
        if (car != null) {
            car.discard();
            RVP_ApsStateSavedData.get(level).writeEntry(car.getUUID(), null);
            car = null;
        }
    }

    /** 仅本批使用的载具，按加入世界的顺序保存，便于核对每刻的处理顺序。 */
    private static final List<AbstractVehicle> cars = new ArrayList<>();
    /** 测试结束时撤销本批安装的补给回调。 */
    private static RVP_VehicleSupplyApi.Provider onReload;

    @GameTest(template = "empty", batch = "rvp_aps_snapshot", timeoutTicks = 30)
    public static void deferVehicleAddedDuringApsTick(GameTestHelper helper) {
        // 第一辆车触发回调时，第二辆车让世界实体迭代器仍有后续元素。
        spawnReloadingVehicle(helper, 1);
        spawnReloadingVehicle(helper, 3);
        var visited = new ArrayList<AbstractVehicle>();
        onReload = (vehicle, type) -> {
            if (type == RVP_VehicleSupplyApi.Type.APS && cars.contains(vehicle)) {
                visited.add(vehicle);
                // 在 APS 处理期间改变实体集合，模拟拦截中生成实体的时机。
                if (cars.size() == 2) spawnReloadingVehicle(helper, 5);
            }
            return RVP_VehicleSupplyApi.PASS;
        };
        // 通过真实服务端 END 事件观察每台缺弹载具的逐刻补给查询。
        RVP_VehicleSupplyApi.register(onReload);
        helper.startSequence().thenExecuteAfter(1, () -> {
            helper.assertTrue(cars.size() == 3 && visited.equals(cars.subList(0, 2)), "新增载具不应在同一刻参与 APS");
            visited.clear();
        }).thenExecuteAfter(1, () -> {
            helper.assertTrue(visited.equals(cars), "下一刻每台载具应恰好处理一次");
        }).thenSucceed();
    }

    private static void spawnReloadingVehicle(GameTestHelper helper, int x) {
        var level = helper.getLevel();
        // 固定靶车缺一发弹药，使 APS 每刻都查询补给许可。
        var vehicle = RVP_MissileAlertGameTests.spawnTargetVehicle(level, helper.absoluteVec(new Vec3(x, 2, 1)));
        cars.add(vehicle);
        vehicle.setVehicleId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_aps"));
        RVP_ApsStateSavedData.get(level).writeEntry(vehicle.getUUID(), new int[]{3, 0, 0, 0});
        RVP_ApsRuntimeManager.onVehicleJoin(vehicle, level);
    }

    @AfterBatch(batch = "rvp_aps_snapshot")
    public static void clearSnapshotFixture(ServerLevel level) {
        // 撤销回调并移除测试车及其 APS 存档。
        RVP_VehicleSupplyApi.unregister(onReload);
        onReload = null;
        for (var vehicle : cars) {
            vehicle.discard();
            RVP_ApsStateSavedData.get(level).writeEntry(vehicle.getUUID(), null);
        }
        cars.clear();
    }
}

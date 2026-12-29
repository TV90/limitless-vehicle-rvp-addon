package org.ywzj.rvp.gametest;

import java.util.List;
import net.minecraft.gametest.framework.AfterBatch;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.ecm.RVP_EcmActiveManager;
import org.ywzj.rvp.entity.ecm.RVP_EcmDecoyEntity;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;

/** 用真实服务器的多维度轮询和实体登记验证主动干扰的整个生成队列。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public final class RVP_ActiveEcmGameTests {
    /** 当前批次的归属车，断言失败时由批次结束回调移除。 */
    private static AbstractVehicle carrier;

    @GameTest(template = "empty", batch = "rvp_active_ecm", timeoutTicks = 50)
    public static void decoysStayInOwnerLevel(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerLevel other = level.getServer().getLevel(Level.NETHER);
        helper.assertTrue(other != null && other != level, "需要第二个维度验证假目标隔离");
        carrier = RVP_MissileAlertGameTests.spawnTargetVehicle(level, helper.absoluteVec(new Vec3(1, 2, 1)));
        carrier.setVehicleId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_active_ecm"));
        helper.assertTrue(RVP_EcmActiveManager.tryFireForVehicle(carrier), "测试车未能启动主动干扰");
        int owner = carrier.getId();
        helper.startSequence().thenExecuteAfter(20, () -> {
            List<RVP_EcmDecoyEntity> decoys = RVP_EcmActiveManager.collectActiveDecoys(level, owner);
            helper.assertTrue(decoys.size() == 4, "应登记四个假目标，实得 " + decoys.size());
            helper.assertTrue(RVP_EcmActiveManager.collectActiveDecoys(other, owner).isEmpty(), "假目标不应跨维度可见");
            helper.assertTrue(RVP_EcmActiveManager.collectActiveDecoys(level, owner).equals(decoys), "异维度查询清除了本维度记录");
            helper.assertTrue(!RVP_EcmActiveManager.tryFireForVehicle(carrier), "冷却中重复触发");
            // 调用本体实体移除流程，检查主动干扰离场清理。
            carrier.discard();
            helper.assertTrue(decoys.stream().noneMatch(RVP_EcmDecoyEntity::isAlive), "载具离场后仍有假目标");
        }).thenSucceed();
    }

    @AfterBatch(batch = "rvp_active_ecm")
    public static void clear(ServerLevel level) {
        if (carrier != null) carrier.discard();
        carrier = null;
    }
}

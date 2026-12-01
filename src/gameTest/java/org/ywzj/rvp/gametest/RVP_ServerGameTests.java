package org.ywzj.rvp.gametest;

import com.google.gson.Gson;
import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.all.RVP_Items;
import org.ywzj.rvp.countermeasure.RVP_CountermeasureSmokeData;
import org.ywzj.rvp.countermeasure.RVP_SmokeEntity;
import org.ywzj.rvp.entity.gunner.ai.profile.GunnerProfileManager;
import org.ywzj.rvp.firesupport.server.RVP_FireSupportTerminalIdentity;

/** 在真实服务端世界验证资源加载、实体生命周期和物品交互。每个用例使用独立的空场景。 */
@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_ServerGameTests {
    /** 服务端启动时必须从数据包发布首代 Gunner 配置；加载失败时管理器会保留第零代。 */
    @GameTest(template = "empty")
    public static void defaultGunnerProfileLoadsAtStartup(GameTestHelper helper) {
        // 读取生产资源监听器的加载代次，能区分成功加载和内置的兜底配置。
        helper.assertTrue(GunnerProfileManager.INSTANCE.getGeneration() > 0, "服务端未成功加载默认 Gunner 配置");
        helper.succeed();
    }

    /** 服务端按游戏刻展开烟幕，达到配置寿命后从世界实体索引移除。 */
    @GameTest(template = "empty", timeoutTicks = 30)
    public static void smokeExpandsThenExpires(GameTestHelper helper) {
        RVP_CountermeasureSmokeData data = new Gson().fromJson("""
                {"explode_tick": 3, "lifetime_tick": 12, "radius": 1, "gravity": 0}
                """, RVP_CountermeasureSmokeData.class);
        // 用注册的实体类型生成烟幕，并通过游戏的初始化入口应用场景配置。
        RVP_SmokeEntity smoke = helper.spawn(RVP_Entities.RVP_SMOKE.get(), 1, 1, 1);
        smoke.initSmoke(data);
        // 读取服务端展开标志和世界中的包围盒，确认烟幕经历了由小变大的过程。
        helper.assertFalse(smoke.isExploded(), "生成时烟幕已提前展开");
        helper.startSequence()
                .thenWaitUntil(() -> helper.assertTrue(smoke.isExploded(), "烟幕未展开"))
                // 核对生产实体首次展开的年龄，再等待世界包围盒扩大到配置直径。
                .thenExecute(() -> helper.assertTrue(smoke.tickCount == data.getExplodeTick(), "烟幕展开时刻错误"))
                .thenWaitUntil(() -> helper.assertTrue(smoke.getBoundingBox().getXsize() == 2, "烟幕未展开到配置直径"))
                .thenWaitUntil(() -> helper.assertTrue(helper.getLevel().getEntity(smoke.getUUID()) == null,
                        "到期的烟幕仍在世界实体索引中"))
                // 实体年龄独立于 GameTest 的起始刻，用配置寿命核对实际移除时刻。
                .thenExecute(() -> helper.assertTrue(smoke.tickCount == data.getLifetimeTick(), "烟幕移除时刻错误"))
                .thenSucceed();
    }

    /** 模拟玩家两次使用同一个终端，中间经过原版物品存档与读取。 */
    @GameTest(template = "empty")
    public static void terminalKeepsIdentityAfterReload(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        FakePlayer player = new FakePlayer(level, new GameProfile(UUID.randomUUID(), "rvp_gametest"));
        // 通过注册物品的正常使用入口分配身份，再用只读接口检查结果。
        ItemStack terminal = new ItemStack(RVP_Items.FIRE_SUPPORT_TERMINAL.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, terminal);
        terminal.use(level, player, InteractionHand.MAIN_HAND);
        UUID identity = RVP_FireSupportTerminalIdentity.read(terminal);
        helper.assertTrue(identity != null, "终端首次使用后缺少实例编号");

        ItemStack restored = ItemStack.of(terminal.save(new CompoundTag()));
        player.setItemInHand(InteractionHand.MAIN_HAND, restored);
        restored.use(level, player, InteractionHand.MAIN_HAND);
        // 从读回的物品检查第二次使用的结果，防止重新分配实例编号。
        helper.assertTrue(identity.equals(RVP_FireSupportTerminalIdentity.read(restored)), "终端读回后实例编号改变");
        helper.succeed();
    }
}

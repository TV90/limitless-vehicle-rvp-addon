package org.ywzj.rvp.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.config.ConfigTracker;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.all.RVP_Entities;
import org.ywzj.rvp.entity.projectile.RVP_BulletEntity;
import org.ywzj.rvp.weapon.data.RVP_EnumWeaponKind;
import org.ywzj.rvp.weapon.data.RVP_WeaponData;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_NuclearExplosionGameTests {
    /** 大杀伤半径与小地形半径独立，核爆视觉不触发大范围方块替换。 */
    @GameTest(template = "empty", batch = "rvp_nuclear_visual")
    public static void nuclearVisualKeepsTerrainRadiusAndDamage(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos center = highTestPosition(helper);
        BlockPos near = center.west();
        BlockPos far = center.offset(0, 0, 12);
        level.setBlockAndUpdate(near, Blocks.GLASS.defaultBlockState());
        level.setBlockAndUpdate(far, Blocks.GRASS_BLOCK.defaultBlockState());
        Pig target = new Pig(EntityType.PIG, level);
        target.setNoGravity(true);
        target.setPos(Vec3.atCenterOf(center.offset(0, 0, -12)));

        try {
            helper.assertTrue(level.addFreshEntity(target), "测试伤害目标未入世");
            float startHealth = target.getHealth();
            detonate(helper, center, true, 4, 42);
            helper.assertTrue(target.getHealth() < startHealth, "地形半径之外的实体未受到 RVP 爆炸伤害");
            helper.assertTrue(level.isEmptyBlock(near), "核爆视觉吞掉了 RVP 的普通方块破坏");
            helper.assertTrue(level.getBlockState(far).is(Blocks.GRASS_BLOCK), "杀伤范围内远处地形被破坏或替换");
            helper.succeed();
        } finally {
            target.discard();
            level.setBlockAndUpdate(near, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(far, Blocks.AIR.defaultBlockState());
        }
    }

    /** 分别验证 destroy_block=false 和 destroy_radius=0 时大半径视觉保留地形。 */
    @GameTest(template = "empty", batch = "rvp_nuclear_visual")
    public static void nuclearVisualHonorsBlockDestructionSwitches(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos center = highTestPosition(helper);
        BlockPos near = center.west();
        level.setBlockAndUpdate(near, Blocks.GLASS.defaultBlockState());
        try {
            detonate(helper, center, false, 40, 42);
            helper.assertTrue(level.getBlockState(near).is(Blocks.GLASS), "destroy_block=false 时仍破坏了方块");
            detonate(helper, center, true, 0, 42);
            helper.assertTrue(level.getBlockState(near).is(Blocks.GLASS), "destroy_radius=0 时仍破坏了方块");
            helper.succeed();
        } finally {
            level.setBlockAndUpdate(near, Blocks.AIR.defaultBlockState());
        }
    }

    /** 存档允许核爆批处理时，新视觉的大半径爆破仍走 RVP 普通方块破坏。 */
    @GameTest(template = "empty", batch = "rvp_nuclear_visual")
    public static void nuclearVisualSkipsBatchedTerrainConversion(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos center = highTestPosition(helper);
        BlockPos near = center.west();
        var spec = (ForgeConfigSpec) ConfigTracker.INSTANCE.fileMap().get("ywzj_rvp-server.toml").getSpec();
        ForgeConfigSpec.BooleanValue immediate = spec.getValues().get("explosion.forceImmediateExplosionDestruction");
        boolean previous = immediate.get();
        level.setBlockAndUpdate(near, Blocks.GLASS.defaultBlockState());
        try {
            immediate.set(false);
            detonate(helper, center, true, 34, 6);
            helper.assertTrue(level.isEmptyBlock(near), "超过 32 格的地形爆炸进入了核爆批处理");
            helper.succeed();
        } finally {
            immediate.set(previous);
            level.setBlockAndUpdate(near, Blocks.AIR.defaultBlockState());
        }
    }

    /** 在空中结算，保证大杀伤半径覆盖的区域与其他 GameTest 的地面结构分离。 */
    private static BlockPos highTestPosition(GameTestHelper helper) {
        BlockPos origin = helper.absolutePos(new BlockPos(1, 1, 1));
        return new BlockPos(origin.getX(), helper.getLevel().getMaxBuildHeight() - 50, origin.getZ());
    }

    /** 走正常武器 JSON 初始化与服务端弹体引爆路径。 */
    private static void detonate(GameTestHelper helper, BlockPos center, boolean destroyBlock,
                                 int destroyRadius, int damageRadius) {
        var data = GsonUtil.GSON.fromJson("""
                {
                  "detonate_data": {
                    "explosion_data": {
                      "explode": true, "damage": 14, "radius": %d, "destroy_block": %b,
                      "destroy_radius": %d, "rvp_nuclear_visual": true
                    }
                  }
                }
                """.formatted(damageRadius, destroyBlock, destroyRadius), RVP_WeaponData.class);
        data.setWeaponId(ResourceLocation.fromNamespaceAndPath(RVP_MOD.MOD_ID, "gametest_nuclear_visual"));
        data.setWeaponKind(RVP_EnumWeaponKind.BOMB);
        helper.assertTrue(data.getExplosionData().isRvpNuclearVisual(), "武器 JSON 未读取 rvp_nuclear_visual");
        var bullet = new TestBomb(helper.getLevel());
        Vec3 position = Vec3.atCenterOf(center);
        bullet.initFromWeapon(data, RVP_EnumWeaponKind.BOMB, null, null, position,
                new TestBomb.AimRot(0.0F, 0.0F), new Vec3(0, -1, 0));
        bullet.detonate(position);
    }

    /** 暴露实际弹体引爆入口供 GameTest 模拟一次命中。 */
    private static final class TestBomb extends RVP_BulletEntity {
        private TestBomb(ServerLevel level) {
            super(RVP_Entities.RVP_BULLET.get(), level);
        }

        private void detonate(Vec3 position) {
            triggerExplosion(position);
        }
    }
}

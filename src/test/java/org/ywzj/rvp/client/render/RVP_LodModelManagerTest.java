package org.ywzj.rvp.client.render;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import org.junit.jupiter.api.Test;
import org.ywzj.rvp.client.resource.vehicle.RVP_LodModel;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_LodModelManagerTest {
    /** 从近到远排列的两级测试规则。 */
    private static final List<RVP_LodModel> RULES = List.of(
            rule("rvp:lod_near", 100.0D, 80.0D, 10.0D, -1.0D, -1.0D),
            rule("rvp:lod_far", 300.0D, 200.0D, 30.0D, 500.0D, 400.0D));

    @Test
    void skinAndAnimationBindingsMustBothMatch() {
        ResourceLocation base = ResourceLocation.tryParse("example:truck");
        ResourceLocation snow = ResourceLocation.tryParse("example:truck_winter");
        assertTrue(RVP_LodModelManager.bindingMatches(base, ResourceLocation.tryParse("example:truck"), true));
        assertFalse(RVP_LodModelManager.bindingMatches(base, snow, true));
        assertFalse(RVP_LodModelManager.bindingMatches(base, base, false));
    }

    @Test
    void selectsLevelsFromFarthestToNearest() {
        assertEquals(1, RVP_LodModelManager.selectLevel(RULES, false, 350.0D, -1, false, 1.0D));
        assertEquals(0, RVP_LodModelManager.selectLevel(RULES, false, 150.0D, -1, false, 1.0D));
        assertEquals(-1, RVP_LodModelManager.selectLevel(RULES, false, 100.0D, -1, false, 1.0D));
    }

    @Test
    void activeLevelUsesPointEightFiveRetreatThreshold() {
        assertEquals(1, RVP_LodModelManager.selectLevel(RULES, false, 256.0D, 1, false, 1.0D));
        assertEquals(0, RVP_LodModelManager.selectLevel(RULES, false, 255.0D, 1, false, 1.0D));
    }

    @Test
    void airborneAndZoomUseTheirDedicatedThresholds() {
        assertEquals(1, RVP_LodModelManager.selectLevel(RULES, true, 250.0D, -1, false, 1.0D));
        assertEquals(1, RVP_LodModelManager.selectLevel(RULES, false, 501.0D, -1, true, 2.0D));
        assertEquals(0, RVP_LodModelManager.selectLevel(RULES, false, 250.0D, -1, true, 2.0D));
    }

    @Test
    void explicitAglUsesCurrentLevelAirHeightOrFirstLevelFallback() {
        assertFalse(RVP_LodModelManager.isAirborne(RULES, -1, 9.99D));
        assertTrue(RVP_LodModelManager.isAirborne(RULES, -1, 10.0D));
        assertFalse(RVP_LodModelManager.isAirborne(RULES, 1, 29.99D));
        assertTrue(RVP_LodModelManager.isAirborne(RULES, 1, 30.0D));
    }

    @Test
    void remoteFirstEvaluationIsImmediateAndThenThrottledForTwentyTicks() {
        assertTrue(RVP_LodModelManager.shouldEvaluate(7L, null, true));
        assertFalse(RVP_LodModelManager.shouldEvaluate(7L, null, false));
        assertFalse(RVP_LodModelManager.shouldEvaluate(26L, 7L, true));
        assertTrue(RVP_LodModelManager.shouldEvaluate(27L, 7L, true));
    }

    @Test
    void localLodCommandsDefaultToEnabledAndPreserveSiblingCommands() {
        assertTrue(RVP_LodModelManager.isEnabled());
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.register(Commands.literal("rvp").then(Commands.literal("debug")));
        // 在已有 /rvp 节点上追加客户端指令，不能挤掉其他子命令。
        RVP_LodCommands.register(new RegisterClientCommandsEvent(dispatcher, null));
        var root = dispatcher.getRoot().getChild("rvp");
        assertNotNull(root.getChild("debug"));
        var lod = root.getChild("lod");
        assertNotNull(lod.getCommand());
        assertNotNull(lod.getChild("on").getCommand());
        assertNotNull(lod.getChild("off").getCommand());
    }

    @Test
    void fixedWingUsesJ20DistancesInBothPosesAndRetreatsWithHysteresis() {
        var rules = List.of(rule("rvp:lod", 100, 100, 10, 250, 250));
        for (boolean air : List.of(false, true)) {
            for (boolean zoom : List.of(false, true)) {
                double threshold = zoom ? 250 : 100;
                double factor = zoom ? 3 : 1;
                assertEquals(-1, RVP_LodModelManager.selectLevel(rules, air, threshold, -1, zoom, factor));
                assertEquals(0, RVP_LodModelManager.selectLevel(rules, air, threshold + .1, -1, zoom, factor));
                assertEquals(0, RVP_LodModelManager.selectLevel(rules, air, threshold * .9, 0, zoom, factor));
                assertEquals(-1, RVP_LodModelManager.selectLevel(rules, air, threshold * .85, 0, zoom, factor));
            }
        }
        // 无可收放轮组的小型飞机可以省略 model_air，两种状态共用同一份几何。
        assertEquals(rules.get(0).modelId(false), rules.get(0).modelId(true));
    }

    /** 创建测试 LOD 规则。 */
    private static RVP_LodModel rule(String modelId, double distance, double airDistance,
                                     double airHeight, double zoomDistance, double zoomAirDistance) {
        return new RVP_LodModel(new ResourceLocation(modelId), null, null,
                distance, airDistance, airHeight, zoomDistance, zoomAirDistance);
    }
}

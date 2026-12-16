package org.ywzj.rvp.weapon.data;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;
import org.ywzj.vehicle.custom.serialize.GsonUtil;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RVP_DeploymentDataTest {
    /** 测试当前 schema 反序列化与 getter 边界归一化的 Gson 实例。 */
    private static final Gson GSON = new Gson();

    @Test
    void defaultsAreDisabledWithDocumentedFieldValues() {
        RVP_DeploymentData data = GSON.fromJson("{}", RVP_DeploymentData.class);
        assertFalse(data.isEnabled());
        assertTrue(data.isStickToBlock());
        assertTrue(data.isStickToVehicle());
        assertEquals(0, data.getArmTicks());
        assertFalse(data.isProximityTrigger());
        assertEquals(0f, data.getTriggerRadius(), 1.0E-6f);
        assertEquals(List.of("living", "vehicle"), data.getTriggerTargets());
        assertTrue(data.triggersLiving());
        assertTrue(data.triggersVehicle());
        assertTrue(data.isOwnerImmune());
        assertFalse(data.isDeployOnSpawn());
        assertFalse(data.isChainDetonation());
    }

    @Test
    void weaponDataDeploymentDefaultsToNullAndKeepsExplicitDisabledObject() {
        RVP_WeaponData none = GsonUtil.GSON.fromJson("{}", RVP_WeaponData.class);
        assertNull(none.getDeploymentData());

        RVP_WeaponData disabled = GsonUtil.GSON.fromJson(
                "{\"deployment_data\":{\"enabled\":false,\"stick_to_block\":false}}", RVP_WeaponData.class);
        assertNotNull(disabled.getDeploymentData());
        assertFalse(disabled.getDeploymentData().isEnabled());
        assertFalse(disabled.getDeploymentData().isStickToBlock());
    }

    @Test
    void parsesConfiguredValuesAndNormalizesInvalidBounds() {
        String json = """
                {"enabled":true,"stick_to_block":false,"stick_to_vehicle":false,"arm_ticks":-5,
                 "proximity_trigger":true,"trigger_radius":-2.5,
                 "trigger_targets":[" Vehicle ","living","vehicle","unknown",null],
                 "owner_immune":false,"deploy_on_spawn":true,"chain_detonation":true}
                """;
        RVP_DeploymentData data = GSON.fromJson(json, RVP_DeploymentData.class);
        assertTrue(data.isEnabled());
        assertFalse(data.isStickToBlock());
        assertFalse(data.isStickToVehicle());
        assertEquals(0, data.getArmTicks());
        assertTrue(data.isProximityTrigger());
        assertEquals(0f, data.getTriggerRadius(), 1.0E-6f);
        assertEquals(List.of("vehicle", "living", "unknown"), data.getTriggerTargets());
        assertTrue(data.triggersVehicle());
        assertTrue(data.triggersLiving());
        assertFalse(data.isOwnerImmune());
        assertTrue(data.isDeployOnSpawn());
        assertTrue(data.isChainDetonation());
    }

    @Test
    void emptyOrNullTriggerTargetsFollowDocumentedFallbacks() {
        RVP_DeploymentData empty = GSON.fromJson("{\"trigger_targets\":[]}", RVP_DeploymentData.class);
        assertTrue(empty.getTriggerTargets().isEmpty());
        assertFalse(empty.triggersLiving());
        assertFalse(empty.triggersVehicle());

        RVP_DeploymentData nullList = GSON.fromJson("{\"trigger_targets\":null}", RVP_DeploymentData.class);
        assertEquals(List.of("living", "vehicle"), nullList.getTriggerTargets());

        RVP_DeploymentData nanRadius = GSON.fromJson("{\"trigger_radius\":\"NaN\"}", RVP_DeploymentData.class);
        assertEquals(0f, nanRadius.getTriggerRadius(), 1.0E-6f);
    }
}

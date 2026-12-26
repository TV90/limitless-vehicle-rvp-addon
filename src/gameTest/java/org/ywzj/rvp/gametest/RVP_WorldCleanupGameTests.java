package org.ywzj.rvp.gametest;

import java.util.Map;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.gametest.GameTestHolder;
import net.minecraftforge.gametest.PrefixGameTestTemplate;
import org.ywzj.rvp.RVP_MOD;
import org.ywzj.rvp.weapon.effects.RVP_ExplosionTickHandler;
import org.ywzj.rvp.weapon.effects.RVP_VehicleExplosion;
import org.ywzj.rvp.weapon.fuse.RVP_AirburstRangeStore;
import org.ywzj.vehicle.all.AllEntities;
import org.ywzj.vehicle.custom.part.data.WeaponUnitData;
import org.ywzj.vehicle.custom.part.data.WeaponUnitPojo;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;

@GameTestHolder(RVP_MOD.MOD_ID)
@PrefixGameTestTemplate(false)
public class RVP_WorldCleanupGameTests {
    @GameTest(template = "empty", batch = "rvp_world_cleanup")
    public static void unloadedWorldDropsOnlyItsOwnQueueAndRanges(GameTestHelper helper) throws Exception {
        var a = helper.getLevel();
        var b = a.getServer().getLevel(Level.NETHER);
        var car = new WheeledVehicle(AllEntities.WHEELED_VEHICLE.get(), a);
        var other = new WheeledVehicle(AllEntities.WHEELED_VEHICLE.get(), b);
        var gun = new WeaponUnit(0, car, new WeaponUnitData(new WeaponUnitPojo()));
        var second = new WeaponUnit(0, other, new WeaponUnitData(new WeaponUnitPojo()));
        var field = RVP_VehicleExplosion.class.getDeclaredField("PENDING_LARGE");
        field.setAccessible(true);
        var queues = (Map<?, ?>) field.get(null);
        var enqueue = RVP_VehicleExplosion.class.getDeclaredMethod("enqueueLargeExplosion", ServerLevel.class, Explosion.class);
        enqueue.setAccessible(true);
        try {
            for (var level : new ServerLevel[]{a, b}) {
                var task = new RVP_VehicleExplosion(level, null, null, Vec3.ZERO, 33, 0, true);
                enqueue.invoke(task, level, new Explosion(level, null, 0, 0, 0, 33, false, Explosion.BlockInteraction.KEEP));
            }
            RVP_AirburstRangeStore.set(car, gun, 0, 150);
            RVP_AirburstRangeStore.set(other, second, 0, 300);
            helper.assertTrue(queues.containsKey(a) && queues.containsKey(b)
                    && RVP_AirburstRangeStore.get(car, gun, 0) == 150, "missing initial state");
            RVP_ExplosionTickHandler.onLevelUnload(new LevelEvent.Unload(a));
            RVP_AirburstRangeStore.clearLevel(a);
            helper.assertTrue(!queues.containsKey(a) && queues.containsKey(b), "wrong explosion queue removed");
            helper.assertTrue(RVP_AirburstRangeStore.get(car, gun, 0) == 0
                    && RVP_AirburstRangeStore.get(other, second, 0) == 300, "wrong airburst range removed");
        } finally {
            for (var level : new ServerLevel[]{a, b}) {
                RVP_ExplosionTickHandler.onLevelUnload(new LevelEvent.Unload(level));
                RVP_AirburstRangeStore.clearLevel(level);
            }
        }
        helper.succeed();
    }
}

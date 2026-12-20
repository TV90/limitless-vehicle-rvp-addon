package org.ywzj.rvp.drive;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.ywzj.vehicle.all.AllKeys;
import org.ywzj.vehicle.entity.vehicle.WheeledVehicle;
import org.ywzj.vehicle.vehicle.part.SuspensionUnit;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.ywzj.rvp.drive.RVP_DownlinkProbe.DIR;

/** 只在真实客户端读取渲染阶段的轮底支撑点和地形碰撞面。 */
@Mod.EventBusSubscriber(modid = "ywzj_rvp", value = Dist.CLIENT)
public final class WheelView {
    // 仅在隔离实车窗口采样，离开座位不再应用制动输入。
    private static int active = -1;
    private static boolean braking;
    // 本体渲染的偏移、安装轴和轮底支撑点。读取既有计算，不替换插值。
    private static final Method OFFSET = method("getVisualOffset", float.class);
    private static final Method ROTATION = method("getSuspensionRotation", float.class);
    private static final Method SUPPORT = method("getSupportOffsets");

    private static Method method(String name, Class<?>... args) {
        try {
            var m = SuspensionUnit.class.getDeclaredMethod(name, args);
            m.setAccessible(true);
            return m;
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(error);
        }
    }

    @SubscribeEvent
    public static void keys(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.START || DIR == null || !Boolean.getBoolean("rvp.wheelQA")) return;
        var player = Minecraft.m_91087_().f_91074_;
        // 沿用真实驾驶员按键。行进中按后退，由本体施加制动力。
        active = player != null && player.m_20202_() instanceof WheeledVehicle car && car.getDriver() == player
                && Files.exists(Path.of(DIR, "wheel-" + car.m_19879_())) ? car.m_19879_() : -1;
        boolean down = active >= 0 && Files.exists(Path.of(DIR, "brake"));
        if (down != braking) {
            AllKeys.BACKWARD.m_7249_(down);
            braking = down;
            System.out.println("WHEEL_BRAKE " + System.currentTimeMillis() + " " + active + " " + down);
        }
    }

    @SubscribeEvent
    public static void frame(RenderLevelStageEvent event) throws ReflectiveOperationException {
        if (active < 0 || event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) return;
        var player = Minecraft.m_91087_().f_91074_;
        if (player == null || !(player.m_20202_() instanceof WheeledVehicle car) || car.m_19879_() != active) return;
        float t = event.getPartialTick();
        var row = new StringBuilder("WHEEL_VIEW ").append(System.currentTimeMillis()).append(' ').append(active);
        // 以本体插值位置和旋转还原各轮底，取各支撑点对路面最小有符号距离。正值悬空，负值下陷。
        for (var wheel : car.getSuspensionUnits()) {
            Vec3 offset = (Vec3)OFFSET.invoke(wheel, t);
            var pivot = wheel.worldPositionWithBaseRot(wheel.getPivotOffset(), t);
            var shift = car.rotYXZ(t).transform(vector(offset));
            var rot = (Quaternionf)ROTATION.invoke(wheel, t);
            double gap = Double.POSITIVE_INFINITY;
            for (var point : (List<?>)SUPPORT.invoke(wheel)) {
                var local = rot.transform(vector((Vec3)point)).add(shift);
                double x = pivot.f_82479_ + local.x, y = pivot.f_82480_ + local.y, z = pivot.f_82481_ + local.z;
                var probe = new AABB(x-.00001, y-1, z-.00001, x+.00001, y+.75, z+.00001);
                for (var box : car.physicsEngine.getBlockCollisionBoxes(probe))
                    if (box.f_82292_ <= y+.75) gap = Math.min(gap, y-box.f_82292_);
            }
            row.append(' ').append(wheel.getIndex()).append(',').append(offset.f_82480_).append(',')
                    .append(gap).append(',').append(wheel.isGrounded() ? 1 : 0);
        }
        System.out.println(row);
    }

    private static Vector3f vector(Vec3 v) {
        return new Vector3f((float)v.f_82479_, (float)v.f_82480_, (float)v.f_82481_);
    }
}

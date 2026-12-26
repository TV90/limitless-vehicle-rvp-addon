package org.ywzj.rvp.client.state;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.settings.IKeyConflictContext;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.client.settings.KeyModifier;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.ywzj.rvp.client.RVP_Keys;
import org.ywzj.rvp.client.drive.RVP_DriveClient;
import org.ywzj.vehicle.all.AllKeys;
import org.ywzj.vehicle.entity.vehicle.AbstractVehicle;
import org.ywzj.vehicle.entity.vehicle.FixedWingVehicle;
import org.ywzj.vehicle.entity.vehicle.RotaryWingVehicle;
import org.ywzj.vehicle.network.Channel;
import org.ywzj.vehicle.vehicle.part.WeaponUnit;
import org.ywzj.vehicle.network.message.ClientVehicleAction;

/** 本地玩家的唯一地点。自定义键位上下文使步行和地面载具仍使用原来的 F。 */
public enum RVP_AircraftMark implements IKeyConflictContext {
    /** 同一客户端的按键和三个显示入口共用。 */
    INSTANCE;

    /** 标记所在维度。 */
    private ResourceLocation dimension;
    /** 当前地点，空表示下一次按键取点。 */
    private Vec3 point;
    /** 单独按下减速板键的飞行器，组合键使用后不再补发。 */
    private AbstractVehicle pendingBrake;

    @Nullable
    private static AbstractVehicle aircraft() {
        var player = Minecraft.getInstance().player;
        if (player == null || player.isSpectator() || !player.isAlive()) return null;
        // 固定翼和旋翼都按当前实际乘坐关系判断，包括部署的子机。
        if (!(player.getVehicle() instanceof AbstractVehicle vehicle) || vehicle.isDestroyed()) return null;
        return vehicle instanceof FixedWingVehicle || vehicle instanceof RotaryWingVehicle ? vehicle : null;
    }

    @Override public boolean isActive() {
        // 弹上镜头和界面不消费飞行操作。
        var mc = Minecraft.getInstance();
        return mc.screen == null && mc.isWindowActive() && inAircraftView();
    }

    /** 在飞行载具和吊舱视角显示，弹上视频不显示。 */
    public boolean inAircraftView() {
        return !RVP_ClientHitlState.isActive() && aircraft() != null;
    }

    @Override public boolean conflicts(IKeyConflictContext other) {
        return other == this || other == KeyConflictContext.IN_GAME;
    }

    /** 只在按下沿执行，取消时不读取准星，未命中也不切换下一次操作。 */
    void toggle(ResourceLocation world, Supplier<Vec3> pick) {
        point = position(world) == null ? pick.get() : null;
        dimension = point == null ? null : world;
    }

    @Nullable public Vec3 position(ResourceLocation world) {
        return world.equals(dimension) ? point : null;
    }

    public void clear() {
        dimension = null;
        point = null;
        pendingBrake = null;
    }

    /** 只操作本人所在飞行器的当前武器站，沿用火控损坏判定。 */
    @Nullable
    private static WeaponUnit focusStation() {
        var vehicle = aircraft();
        if (vehicle == null || !(vehicle.getOwnOperatorUnit(Minecraft.getInstance().player) instanceof WeaponUnit unit)
                || !unit.withFocusLocker() || RVP_ClientFcsState.isDestroyed(unit)) return null;
        return unit;
    }

    /** 复用焦点会话读取拖动和远景查询后的坐标，不重复发射射线。 */
    public void tick() {
        checkBrake();
        if (point == null) return;
        var unit = focusStation();
        if (unit != null && unit.getVehicle().level().dimension().location().equals(dimension)) {
            follow(RVP_ClientFocusLock.focusTarget(unit));
        }
    }

    /** 单独解锁时保留最后一个地点，单独锁定不创建个人点。 */
    void follow(@Nullable Vec3 target) {
        if (point != null && target != null) point = target;
    }

    /** 输入被界面、失焦或换车打断时，不再向旧车提交延迟动作。 */
    public void checkBrake() {
        if (pendingBrake != null && (!isActive() || pendingBrake != aircraft())) pendingBrake = null;
    }

    /** 按键和地图共用开关及焦点联动，取消时忽略新坐标。 */
    public void toggleAt(Supplier<Vec3> pick) {
        if (!inAircraftView()) return;
        var world = Minecraft.getInstance().level.dimension().location();
        boolean cancel = position(world) != null;
        toggle(world, pick);
        // 未命中时不影响已有焦点。直接写入现有火控，避免按 R 的二次射线与实体锁分流。
        var unit = focusStation();
        if (unit != null && (cancel || point != null)) unit.setFocusLockPos(point);
    }

    /** 由本体按键分发入口调用，区分同一减速板键的单独使用和组合使用。 */
    public boolean handle(int key, int scanCode, int action) {
        if (action == GLFW.GLFW_REPEAT) return false;
        checkBrake();
        var input = key >= GLFW.GLFW_MOUSE_BUTTON_1 && key <= GLFW.GLFW_MOUSE_BUTTON_LAST
                ? InputConstants.Type.MOUSE.getOrCreate(key) : InputConstants.getKey(key, scanCode);
        var binding = RVP_Keys.AIRCRAFT_MARK;
        if (action == GLFW.GLFW_PRESS && binding.isActiveAndMatches(input)) {
            pendingBrake = null;
            // 视角按键沿用 GPS 射线，地图则直接传入右键坐标。
            toggleAt(() -> RVP_ClientGPSUtil.raycastGPSTarget(Minecraft.getInstance()));
            return true;
        }
        if (!AllKeys.TOGGLE_AIRBRAKE.getKey().equals(input)) return false;
        if (action == GLFW.GLFW_PRESS && binding.getKeyModifier() == KeyModifier.CONTROL
                && KeyModifier.CONTROL.matches(input) && !binding.isUnbound() && isActive()) {
            pendingBrake = aircraft();
            return true;
        }
        if (action == GLFW.GLFW_RELEASE && pendingBrake != null) {
            // 和现有本体驾驶转发使用同一通道，未接管时仍走原版载具动作包。
            var packet = new ClientVehicleAction();
            packet.vehicleEntityId = pendingBrake.getId();
            packet.toggleAirbrake = true;
            pendingBrake = null;
            if (!RVP_DriveClient.action(packet)) Channel.CHANNEL.sendToServer(packet);
        }
        return false;
    }
}

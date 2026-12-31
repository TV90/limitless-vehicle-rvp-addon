package org.ywzj.rvp.client.state;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.ywzj.rvp.network.C2SRemoteArtillery;
import org.ywzj.rvp.network.C2SRemoteArtillery.Action;
import org.ywzj.rvp.network.RVP_Network;
import org.ywzj.rvp.network.S2CRemoteArtillery;

import java.util.function.Consumer;

/** K 键地图的一次母车操作。母车可完全离开客户端实体追踪范围。 */
public final class RVP_RemoteArtilleryClient {
    /** 服务端推送的可用母车及其最新火控状态，离开世界时清空。 */
    @Nullable private static S2CRemoteArtillery latest;
    /** 在关闭重开地图之间保持递增，以区分前一次操作的回包。 */
    private static long revision;
    /** 当前页面绑定的子机、母车及其显示数据，关系变化时关闭页面。 */
    private S2CRemoteArtillery state;
    /** 地图操作统一发往当前连接，关闭页面时连接可能已经断开。 */
    private final Consumer<C2SRemoteArtillery> sender;
    /** 最新鼠标指向的地图坐标，空格和左键共用。 */
    @Nullable private Vec3 target;
    /** 记录 GPS 接管，清空时一并丢弃空格键的旧目标。 */
    private boolean followingGPS;
    /** 每客户端刻只发送一次最后的悬停位置或弹道变更。 */
    private boolean aimChanged;
    /** 当前页面的弹道选择，随下一次选点或开火一同发送。 */
    private boolean high;
    /** 等待开火或切换回执期间锁定本次操作，避免悬停覆盖目标。 */
    private long awaiting;

    public static void accept(S2CRemoteArtillery update) {
        latest = update.parentId() < 0 ? null : update;
    }

    public static void clear() {
        latest = null;
    }

    @Nullable
    public static RVP_RemoteArtilleryClient open() {
        // 仅为当前实际乘坐的子机接管普通 K 键地图入口。
        if (!available()) return null;
        return new RVP_RemoteArtilleryClient(latest, packet -> {
            if (Minecraft.getInstance().getConnection() != null) RVP_Network.CHANNEL.sendToServer(packet);
        });
    }

    private static boolean available() {
        var player = Minecraft.getInstance().player;
        return latest != null && player != null && player.getVehicle() != null
                && player.getVehicle().getId() == latest.childId();
    }

    RVP_RemoteArtilleryClient(S2CRemoteArtillery initial, Consumer<C2SRemoteArtillery> sender) {
        state = initial;
        this.sender = sender;
        high = initial.high();
        // 通知服务端开始同步详细火控，旧页面的待发目标不能带入新页面。
        send(Action.OPEN, initial.selected());
    }

    public S2CRemoteArtillery state() {
        return state;
    }

    public boolean high() {
        return high;
    }

    public boolean tick() {
        // 当前乘员和服务器授权必须指向同一次遥控。
        // 服务端自行读取 GPS，此处只更新空格与弹道切换使用的坐标。
        Vec3 gps = RVP_ArtilleryFireControlState.gpsTarget();
        if (gps != null || followingGPS) {
            if (!java.util.Objects.equals(target, gps)) aimChanged = false;
            target = gps;
            followingGPS = gps != null;
        }
        return available() && tick(latest);
    }

    boolean tick(S2CRemoteArtillery update) {
        // 失联或换乘时不把同一张地图静默切到其他武器站。
        if (state.childId() != update.childId() || state.parentId() != update.parentId()) {
            return false;
        }
        state = update;
        // 合并一帧内的连续选点，开火点击则立即携带最终坐标提交。
        if (aimChanged && !locked()) send(Action.AIM, state.selected());
        return true;
    }

    private boolean locked() {
        return state.revision() < awaiting || state.pending();
    }

    public void designate(Vec3 point) {
        // 避免静止鼠标重复触发服务端解算。
        if (!locked() && !point.equals(target)) {
            target = point;
            aimChanged = true;
        }
    }

    public void toggleTrajectory() {
        // 已提交的待发目标保持弹道不变。
        if (locked()) return;
        high = !high;
        aimChanged = target != null;
    }

    public void fire(@Nullable Vec3 point) {
        // 空格复用最后的选点，左键直接指定并请求发射。
        if (locked()) return;
        if (point != null) target = point;
        if (target != null) awaiting = send(Action.FIRE, state.selected());
    }

    public void select(int slot) {
        if (slot == state.selected()) return;
        target = null;
        // 切换由服务端确认，取消上一武器的待发请求。
        awaiting = send(Action.SWITCH, slot);
    }

    public void close() {
        // 正常关闭或替换页面时结束远程待发，保留子机驾驶关系。
        send(Action.CLOSE, state.selected());
    }

    private long send(Action action, int slot) {
        aimChanged = false;
        // 只提交地图操作，不从客户端指定炮口、射角或命中结果。
        sender.accept(new C2SRemoteArtillery(
                state.childId(), state.parentId(), action, slot, target, high, ++revision));
        return revision;
    }
}

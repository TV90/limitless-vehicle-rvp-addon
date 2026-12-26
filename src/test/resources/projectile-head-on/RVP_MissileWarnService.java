package org.ywzj.rvp.server.warn;
import net.minecraft.world.entity.Entity;
import org.ywzj.rvp.guidance.RVP_EnumGuidanceType;
/** 离线进程没有 Forge 网络，丢弃告警展示消息，严禁放入生产类路径。 */
public final class RVP_MissileWarnService {
 public static void tickRwr(Entity shot, Entity target, boolean active) {}
 public static void tickTracking(Entity shot,RVP_EnumGuidanceType type,Entity target,boolean tracking,boolean smoke) {}
}

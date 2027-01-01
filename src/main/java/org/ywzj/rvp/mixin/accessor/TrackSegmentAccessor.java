package org.ywzj.rvp.mixin.accessor;

import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 直接读取本体平滑后的不可变路径段，不复制几何或重新估算段长。 */
@Mixin(targets = "org.ywzj.vehicle.vehicle.part.TrackUnit$PathSegment", remap = false)
public interface TrackSegmentAccessor {
    /** 沿履带绕行方向的起点。 */
    @Accessor("start") Vec3 rvp$start();

    /** 沿履带绕行方向的终点。 */
    @Accessor("end") Vec3 rvp$end();

    /** 半节差向量退化时使用本体段切线。 */
    @Accessor("tangent") Vec3 rvp$tangent();

    /** 本体剔除短段后保留的弧段长度，单位为格。 */
    @Accessor("length") double rvp$length();
}

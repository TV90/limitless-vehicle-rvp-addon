package org.ywzj.rvp.client.render.animation.runner;

import com.github.mcmodderanchor.simplebedrockmodel.v1.common.animation.BedrockAnimation;
import com.google.gson.annotations.SerializedName;
import org.ywzj.rvp.util.RadarUnitSwitchableAdapter;
import org.ywzj.vehicle.client.render.animation.context.BaseAnimationContext;
import org.ywzj.vehicle.client.render.animation.runner.SwitchableRunner;
import org.ywzj.vehicle.vehicle.part.RadarUnit;
import org.ywzj.vehicle.vehicle.part.SwitchableUnit;

public final class RVP_SwitchableRunnerFactory {

    private RVP_SwitchableRunnerFactory() {}

    public static SwitchableRunner create(SwitchableUnit<?> unit, BedrockAnimation animation, boolean invert) {
        if (unit instanceof RadarUnitSwitchableAdapter) {
            return new RVP_RadarLoopSwitchableRunner(unit, animation, invert);
        }
        return new SwitchableRunner(unit, animation, invert);
    }

    public static SwitchableRunner createRadar(RadarUnit radar, BedrockAnimation animation, boolean invert,
                                               BaseAnimationContext context, String key, RadarScanGate gate) {
        RadarUnitSwitchableAdapter unit = new RadarUnitSwitchableAdapter(radar);
        if (!invert && gate != null && gate.switchable() != null && !key.equals(gate.switchable())
                && Float.isFinite(gate.maxProgressSeconds()) && gate.maxProgressSeconds() >= 0) {
            // 每次查询同车的基座轨道进度，两个轨道可以按任意顺序注册。
            return new RVP_RadarLoopSwitchableRunner(unit, animation, false,
                    () -> context.getSwitchableRunner(gate.switchable()) instanceof RVP_RadarLoopSwitchableRunner fold
                            && fold.getProgressInSecond() <= gate.maxProgressSeconds(),
                    gate.sweepReturnSeconds());
        }
        // 基座收拢轨道和未配置启转条件的雷达沿用默认播放器。
        return create(unit, animation, invert);
    }

    public record RadarScanGate(
            /** 同一控制器声明的基座收拢动画引用。 */
            String switchable,
            /** 允许扫描的最大基座收拢进度（秒），默认 0 表示基座完全展开。 */
            @SerializedName("max_progress_s") float maxProgressSeconds,
            /** 扫描首尾同姿态时的最远归位时间（秒），默认 0 表示原回放速度。 */
            @SerializedName("sweep_return_s") float sweepReturnSeconds
    ) {}
}

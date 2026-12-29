package org.ywzj.rvp.config;

public class LauncherDeployLocalState {
    public LauncherDeployRuntimeManager.State state;
    public int progressTick;
    // 上次完全展开时的实际瞄准姿态。收放途中反向时沿同一条轨迹返回。
    public float openPitchOffset;
    public float openYaw;

    public LauncherDeployLocalState(LauncherDeployRuntimeManager.State state, int progressTick) {
        this.state = state;
        this.progressTick = progressTick;
    }
}

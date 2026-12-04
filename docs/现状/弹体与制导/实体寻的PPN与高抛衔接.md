# 实体寻的 PPN 与高抛衔接

制导源分派、目标状态写入、公共执行方法的职责及自动验收入口见[导弹制导运行时](导弹制导运行时.md)。本文维护 PPN、前馈和高抛本身的计算规则。

核对日期：2026-12-05。IR/SARH 从首次有效寻的开始由 PIP 短时混合至持续 PPN；ARH/AIR 在实际自主捕获前保留中段 PIP，捕获后才开始相同的接管窗口。PPN 按目标视线转动修正航向，PIP 预测未来相遇点；一般高抛与 IR 目标上空路线仍按原配置执行，不能把整条飞行链统称为全程纯 PPN。

## 1. 接入范围与优先级

| 条件／路径 | 当前行为 |
| --- | --- |
| RVP 导弹，生效类型 IR/SARH，意图提供存活实体且源类型一致 | 通过预测门后开始短时接管，窗口结束后持续 PPN |
| ARH/AIR 未自主捕获，意图提供有效中继实体 | 通过预测门后保留 PIP，不以指定身份冒充弹上捕获 |
| ARH/AIR 已自主捕获，意图提供存活实体且源类型一致 | 开始短时接管，窗口结束后持续 PPN |
| 主 GPS 切到上述末段，已真正捕获并提供实体意图 | 可进入相同实体控制链 |
| `predict_target_pos=false`、总飞行起始 Tick 未到或诱饵保持 | 保留原回退，不进入 PPN |
| 一级燃尽、等待第二脉冲 | 不改变 PIP/PPN 资格；推进仍按原条件决定点火 |
| 坐标、失锁记忆点、反辐射、激光、电视、SACLOS、驾束、人工直控 | 不因本功能变为 PPN |
| 非导弹弹体 | 不进入实体 PPN |
| 有效 PRESET 路线 | 先由 PRESET 分支消费；不当作 PPN |
| IR 特殊目标上空俯冲条件成立 | 先进入独立上空路线，不走一般 PPN 高抛混合 |

原搜索、距离、角度、归属、反制和捕获门继续生效。提高比例系数不提高 G、攻角或机头转速上限。`max_lateral_accel` 当前仍未见运动消费，不能用它调实际机动预算。

IR/AIR/ARH/SARH 的持续跟踪角与执行前角度门共用弹头方向，首次捕获仍沿用弹头搜索锥。GPS、电视、SACLOS、驾束与人工操控保留原速度轴口径；气动转向预算和攻角仍围绕速度轴计算。

## 2. PPN 请求与实际执行

[RVP_ProportionalNavigationMath](../../../src/main/java/org/ywzj/rvp/guidance/trajectorymath/util/RVP_ProportionalNavigationMath.java)按当前真实观测计算：

```text
r = 目标瞄准点 - 导弹位置
v相对 = 目标速度 - 导弹速度
omega = (r × v相对) / |r|²
a = N × (omega × 导弹速度)
```

位置为格，速度为格/Tick，加速度为格/Tick²，视线角速度为弧度/Tick。PPN 这一项不读目标加速度；同一控制链中的 PIP 前馈仍会使用统一采样的目标运动信息。

自动实体寻的复用 `predict_target_pos` 开关；`predict_target_pos_gain` 默认 3，作为 PPN 系数 N；`predict_target_pos_start_tick` 默认 10，按总飞行刻计时，末段不重新等待。退化输入、零速、重合和奇异反向情况由数学层安全回退，不凭空生成无限转向。

请求交给 [RVP_GuidanceRuntimeMath](../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeMath.java)和共用姿态执行器，实际仍受气动、动压、总攻角、双轴惯量及机头总转角限制。候选试算只读，正式姿态／载荷提交一次；推力和阻力在运动阶段结算。

## 3. PIP 到 PPN 的捕获接管窗口

`ppn_lead_feedforward_ticks` 默认 **10 个飞行 Tick**，非有限或负值按 0；0 表示立即接管。它表示首次有效寻的后的固定混合时长，不取决于剩余相遇时间，也不增加机动能力：

```text
duration = ppn_lead_feedforward_ticks
x = clamp((当前飞行Tick-本次寻的接管起始Tick)/duration,0,1)
leadWeight = 1-x²×(3-2x)
```

窗口首刻 PIP 权重为 1，中点为 0.5，结束时为 0；即使目标仍很远，也不再混回 PIP。预测无解或 PPN 不处于有效状态时不混入 PIP。失锁清目标、换目标或重新自主捕获时重新开始计时；同刻重复计算不会推进时钟，虚实交接和运行态存档保留起始刻。当前权重为 0 时仍会求一次 PIP 相遇解用于诊断，不能据此声称末段不调用 PIP 求解器。

```mermaid
flowchart LR
    A[真实目标观测] --> B[PPN速度请求]
    A --> C[PIP路线请求]
    B --> D[按捕获后的接管时间混合]
    C --> D
    D --> E[按高抛距离权重混入路线]
    E --> F[同一姿态执行器]
```

## 4. 高抛及目标上空俯冲

### 一般高抛

`loft_height_above_target` 把辅助点抬到真实目标上方；水平距离进入 `[loft_end_distance,loft_end_distance+loft_blend_distance]` 后按 smoothstep 退坡。

| 高抛权重 | 请求 |
| --- | --- |
| 1 | 完整 PIP 高抛路线 |
| 0～1 | PIP 高抛路线与“PPN＋接管混合”请求之间球面混合 |
| 0 | 接管窗口内保留短时混合，结束后持续 PPN |

PPN 仍观测真实目标，辅助高度变化不冒充目标自身速度。ARH/AIR 自主捕获后撤销高抛路线，实际机头继续受惯量和转角限制；不保证理想请求在捕获事件前后完全连续。普通高抛与 `top_attack_height` 同配时，当前高抛请求优先。

### IR 目标上空路线

`loft_height_above_target>0`、`loft_overhead_min_launch_distance>0`、当前 IR 且未自主捕获时，按目标离原发射点水平距离选择一次 APPROACH 或 DIRECT。进入 APPROACH 后，飞向目标预计位置上空；水平距离不大于 `max(loft_end_distance,当前速率)` 时进入 DIVE，使用最多 24 Tick 的目标运动预测点。

`loft_dive_turning_factor>0` 时覆写这一俯冲段因子；实际执行仍按现有 G 优先与攻角约束。该路线由点制导执行器处理，不能解释成一般 loft 权重的另一档 PPN。

## 5. 虚实交接、诊断与验证

虚拟中段运行同一实体制导和运动入口，不维护另一套 PPN。姿态角速度、目标观测、接管起始刻及路线状态随现有运行态交接，见[虚拟中段](导弹虚拟中段弹道.md)。

`/rvpdebug projectilelife on` 可观察 `PPN`、`LOFT_PIP`、`LOFT_PIP_PPN_BLEND`、`OVERHEAD_APPROACH`／`OVERHEAD_DIVE`，开启攻角时有相应后缀；还应检查 `ppnStatus`、`ppnGain`、视线转速、请求法向加速度、`loftRouteWeight` 和前馈权重。

现有测试 [RVP_EntityPPNGuidanceTest](../../../src/test/java/org/ywzj/rvp/projectile/simulation/RVP_EntityPPNGuidanceTest.java)覆盖实际捕获准入、接管首刻/中点/结束、远距持续 PPN、二脉冲等待、弹轴角度门与接管运行态恢复。[RVP_GuidanceGameTests](../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_GuidanceGameTests.java)使用真实服务端验证捕获接管、等待制导与弹轴角度门。专项回放输入见 [PPN 场景目录](../../../src/test/resources/projectile-ppn-simulation/README.md)。另一类 `RVP_ProjectileInertiaSimulationTest` 的场景 `@TestFactory` 仍被注释，不属于当前默认测试覆盖。

```powershell
./gradlew test "--tests=org.ywzj.rvp.projectile.simulation.RVP_EntityPPNGuidanceTest"
./gradlew projectileSimulation "-PprojectileScenario=src/test/resources/projectile-ppn-simulation" "-PprojectileOutput=build/projectile-ppn-current"
```

执行前使用项目 Java 17 环境。当前 `projectileSimulation` 导出生产控制链；`-PprojectileGuidance=PIP` 目前没有构建读取方，不能靠该参数切成旧算法。

2026-12-05 本批自动验证：Microsoft JDK 17.0.16 下相关 L1 共 42 类、351/351，通过且失败、错误、跳过均为 0；真实服务端 L2 为 31/31 必测通过，包含 `capturedSeekerFinishesPPNHandover`、`secondPulseWaitKeepsPPNGuidance`、`seekerTrackAngleFollowsBody`。L2 场景位于绝对高空，先断言弹目间无遮挡，再核对制导行为。完整命令和范围见[验证记录](../../../stage-jars/guidance-20261205-first3/verification.json)，[L1 报告](../../../stage-jars/guidance-20261205-first3/l1-html/index.html)、[L2 服务端日志](../../../stage-jars/guidance-20261205-first3/l2-server.log)及 [SHA-256 清单](../../../stage-jars/guidance-20261205-first3/sha256.csv)已独立保存；这些自动结果不代表玩家实射、完整机动矩阵或客户端画面通过。

历史 2026-11-05 的 14 个基本场景和六类连续机动数据发生在后续前馈／路线变更之前。其“最差小于 2 格”只适用于当时基本场景，不是当前全部机动的结论。历史六类矩阵的数值、条件与当前复现限制见[PIP 与 PPN 连续机动对照](PIP与PPN连续机动对照.md)。本轮未重新确认旧 JAR、旧 class 指纹或实机命中率。

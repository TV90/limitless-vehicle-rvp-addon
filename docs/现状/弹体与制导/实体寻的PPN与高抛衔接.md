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

攻角执行器随接管权重退去 PIP 的单刻惯量补偿。纯 PPN 用已有的双轴惯量推进俯仰和偏航转速，并由同一气动、攻角和转角上限裁决。高抛路线单独占满权重时仍使用 PIP 执行器。

```mermaid
flowchart LR
    A[真实目标观测] --> B[PPN速度请求]
    A --> C[PIP路线请求]
    B --> D[按捕获后的接管时间混合]
    C --> D
    D --> E[按动态高抛权重混入路线]
    E --> F[同一姿态执行器]
```

## 4. 高抛及目标上空俯冲

### ARM 弧形路线

主制导为 `ARM` 时可在 `guidance_data` 下配置 `arc_loft`。当前 11 份反辐射武器配置均启用该路线。F-35A 的 AGM-88G 只在 ARM 主段使用弧线，末段沿用 ARH 制导。省略该对象时沿用原路线。不能同时启用正值 `loft_height_above_target`。

| 字段 | 缺省值 | 含义 |
| --- | ---: | --- |
| `height` | 30 | 参考弧顶高出发射点与初始目标较高者的格数。非正时直飞。 |
| `apex_ratio` | 0.5 | 参考弧顶占初始水平航程的比例，超出开区间 (0, 1) 使用缺省值。 |
| `min_launch_distance` | 300 | 初始水平距离门槛，单位格，负值按 0。距离为零或低于门槛时直飞。 |

[弧形路线](../../../src/main/java/org/ywzj/rvp/guidance/loft/RVP_ArcLoftProfile.java)使用原发射点和首次通过包线的目标确定初始水平航程。上升段使用平滑插值，下降段使用二次曲线。弧顶是路线参考值，实际轨迹受原弹体动力和姿态约束。

每刻使用转向前的实际速率和本刻气动限制，复用[共用弹道计算](../../../src/main/java/org/ywzj/rvp/guidance/trajectorymath/util/RVP_BallisticTrajectoryMath.java)的姿态响应时间与转弯半径估计。前视距离取响应路程与估计半径之和，最多为初始水平航程的 20%。估计半径按气动模型当前可用过载计算，沿用其上下限。路线和执行器共用同一份限制，参考点的水平位置与高度采用相同的前视进度。

前视进度到达终点或实时目标进入前视距离时，转向参考切回真实目标坐标。开启攻角的 ARM 主段在此处复用[固定点控制器](../../../src/main/java/org/ywzj/rvp/guidance/trajectorymath/util/RVP_PointGuidanceController.java)。未达到起弧条件的直飞不会触发这项交接。

换源后水平方向指向新目标，下降段随实时目标高度调整，初始参考不重置。仅转向使用辅助点，原目标仍用于辐射源记忆。实体存档保存发射点和初始目标。这 11 份配置均未启用虚拟中段。数值仿真给 ARM 提供理想的辐射源坐标，选源与记忆由 [Forge GameTest](../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_ArcLoftGameTests.java) 单独验证。

仿真回放在 ARM 主段执行制导的帧上，按转向前输入只读复算 `arcAvailableGs`（可用过载）、`arcAim`（参考点）、`arcAhead`（实际水平前视距离）和 `arcEndpoint`（是否交回终点）。`aeroLoadFactor` 为载荷使用率，不能当作过载 G 值。仿真进入测试球即停止，球内距离只覆盖停止帧为止的运动段，不代表引信触发或伤害。

### 一般高抛

`loft_height_above_target` 是相对于实时目标的辅助高度。[普通高抛权重](../../../src/main/java/org/ywzj/rvp/guidance/loft/RVP_LoftProfile.java)只管理高度与路线混合，不保存目标或接管时钟。它与 ARM 共用[气动前视计算](../../../src/main/java/org/ywzj/rvp/guidance/trajectorymath/util/RVP_BallisticTrajectoryMath.java)，不使用 ARM 的弧顶、发射参考或定点控制器。

每刻以转向前实际速率和本刻气动限制估计前视距离。启用气动时，按前视距离平滑延长 `loft_blend_distance`，延长量最多为一个原区间。距离权重按有效区间做 smoothstep 回落，零过渡时距离权重直接切换。在 `loft_end_distance` 及以内高度偏移始终为零。关闭气动时只使用基础距离曲线。

启用气动时，最终权重取距离权重与时间权重的较小值，零过渡也受时间限制。以真实目标的匀速 PIP 交会时间乘以剩余水平距离比例 `(D - end) / D`，估算退出前可用刻数。无解时按径向接近率估时，未接近且无解时保留距离权重。零速或没有转向能力时不额外抬升。

时间权重从 `T0 = 机头响应刻数 + L(绝对高差) / 弹速` 到 `T1 = T0 + 2 L(配置高度) / 弹速` 做 smoothstep 插值。按本刻气动转弯半径 R，取 `L(h) = 2R acos(1 - h / (2R))`，超过直径时取 `πR + h - 2R`。正负高差对称处理，弧长只用于估时。

| 高抛权重 | 请求 |
| --- | --- |
| 1 | 完整 PIP 高抛路线 |
| 0～1 | PIP 高抛路线与“PPN＋接管混合”请求之间球面混合 |
| 0 | 接管窗口内保留短时混合，结束后持续 PPN |

PPN 始终观测真实目标。ARH/AIR 自主捕获并可以执行 PPN 后，首刻仍按同一动态权重计算 PIP 辅助高度。随后把该辅助高度乘以接管权重，窗口结束时回到真实目标高度。预测起始刻还未到时继续用原高抛点。窗口为 0 时立即使用真实目标。清锁或换目标后结束本次高抛退坡，随后从真实目标高度接管。高抛路线生效时优先于 `top_attack_height`。

### IR 目标上空路线

`loft_height_above_target>0`、`loft_overhead_min_launch_distance>0`、当前 IR 且未自主捕获时，按目标离原发射点水平距离选择一次 APPROACH 或 DIRECT。进入 APPROACH 后，飞向目标预计位置上空；水平距离不大于 `max(loft_end_distance,当前速率)` 时进入 DIVE，使用最多 24 Tick 的目标运动预测点。

`loft_dive_turning_factor>0` 时覆写这一俯冲段因子；实际执行仍按现有 G 优先与攻角约束。该路线由点制导执行器处理，不能解释成一般 loft 权重的另一档 PPN。

## 5. 虚实交接、诊断与验证

虚拟中段运行同一实体制导和运动入口，不维护另一套 PPN。姿态角速度、目标观测、接管起始刻及路线状态随现有运行态交接，见[虚拟中段](导弹虚拟中段弹道.md)。

`/rvpdebug projectilelife on` 可观察 `PPN`、`LOFT_PIP`、`LOFT_PIP_PPN_BLEND`、`OVERHEAD_APPROACH`／`OVERHEAD_DIVE`，开启攻角时有相应后缀；还应检查 `ppnStatus`、`ppnGain`、视线转速、请求法向加速度、`loftRouteWeight` 和前馈权重。

现有测试 [RVP_EntityPPNGuidanceTest](../../../src/test/java/org/ywzj/rvp/projectile/simulation/RVP_EntityPPNGuidanceTest.java)覆盖捕获准入、提前捕获保持高抛点、接管首刻/中点/结束、远距持续 PPN、二脉冲等待、弹轴角度门与接管运行态恢复。[RVP_PIPAttackAngleControllerTest](../../../src/test/java/org/ywzj/rvp/guidance/trajectorymath/util/RVP_PIPAttackAngleControllerTest.java)核对俯仰和偏航的惯量制动。[RVP_GuidanceGameTests](../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_GuidanceGameTests.java)使用真实服务端验证捕获后的高抛退坡、等待制导与弹轴角度门。专项回放输入见 [PPN 场景目录](../../../src/test/resources/projectile-ppn-simulation/README.md)。另一类 `RVP_ProjectileInertiaSimulationTest` 的场景 `@TestFactory` 仍被注释，不属于当前默认测试覆盖。

```powershell
./gradlew test "--tests=*RVP_EntityPPNGuidanceTest" "--tests=*RVP_PIPAttackAngleControllerTest"
./gradlew runGameTestServer --console=plain
./gradlew projectileSimulation "-PprojectileScenario=src/test/resources/projectile-ppn-simulation/sarh_crossing.json" "-PprojectileOutput=build/projectile-ppn-current"
```

执行前使用项目 Java 17 环境。`projectileSimulation` 导出生产控制链，ARH/AIR 主动捕获对照需向场景提供捕获事件。整目录回放的输入和覆盖缺口见[开发总索引](../../README.md#待核对的实现偏差)。

2026-12-05 平滑过渡验收使用 Microsoft JDK 17.0.16，相关 L1 为 43 类、367/367，真实服务端 L2 为 31/31 必测通过。PL-15 横穿回放在相同的捕获条件下，PIP 瞄点最大单刻高度变化由 49.140 格降至 6.839 格。ESSM 横穿回放的纯 PPN 第 38 至 39 刻，偏航转速变化由 0.763°/刻降至 0.343°/刻。回放以脚本提供目标与 PL-15 捕获事件，实际画面与多人同步待验证。

同日上一批接管门控验证覆盖 L1 351/351 和 L2 31/31。用例范围、环境和命令见[验证记录](../../../stage-jars/guidance-20261205-first3/verification.json)，对应的[L1 报告](../../../stage-jars/guidance-20261205-first3/l1-html/index.html)、[L2 日志](../../../stage-jars/guidance-20261205-first3/l2-server.log)和 [SHA-256 清单](../../../stage-jars/guidance-20261205-first3/sha256.csv)随当批证据保存。

历史 2026-11-05 的 14 个基本场景和六类连续机动数据发生在后续前馈／路线变更之前。其“最差小于 2 格”只适用于当时基本场景，不是当前全部机动的结论。历史六类矩阵的数值、条件与当前复现限制见[PIP 与 PPN 连续机动对照](PIP与PPN连续机动对照.md)。本轮未重新确认旧 JAR、旧 class 指纹或实机命中率。

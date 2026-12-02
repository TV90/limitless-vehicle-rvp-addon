# RVP 导弹制导重构实施计划

**归档状态（2026-12-02）**：第 0～4 批实现与自动验收已收口，代码已提交为 `9d6f209966e46d95f5573582c13ed04743a4b6cf`。现行规则见[导弹制导运行时](../../../现状/弹体与制导/导弹制导运行时.md)；联机 HUD、玩家声画及启用 SBW 的剩余项目由[实机待验清单](../../../plan/2026-12-02/导弹制导实机待验清单.md)继续跟进。

以下正文保留原创建日期、逐批输入、验证结果及交付时点，“未提交”等状态只描述当时交付。归档只调整链接到保存后的证据；原文快照、路径映射及历史报告缺口见[证据保存说明](RVP导弹制导重构验收证据.md)。

创建日期 2026-12-01。源码基线 `a994d71ac313`。**第 0～4 批实现及自动整体验收已完成：2026-12-02 完整 L1 为 2002/2002，真实服务端 L2 为 15/15 必测通过。第 4 批交付为工作树，未提交。联机 HUD、目标侧画面和声音、启用 SBW 的联动仍待实测。**

重构后，替换一个制导源应当覆盖所有原本使用它的生产入口。调整玩家告警的发送规则应当只涉及通知代码。游戏行为以基线版本为准，逐刻对照覆盖阶段、目标状态、运动结果和通知时机。

## 范围与兼容边界

- 实施范围为 RVP 子模组的制导运行时和弹体实体，以及直接解释阶段或写入目标状态的调用方。上游涉及发射初值和 Gunner 的一处重复判断，下游涉及 HUD 的阶段读取、告警发送和 GPS 上行的坐标写入。沿用现有 Forge 实体入口和服务端网络通道。
- 配置兼容以当前 JSON schema、主段和末段的类型校验、根目录 `limitless_vehicle/` 中的现有配置可直接加载为准。新增公开类型仍须显式声明和校验。此次重构关注已有类型的实现替换与规则归属。[配置适配器](../../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_GuidanceDataAdapter.java)
- 真实实体、虚拟中段和工作台都要保留各自的生产入口。虚拟中段复用实体的制导与运动方法，工作台可以提供场景观测。现有网络包、实体 NBT、虚拟 SavedData 和对外方法签名作为兼容边界。[虚拟飞行入口](../../../../src/main/java/org/ywzj/rvp/virtualflight/server/RVP_EntityTrajectoryIntegrator.java#L42) · [工作台入口](../../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_WorkshopTrajectory.java#L99)

## 实施顺序

### 第 0 批　建立改动前的行为基线

在实施分支记录实际提交号，用同一组测试配置、初始状态和固定输入运行下表中的 L1。在阶段切换和读档前后记录当前阶段、本刻实际使用的制导类型、目标 UUID 或坐标、捕获标志、计时、位置与速度。准备一份基线版本写出的实体 NBT 和虚拟运行态样本，供后续版本读回。实体和虚拟中段共用制导代码。两者各自与基线样本比较，可以发现同时出现在两条路径上的偏差。

| 必须分辨的行为 | 可复用的 L1 入口 |
| --- | --- |
| 进入末段搜索、捕获后接管、失败后继续主段、读档后继续已接管状态 | [阶段状态](../../../../src/test/java/org/ywzj/rvp/guidance/RVP_GuidancePhaseStateTest.java) · [末段接管](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_TerminalSeekerHandoffTest.java) |
| 同一 tick 完成目标更新后才结算 AIR 丢失计时，虚拟状态能恢复计时标志 | [AIR 运行态](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_AirGuidanceRuntimeTest.java) · [虚拟状态交接](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java) |
| 给定相同场景观测，正常实体、虚拟飞行和恢复后的实体得到预期逐刻结果 | [实体逐刻对照](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_EntityFlightParityTest.java) · [虚实逐刻对照](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualEntityTrajectoryParityTest.java) |
| GPS 主段配有末段 ARH 时，发射许可仍按主段判断 | [混合配置发射回归](../../../../src/test/java/org/ywzj/rvp/weapon/core/RVP_ProjectileWeaponLaunchTest.java#L52) |
| 外部坐标已写入虚拟快照、尚待弹体消费时，保存和重建能延续这次更新 | [待消费上行的存档回归](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java#L253) |

服务端时序用 `terminalSearchHandsOffOnce` 验收。它复用 `empty` 模板，由 `RVP_ProjectileSpawner.spawn` 将注册弹体加入真实 `ServerLevel`，由世界推进搜索、捕获及后续飞行刻。用偏置目标点验证主段操纵，用目标移动和射手收到的捕获提示次数验证接管。[制导 GameTest](../../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_GuidanceGameTests.java#L33) · [测试分层规范](../../../规范/测试分层.md)

**优先留下客户端显示基线。** 用根载具包现有的 SALH 主段、ARH 末段配置，在同一联机场景记录开始搜索前、等待捕获时和接管后的表现。按同一枚弹体、同一世界 tick 对照服务端的搜索阶段、实际制导源、捕获标志，以及客户端读到的阶段与 HUD 提示或锁定标记。现有源码可以确认两端取阶段的方式不同，等待期间是否提前撤掉显示仍待实测。L2 验证服务端交接，联机记录验证玩家所见。[权威包配置](../../../../limitless_vehicle/rvp/data/rvp/weapons/fa18f_brimstone.json#L55) · [客户端阶段判断](../../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientSaclosGuidance.java#L60) · [HUD 提示](../../../../src/main/java/org/ywzj/rvp/client/gui/RVP_SaclosOverlay.java#L23) · [锁定标记](../../../../src/main/java/org/ywzj/rvp/client/render/RVP_SaclosLockRenderer.java#L38)

#### 自动验证记录（2026-12-01）

验证在 `master` 的 `a994d71ac3131d731120ec0b43a2b695455f4d6b` 上执行。开始时仅本计划已暂存，索引对象为 `2fa732a67d0a321eaa1e6e51592a3bc9f880e6fb`。本轮验证记录写在工作树。环境为 Windows、Microsoft JDK 17.0.16、Minecraft 1.20.1、Forge 47.4.13。下面的命令从项目根执行。

```powershell
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks/ms-17.0.16'
.\gradlew.bat test --tests '*RVP_GuidancePhaseStateTest' --tests '*RVP_TerminalSeekerHandoffTest' `
    --tests '*RVP_AirGuidanceRuntimeTest' --tests '*RVP_EntityFlightParityTest' `
    --tests '*RVP_VirtualEntityTrajectoryParityTest' --tests '*RVP_VirtualMissileRuntimeTransferTest' `
    --tests '*RVP_ProjectileWeaponLaunchTest' --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

初次按表运行已有的 130 项 L1 全部通过。加入固定样本及边界断言后，同一命令实际执行 **134 项，通过 134，失败、错误、跳过均为 0**。数量按 JUnit 报告中的参数化场景计。[本地 HTML 报告](RVP导弹制导重构验收证据.md#第0批默认报告入口)

| 定向 L1 | 通过 / 执行 | 可比对的行为 |
| --- | ---: | --- |
| 阶段状态 | 6 / 6 | 主末段触发门与单向切换 |
| 末段接管 | 16 / 16 | 等待、失败继续主段、捕获后保持接管，以及 ARM 只有记忆点时仍等待 |
| AIR 运行态 | 12 / 12 | 导弹每刻入口先更新目标再结算丢失。第 59 刻丢失计数为 59，第 60 刻捕获时归零，弹体仍存活 |
| 实体逐刻对照 | 46 / 46 | 固定场景下，独立调度与完整实体 tick 对照 |
| 虚实逐刻对照 | 32 / 32 | 实体、虚拟中段、恢复分支逐刻对照，并单独读取下表的固定帧 |
| 虚拟状态交接 | 14 / 14 | 两份固定存档、目标身份重绑、待消费上行保存和只消费一次 |
| 混合配置发射 | 8 / 8 | GPS 主段配 ARH 末段，无实体锁仍按主段放行 |

**下一轮直接读回的样本**列在下表。SHA-256 按 UTF-8、LF 的文件内容计算。常规测试只读取这些文件。轨迹中位置用格，速度用格/刻，三个分量各容许 `1e-9` 的浮点误差，阶段、身份、标志和计数精确匹配。

| 固定样本 | 本轮保存的状态与读回结果 | SHA-256 |
| --- | --- | --- |
| [SALH/ARH 八帧轨迹](../../../../src/test/resources/guidance/baseline/salh-arh-ticks.json) | 合成场景 `SALH_ARH_handoff`，种子 721。24/25、49/50 刻夹住两次虚拟存档重建。98 刻为 MAIN/SALH，99 刻为 TERMINAL/SALH，仍使用上行点 `(-500,130,4500)`。100 刻为 TERMINAL/ARH，取得目标 `00000000-0000-02d1-0000-000000000001` 和坐标 `(35,110,1020)`。101 刻实体及恢复分支继续使用 ARH。每帧记录实际选源、实体身份、目标点、两个捕获标志、丢失计时、位置和速度。 | `2B3B371C9883F1FDB579A52D38024E62AB555E91BCE1C7301475E2967405ABB4` |
| [实体 NBT](../../../../src/test/resources/guidance/baseline/entity-captured.snbt) | 第 4 刻由 `Entity.saveWithoutId` 写出，在按同一武器配置初始化的新实体上调用 `Entity.load`。末段接管、位置和速度保留，飞行龄从 0 开始，当前目标为空。恢复后的第一次实体 tick 实际选 ARH，飞行龄为 1、丢失计数为 1。 | `6A6A3AD92798F9FD68294CE68FDE529395C3A83A714F9CFC2BB7E03D3717A377` |
| [虚拟运行态](../../../../src/test/resources/guidance/baseline/virtual-captured.snbt) | 同一刻由 `RVP_VirtualMissileState.save` 写出。`load` 和生产积分器恢复飞行龄 4、目标 UUID 和自主捕获。下一刻为 5，实际选 ARH、目标仍在、丢失计数为 0。 | `498FFE9E1F8A6EF52A5B43A086BFBD1A6CC4B03E061EA1AB345CB21FAB5A424C` |

两份 SNBT 来自同一枚测试弹（UUID 末尾 `0042`）。起点 `(0,100,0)`、初速 `(0,0,4)`，目标（UUID 末尾 `0043`）在第 4 刻从 `z=250` 移到 `z=65`。第 1 刻 MAIN/GPS，第 2、3 刻 TERMINAL/GPS，第 4 刻 TERMINAL/ARH 并捕获。保存时弹体位于 `(0,100,16)`，两条路径读回后再推进一刻都到 `(0,100,20)`。两份文本经原版 SNBT 解析均与写出时的 `CompoundTag` 相等。注册弹体使用 `noSave()`，实体样本覆盖显式 NBT 读写。虚拟样本包含 SavedData 中的整条飞行记录。[读档回归](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java#L50) · [实体注册](../../../../src/main/java/org/ywzj/rvp/all/RVP_Entities.java#L114)

待消费上行的回归直接提供新坐标。读档时 `guidanceTargetOverridePending=true`，首次 `step` 后该位清零，制导点与子弹药 GPS 点均更新为 `(-100,180,900)`。再写入另一个点，下一刻保留新值。首次上行调度仍按既有偏差单独跟进。[待消费上行回归](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java#L253)

**真实服务端 L2** 共 4 条必测，原有 3 条，新增制导用例 1 条。2026-12-01 17:58:31 本地日志记录 `terminalSearchHandsOffOnce`，弹体 UUID 为 `afc5d907-c5fa-4716-965c-5d585d869ef0`。服务端以 `4 GAME TESTS COMPLETE` 和 `All 4 required tests passed :)` 结束，Gradle 退出码为 0。[本次日志](../../../../stage-jars/guidance-20261201-evidence/batch0-gametest-console.log#L1177)

| 世界刻 / 实体刻 / 飞行刻 | 搜索阶段 / 实际源 | 末段已捕获 | 实际目标或坐标 | 射手捕获提示累计 |
| --- | --- | --- | --- | ---: |
| 74 / 1 / 1 | TERMINAL / GPS | 否 | 无实体，仍向 `(10.5,-52,21.5)` 转向，横向速度为正 | 0 |
| 75 / 2 / 2 | TERMINAL / ARH | 是 | 目标 `e37237e8-1a04-4b93-a866-aaf4b37f7110`，`(8.5,-52,13.5)` | 1 |
| 76 / 3 / 3 | TERMINAL / ARH | 是 | 同一目标在 `(8.5,-52,14.5)`，已跟随其移动一格 | 1 |
| 77 / 4 / 4 | TERMINAL / ARH | 是 | 同一目标和新坐标，经过偶数实体刻的服务端雷达告警发送入口 | 1 |

**夹具问题有两次可复现的观察。** L2 首次直接把注册实体加入世界，按实体年龄在世界刻 32 取样时，飞行刻仍为 0，读到 MAIN、实际源为空。最终用例走正常发射入口并等待第一个有效飞行刻。L1 探针若在第 25 刻捕获并继续至第 26 刻，会从 `tickRwrMissileLaunchWarn` 进入本体网络初始化，裸 JUnit 报 `NoSuchMethodException: net.minecraftforge.network.NetworkEvent.<init>()`。固定轨迹在第 100 刻捕获，覆盖恢复后的第 101 刻；真实 Forge 中的偶数刻由上表第 4 飞行刻覆盖。上述两次均未判为生产行为偏差。[L2 首次取样日志](../../../../stage-jars/guidance-20261201-evidence/batch0-l2-wait-clock.log#L65)

#### 客户端 HUD 过渡窗口（联机待验）

权威 `fa18f_brimstone.json` 配置为 SALH 主段、ARH 末段，距目标 50 格开始末段搜索，扫描间隔为 2 刻。该文件的 SHA-256 为 `CBF92683C21CB6863329E28F03C4CA8FBB1F27BE99AFE03663F353A378E55341`。服务端等待期间继续选主段。客户端 HUD 按本地弹体的搜索阶段和飞行刻范围判断激光模式。普通客户端弹体 tick 在粒子分支返回，普通生成包未携带搜索阶段；虚拟显示代理从快照恢复阶段。需记录 HUD 读取的是哪一个实体及它当时的本地值。[权威配置](../../../../limitless_vehicle/rvp/data/rvp/weapons/fa18f_brimstone.json#L49) · [普通实体](../../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_BaseBullet.java#L2244) · [虚拟显示](../../../../src/main/java/org/ywzj/rvp/client/state/remotevisibility/RVP_ClientVirtualMissileVisualState.java#L266) · [HUD 实际调用](../../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientSaclosState.java#L237)

| 联机场景要取的帧 | 服务端应核对的阶段 / 实际源 / 交接标志 | 客户端源码给出的条件 | 本次玩家画面 |
| --- | --- | --- | --- |
| 搜索前，主段已生效 | MAIN / SALH / false | 本地为 MAIN 且满足主段飞行刻范围时，允许进入激光显示 | 待验 |
| 已搜索、仍在等待 | TERMINAL / SALH / false | 本地若已读到 TERMINAL，ARH 使激光显示条件为假。本地阶段与服务器的到达时点待测 | 待验 |
| 首次接管后 | TERMINAL / ARH / true | 本地读到 TERMINAL 后退出激光显示。另有一次性的雷达捕获提示 | 待验 |

本机未发现已加载同版权威包、有操作者的联机场景，也没有可按同弹 UUID 和世界刻关联的录像。已核对 Java 游戏进程、窗口和监听端口、默认客户端实例及项目启动入口。默认游戏目录仅有 `assets`，开发启动入口指向 `run` 冒烟沙盒。**现有证据只能确认读取规则不同。等待期间绿框或提示是否确实提前消失，仍待实机观察。**

最短复现步骤如下。

1. 两端使用同一构建和根权威包，在主世界由射手开放局域网，让第二个客户端加入。用 `rvp:fa18f` 仅发射一枚该武器。保持驾驶席、火控和 HUD 正常，激光开启，瞄准点在画面内且距相机不超过 1000 格。先让搜索区为空，预设命令方块检测该弹 NBT 中的 `rvpGuidancePhase="TERMINAL"` 和 `rvpTerminalSeekerCaptured=0b`，延迟一刻将标记的测试车移到瞄准点，给同一弹体留出等待和捕获两帧。[挂载](../../../../limitless_vehicle/rvp/data/rvp/vehicles/fa18f.json#L261) · [绿框显示条件](../../../../src/main/java/org/ywzj/rvp/client/render/RVP_SaclosLockRenderer.java#L38)
2. 发射前保留需要的旧日志，执行 `/rvpdebug projectilelife on` 并录制射手画面。服务端从 `logs/rvp_projectile_lifecycle_debug.log` 取弹 UUID、`gameTime`、`phase`、`source` 和 `radarCatch`；在 `noteTick` 加无暂停调试记录点，同刻另取 `hasTerminalSeekerCaptured()`（交接标志）。[服务端逐刻记录](../../../../src/main/java/org/ywzj/rvp/debug/RVP_ProjectileLifecycleDebug.java#L437)
3. 主机客户端在 `isInSaclosPhase` 记录同弹 UUID、本地阶段、飞行刻、普通实体或显示代理，以及同帧主机主世界 `getGameTime()`。将带时间的调试输出与录像同屏，按同一 UUID 和服务端世界刻对齐三行。激光开时记录绿色锁框；若专门核对关激光提示，再以同条件录一趟“激光照射关闭”。录完执行 `/rvpdebug projectilelife off`。[客户端阶段读取](../../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientSaclosGuidance.java#L60) · [红字显示条件](../../../../src/main/java/org/ywzj/rvp/client/gui/RVP_SaclosOverlay.java#L23)

**第 1 批可以开工。** 已有“ARM 只有记忆点时继续等待”的通过基线，并留有独立逐刻与读档样本。下一批先用可记录调用的替换实现复现末段绕过注册表，再改生产入口。HUD 实机时点留作第 3 批显示验收的前置证据。

交付清单为本计划、3 个现有 L1 测试类、1 个新增 L2 测试类及上表的 3 个样本。`git diff --check` 与 `git diff --cached --check` 均通过，暂存的计划对象与开始时一致。

### 第 1 批　让 ARM 的两条路径使用同一个注册实现

普通制导从注册表取实现，末段等待捕获的 ARM 分支却直接创建对象。只把这个分支的取实现方式接到现有注册表，保留接管专用判定和缺少实现时的失败结果。IR、ARH 继续走各自的捕获判断。末段试探失败时仍由控制器恢复原目标实体和坐标，已推进的反制计时按原语义保留。[普通分派](../../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeController.java#L83) · [末段分派](../../../../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_RuntimeTerminalSeekerHandoff.java#L22) · [试探失败后的恢复](../../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeController.java#L51)

**两个入口都应调用同一个替换实现。** 临时注册一个能记录调用的 ARM 实现，让测试从生产控制器进入普通制导和等待捕获两条路径。先在基线版本复现末段绕过注册表，再验证改动后两个入口均调用替换实现。测试结束恢复原注册项，隔离其他用例。复跑已有“只有记忆点时不能接管”用例，并确认工作台提供观测的入口仍有效。[注册表测试](../../../../src/test/java/org/ywzj/rvp/guidance/RVP_RuntimeGuidanceRegistryTest.java) · [末段接管测试](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_TerminalSeekerHandoffTest.java#L171)

#### 第 1 批验证记录（2026-12-01）

开工 HEAD 为 `b2a4be40a10ce16815bf2f7abeca3abf955ed1c4`，工作树和暂存清单均为空。该提交已收录第 0 批计划、测试和样本，`src/main` 与生产基线 `a994d71ac3131d731120ec0b43a2b695455f4d6b` 一致。以下命令使用第 0 批相同的 Java 17 环境。

```powershell
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks/ms-17.0.16'
.\gradlew.bat test --tests '*RVP_TerminalSeekerHandoffTest.registeredArmHandlesMainAndPendingTerminalSearch' --console=plain
```

改生产代码前仅运行新增 L1，执行 1 项，失败 1 项。普通 ARM 在第 39 刻记录了 `MAIN`。另一枚测试弹第 40 刻开始末段 ARM 搜索，调用记录预期为 `[MAIN, TERMINAL]`，实际为 `[MAIN]`。首个差异是末段没有调用替换实现。用例在 `finally` 中恢复原注册项。[改动前 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/01-before/html/index.html)

```powershell
.\gradlew.bat test --tests '*RVP_RuntimeGuidanceRegistryTest' --tests '*RVP_TerminalSeekerHandoffTest' `
    --tests '*RVP_GuidanceRuntimeControllerTest' `
    --tests '*RVP_WorkshopDamageAuditTest.aim260UsesFixedDistanceAltitudeAndCarrierSpeedControls' `
    --tests '*RVP_WorkshopDamageAuditTest.trajectoryStopsAtTheConfiguredTimerOrDistance' --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

末段 ARM 现从普通制导使用的注册表取实现，使用末段上下文求值，缺项返回失败意图。同一用例记录到 `[MAIN, TERMINAL]`。末段试探失败后，主段取回原实体和坐标，试探已启动的反制计时仍有效。定向 L1 **29/29**，注册表 6、末段交接 17、控制器 4、工作台试飞 2，失败、错误、跳过均为 0。末段交接用例包含 ARM 只有记忆点时继续等待，以及 IR、ARH 各自的捕获条件。两条工作台用例通过 `RVP_WorkshopTrajectory.advance` 驱动带外部观测的控制器。[改动后 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/01-after/html/index.html)

真实服务端 L2 **4/4**。19:08:56 的 `terminalSearchHandsOffOnce` 在世界刻 88～91 留下同一枚弹的四行记录。飞行刻 1～4 的实际源依次为 GPS、ARH、ARH、ARH，捕获提示累计 0、1、1、1。日志以 `4 GAME TESTS COMPLETE` 和 `All 4 required tests passed` 结束，Gradle 退出码为 0。[本批服务端日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/01-l2-server.log)

单独回退第 1 批时，在项目根运行 `git revert 722e3a40`，撤回 ARM 注册入口改动和对应的 L1。已在两批合并后的版本上预检，回退后保留第 2 批的扫描间隔改动和测试。

### 第 2 批　集中飞行期的扫描间隔读取

主动导引头、ARM、AIR、IR 和末段交接五处各自解释 `scan_interval_tick` 的缺省值。把这五处相同的取值逻辑收进活动阶段配置，调用方继续决定何时读取。主、末段分别使用本段的配置。`RVP_WeaponData.resolveGuidanceScanIntervalTick()` 还有光学跟踪和发射初始化调用方，按它们现有的主段读取语义保留。[活动配置](../../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceActiveConfig.java#L63) · [主末段解析](../../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceModelResolver.java) · [武器数据读取入口](../../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_WeaponData.java#L581)

**缺省语义仍待确认。** 现行说明约定缺省时不主动扫描，上述五个运行时位置实际回退为 2 tick。本批只集中当前行为，保留原始配置中的 `null`。缺省值的最终规则继续由已有待核对项跟进，确认后单独修改规则和测试。[待核对的实现偏差](../../../README.md#待核对的实现偏差)

**对照解析值和运行时取值。** 用 L1 分别覆盖字段缺省、显式正值、显式零值，以及主末段设置不同的情况。五个飞行期调用点使用同一入口，当前配置往返序列化的结果与基线一致。[配置解析测试](../../../../src/test/java/org/ywzj/rvp/weapon/data/RVP_GuidanceDataAdapterTest.java) · [阶段配置测试](../../../../src/test/java/org/ywzj/rvp/guidance/RVP_GuidanceModelResolverTest.java)

#### 第 2 批验证记录（2026-12-01）

第 1 批验收后，在改扫描间隔前固定了以下四组输入。用 `RVP_WeaponTypes.deserialize` 读取武器，按武器的字段适配器写回 `guidance_data`，再交给相同的加载器。用读回的配置从生产控制器进入 ARM，读出弹体实际排定的下一扫描刻。以下各列均按主段 / 末段排列。主段取飞行刻 10，末段取刚切入的第 20 刻。

| JSON 输入 | 加载器 getter 和活动快照 | 写回 JSON | 飞行间隔（tick） | 下一扫描刻 |
| --- | --- | --- | --- | --- |
| 省略 / 省略 | `null` / `null` | 省略 / 省略 | 2 / 2 | 12 / 22 |
| 5 / 5 | 5 / 5 | 5 / 5 | 5 / 5 | 15 / 25 |
| 0 / 0 | 1 / 1 | 0 / 0 | 1 / 1 | 11 / 21 |
| 3 / 7 | 3 / 7 | 3 / 7 | 3 / 7 | 13 / 27 |

第一次运行的夹具尝试写出整份武器对象，首个输入为双段缺省。加载和活动快照的断言通过，在写出无关字段 `java.util.Optional#value` 时被 Java 17 拒绝反射，四组均未进入飞行刻。夹具改为只写出带生产适配器的制导字段，仍由真实武器加载器读回。[夹具失败报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/02-fixture/html/index.html)

```powershell
.\gradlew.bat test --tests '*RVP_WeaponTypesTest.scanIntervalSurvivesLoadingAndFlight' --console=plain
.\gradlew.bat test --tests '*RVP_WeaponTypesTest.scanIntervalSurvivesLoadingAndFlight' `
    --tests '*RVP_GuidanceDataAdapterTest' --tests '*RVP_GuidanceModelResolverTest' `
    --tests '*RVP_TerminalSeekerHandoffTest' --tests '*RVP_AirGuidanceRuntimeTest' `
    --tests '*RVP_ActiveSeekerRelayPolicyTest' --tests '*RVP_AirSeekerPolicyTest' `
    --tests '*RVP_RuntimeVirtualRadarTargetTest' --tests '*RVP_ProjectileWeaponLaunchTest' `
    --tests '*RVP_VirtualEntityTrajectoryParityTest' --tests '*RVP_VirtualMissileRuntimeTransferTest' --console=plain
```

第一条命令在集中读取前通过 **4/4**。改动后以第二条命令原样复验四组输入，定向 L1 共 **120/120**，11 个测试类，失败、错误、跳过均为 0。[改动前 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/02-before/html/index.html) · [改动后 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/02-after/html/index.html)

五处飞行期代码均调用 `RVP_GuidanceActiveConfig.resolveScanIntervalTick()`。主动导引头、AIR、IR、末段交接继续在各自的原位置按飞行刻取模，ARM 继续维护下一扫描刻及预选时的间隔覆盖。光学跟踪和发射初始化继续调用武器数据的主段读取方法，四组输入也验证了这个入口的值。[活动配置](../../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceActiveConfig.java#L109) · [缺省规则待核对项](../../../README.md#待核对的实现偏差)

**两批合并验收。** 在项目根依次执行以下命令，二者退出码均为 0。

```powershell
.\gradlew.bat test --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

完整 L1 的 JUnit XML 与 HTML 汇总一致，331 个测试类共 **1962/1962**，失败、错误、跳过均为 0。XML 中逐项确认 `SALH_ARH_handoff`、`baselineEntityNbtKeepsHandoffAndUsesTerminalSourceOnItsNextTick`、`baselineVirtualStateRebindsCapturedTargetAndContinuesItsNextTick` 均实际执行并通过。轨迹比对覆盖第 24、25、49、50、98、99、100、101 刻。三个只读样本均与开工版本逐字节一致，SHA-256 与第 0 批表格一致。[完整 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/combined-l1/html/index.html)

整合后的真实服务端 L2 **4/4**。19:16:02 的 `terminalSearchHandsOffOnce` 在世界刻 102～105 记录飞行刻 1～4，第 2 刻接管，此后捕获提示累计保持 1 次。日志以 `4 GAME TESTS COMPLETE` 和 `All 4 required tests passed` 结束。两个验收阶段各自保留 JUnit 报告和当次服务端日志，证据包内附 SHA-256 清单。[整合服务端日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/combined-l2-server.log) · [第 1 批证据包](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/01-evidence.zip) · [第 2 批及整合证据包](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/02-evidence.zip)

单独回退第 2 批时，在项目根运行 `git revert d28e4913`，撤回扫描间隔读取改动和四组参数化 L1。回退预检得到的文件树与第 1 批提交一致。验收时暂存区为空。

第 0 批的联机 HUD 画面仍待实测，保留为第 3 批的显示验收项。

### 第 3 批　统一生效阶段的读取，按用途收拢状态写入与告警

#### 优先统一“本刻由哪一段控制”的只读查询

弹体基类、导弹子类和操作者 HUD 按同一只读查询选本刻的操纵段。阶段推进和末段试探捕获仍由制导控制器负责。HUD 再检查自己的类型、飞行刻和会话条件。诊断分别记录搜索阶段和本刻选择的制导源。[生效配置](../../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidancePhaseState.java) · [客户端实际调用](../../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientSaclosState.java#L234) · [诊断记录](../../../../src/main/java/org/ywzj/rvp/debug/RVP_ProjectileLifecycleDebug.java#L437)

用 L1 覆盖主段、末段等待捕获、捕获后以及配置为立即接管的情况。用第 0 批联机样本核对 HUD 切换点。若两端输入已经不同，记录服务端状态变化和客户端收到变化的时点，核对同步链路。若实测确认 HUD 在等待期间提前退出，将复现条件和观测值登记到现有偏差清单，确认显示规则后单独验收这项可见行为。[待核对的实现偏差](../../../README.md#待核对的实现偏差)

##### 第 3 轮阶段查询验收（2026-12-01）

开工分支 `master`，HEAD 为 `d28e4913db9af0fde2cc39c2dd15c9c2003ade85`，前一提交为 `722e3a40`。仅本计划已暂存，工作树计划与索引对象 `dbbb2ffb769f044b6e8fa76477ad50c0a6e04094` 一致。以下命令在项目根使用 Microsoft JDK 17.0.16。

```powershell
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks/ms-17.0.16'
.\gradlew.bat test --tests '*RVP_GuidancePhaseStateTest' --tests '*RVP_GuidanceRuntimeControllerTest' `
    --tests '*RVP_TerminalSeekerHandoffTest' --tests '*RVP_AirGuidanceRuntimeTest' --console=plain
```

生产改动前定向 L1 通过 **46/48**。首个不同输入是飞行刻 40、搜索阶段 TERMINAL、交接标志 false、保留主段开启。持有发射配置的弹体读到 SALH，HUD 返回 false；只持武器 ID 的实体成功查到同一配置，弹体和 HUD 判断均返回 false。其余主段、已捕获、立即接管及类型和刻范围用例通过。这两处差异由生产查询复现。[改动前 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/phase-before/html/index.html)

同一命令改后通过 **48/48**，失败、错误、跳过均为 0。下表给出 SALH 主段配 ARH 末段、飞行刻 40 的查询结果。每组连续读取两次，搜索阶段和捕获标志相同。另用只持武器 ID 的实体核对索引补取，并在第 10、11 刻分别验证主段范围外、范围内。弹体判断接受 LH、SALH、HITL_TV，HUD 判断接受 LH、SALH、LBR。操作者会话和火控条件由 HUD 调用处检查。[改后 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/phase-after/html/index.html)

| 搜索阶段 | 保留主段直到捕获 | 已捕获 | 本刻操纵段 / 源 | HUD 阶段判断 |
| --- | --- | --- | --- | --- |
| MAIN | 是 | 否 | MAIN / SALH | true |
| TERMINAL | 是 | 否 | MAIN / SALH | true |
| TERMINAL | 是 | 是 | TERMINAL / ARH | false |
| TERMINAL | 否 | 否 | TERMINAL / ARH | false |

随后执行 `.\gradlew.bat runGameTestServer --console=plain`，退出码 0，真实服务端必测 **4/4**。`terminalSearchHandsOffOnce` 在世界刻 116～119 实际执行，搜索阶段均为 TERMINAL，飞行刻 1～4 的实际源依次为 GPS、ARH、ARH、ARH，射手捕获提示累计 0、1、1、1。阶段查询至此单项验收通过。[阶段查询服务端日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/phase-l2.log#L68)

##### 联机 HUD（待实测）

改动前核对根权威包 `fa18f_brimstone` 的 SHA-256 与第 0 批一致。本机没有运行中的 Minecraft 客户端、服务端或 25565 监听；默认客户端目录仅含 `assets`，Gradle 双客户端入口使用冒烟沙盒。三处同 UUID、同世界刻的绿框或关激光提示均待实测，尚无可报告的首个网络到达差异刻。

普通实体的生成数据没有同步这对搜索阶段和交接标志，客户端普通飞行走粒子分支。虚拟显示代理以武器 ID 建立，姿态快照恢复搜索阶段，快照条目没有末段交接标志。读回实体存档或在 L1 提供同值能够核对选择规则；两端在真实游戏中何时拿到同值，须按第 0 批三帧步骤分别观察普通实体和代理。[普通实体](../../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_BaseBullet.java) · [代理快照字段](../../../../src/main/java/org/ywzj/rvp/network/remotevisibility/S2CVirtualMissileVisualSnapshot.java) · [代理姿态](../../../../src/main/java/org/ywzj/rvp/client/state/remotevisibility/RVP_ClientVirtualMissileVisualState.java#L255)

#### 按操作区分弹体状态的写入

| 操作 | 实施与验收 |
| --- | --- |
| 接收发射初值 | 上游完成许可并交付本次锁与坐标。`initializeLaunchTarget()` 按弹种写当前目标、指定身份、坐标和发射快照，TV/ATV 沿用独立光学分支。[发射入口](../../../../src/main/java/org/ywzj/rvp/weapon/core/RVP_ProjectileSpawner.java) · [弹体初始化](../../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_BaseBullet.java#L1438) |
| 失去本次捕获 | AIR 在需要同时清当前目标和捕获时调用 `loseAutonomousSeekerTarget()`，只清捕获时仍调用 `clearAutonomousSeekerCatch()`。丢失计时取本刻制导后的状态。[弹体操作](../../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_BaseBullet.java#L2027) · [AIR 写入方](../../../../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_RuntimeAirGuidanceSource.java) · [AIR 计时规则](../../../../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_AirSeekerPolicy.java) |
| 反制要求清目标及记忆 | 将 DIRCM 调用方现有的组合清理交由弹体按原语义完成，逐项核对当前目标、记忆点和导弹指定身份。光学及人在回路状态按原分支处理。与上一行分别做读档回归，防止恢复时意外清掉或重建目标。[反制侧清理](../../../../src/main/java/org/ywzj/rvp/dircm/RVP_DircmRuntimeManager.java#L705) · [实体状态交接测试](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java) |
| 消费 GPS 上行坐标 | 实体更新与虚拟弹体消费待更新坐标时，都要写制导目标点和子弹药 GPS 点。只合并这对写入，虚拟层继续负责待消费标志、持久化和消费时机。对照实体立即写入、虚拟待消费时存档、恢复后消费一次三种结果。[实体写入](../../../../src/main/java/org/ywzj/rvp/weapon/gps/RVP_GPSRadarUplinkManager.java#L128) · [虚拟排队](../../../../src/main/java/org/ywzj/rvp/virtualflight/server/RVP_VirtualMissileState.java#L180) · [虚拟消费](../../../../src/main/java/org/ywzj/rvp/virtualflight/server/RVP_EntityTrajectoryIntegrator.java#L37) |

GPS 上行首次调度的时间差溢出已登记为独立缺陷。上表通过直接提供坐标验证写入与读档。首次调度的修复和边界验证单独跟进，两项结果分别记录。[上行调度偏差](../../../README.md#待核对的实现偏差)

#### 单独清理 Gunner 的重复分类

`isSelfGuidedMissile()` 经本体代理解包，保留非 RVP 武器与空数据的处理后，直接读取 `isHomingProjectile()`。这项分类决定 Gunner 对弹药目标的发射后冷却。玩家侧和服务端的发射许可继续使用 `launchPhaseRequiresSeekerLock()`。分类的五组输入和 GPS 主段配 ARH 末段的发射许可见本批单项记录。[Gunner 分类](../../../../src/main/java/org/ywzj/rvp/entity/gunner/behavior/action/RVP_GunnerWeaponActions.java#L624) · [武器能力判断](../../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_WeaponData.java#L566) · [发射阶段判断](../../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_WeaponData.java#L626)

#### 分离玩家告警发送

`RVP_MissileEntity.tickGuidance()` 在原发送位置提供本刻目标和追踪状态。服务端告警服务负责接收者、消息类型与发送频率。导弹、激光与 SBW 联动继续共用 `S2CMissileTrackAlert` 的格式、类型码和通道。[实体每刻入口](../../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_MissileEntity.java#L200) · [共享消息编码](../../../../src/main/java/org/ywzj/rvp/network/S2CMissileTrackAlert.java#L41) · [激光告警](../../../../src/main/java/org/ywzj/rvp/server/warn/RVP_LaserWarnService.java#L197) · [SBW 调用](../../../../src/main/java/org/ywzj/rvp/sbw/RVP_SbwThreatManager.java#L120)

下图是常规服务端 AIR 路径必须保留的调用顺序。光学分支、人在回路（HITL）链路中断和客户端各有自己的提前返回点，按现有入口分别验证。

```mermaid
flowchart LR
    A[更新阶段和导引头状态] --> B[按原时点向玩家发告警]
    B --> C[父类执行本刻制导]
    C --> D[用本刻结果更新 AIR 丢失计时]
    D --> E[按需同步会话状态]
```

**在目标状态变化的那一刻验收。** 由 L2 推进实体正常 tick，逐项比对阶段、目标身份、捕获标志和计时。重复调用阶段更新仍只产生一次转换。另行覆盖客户端及链路中断的提前返回，读取第 0 批的实体与虚拟存档，恢复后下一刻对齐基线。[阶段更新回归](../../../../src/test/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeControllerTest.java) · [虚拟状态恢复测试](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java)

##### 第 3 轮告警验收（2026-12-01）

阶段查询单项验收后，先在原告警实现上执行以下命令。

```powershell
.\gradlew.bat test --tests '*S2CMissileTrackAlertTest' --tests '*RVP_AirGuidanceRuntimeTest' `
    --tests '*RVP_OpticalGameplayTest' --console=plain
```

改前定向 L1 **29/29**。五个固定字节用例覆盖导弹与激光的类型码 1～5，以及发射者和目标 ID 的 VarInt 顺序。客户端侧仿真在实体刻 4 执行父类；光学 TV 在视频受阻时继续跟踪；HITL_TV 在第 4 刻同步阻断、第 43 刻同步切断并清目标，两次提前返回均未进入父类制导。AIR 在第 59 刻丢失计时为 59，第 60 刻捕获后计时为 0。[改前 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-before-l1/html/index.html)

改前执行 `.\gradlew.bat runGameTestServer --console=plain`，真实服务端必测 **9/9**。玩家选择和包编码都经过 Forge，测试只在玩家连接的发送末端记录频道、消息号、完整包体和顺序。观察者只跟踪靶车，第 4 刻用靶车和弹体各发一枚原版探针确认这一点。原 `terminalSearchHandsOffOnce` 的 `notices` 仍单独统计射手。以下刻数为该场景的实体年龄，激光命中单列世界刻差。[改前服务端日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-before-l2.log) · [目标侧收包断言](../../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_MissileAlertGameTests.java) · [AIR、IR、电视及激光](../../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_TrackAlertGameTests.java)

| 路径 | 发送目标与接收者 | 改前观测 |
| --- | --- | --- |
| 本体 ARH RWR | 干扰判定段或已开机时，优先当前目标，仅当前为空才取指定目标，再要求目标存活。向跟踪目标的玩家广播 `ServerVehicleWarn(MISSILE_LAUNCH, "MSL")`，向目标载具的每位直接玩家乘客另发 `S2CRvpWarn` | 等待和第 2 刻首次捕获均无目标包。第 4、6、8、10 刻收到 RWR；第 6、8 刻指定身份已不同，仍给当前靶车。第 10 刻失去当前目标，仅经指定目标回退发送。第 12 刻两者皆空，静默 |
| RVP ARH（1） | 开机且已捕获，只向跟踪当前存活目标的玩家广播 | 第 4、8 刻收到，第 10、12 刻无追踪包。同刻顺序为本体广播、乘客补发、RVP 追踪。第 4 刻旁观者收到两包、乘员三包 |
| RVP AIR（2） | 当前目标存活且红外已经开机并捕获。只走目标跟踪广播 | 第 4 刻在父类制导中首次捕获，当刻无包。第 8、12 刻收到 AIR，第 16 刻目标消失后静默，全程没有 RWR |
| RVP IR（3）、HITL_TV（4） | IR 要求存活目标且未烟雾脱锁；HITL_TV 取当前存活的指定实体。均向目标跟踪者发送 | 两者均在第 4、8、12 刻收到各自的类型码。第 16 刻前分别施加烟雾脱锁、清除指定，两路在发送刻均无包 |
| 激光（5） | 照射会话在服务端 END 的 5 刻整点扫描，通过后直发目标载具的玩家乘客，来源 ID 为 0。激光命中按射手车和目标身份限频，来源为射手车 ID。在途 Gunner 激光弹还受扫描间隔约束 | 命中入口 L2 中，乘员在首次及世界刻差 +10 收到，+9 无包；旁观者三次都无包。会话扫描及步行目标直发链按源码核对。[激光服务](../../../../src/main/java/org/ywzj/rvp/server/warn/RVP_LaserWarnService.java) |

**夹具定位。** 首次带跟踪玩家运行通过 3/9，生成包在第一条告警前读取到空资源 ID。补齐武器和测试车的生成身份后通过 5/9，RWR 和激光已实际发出。ARH 首个时钟差异为预期实体刻 6、实际仍为 5，改为按实体年龄取样，并保护观察窗口内的弹体碰撞。随后两次均通过 6/9，AIR 首个不符字段是第 4 刻目标为空且 `smoke=true`，TV 同刻失去目标、IR 未发包。视线断言定位到测试起点世界 Y=68 有沙、石或砂岩；将场景置于世界上界下的开阔区域后，三条原生产路径均通过。[生成身份](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-fixture-ids.log) · [实体时钟](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-fixture-targets.log) · [捕获输入](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-fixture-clock.log) · [视线取样](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-fixture-visibility.log)

分离发送前，再用同一 L2 命令让 ARH 和 IR 读回一刻区块等待，刻差断言为「实体年龄 = 飞行刻 + 1」。仍为 **9/9**。ARH 在实体刻 6（飞行刻 5）继续发 RWR，IR 在实体刻 4（飞行刻 3）发追踪提示。以下改后比较使用这次的 54 个玩家连接取样窗口。[改前错开时钟的服务端日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-before-offset-l2.log)

改后在同一位置取当前目标、指定目标回退和追踪状态，[服务端告警服务](../../../../src/main/java/org/ywzj/rvp/server/warn/RVP_MissileWarnService.java)决定接收者、消息与实体刻周期。常规服务端依次更新阶段和导引头、发目标侧告警、执行父类制导、结算 AIR 丢失、按需同步会话。相同定向 L1 命令改后通过 **29/29**，失败、错误、跳过均为 0。[改后 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-after-l1/html/index.html)

相同 L2 命令改后通过 **9/9**。按接收者、实体刻、类型和消息顺序对照改前日志，7 个接收角色的 **54/54** 个取样窗口一致（包含明确断言零包的窗口）。各次运行还按当次实体 ID 核对包体。实际通道和注册号为本体 `ywzj_vehicle:ywzj_vehicle_channel/109`、RVP 乘客补发 `ywzj_rvp:main/59`、RVP 追踪与激光 `ywzj_rvp:main/58`。射手独立用例在世界刻 497～500 的四行记录中提示累计为 0、1、1、1。告警单项验收通过。[改后连接记录与服务端汇总](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-after-l2.log)

##### 可选 SBW 与客户端显示

本轮 GameTest 的运行时未加载 `superbwarfare`，项目中的 SBW jar 为 `compileOnly`。代码入口筛选 `guideType=0` 且目标 UUID 对应载具的 SBW 弹，向跟踪目标载具的玩家发送 RVP 的 IR 包（类型 3）。入口在服务端 END 扫描；注释的 4 刻常量未用于节流。启用 SBW 后的首次收包、重复间隔及实机提示待验。[联动入口](../../../../src/main/java/org/ywzj/rvp/sbw/RVP_SbwThreatManager.java) · [待核对的实现偏差](../../../README.md#待核对的实现偏差)

客户端接收追踪包后，先要求有本地载具且目标为本车或本人。ARH 刷新箔条提示，AIR、IR、HITL_TV 刷新相应提示并播放红外告警音。激光每包刷新提示、音效最短间隔 500 ms。告警文字状态保留 1500 ms，叠加层还会判断席位与载具条件。本体 RWR 与乘客补包各由原接收器处理。本轮没有联机画面或声音，普通实体和虚拟代理的绿框见上面的 HUD 待验记录。[客户端收包](../../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientMissileTrackAlert.java) · [提示状态](../../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientLockWarningState.java)

##### 第 3 轮合并验收（2026-12-01）

从项目根依次执行完整验收命令。

```powershell
.\gradlew.bat test --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

完整 L1 退出码 0，JUnit XML 和 HTML 共 332 个测试类，**1978/1978**，失败、错误、跳过均为 0。报告中逐项确认 `SALH_ARH_handoff`、`baselineEntityNbtKeepsHandoffAndUsesTerminalSourceOnItsNextTick` 和 `baselineVirtualStateRebindsCapturedTargetAndContinuesItsNextTick` 已运行。轨迹核对第 24、25、49、50、98、99、100、101 刻。三个固定文件逐字节与 HEAD 一致，SHA-256 与第 0 批表格一致。[完整 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/combined-l1/html/index.html)

最终真实服务端 L2 退出码 0，**9/9 必测通过**。当次 `run/gametest/logs/latest.log` 在 19:56:27 记录 `terminalSearchHandsOffOnce`，同一弹体 `27636b2f-ce3c-4318-848e-7971f94a7c89` 的世界刻 586～589 对应飞行刻 1～4，第 2 刻首次接管，射手提示累计 0、1、1、1。19:56:28 出现 `9 GAME TESTS COMPLETE` 和 `All 9 required tests passed`。目标侧 54 个收包窗口再次与改前相符。[当次服务端日志副本](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/combined-l2.log#L103)

交付改动共 7 个生产 Java 文件、7 个测试 Java 文件和 2 份文档，新增验收记录位于工作树。已核对工作树和暂存区的 `git diff --check` 及新增文件空白。HEAD 仍为 `d28e4913`，暂存清单仅本计划，索引对象仍为 `dbbb2ffb769f044b6e8fa76477ad50c0a6e04094`。本轮完成项为生效阶段只读查询、玩家告警发送。

#### 弹体状态写入与上游调用验收（2026-12-01）

开工 HEAD 为 `d888cf013ed5feb481138c0d2392a8979bacbf6f`。暂存清单为 `docs/README.md`（`5c3d7552630fee76a9a21a28ae77f6d74bb96813`）和本计划（`10bac371da51fbbef75858793c4a485619759990`）。以下命令从项目根运行，PowerShell 环境为 `$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks/ms-17.0.16'`。每项使用相同的场景和命令分别记录改前、改后结果。

##### 1. 发射初值

```powershell
.\gradlew.bat test --tests '*RVP_ProjectileWeaponLaunchTest' --tests '*RVP_ProjectileSpawnerNoVehicleTest' --tests '*RVP_OpticalGameplayTest' --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

改前、改后均为 **L1 21/21，L2 10/10 必测**。新增 `launchTargetState` 通过生产 `spawn(context)` 入世，在首刻前读取 11 发弹的状态。ARH 锁到乘员时，当前目标和指定身份均为载具，目标点为车体中心；允许无锁的 AIR 三者均空。IR 导弹保留车体中心，在扫描间隔 5 时建立快照，宽限到第 10 刻。IR 炸弹仅在显式坐标到来时填点，ARH 炸弹只有当前载具锁，两者均无 IR 快照和宽限。SACLOS/LBR 只接收显式点。TV 的独立跟踪器保留原乘员 UUID，ATV 留空，两者普通当前目标均空。GPS 主段配 ARH 末段的导弹同时保留载具指定和显式 GPS 点；同配置炸弹的制导点等于原始点加本发散布，子弹药点等于原始点。该入世断言接替原 L1 中匹配生成器源码的 GPS 字符串检查。[改前 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/launch-before/html/index.html) · [改后 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/launch-after/html/index.html) · [改前 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/launch-before/l2.log) · [改后 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/launch-after/l2.log)

##### 2. AIR 失去本次捕获

改前夹具先发现两处输入或取样时点差异。GPS 配末段 AIR 的第 1 刻，当前目标已有值，自主捕获却为假；现行末段 AIR 使用 IR 路径。改用主段 AIR 实际捕获，并在读入的运行态中预置独立的末段接管标志，以辨别两种标志。第 2 刻，原目标从 `(0,100,50)` 移到 `(500,100,200)`。首次不同字段是目标点，实际为后者。父类在 AIR 判失之前仍采样当前存活目标一次。用例按这个时点记录记忆，随后再把原目标移到 `(650,100,200)` 验证读档后没有继续取新坐标。这两项均在本项生产改动前定位。[首刻断言](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/air-fixture-l1.log) · [第 2 刻的原始差异](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/air-loss-point.xml)

```powershell
.\gradlew.bat test --tests '*RVP_AirGuidanceRuntimeTest' --tests '*RVP_TerminalSeekerHandoffTest' --tests '*RVP_VirtualMissileRuntimeTransferTest' --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

改前、改后均为 **L1 54/54，L2 11/11 必测**。跟踪验证失败和退回记忆两处调用同一弹体操作，依次清当前目标和本次捕获。第 2 刻失锁、存读档后、恢复第 3 刻，当前目标均空，指定 UUID 仍可解析，目标点和记忆均为 `(500,100,200)`，自主捕获为假、末段锁存为真。原管理分支仍可单清捕获、单清实体或从原指定恢复中继。无锁到第 59 刻时计数为 59，第 60 刻首次捕获、计数归零且弹体存活；L1 与真实世界 `airCatchesOnTimeoutTick` 分别复现了该边界。[改前 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/air-before/html/index.html) · [改后 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/air-after/html/index.html) · [改前 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/air-before/l2.log) · [改后 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/air-after/l2.log)

##### 3. DIRCM 生效与临时结束

```powershell
.\gradlew.bat test --tests '*RVP_OpticalGameplayTest' --tests '*RVP_VirtualMissileRuntimeTransferTest' --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

改前 L2 的通道已命中，但首个差异出现在服务端资源重载：测试车缺少本体必需的 `structure_model`，补入已有模型引用后又发现 `attributes` 缺失。补齐测试数据，并在通道用例中断言本体已经加载该车后，重新取得改前结果。模型几何未参与测试数据修改。[模型引用的加载日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/dircm-fixture-l2.log) · [车辆属性的加载日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/dircm-fixture-attributes-l2.log)

改前、改后均为 **L1 27/27，L2 12/12 必测**。`dircmChannelClearsLaunchTargets` 通过服务端载具通道扫描，在照射建立时命中 IR 导弹、TV、HITL_TV、HITL_CLOS_TV 和 IR 炸弹。当前锁及导弹指定身份清空；TV 清光学目标，制导点和记忆均空，其余四发的最终点和记忆均等于弹下方地表高度加一格。普通 IR 自毁计时 200；TV 临时计时 60、禁锁 0；两种 HITL 临时计时分别为 60、120，结束时剩余禁锁分别为 60、0，原 HITL 控制状态保留。受测玩家发射的前四发每发在通道建立时收到一次提示，保持照射没有重复；同车驾驶员在同一世界刻只收到一次。

临时结束的独立边界在剩余 1 刻时给当前目标、记忆、指定身份和光学跟踪器分别赋值。到期时前两者清空，后两处仍保留同一 UUID，偏转强度和侧向符号归零。TV 的实体锁和地面锁分别在干扰生效后写实体 NBT、读入新弹并推进第一刻，旧实体、旧点和光学跟踪都未恢复；原 ATV 用例仍能在结束后重新搜索新的可见目标。[改前 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/dircm-before/html/index.html) · [改后 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/dircm-after/html/index.html) · [改前 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/dircm-before/l2.log) · [改后 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/dircm-after/l2.log)

##### 4. GPS 上行坐标

```powershell
.\gradlew.bat test --tests '*RVP_VirtualMissileRuntimeTransferTest' --tests '*RVP_VirtualEntityTrajectoryParityTest' --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

真实世界用例直接向管理器的实体更新和虚拟更新入口提供坐标，并为本发弹提供已到期的上次更新时间。首次编译因夹具误从 `server` 包导入 `RVP_VirtualFlightPhase` 而未启动服务端，改用实际的 `common` 包后才开始 L2 取样。这里验证坐标写入，首次调度溢出仍按 [README 独立缺陷](../../../README.md#待核对的实现偏差) 跟进。[夹具编译记录](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gps-fixture-compile.log)

改前、改后均为 **L1 47/47，L2 13/13 必测**。实体 GPS 炸弹起点标记为 `(20,75,30)`，提供 `(17,83,-51)` 后，在推进飞行前读到的制导点、记忆和子弹药点均为上行原值；已消耗的巡航重置仍保持已消耗。虚拟端同一坐标经管理器排队，世界 SavedData 可以读回新点和待消费标志，缓存弹体仍保留旧点。重建时子弹药点已补齐，标志为真；下一飞行刻消费后为假。

独立 L1 将排队点设为 `(-100,180,900)`。另用一份合法快照把记忆 Y 区分为 181，证明 `createEntity()` 补子弹药点时保留独立的记忆和待消费标志。常规重建后在首刻前先另写 `(500,200,700)`，首刻两点回到上行值；再次写入 `(500,200,700)`，第二刻两点保留新值。只有原来成对写入的实体更新和虚拟消费调用共用弹体方法。[改前 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gps-before/html/index.html) · [改后 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gps-after/html/index.html) · [改前 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gps-before/l2.log) · [改后 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gps-after/l2.log)

```mermaid
flowchart LR
    U[在途 GPS 原始坐标] -->|实体上行| W[弹体写制导点和子弹药点]
    U -->|虚拟上行| Q[快照保存坐标并标记待消费]
    Q -->|遇到重建| R[恢复制导点和记忆后只补子弹药点]
    Q --> T[下一飞行刻]
    R --> T
    T --> W
    W -->|虚拟端写完| C[清除待消费标志]
```

##### 5. Gunner 分类（可独立回退）

```powershell
.\gradlew.bat test --tests '*RVP_ProjectileWeaponLaunchTest' --tests '*RVP_GunnerBehaviorBaselineTest' --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

改前、改后均为 **L1 20/20，L2 15/15 必测**。L1 通过本体 `proxyWeapon` 解包后，SARH、ARH、IR、AIR、NONE 依次返回 **真、真、真、真、假**。非 RVP 武器、解包后数据为空、原武器为空均为假。L2 从 `RVP_GunnerWeaponActions.engage()` 分别派发这五发，经过真实代理、选弹、发射和扣弹，每发均找到一枚入世弹体；只有前四发对该弹药目标设置 CIWS 冷却。此次生产改动仅在 `isSelfGuidedMissile()`，其余 Gunner 门控沿用原判断。

另给 GPS 主段、ARH 末段设置 `require_lock=true`。整发寻的能力为真，发射段锁定要求为假。L1 执行玩家端 `passesShootLockGates()` 在无锁时放行；服务端 RF 锁门同样放行，而主段 ARH 对照仍要求锁。L2 中玩家无实体锁，服务端 `shoot()` 成功、弹数 1→0，世界中只生成一发且当前目标为空。[改前 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gunner-before/html/index.html) · [改后 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gunner-after/html/index.html) · [改前 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gunner-before/l2.log) · [改后 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/gunner-after/l2.log)

##### 本轮合并验收

在项目根依次运行以下命令，两个 Gradle 任务均实际执行并以退出码 0 结束。

```powershell
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks/ms-17.0.16'
.\gradlew.bat test --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

**完整 L1 为 1981/1981。** XML 和 HTML 共 332 个测试类，失败、错误、跳过均为 0。报告包含 `SALH_ARH_handoff`、`baselineEntityNbtKeepsHandoffAndUsesTerminalSourceOnItsNextTick` 和 `baselineVirtualStateRebindsCapturedTargetAndContinuesItsNextTick`。八帧实际对照第 24、25、49、50、98、99、100、101 刻；第 99 刻仍使用 SALH，第 100 刻转为 ARH。实体 NBT 与虚拟状态分别读回并推进下一刻。逐字节核对第 0 批的三个预期文件与 HEAD 一致，SHA-256 均与第 0 批表格相符。[完整 JUnit 报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/combined/html/index.html) · [八帧用例 XML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/combined/xml/TEST-org.ywzj.rvp.entity.projectile.RVP_VirtualEntityTrajectoryParityTest.xml) · [存档用例 XML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/combined/xml/TEST-org.ywzj.rvp.entity.projectile.RVP_VirtualMissileRuntimeTransferTest.xml)

**真实服务端 L2 为 15/15 必测。** 当次 `run/gametest/logs/latest.log` 在 20:57:14 记录 `15 GAME TESTS COMPLETE` 和 `All 15 required tests passed`。启动时的 8 条本体模型缺失消息与上一轮合并日志逐条一致。本轮测试车通过了本体数据加载断言。[当次服务端日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/combined/l2.log#L152)

- **射手**　`terminalSearchHandsOffOnce` 的同一枚弹 `678ab587-e6d6-4d65-a090-891d3665cab1` 从世界刻 2519 推进至 2522，对应飞行刻 1～4。第 2 刻捕获并接管，四刻的射手提示累计为 **0、1、1、1**。[射手逐刻记录](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/combined/l2.log#L103)
- **目标侧**　ARH 的旁观者与乘员各 12 个窗口，AIR、IR、HITL_TV 各 8 个，激光旁观者与乘员各 3 个，共 **54/54**。逐包解码并核对当次源 ID 和目标 ID，再与上一轮基线逐角色比较实体刻、消息种类、频道、注册号及其余包体字节，顺序和零包窗口均一致。[本轮收包记录](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/combined/l2.log#L67) · [上一轮基线](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/alert-before-offset-l2.log)

交付为工作树改动，含 8 个生产 Java 文件、4 个 L1 文件、2 个 L2 文件、1 份 GameTest 车辆配置及本计划。已核对工作树和暂存区的 `git diff --check`、新增文件空白与改动清单。HEAD 和暂存的两份文档对象与本节开工记录相符。本轮验收覆盖四项状态写入及独立的 Gunner 分类。第 4 批仍待实施；联机 HUD、实机画面和声音、启用 SBW 时的联动仍待实测。

### 第 4 批　缩小公共意图执行方法的职责

保留 `RVP_GuidanceRuntimeMath.applyIntent(context, intent)` 作为调用入口。按现有分支先后提取目标读取与记忆更新，再将重复的实体运动写回交给现有运动方法或局部私有方法。提取出的纯判断只接收需要的意图和阶段配置字段，避免把整枚弹体传入计算方法。计算继续使用已有的数学组件，直接操控、提前返回和带额外状态标记的分支各自保留写入时机。诊断继续记录实际执行的分支与结果。[意图执行入口](../../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeMath.java#L31) · [实体运动方法](../../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_ProjectileMotion.java)

工作台 `observe()` 和测试仿真 `observeTarget()` 各自将场景观测转换为实体或坐标意图。本批拆分执行方法时，用同一组输入回归两个入口即可。若后续调整意图分类，两处同步核对，并与第 0 批独立留存的预期结果比较。[工作台适配](../../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_WorkshopTrajectory.java#L65) · [测试仿真适配](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_ProjectileEntitySimulation.java#L163)

**以逐刻结果验收。** 对同一批输入，比对返回结果、目标记忆、位置、速度、姿态和诊断分支。覆盖成功、拒绝执行、直接操控三类结果，按既有断言精度复跑实体与虚实逐刻对照。现有对照用例也覆盖制导炸弹，用它检查共用弹体基类的影响。[运行时计算测试](../../../../src/test/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeMathTest.java) · [实体飞行对照](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_EntityFlightParityTest.java)

#### 第 4 批实施与验证（2026-12-02）

##### 开工现场与实施范围

从工作树读取本计划，确认包含“弹体状态写入与上游调用验收”及其“本轮合并验收”。开工分支为 `master`，HEAD 为 `3257a90a02ff9dbe5cdef660e403d03dffc35cea`，最近两次提交为 `e7787176` 和 `3257a90a`。仅两份文档已暂存：`docs/README.md` 的对象为 `5c3d7552630fee76a9a21a28ae77f6d74bb96813`，本计划为 `cd57366e4e6018bb81becd8bdb5316770ef071c6`；工作树当时与这两份暂存内容一致。开工参照为完整 L1 1981/1981、332 类，以及 L2 15/15。[开工索引清单](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/start/index.txt)

本批生产改动仅涉及 `RVP_GuidanceRuntimeMath`。控制器仍先推进阶段、试探末段捕获、选择生效配置和制导源，在源失败时按原条件退回记忆点，只有有效意图才进入 `applyIntent()`。公开签名和原调用位置均保留；JSON、实体 NBT、虚拟 SavedData、网络包及本体源码均未改动。

`applyIntent()` 现在按原顺序分派：读取目标并记忆存活实体、采样目标运动、尝试 PRESET、普通包线门、写制导点、特殊高抛与角度门、直控或普通计算、运动写回及诊断。新增的私有方法只收拢这些状态操作。纯角度计算继续调用既有 `withinAngle(axis, offset, limit)`，PRESET 回退继续使用已有纯判断；没有新增数学组件、参数或回退规则。

```mermaid
flowchart TD
    C[控制器选择阶段和源<br/>必要时退回记忆意图] --> A[applyIntent 读取目标]
    A --> M[存活实体先写记忆并采样]
    M --> P{PRESET 路径}
    P -->|是| PW[独立写目标点与记忆]
    PW --> PI{参考点已初始化或已到点火刻}
    PI -->|否| PT[返回 true<br/>尚未写参考点或新速度]
    PI -->|是| PM[写速度 → 条件接管标志 → 姿态]
    P -->|否| G{普通包线通过或 IR 宽限}
    G -->|否| F[返回 false<br/>存活实体的记忆与采样已更新]
    G -->|是| W[写目标点与记忆]
    W --> D[按原条件分派高抛、角度门、直控和普通计算]
    D --> V[普通与 overhead 共用速度 → 姿态写回<br/>直控保留 Wire 入口]
```

##### 改前固定输入与分步复验

以下命令均在项目根使用 Microsoft JDK 17.0.16、Minecraft 1.20.1 和 Forge 47.4.13 执行。原有七类定向 L1 加入两个新增测试类，所有阶段使用相同命令、配置、初态、观测、飞行刻和断言精度。

```powershell
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks/ms-17.0.16'
.\gradlew.bat test --tests '*RVP_GuidanceRuntimeMathTest' `
    --tests '*RVP_GuidanceRuntimeControllerTest' --tests '*RVP_EntityPPNGuidanceTest' `
    --tests '*RVP_EntityFlightParityTest' --tests '*RVP_VirtualEntityTrajectoryParityTest' `
    --tests '*RVP_VirtualMissileRuntimeTransferTest' --tests '*RVP_WorkshopDamageAuditTest' `
    --tests '*RVP_GuidanceIntentExecutionTest' --tests '*RVP_GuidanceEntryBaselineTest' --console=plain
```

| 阶段 | 实际结果 | 独立保留的报告与观测 |
| --- | --- | --- |
| 原生产实现固定基线 | 9 类，183/183；失败、错误、跳过均为 0 | [改前 HTML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/before/html/index.html)、[改前状态与诊断](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/before/summary.json)、[执行日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/before-l1.log) |
| 第一步：提取目标读取、记忆写入与运动采样 | 同一组 183/183；20 组状态、13 条诊断及四组双入口输出与改前一致 | [第一步 HTML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/target-step/html/index.html)、[比对结果](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/target-step/summary.json) |
| 第二步：合并普通出口与 overhead 的相同运动写回 | 同一组 183/183；相同观测仍与改前一致 | [第二步 HTML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/motion-step/html/index.html)、[比对结果](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/motion-step/summary.json) |
| 补强 GPS 两次巡航的单次姿态提交断言 | 临时恢复保存的原实现，核对 `src/main` 与 HEAD 无差异，再跑同一组 183/183；恢复最终实现后由完整 L1 再验 | [补强断言的改前报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/assertion-before/html/index.html)、[原输入比对](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/assertion-before/summary.json) |

`RVP_GuidanceIntentExecutionTest` 新增 17 项独立用例，调用原公共执行方法。记录子类只旁观父类真实写入，不替代计算、目标采样或运动实现。共同初态为位置 `(0,100,0)`、速度 `(0,0,5)`、第 10 飞行刻、当前目标为测试实体、旧制导点 `(-1,90,-1)`、旧记忆 `(-2,90,-2)`。存活目标观测为 `(30,100,100)`、速度 `(1,0,0)`；普通配置 `turning_factor=1`、预测开启且起始刻为 0、前置前馈为 0、最大制导角为 180°。各项只覆盖表中明确改变的输入。实体制导的向量断言继续使用 `1e-6`；四组入口和第 0 批固定帧继续使用 `1e-9`。

| 场景与额外输入 | 改前实际观测 | 两步改后及完整验收 |
| --- | --- | --- |
| 存活 SALH 实体，包线距离上限 10 | 返回 **false**；当前目标不变，制导点仍为旧点；记忆与运动样本已变为 `(30,100,100)`，样本速度为 `(1,0,0)`；写入顺序仅 `memory → sample` | 相同，诊断 `REJECTED / TRACK_ENVELOPE` |
| 纯 GPS 坐标，同样的包线拒绝，预先保留独立实体运动历史 | 返回 false；制导点、记忆和原采样均未改，零写入 | 相同 |
| 存活 SALH 实体，最大制导角改为 1° | 返回 false；已经依次执行 `memory → sample → memory → target`，制导点和记忆均为新点；没有速度和姿态提交 | 相同，诊断 `REJECTED / GUIDANCE_ANGLE` |
| 普通存活实体成功 | 返回 true；采样一次，速度及两轴姿态各提交一次；SALH 的速度为 `(2.3275620320127888,0,4.4252067733759635)` | 相同，`PIP / NONE` |
| 纯坐标成功，预先保留独立实体运动历史 | 返回 true；当前实体及原实体采样保留，制导点和记忆写新点；速度 `(1.4367394278317271,0,4.789131426105757)` | 相同，`PURSUIT / NO_ENTITY_TARGET` |
| 实体已失效，但同一意图带坐标 | 不采样失效实体；当前实体引用仍保留，按该引用继续原 PIP 分派，使用静止目标观测；制导点和记忆写坐标 | 相同，`PIP / NONE`；另验失效 IR 引用在原宽限内仍可绕过包线 |
| 实体已失效且意图无坐标 | 返回 false，全部目标字段和速度保留，零写入、无公共分支诊断 | 相同 |
| SACLOS 直接操控，最大制导角 1° | 由原 `RVP_WireGuidanceSteering.applyFromDirection()` 执行，返回 true，超角先钳制；速度 `(0.08726203218641757,0,4.999238475781956)`，直控标志为真；姿态在速度前写入 | 相同；不补发普通追踪诊断 |
| PRESET，高度 200、发动机启用、点火延迟 20，仍在第 10 刻 | 返回 **true**；写目标点和记忆后提前结束，参考点尚未初始化，速度仍为 `(0,0,5)`，零运动写回、无接管标志 | 相同 |
| PRESET 已可接管 | `velocity → preset → pitch → yaw`，接管标志在速度和姿态之间置位；参考点初始化，速度 `(0.8350878298779213,4.068667356033675,2.7836260995930706)` | 相同；PRESET 保留独立出口 |
| 已有 PRESET 参考点，冷发射锁定至第 20 刻 | 返回 true，仍提交原速度一次；不置接管标志，不写两轴姿态 | 相同 |
| GPS 巡航起始刻 0、结束水平距离 1 | 首次到达巡航计算时消费重置为 true，垂速归零；再次提供垂速 -1 后消费为 false，结果为 `-0.8499999940395355`；两次速度、两轴姿态各提交一次。角度门拒绝时尚未消费 | 相同，`GPS_CRUISE / NO_ENTITY_TARGET` |
| 实体寻的与不可达回退 | IR 实体执行 PPN，速度 `(0.3437652907489891,0,4.98816854415288)`；SALH 目标速度改为 `(0,0,10)` 后转入 `PIP_FALLBACK_PURSUIT` | 相同，保留原分支和原因 |
| 已计算攻角结果 | `attack → pitch → yaw → load → velocity` 只提交一组；普通姿态收口不覆盖机头，随后 `finishAttackAngleGuidance()` 不重复积分 | 相同，`PPN_ATTACK_ANGLE / NONE` |
| overhead loft 接近与俯冲 | 接近与 DIVE 状态分别执行一次速度及两轴姿态写回；诊断位于写回之后 | 相同，`OVERHEAD_APPROACH / null`、`OVERHEAD_DIVE / null` |

13 条诊断比对保留分支、原因、配置、求解状态及数值，只有日志头中各次运行实际分配的实体 ID 和 UUID 在比对时归一化，原 XML 保留完整原值。原 HITL 诊断位置与条件未改；公共诊断关闭时，以空上下文直接调用既有惰性出口仍安全返回，证明未提前读取上下文、格式化向量或执行额外试算。[逐项写入断言](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_GuidanceIntentExecutionTest.java) · [最终实际观测](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/summary.json)

**夹具差异与处理。** 首次测试编译的诊断枚举名和解析器可见性不匹配，尚未推进飞行；随后 PRESET 夹具在 `has_rocket_engine=false` 时提供点火延迟，第 10 刻参考点实际已初始化，改为明确启用发动机后才固定点火前输入。四组入口的首个数值差异均为 float 姿态导出的短小数：IR 实体路径第 2 刻 `xRot` 的 JSON 为 `0.37880954`，原 float 无损提升后为 `0.37880954146385193`；只修正导出方式，`1e-9` 精度和飞行计算未改。所有夹具修正均在首次生产提取前完成。[编译日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/fixture-l1.log) · [PRESET 与基线固定前报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/fixture/html/index.html) · [姿态导出首差异报告](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/fixture-precision/html/index.html)

##### 工作台、实体仿真与虚拟飞行

新增 `RVP_GuidanceEntryBaselineTest` 的四组用例为 IR 导弹实体意图、GPS 导弹坐标意图、LBR 导弹直接操控及 IR 制导炸弹。每组均从工作台公开 `advance()` 进入并实际调用 `observe()`，从实体仿真正常 `step()` 进入并实际调用 `observeTarget()`，没有绕过适配器直接供应意图。两入口各自读取改前固定输出，输入和结果存于新的[只读入口样本](../../../../src/test/resources/guidance/intent-entry-baseline.json)，SHA-256 为 `3EF08DE4D62D1D0458DB07CA68DF25DEC8E22A1713A5111344DE3098E81D34FB`；测试只导出实际值到 `build`，不写期望样本。

共同初态为起点 `(0,100,0)`、目标 `(0,100,1500)`、平台沿 Z 轴速度 1 格/刻；速度配置 5、重力 -0.04、阻力 0.01、质量 100、燃料质量 10、推力 5、发动机第 2 刻点火并燃烧 8 刻、方向响应 0.3。第 12 刻定时引信在工作台运动前结束，因此每条曲线固定第 0～11 刻的 12 个采样。工作台逐点对照距离、速度、脉冲以及点火、燃尽、`end` 标记和峰速；结束后再次 `advance()` 返回同一结果，不再推进。仿真逐刻对照位置、速度、原始姿态、当前实体是否存在、制导点、最后记忆、目标运动位置/速度/加速度/置信度、阶段、实际源、直控和执行标志。

最终四份实际 JSON 与改前逐字节相同；现有实体完整 tick 对照、虚拟积分器与恢复实体对照也全部通过，沿用原样本及断言精度。虚拟路径仍实际经过 `RVP_EntityTrajectoryIntegrator.step()`、存读档重建和恢复后的逐刻飞行；制导炸弹同时由新入口基线和已有公共弹体回归覆盖。[正常入口用例](../../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_GuidanceEntryBaselineTest.java) · [最终四组实际输出目录中的实体场景](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/entry-actual/entity.json) · [虚实逐刻 XML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/xml/TEST-org.ywzj.rvp.entity.projectile.RVP_VirtualEntityTrajectoryParityTest.xml)

#### 第 0～4 批整体验收（2026-12-02）

##### 完整 L1 与真实服务端 L2

恢复最终实现后，在项目根依次执行，两个 Gradle 任务均实际运行且退出码为 0：

```powershell
$env:JAVA_HOME = Join-Path $env:USERPROFILE '.jdks/ms-17.0.16'
.\gradlew.bat test --console=plain
.\gradlew.bat runGameTestServer --console=plain
```

完整 L1 的 XML 与 HTML 均为 **334 类、2002/2002，失败 0、错误 0、跳过 0**。相对开工增加 2 类、21 项，即 17 项意图执行边界和四组双入口基线；未删除原有用例。L2 数量保持 **15/15 必测**，本批没有新增依赖真实世界的新行为，沿用现有世界交互回归。[完整 HTML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/html/index.html) · [完整 L1 日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/full-l1.log) · [L2 Gradle 日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/l2-gradle.log)

当次 `run/gametest/logs/latest.log` 已原样复制到证据目录并核对字节一致，08:12:08 的汇总原文为：

```text
========= 15 GAME TESTS COMPLETE ======================
All 15 required tests passed :)
```

启动时的八条本体模型缺失消息与上一轮 `state/combined/l2.log` 的模型路径逐项一致，无新增模型缺失；该信息不作为玩家画面通过证据。[本次服务端日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/l2.log#L152) · [XML、HTML、源码调用点与日志核对结果](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/acceptance.json)

##### 第 0 批固定帧与存档

`SALH_ARH_handoff` 在最终 XML 中实际执行。原用例逐刻取出固定帧并分别核对实体与虚拟/恢复实体，结束要求没有未消费的帧，因此本轮确实比较了 **24、25、49、50、98、99、100、101** 刻；第 **99 刻仍为 SALH，第 100 刻为 ARH**。`baselineEntityNbtKeepsHandoffAndUsesTerminalSourceOnItsNextTick` 和 `baselineVirtualStateRebindsCapturedTargetAndContinuesItsNextTick` 均实际执行并通过。三个 `guidance/baseline/` 文件与 HEAD 逐字节一致，SHA-256 分别为第 0 批表格的 `6A6A3AD9…717A377`、`2B3B371C…405ABB4`、`498FFE9E…AB5A424C`，完整摘要见核对结果，测试没有重写它们。[八帧 XML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/xml/TEST-org.ywzj.rvp.entity.projectile.RVP_VirtualEntityTrajectoryParityTest.xml) · [读档 XML](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/xml/TEST-org.ywzj.rvp.entity.projectile.RVP_VirtualMissileRuntimeTransferTest.xml) · [三个文件逐字节与摘要核对](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/regression-verification.json)

##### 第 1～3 批回归

| 回归范围 | 本次执行及核对证据 |
| --- | --- |
| ARM 注册表 | `registeredArmHandlesMainAndPendingTerminalSearch` 通过，普通第 39 刻与末段等待第 40 刻均调用同一替换实现并记录 `[MAIN, TERMINAL]`；失败试探恢复原实体和坐标，保留反制计时 |
| 五处飞行扫描与主段入口 | `scanIntervalSurvivesLoadingAndFlight` 四组实际执行，缺省、正值、零值、主末段不同间隔及 JSON 往返均通过。主动导引头、ARM、AIR、IR、末段交接仍各自在原时点读 `active.resolveScanIntervalTick()`；发射与光学仍读武器数据主段方法 |
| 生效阶段只读 | 四组主段/等待/捕获/立即接管、只持武器 ID 的查询及各自类型/第 10～11 刻范围用例通过，连读不推进状态 |
| 发射初值 | L2 `launchTargetState` 通过，覆盖主动指定、IR 快照及宽限、AIR 无锁、TV/ATV 独立身份、显式坐标与制导炸弹原值/散布 |
| AIR 失锁与 59/60 边界 | `lostAirCatchKeepsDesignationMemoryAndHandoffAcrossRebuild`、`captureOnLastTickResetsLossBeforeTimeout` 和 L2 `airCatchesOnTimeoutTick` 通过；第 59 刻计数 59，第 60 刻捕获后清零且存活 |
| DIRCM 两种清理范围 | 生效时真实通道 L2 与 TV 存读档用例通过；到期的 `expiringDircmClearsOnlyTheCurrentTargetAndMemory` 仍只清当前目标及记忆，保留指定身份和独立光学 UUID |
| GPS 排队与只消费一次 | `pausedDesignationAndPendingUplinkSurviveSaveAndConfigurationRebuild` 及 L2 `gpsUplinkWritesNowOrQueuesForNextTick` 通过，保存、重建、第一刻消费与第二刻不重复消费均有断言 |
| Gunner 五类及混合配置无锁发射 | 真代理下 SARH/ARH/IR/AIR/NONE 仍为真/真/真/真/假，空数据处理不变；L2 真实 `engage()` 扣弹入世和 GPS 主段配 ARH 末段的无锁 `shoot()` 均通过 |

各入口的实际测试名及源文件读取点已记录在[整体验收核对结果](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/acceptance.json)。扫描间隔缺省的文档/实现分歧和 GPS 首次调度 `Long.MIN_VALUE` 相减溢出均继续按 [README 的独立待核对项](../../../README.md#待核对的实现偏差)处理，本轮没有修改其规则或宣称缺陷修复。

##### 玩家通知

射手单独核对 `terminalSearchHandsOffOnce`。本次同一枚弹 `4e3ccb84-8743-44e2-ae95-08f4a5538841` 在世界刻 **2672～2675** 对应飞行刻 1～4，实际源为 GPS、ARH、ARH、ARH，捕获提示累计严格为 **0、1、1、1**。[射手四刻日志](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/l2.log#L103)

目标侧分别与上一轮 `state/combined/l2.log` 和告警改前 `round3/alert-before-offset-l2.log` 对照。ARH 旁观者、乘员各 12 窗口，AIR、IR、HITL_TV 各 8 窗口，激光乘员及旁观者各 3 窗口，合计 **7 角色、54/54**，含全部零包窗口。逐包先用当行实际 source/target ID 解码核验：本体 RWR 的两个大端 int、RVP 包的两个 VarInt；随后才归一化 ID，比较接收角色、相对实体刻、频道、注册号、包类型、剩余包体字节和顺序。每个角色的世界刻与实体刻偏移也已核对为常数。[与上一轮比较](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/regression-verification.json) · [与原告警基线比较](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/round3-alert-verification.json) · [可复跑核对脚本](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/verify_regressions.py)

##### 实机待验与工作树交付

联机 HUD 的搜索前、等待捕获、首次接管三帧，以及普通实体/虚拟显示代理的到达时点继续待验；玩家实际画面、提示显示和声音继续待验；启用可选 SBW 后的首次提示、重复间隔和实机联动继续待验。本次自动结果没有替代这些实机证据，复现步骤沿用第 0 批及第 3 批记录。

本轮交付为一个生产 Java 文件、两个新增 L1 类、一份新增只读入口样本及本计划的工作树改动。`docs/README.md` 的开工暂存内容未改；本计划的新记录只在工作树，原两份文档索引对象和暂存清单保持开工值。交付前分别核对 `git diff --check`、`git diff --cached --check`、新增文件空白、改动范围及全部新增本地链接；HEAD 保持 `3257a90a02ff9dbe5cdef660e403d03dffc35cea`。未提交、未推送、未生成 `.patch`，未修改权威载具包或本体。所有报告、观测、核对脚本及 SHA-256 清单保留于 `build/guidance-20261202-intent/`，另提供[本地证据包](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent-evidence.zip)。

## 执行、验收与回退

每批先运行对应 L1，下例为第 1 批。完成服务端时序改动后运行 L2，整合时运行完整 L1。命令在项目根目录的 PowerShell 中执行，使用项目的 Java 17 工具链。

```powershell
.\gradlew.bat test --tests '*RVP_RuntimeGuidanceRegistryTest' --tests '*RVP_TerminalSeekerHandoffTest'
.\gradlew.bat runGameTestServer --console=plain
.\gradlew.bat test
```

- **L1** 核对 `build/reports/tests/test/index.html`。对应测试实际执行、失败数为零，记录用例数和跳过项。
- **L2** 核对本次 `run/gametest/logs/latest.log`。确认新制导场景被执行、`GAME TESTS COMPLETE` 的数量大于零，且出现 `All … required tests passed`。客户端画面和联机告警单独记录实机结果。[测试分层与通过条件](../../../规范/测试分层.md)
- **回退** 以每批为单位保留独立改动和结果。若验收出现偏差，记录第一个不同的 tick、输入和字段，保留能重现差异的测试，撤回引入差异的那一批生产改动，使用相同输入复验。
- **完成条件** 为两条 ARM 路径均经过注册表、五处飞行期读取共用缺省处理，两端在相同状态下对生效阶段的判断一致。按第 3 批逐项验收外部状态写入、Gunner 分类及告警兼容，再按第 4 批核对公共执行方法、工作台与测试仿真的逐刻结果。L1、L2、读档与联机显示分别记录实际执行结果，待验项继续标明状态。

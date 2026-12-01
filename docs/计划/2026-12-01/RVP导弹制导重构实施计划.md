# RVP 导弹制导重构实施计划

创建日期 2026-12-01。源码基线 `a994d71ac313`。**第 0 批定向 L1 和真实服务端 L2 已通过，客户端联机画面待验。第 1～4 批待实施。**

重构后，替换一个制导源应当覆盖所有原本使用它的生产入口。调整玩家告警的发送规则应当只涉及通知代码。游戏行为以基线版本为准，逐刻对照覆盖阶段、目标状态、运动结果和通知时机。

## 范围与兼容边界

- 实施范围为 RVP 子模组的制导运行时和弹体实体，以及直接解释阶段或写入目标状态的调用方。上游涉及发射初值和 Gunner 的一处重复判断，下游涉及 HUD 的阶段读取、告警发送和 GPS 上行的坐标写入。沿用现有 Forge 实体入口和服务端网络通道。
- 配置兼容以当前 JSON schema、主段和末段的类型校验、根目录 `limitless_vehicle/` 中的现有配置可直接加载为准。新增公开类型仍须显式声明和校验。此次重构关注已有类型的实现替换与规则归属。[配置适配器](../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_GuidanceDataAdapter.java)
- 真实实体、虚拟中段和工作台都要保留各自的生产入口。虚拟中段复用实体的制导与运动方法，工作台可以提供场景观测。现有网络包、实体 NBT、虚拟 SavedData 和对外方法签名作为兼容边界。[虚拟飞行入口](../../../src/main/java/org/ywzj/rvp/virtualflight/server/RVP_EntityTrajectoryIntegrator.java#L42) · [工作台入口](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_WorkshopTrajectory.java#L99)

## 实施顺序

### 第 0 批　建立改动前的行为基线

在实施分支记录实际提交号，用同一组测试配置、初始状态和固定输入运行下表中的 L1。在阶段切换和读档前后记录当前阶段、本刻实际使用的制导类型、目标 UUID 或坐标、捕获标志、计时、位置与速度。准备一份基线版本写出的实体 NBT 和虚拟运行态样本，供后续版本读回。实体和虚拟中段共用制导代码。两者各自与基线样本比较，可以发现同时出现在两条路径上的偏差。

| 必须分辨的行为 | 可复用的 L1 入口 |
| --- | --- |
| 进入末段搜索、捕获后接管、失败后继续主段、读档后继续已接管状态 | [阶段状态](../../../src/test/java/org/ywzj/rvp/guidance/RVP_GuidancePhaseStateTest.java) · [末段接管](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_TerminalSeekerHandoffTest.java) |
| 同一 tick 完成目标更新后才结算 AIR 丢失计时，虚拟状态能恢复计时标志 | [AIR 运行态](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_AirGuidanceRuntimeTest.java) · [虚拟状态交接](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java) |
| 给定相同场景观测，正常实体、虚拟飞行和恢复后的实体得到预期逐刻结果 | [实体逐刻对照](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_EntityFlightParityTest.java) · [虚实逐刻对照](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualEntityTrajectoryParityTest.java) |
| GPS 主段配有末段 ARH 时，发射许可仍按主段判断 | [混合配置发射回归](../../../src/test/java/org/ywzj/rvp/weapon/core/RVP_ProjectileWeaponLaunchTest.java#L52) |
| 外部坐标已写入虚拟快照、尚待弹体消费时，保存和重建能延续这次更新 | [待消费上行的存档回归](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java#L253) |

服务端时序用 `terminalSearchHandsOffOnce` 验收。它复用 `empty` 模板，由 `RVP_ProjectileSpawner.spawn` 将注册弹体加入真实 `ServerLevel`，由世界推进搜索、捕获及后续飞行刻。用偏置目标点验证主段操纵，用目标移动和射手收到的捕获提示次数验证接管。[制导 GameTest](../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_GuidanceGameTests.java#L33) · [测试分层规范](../../规范/测试分层.md)

**优先留下客户端显示基线。** 用根载具包现有的 SALH 主段、ARH 末段配置，在同一联机场景记录开始搜索前、等待捕获时和接管后的表现。按同一枚弹体、同一世界 tick 对照服务端的搜索阶段、实际制导源、捕获标志，以及客户端读到的阶段与 HUD 提示或锁定标记。现有源码可以确认两端取阶段的方式不同，等待期间是否提前撤掉显示仍待实测。L2 验证服务端交接，联机记录验证玩家所见。[权威包配置](../../../limitless_vehicle/rvp/data/rvp/weapons/fa18f_brimstone.json#L55) · [客户端阶段判断](../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientSaclosGuidance.java#L60) · [HUD 提示](../../../src/main/java/org/ywzj/rvp/client/gui/RVP_SaclosOverlay.java#L23) · [锁定标记](../../../src/main/java/org/ywzj/rvp/client/render/RVP_SaclosLockRenderer.java#L38)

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

初次按表运行已有的 130 项 L1 全部通过。加入固定样本及边界断言后，同一命令实际执行 **134 项，通过 134，失败、错误、跳过均为 0**。数量按 JUnit 报告中的参数化场景计。[本地 HTML 报告](../../../build/reports/tests/test/index.html)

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
| [SALH/ARH 八帧轨迹](../../../src/test/resources/guidance/baseline/salh-arh-ticks.json) | 合成场景 `SALH_ARH_handoff`，种子 721。24/25、49/50 刻夹住两次虚拟存档重建。98 刻为 MAIN/SALH，99 刻为 TERMINAL/SALH，仍使用上行点 `(-500,130,4500)`。100 刻为 TERMINAL/ARH，取得目标 `00000000-0000-02d1-0000-000000000001` 和坐标 `(35,110,1020)`。101 刻实体及恢复分支继续使用 ARH。每帧记录实际选源、实体身份、目标点、两个捕获标志、丢失计时、位置和速度。 | `2B3B371C9883F1FDB579A52D38024E62AB555E91BCE1C7301475E2967405ABB4` |
| [实体 NBT](../../../src/test/resources/guidance/baseline/entity-captured.snbt) | 第 4 刻由 `Entity.saveWithoutId` 写出，在按同一武器配置初始化的新实体上调用 `Entity.load`。末段接管、位置和速度保留，飞行龄从 0 开始，当前目标为空。恢复后的第一次实体 tick 实际选 ARH，飞行龄为 1、丢失计数为 1。 | `6A6A3AD92798F9FD68294CE68FDE529395C3A83A714F9CFC2BB7E03D3717A377` |
| [虚拟运行态](../../../src/test/resources/guidance/baseline/virtual-captured.snbt) | 同一刻由 `RVP_VirtualMissileState.save` 写出。`load` 和生产积分器恢复飞行龄 4、目标 UUID 和自主捕获。下一刻为 5，实际选 ARH、目标仍在、丢失计数为 0。 | `498FFE9E1F8A6EF52A5B43A086BFBD1A6CC4B03E061EA1AB345CB21FAB5A424C` |

两份 SNBT 来自同一枚测试弹（UUID 末尾 `0042`）。起点 `(0,100,0)`、初速 `(0,0,4)`，目标（UUID 末尾 `0043`）在第 4 刻从 `z=250` 移到 `z=65`。第 1 刻 MAIN/GPS，第 2、3 刻 TERMINAL/GPS，第 4 刻 TERMINAL/ARH 并捕获。保存时弹体位于 `(0,100,16)`，两条路径读回后再推进一刻都到 `(0,100,20)`。两份文本经原版 SNBT 解析均与写出时的 `CompoundTag` 相等。注册弹体使用 `noSave()`，实体样本覆盖显式 NBT 读写。虚拟样本包含 SavedData 中的整条飞行记录。[读档回归](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java#L50) · [实体注册](../../../src/main/java/org/ywzj/rvp/all/RVP_Entities.java#L114)

待消费上行的回归直接提供新坐标。读档时 `guidanceTargetOverridePending=true`，首次 `step` 后该位清零，制导点与子弹药 GPS 点均更新为 `(-100,180,900)`。再写入另一个点，下一刻保留新值。首次上行调度仍按既有偏差单独跟进。[待消费上行回归](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java#L253)

**真实服务端 L2** 共 4 条必测，原有 3 条，新增制导用例 1 条。2026-12-01 17:58:31 本地日志记录 `terminalSearchHandsOffOnce`，弹体 UUID 为 `afc5d907-c5fa-4716-965c-5d585d869ef0`。服务端以 `4 GAME TESTS COMPLETE` 和 `All 4 required tests passed :)` 结束，Gradle 退出码为 0。[本次日志](../../../run/gametest/logs/latest.log#L65)

| 世界刻 / 实体刻 / 飞行刻 | 搜索阶段 / 实际源 | 末段已捕获 | 实际目标或坐标 | 射手捕获提示累计 |
| --- | --- | --- | --- | ---: |
| 74 / 1 / 1 | TERMINAL / GPS | 否 | 无实体，仍向 `(10.5,-52,21.5)` 转向，横向速度为正 | 0 |
| 75 / 2 / 2 | TERMINAL / ARH | 是 | 目标 `e37237e8-1a04-4b93-a866-aaf4b37f7110`，`(8.5,-52,13.5)` | 1 |
| 76 / 3 / 3 | TERMINAL / ARH | 是 | 同一目标在 `(8.5,-52,14.5)`，已跟随其移动一格 | 1 |
| 77 / 4 / 4 | TERMINAL / ARH | 是 | 同一目标和新坐标，经过偶数实体刻的服务端雷达告警发送入口 | 1 |

**夹具问题有两次可复现的观察。** L2 首次直接把注册实体加入世界，按实体年龄在世界刻 32 取样时，飞行刻仍为 0，读到 MAIN、实际源为空。最终用例走正常发射入口并等待第一个有效飞行刻。L1 探针若在第 25 刻捕获并继续至第 26 刻，会从 `tickRwrMissileLaunchWarn` 进入本体网络初始化，裸 JUnit 报 `NoSuchMethodException: net.minecraftforge.network.NetworkEvent.<init>()`。固定轨迹在第 100 刻捕获，覆盖恢复后的第 101 刻；真实 Forge 中的偶数刻由上表第 4 飞行刻覆盖。上述两次均未判为生产行为偏差。[L2 首次取样日志](../../../build/batch0-l2-wait-clock.log#L65)

#### 客户端 HUD 过渡窗口（联机待验）

权威 `fa18f_brimstone.json` 配置为 SALH 主段、ARH 末段，距目标 50 格开始末段搜索，扫描间隔为 2 刻。该文件的 SHA-256 为 `CBF92683C21CB6863329E28F03C4CA8FBB1F27BE99AFE03663F353A378E55341`。服务端等待期间继续选主段。客户端 HUD 按本地弹体的搜索阶段和飞行刻范围判断激光模式。普通客户端弹体 tick 在粒子分支返回，普通生成包未携带搜索阶段；虚拟显示代理从快照恢复阶段。需记录 HUD 读取的是哪一个实体及它当时的本地值。[权威配置](../../../limitless_vehicle/rvp/data/rvp/weapons/fa18f_brimstone.json#L49) · [普通实体](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_BaseBullet.java#L2244) · [虚拟显示](../../../src/main/java/org/ywzj/rvp/client/state/remotevisibility/RVP_ClientVirtualMissileVisualState.java#L266) · [HUD 实际调用](../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientSaclosState.java#L237)

| 联机场景要取的帧 | 服务端应核对的阶段 / 实际源 / 交接标志 | 客户端源码给出的条件 | 本次玩家画面 |
| --- | --- | --- | --- |
| 搜索前，主段已生效 | MAIN / SALH / false | 本地为 MAIN 且满足主段飞行刻范围时，允许进入激光显示 | 待验 |
| 已搜索、仍在等待 | TERMINAL / SALH / false | 本地若已读到 TERMINAL，ARH 使激光显示条件为假。本地阶段与服务器的到达时点待测 | 待验 |
| 首次接管后 | TERMINAL / ARH / true | 本地读到 TERMINAL 后退出激光显示。另有一次性的雷达捕获提示 | 待验 |

本机未发现已加载同版权威包、有操作者的联机场景，也没有可按同弹 UUID 和世界刻关联的录像。已核对 Java 游戏进程、窗口和监听端口、默认客户端实例及项目启动入口。默认游戏目录仅有 `assets`，开发启动入口指向 `run` 冒烟沙盒。**现有证据只能确认读取规则不同。等待期间绿框或提示是否确实提前消失，仍待实机观察。**

最短复现步骤如下。

1. 两端使用同一构建和根权威包，在主世界由射手开放局域网，让第二个客户端加入。用 `rvp:fa18f` 仅发射一枚该武器。保持驾驶席、火控和 HUD 正常，激光开启，瞄准点在画面内且距相机不超过 1000 格。先让搜索区为空，预设命令方块检测该弹 NBT 中的 `rvpGuidancePhase="TERMINAL"` 和 `rvpTerminalSeekerCaptured=0b`，延迟一刻将标记的测试车移到瞄准点，给同一弹体留出等待和捕获两帧。[挂载](../../../limitless_vehicle/rvp/data/rvp/vehicles/fa18f.json#L261) · [绿框显示条件](../../../src/main/java/org/ywzj/rvp/client/render/RVP_SaclosLockRenderer.java#L38)
2. 发射前保留需要的旧日志，执行 `/rvpdebug projectilelife on` 并录制射手画面。服务端从 `logs/rvp_projectile_lifecycle_debug.log` 取弹 UUID、`gameTime`、`phase`、`source` 和 `radarCatch`；在 `noteTick` 加无暂停调试记录点，同刻另取 `hasTerminalSeekerCaptured()`（交接标志）。[服务端逐刻记录](../../../src/main/java/org/ywzj/rvp/debug/RVP_ProjectileLifecycleDebug.java#L437)
3. 主机客户端在 `isInSaclosPhase` 记录同弹 UUID、本地阶段、飞行刻、普通实体或显示代理，以及同帧主机主世界 `getGameTime()`。将带时间的调试输出与录像同屏，按同一 UUID 和服务端世界刻对齐三行。激光开时记录绿色锁框；若专门核对关激光提示，再以同条件录一趟“激光照射关闭”。录完执行 `/rvpdebug projectilelife off`。[客户端阶段读取](../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientSaclosGuidance.java#L60) · [红字显示条件](../../../src/main/java/org/ywzj/rvp/client/gui/RVP_SaclosOverlay.java#L23)

**第 1 批可以开工。** 已有“ARM 只有记忆点时继续等待”的通过基线，并留有独立逐刻与读档样本。下一批先用可记录调用的替换实现复现末段绕过注册表，再改生产入口。HUD 实机时点留作第 3 批显示验收的前置证据。

交付清单为本计划、3 个现有 L1 测试类、1 个新增 L2 测试类及上表的 3 个样本。`git diff --check` 与 `git diff --cached --check` 均通过，暂存的计划对象与开始时一致。

### 第 1 批　让 ARM 的两条路径使用同一个注册实现

普通制导从注册表取实现，末段等待捕获的 ARM 分支却直接创建对象。只把这个分支的取实现方式接到现有注册表，保留接管专用判定和缺少实现时的失败结果。IR、ARH 继续走各自的捕获判断。末段试探失败时仍由控制器恢复原目标实体和坐标，已推进的反制计时按原语义保留。[普通分派](../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeController.java#L83) · [末段分派](../../../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_RuntimeTerminalSeekerHandoff.java#L22) · [试探失败后的恢复](../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeController.java#L51)

**两个入口都应调用同一个替换实现。** 临时注册一个能记录调用的 ARM 实现，让测试从生产控制器进入普通制导和等待捕获两条路径。先在基线版本复现末段绕过注册表，再验证改动后两个入口均调用替换实现。测试结束恢复原注册项，隔离其他用例。复跑已有“只有记忆点时不能接管”用例，并确认工作台提供观测的入口仍有效。[注册表测试](../../../src/test/java/org/ywzj/rvp/guidance/RVP_RuntimeGuidanceRegistryTest.java) · [末段接管测试](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_TerminalSeekerHandoffTest.java#L171)

### 第 2 批　集中飞行期的扫描间隔读取

主动导引头、ARM、AIR、IR 和末段交接五处各自解释 `scan_interval_tick` 的缺省值。把这五处相同的取值逻辑收进活动阶段配置，调用方继续决定何时读取。主、末段分别使用本段的配置。`RVP_WeaponData.resolveGuidanceScanIntervalTick()` 还有光学跟踪和发射初始化调用方，按它们现有的主段读取语义保留。[活动配置](../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceActiveConfig.java#L63) · [主末段解析](../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceModelResolver.java) · [武器数据读取入口](../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_WeaponData.java#L581)

**缺省语义仍待确认。** 现行说明约定缺省时不主动扫描，上述五个运行时位置实际回退为 2 tick。本批只集中当前行为，保留原始配置中的 `null`。缺省值的最终规则继续由已有待核对项跟进，确认后单独修改规则和测试。[待核对的实现偏差](../../README.md#待核对的实现偏差)

**对照解析值和运行时取值。** 用 L1 分别覆盖字段缺省、显式正值、显式零值，以及主末段设置不同的情况。五个飞行期调用点使用同一入口，当前配置往返序列化的结果与基线一致。[配置解析测试](../../../src/test/java/org/ywzj/rvp/weapon/data/RVP_GuidanceDataAdapterTest.java) · [阶段配置测试](../../../src/test/java/org/ywzj/rvp/guidance/RVP_GuidanceModelResolverTest.java)

### 第 3 批　统一生效阶段的读取，按用途收拢状态写入与告警

#### 优先统一“本刻由哪一段控制”的只读查询

弹体基类和导弹子类都在等待末段捕获时取主段配置，客户端 HUD 的一条路径直接取当前搜索阶段。将这一选择收在双方都能使用的只读方法里，实体和客户端各自提供已有的阶段与捕获状态。阶段推进仍由制导控制器负责，HUD 用生效阶段和自己的类型、会话条件决定显示。诊断继续分别记录搜索阶段和本刻选择的制导源，以便看出“已开始搜索、仍由主段控制”的情况。[弹体查询](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_BaseBullet.java#L1246) · [导弹查询](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_MissileEntity.java#L778) · [客户端实际调用](../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientSaclosState.java#L234) · [诊断记录](../../../src/main/java/org/ywzj/rvp/debug/RVP_ProjectileLifecycleDebug.java#L437)

用 L1 覆盖主段、末段等待捕获、捕获后以及配置为立即接管的情况。用第 0 批联机样本核对 HUD 切换点。若两端输入已经不同，记录服务端状态变化和客户端收到变化的时点，核对同步链路。若实测确认 HUD 在等待期间提前退出，将复现条件和观测值登记到现有偏差清单，确认显示规则后单独验收这项可见行为。[待核对的实现偏差](../../README.md#待核对的实现偏差)

#### 按操作区分弹体状态的写入

| 操作 | 实施与验收 |
| --- | --- |
| 接收发射初值 | 在发射许可完成后，将当前由 `applyLockTarget()` 分散写入弹体的目标、指定身份、坐标和发射快照按原条件初始化。上游负责提供本次获准发射的数据，弹体负责写自身字段。分别比对有目标、可无目标和制导炸弹的初始状态。[发射初始化](../../../src/main/java/org/ywzj/rvp/weapon/core/RVP_ProjectileSpawner.java#L288) |
| 失去本次捕获 | 复用 `clearAutonomousSeekerCatch()`。AIR 中原本同时清当前目标和捕获标志的分支由一个实体方法完成，只清标志的分支继续使用原方法。分别断言当前目标、指定身份、记忆点和捕获标志的结果。丢失计时继续取本刻制导后的状态。[捕获标志](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_BaseBullet.java#L1963) · [AIR 写入方](../../../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_RuntimeAirGuidanceSource.java#L27) · [AIR 计时规则](../../../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_AirSeekerPolicy.java) |
| 反制要求清目标及记忆 | 将 DIRCM 调用方现有的组合清理交由弹体按原语义完成，逐项核对当前目标、记忆点和导弹指定身份。光学及人在回路状态按原分支处理。与上一行分别做读档回归，防止恢复时意外清掉或重建目标。[反制侧清理](../../../src/main/java/org/ywzj/rvp/dircm/RVP_DircmRuntimeManager.java#L705) · [实体状态交接测试](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java) |
| 消费 GPS 上行坐标 | 实体更新与虚拟弹体消费待更新坐标时，都要写制导目标点和子弹药 GPS 点。只合并这对写入，虚拟层继续负责待消费标志、持久化和消费时机。对照实体立即写入、虚拟待消费时存档、恢复后消费一次三种结果。[实体写入](../../../src/main/java/org/ywzj/rvp/weapon/gps/RVP_GPSRadarUplinkManager.java#L128) · [虚拟排队](../../../src/main/java/org/ywzj/rvp/virtualflight/server/RVP_VirtualMissileState.java#L180) · [虚拟消费](../../../src/main/java/org/ywzj/rvp/virtualflight/server/RVP_EntityTrajectoryIntegrator.java#L37) |

GPS 上行首次调度的时间差溢出已登记为独立缺陷。上表通过直接提供坐标验证写入与读档。首次调度的修复和边界验证单独跟进，两项结果分别记录。[上行调度偏差](../../README.md#待核对的实现偏差)

#### 单独清理 Gunner 的重复分类

`isSelfGuidedMissile()` 在 `isHomingProjectile()` 后再列出的 SARH、ARH、IR 和 AIR 均已被前者覆盖。保留武器解包与空值处理，只删除等价的类型判断。用这四种类型和一个普通无制导配置比对清理前后的布尔结果。玩家侧和服务端的发射许可继续使用 `launchPhaseRequiresSeekerLock()`，用第 0 批的 GPS 主段组合验证发射许可。这项中优先级清理可以独立验收和回退。[Gunner 分类](../../../src/main/java/org/ywzj/rvp/entity/gunner/behavior/action/RVP_GunnerWeaponActions.java#L624) · [武器能力判断](../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_WeaponData.java#L566) · [发射阶段判断](../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_WeaponData.java#L626)

#### 分离玩家告警发送

从 `RVP_MissileEntity.tickGuidance()` 分离发送逻辑，实体在原调用位置提供目标和追踪状态，服务端通知代码负责接收者、消息类型与发送频率。`S2CMissileTrackAlert` 也由激光告警和 SBW 联动使用。沿用现有包格式、类型码和通道，分别核对导弹与激光提示的接收者、首次出现时点和重复频率，启用 SBW 的环境再核对联动提示。[实体每刻入口](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_MissileEntity.java#L204) · [共享消息编码](../../../src/main/java/org/ywzj/rvp/network/S2CMissileTrackAlert.java#L39) · [激光告警](../../../src/main/java/org/ywzj/rvp/server/warn/RVP_LaserWarnService.java#L197) · [SBW 调用](../../../src/main/java/org/ywzj/rvp/sbw/RVP_SbwThreatManager.java#L120)

下图是常规服务端 AIR 路径必须保留的调用顺序。光学分支、人在回路（HITL）链路中断和客户端各有自己的提前返回点，按现有入口分别验证。

```mermaid
flowchart LR
    A[更新阶段和导引头状态] --> B[按原时点向玩家发告警]
    B --> C[父类执行本刻制导]
    C --> D[用本刻结果更新 AIR 丢失计时]
    D --> E[按需同步会话状态]
```

**在目标状态变化的那一刻验收。** 由 L2 推进实体正常 tick，逐项比对阶段、目标身份、捕获标志和计时。重复调用阶段更新仍只产生一次转换。另行覆盖客户端及链路中断的提前返回，读取第 0 批的实体与虚拟存档，恢复后下一刻对齐基线。[阶段更新回归](../../../src/test/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeControllerTest.java) · [虚拟状态恢复测试](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_VirtualMissileRuntimeTransferTest.java)

### 第 4 批　缩小公共意图执行方法的职责

保留 `RVP_GuidanceRuntimeMath.applyIntent(context, intent)` 作为调用入口。按现有分支先后提取目标读取与记忆更新，再将重复的实体运动写回交给现有运动方法或局部私有方法。提取出的纯判断只接收需要的意图和阶段配置字段，避免把整枚弹体传入计算方法。计算继续使用已有的数学组件，直接操控、提前返回和带额外状态标记的分支各自保留写入时机。诊断继续记录实际执行的分支与结果。[意图执行入口](../../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeMath.java#L31) · [实体运动方法](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_ProjectileMotion.java)

工作台 `observe()` 和测试仿真 `observeTarget()` 各自将场景观测转换为实体或坐标意图。本批拆分执行方法时，用同一组输入回归两个入口即可。若后续调整意图分类，两处同步核对，并与第 0 批独立留存的预期结果比较。[工作台适配](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_WorkshopTrajectory.java#L65) · [测试仿真适配](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_ProjectileEntitySimulation.java#L163)

**以逐刻结果验收。** 对同一批输入，比对返回结果、目标记忆、位置、速度、姿态和诊断分支。覆盖成功、拒绝执行、直接操控三类结果，按既有断言精度复跑实体与虚实逐刻对照。现有对照用例也覆盖制导炸弹，用它检查共用弹体基类的影响。[运行时计算测试](../../../src/test/java/org/ywzj/rvp/guidance/RVP_GuidanceRuntimeMathTest.java) · [实体飞行对照](../../../src/test/java/org/ywzj/rvp/entity/projectile/RVP_EntityFlightParityTest.java)

## 执行、验收与回退

每批先运行对应 L1，下例为第 1 批。完成服务端时序改动后运行 L2，整合时运行完整 L1。命令在项目根目录的 PowerShell 中执行，使用项目的 Java 17 工具链。

```powershell
.\gradlew.bat test --tests '*RVP_RuntimeGuidanceRegistryTest' --tests '*RVP_TerminalSeekerHandoffTest'
.\gradlew.bat runGameTestServer --console=plain
.\gradlew.bat test
```

- **L1** 核对 `build/reports/tests/test/index.html`。对应测试实际执行、失败数为零，记录用例数和跳过项。
- **L2** 核对本次 `run/gametest/logs/latest.log`。确认新制导场景被执行、`GAME TESTS COMPLETE` 的数量大于零，且出现 `All … required tests passed`。客户端画面和联机告警单独记录实机结果。[测试分层与通过条件](../../规范/测试分层.md)
- **回退** 以每批为单位保留独立改动和结果。若验收出现偏差，记录第一个不同的 tick、输入和字段，保留能重现差异的测试，撤回引入差异的那一批生产改动，使用相同输入复验。
- **完成条件** 为两条 ARM 路径均经过注册表、五处飞行期读取共用缺省处理，两端在相同状态下对生效阶段的判断一致。按第 3 批逐项验收外部状态写入、Gunner 分类及告警兼容，再按第 4 批核对公共执行方法、工作台与测试仿真的逐刻结果。L1、L2、读档与联机显示分别记录实际执行结果，待验项继续标明状态。

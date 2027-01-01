# RVP 开发文档

本入口面向 RVP 模组与载具包开发者，按任务定位项目规则、配置说明、代码和验证入口。当前专题统一见[现状文档总索引](现状/README.md)，玩家安装与操作见 [Wiki 首页](index.md)，开发边界先读 [agents.md](../agents.md)。

## 按任务阅读

| 本次任务 | 阅读入口 | 使用范围 |
| --- | --- | --- |
| 修改文档、归档或切换引用 | [文档治理](规范/文档治理.md) | 文档职责、状态区分、迁移与检查方式 |
| 添加或运行自动测试 | [RVP 测试分层规范](规范/测试分层.md) | L1 JUnit、L2 Forge GameTest 的适用范围、运行命令与通过条件 |
| 履带链板与地面车辙渲染 | [RVP 履带与地面车辙渲染优化实施计划](plan/2027-01-01/RVP履带与地面车辙渲染优化实施计划.md) | P1～P4.1 已在冻结环境复测。P4.1 减少矩阵分配，未确认帧率收益。P4.2 暂缓，当前主仓整包待验证 |
| 多车运动帧率与低帧 | [RVP 多车运动帧率与低帧优化计划](plan/2027-01-01/RVP多车运动帧率与低帧优化计划.md) | 粒子采用 P6.1。P6.2 低帧未通过，仅保留实验记录。主仓整包待验证 |
| 舰艇与混编 AR 提交 | [RVP 舰艇与混编 AR 网格提交优化计划](plan/2027-01-01/RVP舰艇与混编AR网格提交优化计划.md) | 舰艇默认 2,048，普通世界车体默认 1,024，通用及共享门槛维持 2,048。P7.3 已评估，暂缓实施 |
| 密集齐射与视觉殉爆 | [粒子优化与帧时间实测](plan/2026-12-28/齐射粒子优化与帧时间实测.md) | 客户端自适应采样、压测数据和原始密度对照开关 |
| 六包启动与内存 | [4 GiB 堆与启动优化方案](plan/2026-12-28/载具包4G堆与启动优化方案.md) | RVP 客户端试行，含六包 4 GiB 对照、预加载、闲置模型回收、超视距与放置首帧实测 |
| 母子载具远程火控与占点 | [无人机指示母车射击计划](plan/2026-12-26/无人机指示母车射击计划.md) | 已接入母车装填、BFMC 占点和 K 键炮兵地图，真人联机待验证 |
| 分体防空雷达车遥控发射 | [分阶段实施计划](plan/2026-12-26/分体防空雷达车遥控母车发射计划.md) | 已接入 K 键战术地图与普通按键，沿用母车切弹权限，定向自动测试通过，真人联机待验 |
| K 键地图导弹连线 | [分阶段修复计划](plan/2026-12-27/K键地图导弹目标连线修复计划.md) | 单弹目标、战术快照授权和图标对齐 |
| 飞行器个人地点标记 | [分阶段实施计划](plan/2026-12-27/飞行器个人地点标记计划.md) | 已实施，Ctrl+F 或 K 键地图右键标记与取消，个人点跟随焦点，吊舱隐藏个人框。多人及换局待实测 |
| 接入或维护载具包资产 | [资产仓库与 Windows Junction 指南](https://github.com/fishking0721/rvp-asset/blob/main/docs/windows-junction.md) | 私有资产仓库权限、LFS、旧目录归档、目录联接与双仓库提交 |
| 新增或修改配置字段 | [数据字段说明规范](规范/数据字段说明规范.md)、[参数字段说明](RVP武器数据模型/RVP包新增参数字段说明.md) | 核对实际键名、单位、有效默认值、生效条件和调用方 |
| 新增武器、改弹道或制导 | [火炮导弹火箭数据模型](<RVP武器数据模型/RVP 火炮导弹火箭武器数据模型文档.md>)、[武器类型注册](../src/main/java/org/ywzj/rvp/all/RVP_WeaponTypes.java) | 当前注册 8 个公开类型；旧类型和旧键不作为新配置入口 |
| 配置鱼雷、激光或目标指示吊舱 | [鱼雷](<RVP武器数据模型/RVP 鱼雷武器数据模型文档.md>)、[激光](<RVP武器数据模型/RVP 激光武器数据模型文档.md>)、[吊舱](<RVP武器数据模型/RVP 目标指示吊舱数据模型文档.md>) | 专用字段完整表按专题维护，使用实际 JSON 键；通用武器字段查参数手册 |
| 配置炮火支援 | [炮火支援现行指南](配置/炮火支援.md) | schema v3、字段、运行链、示例、调参和验证入口 |
| 修改载具、挂架、骨骼模块或显示 | [参数字段说明](RVP武器数据模型/RVP包新增参数字段说明.md) | 原有各节仍为字段查询入口；具体条款需与生产读取方一起核对 |
| 修改履带或悬挂配置 | [强制前置文档及 §6 自检](现状/载具与部件/履带悬挂左右映射及自检.md) | 必须完整阅读并执行自检；编号不能替代逐车几何配对 |
| 配置与验证驾驶网络 | [登录通路和自车身份](现状/开发与验证/调试与验证.md#登录通路和自车身份)、[连续驾驶输入与单次动作](现状/开发与验证/调试与验证.md#连续驾驶输入与单次动作)、[自车运动接管与回退](现状/开发与验证/调试与验证.md#自车运动接管与回退)、[驾驶通道试验](现状/开发与验证/调试与验证.md#驾驶通道试验) | 默认沿用本体输入。阶段 3C 支持自车驾驶输入与运动下行分方向选择 UDP |
| 载具双向 UDP 与多车观察 | [登录与驾驶授权](现状/开发与验证/调试与验证.md#登录通路和自车身份)、[只读观察](现状/开发与验证/调试与验证.md#乘员与近距车辆观察) | 查询自车接管、可靠回退、观察数量和实际跟踪范围。远距视觉代理保留可靠同步 |
| 开发载具网络优化 | [载具网络优化实机验证与开发建议](实施记录/2026-12-19/RVP载具网络优化实机验证与开发建议.md)、[悬挂增量同步](现状/载具与部件/履带悬挂左右映射及自检.md#7-悬挂行程增量同步)、[瞄准角同步](现状/配置/配置字段与现行Schema.md#武器站瞄准角同步) | 查共享出口、5 Hz 保障、TCP 尖峰、部件同步成本、阶段 1B 和 1D 配置与验证 |
| 修改 Gunner、飞控、渲染或声音 | [专题入口与核对范围](#专题入口与核对范围) | 按当前代码、权威包和明确验证边界阅读 |
| 仿真、回放或添加测试场景 | [Three.js 工作台](../tools/three-test-workbench/README.md)、[弹体插件](../tools/three-test-workbench/plugins/projectile/README.md)、[用例生成器](../tools/three-test-workbench/plugins/projectile-scenario/README.md) | 仿真与回放的环境边界按工具说明，不代替实机锁定、伤害或画面验收 |

## 配置与验证依据

- 载具包唯一权威来源为私有仓库 [rvp-asset](https://github.com/fishking0721/rvp-asset) 的 `pack/`。主项目根 `limitless_vehicle/` 是指向该目录的 Windows Junction，构建与工具仍按原路径读取同一份文件，整个入口不由主项目 Git 跟踪。武器位于 `rvp/data/rvp/weapons/`，Gunner 位于 `rvp/data/rvp/gunner/`，炮火支援位于 `rvp/data/rvp/fire_support_profiles/`；资产改动在实际资产仓库根提交。
- 下文“根权威包”均指上述联接目标。旧配置快照和自动验收仅适用于原资产基线，不能因目录接入而认定在新基线上重新通过。旧目录归档、`run/**` 沙盒及游戏安装副本都不能代替权威资产提供开发依据。
- 当前配置按对应数据类、手动解析器和权威包核对；文档与已确认规则不一致时按规则修正文档，实现与规则不一致时登记下表核验。
- [炮火支援 Schema](schemas/fire_support/fire_support_profile.schema.json)与[作者示例](examples/fire_support_profiles/default.json)已有测试读取；保留这些输入路径。样例不是权威包当前配置清单。
- 联机时客户端与服务端须使用同版 RVP 模组。当前源码的 [RVP_Network](../src/main/java/org/ywzj/rvp/network/RVP_Network.java) 通道协议为 `70`，两端均按协议号严格相等校验。配套 BFMC 的房间协议为 `20`。
- 历史记录中的版本号、协议号、数量、默认值和验证结果只适用于原条件。使用前核对当前代码与配置，不能据文件标题判定功能状态。

构建入口在项目根执行，Java 17 要求见 [build.gradle](../build.gradle) 的工具链配置。以下为 Windows 本机环境示例，JDK 安装路径和短临时目录按实际环境调整：

```powershell
$env:JAVA_HOME='C:\Users\FishKing0721\.jdks\ms-17.0.16'
$env:JAVA_TOOL_OPTIONS='-Djdk.net.unixdomain.tmpdir=D:\WgameProject'
./gradlew build
```

纯文档修订检查内容、路径、链接和 `git diff --check`；涉及程序读取的示例或 Schema 时，另核对受影响的读取方。测试源码存在、旧记录通过与本轮执行通过分别说明。

## 专题入口与核对范围

以下范围于 2026-12-01 按源码、根权威包与现有测试入口核对。现状文档分别注明已实现、当前包已配置、本轮自动验证和待实机验证，不能把代码入口存在视为所有场景验收通过。

| 主题 | 当前可确认范围与代码依据 | 现状说明与操作入口 |
| --- | --- | --- |
| BFMC 敌我识别 | 统一敌我 API、载具控制方、标记与战术快照权限、友伤归属及验证范围 | [RVP 与 BFMC 敌我识别协作](现状/载具与部件/RVP与BFMC敌我识别协作.md) |
| BFMC 航空区域 | 弹体路径回调、越界自毁、吊舱支援豁免与联调 | [航空区域接入](现状/载具与部件/RVP航空区域接入.md) |
| 载具装备与弹药补给 | APS 据点许可、干扰物整仓恢复、车内库存、生成与特殊补给、设备冷却 | [载具装备与弹药补给现状](现状/载具与部件/载具装备与弹药补给.md)、[APS 据点补给验收](plan/2026-12-12/RVP与BFMC的APS据点补给.md) |
| 弹体、制导与虚实交接 | 当前虚拟轨迹执行入口为 [RVP_EntityTrajectoryIntegrator](../src/main/java/org/ywzj/rvp/virtualflight/server/RVP_EntityTrajectoryIntegrator.java)；逐刻对照入口见 [RVP_EntityFlightParityTest](../src/test/java/org/ywzj/rvp/entity/projectile/RVP_EntityFlightParityTest.java) | [弹体运动学](现状/弹体与制导/弹体运动学开发与测试.md)、[数据链](现状/弹体与制导/导弹数据链.md)、[虚拟中段](现状/弹体与制导/导弹虚拟中段弹道.md)、[PPN 与高抛](现状/弹体与制导/实体寻的PPN与高抛衔接.md) |
| 导弹制导职责与验收 | 第 0～4 批实现及自动验收已完成，代码提交 `9d6f2099`；联机 HUD、玩家声画和启用 SBW 的验证仍待实测 | [制导运行时](现状/弹体与制导/导弹制导运行时.md)、[实机待验清单](plan/2026-12-02/导弹制导实机待验清单.md) |
| Gunner 配置 | [加载器](../src/main/java/org/ywzj/rvp/entity/gunner/ai/profile/GunnerProfileManager.java)读取 `gunner/`；[编译器](../src/main/java/org/ywzj/rvp/entity/gunner/ai/profile/RVP_GunnerProfileCompiler.java)只接受 schema v2；根包当前 11 个 Profile、18 种注册行为 | [分类索引](现状/Gunner与无人载具/README.md)、[配置指南](现状/Gunner与无人载具/Gunner_JSON配置指南.md) |
| 公共固定翼飞控 | 公共实现和接入存在；[Gunner 开关](../src/main/java/org/ywzj/rvp/entity/gunner/flight/RVP_GunnerFlightOptions.java)与 [UAV 开关](../src/main/java/org/ywzj/rvp/uav/RVP_UavFlightOptions.java)默认关闭新分支 | [公共飞控与执行器](现状/Gunner与无人载具/公共固定翼飞控与执行器.md) |
| 飞机观瞄吊舱 | 符合条件的固定翼普通站默认接入 RVP 会话与双端机构单次推进；本体保留座位、骨骼和目标角同步。双轴 ±180° 的逐角完整网格与多圈专项自动回归通过，双座、子武器联动及远端显示待实机联机验收 | [飞机观瞄吊舱与视角控制](现状/Gunner与无人载具/飞机观瞄吊舱与视角控制.md)、[2026-12-10 双轴全范围验证](实施记录/2026-12-10/普通吊舱双轴全范围验证.md) |
| 损伤与骨骼模块 | 模块定义及运行态见 [BoneModuleType](../src/main/java/org/ywzj/rvp/vehicle/BoneModuleType.java)和 [RVP_BoneModuleStateTable](../src/main/java/org/ywzj/rvp/vehicle/RVP_BoneModuleStateTable.java)；累计、分档与维修分别处理 | [伤害倍率与爆炸](现状/弹体与制导/伤害倍率与爆炸.md)、[雷达引擎与模块](现状/载具与部件/雷达引擎与骨骼模块.md)、[快速维修](现状/载具与部件/快速维修.md) |
| 远距载具渲染 | 当前可见性规则见 [RVP_RemoteVehicleVisibilityPolicy](../src/main/java/org/ywzj/rvp/server/remotevisibility/RVP_RemoteVehicleVisibilityPolicy.java)及[回归测试](../src/test/java/org/ywzj/rvp/server/remotevisibility/RVP_RemoteVehicleVisibilityPolicyTest.java)；A～E 及尾迹后续全部验收于 2026-12-02 经用户确认通过 | [远距渲染与调参](现状/渲染与声音/载具超远距离渲染与调参.md)、[已验收计划归档](归档/plan/2026-12-02/超视距载具与普通弹体渲染最小修复计划.md) |
| 特效调参 | F8、`/rvptune` 与调参页面有生产入口，见 [RVP_TuningClient](../src/main/java/org/ywzj/rvp/client/tuning/RVP_TuningClient.java)；程序大爆炸预览不能据此认定已接真实车辆爆炸 | [游戏内调参工具](现状/渲染与声音/游戏内调参工具.md) |
| 武器发射声 | 当前 display 参数读取 `sounds.fire`、`sounds.fire_far` 和 `fire_sound`，见 [RVP_DisplayFireSound](../src/main/java/org/ywzj/rvp/config/RVP_DisplayFireSound.java)；[默认声策略](../src/main/java/org/ywzj/rvp/client/RVP_WeaponFireSoundPolicy.java)关闭按类型自动接管 | [声音距离与播放列表](现状/渲染与声音/声音距离与播放列表.md)、[HBM 资产清单](现状/渲染与声音/HBM资产来源与清单.md) |

## 待核对的实现偏差

此处保留已确认规则，登记观察依据和后续核验方式；待确认项不作为新的配置规则。

| 项目 | 应遵守的规则 | 观察依据与待核验项 |
| --- | --- | --- |
| AIM-260 工坊数值 | 工坊显示与实际弹体参数及统计口径一致 | 2026-12-26 全量 L1 中[工坊测试](../src/test/java/org/ywzj/rvp/client/screen/RVP_WorkshopDamageAuditTest.java#L284)的事实栏组合断言失败，待对照当前资产、显示值及预期值。 |
| APS 存档 GameTest | 跨重载应保留补给进度和开关状态 | 2026-12-16 [补给测试](../src/gameTest/java/org/ywzj/rvp/gametest/RVP_ApsSupplyGameTests.java)按四项比较，[运行时](../src/main/java/org/ywzj/rvp/vehicle/RVP_ApsRuntimeManager.java)另写入第五项开关值，导致断言失败。待核对测试预期及开关状态的跨重载覆盖。 |
| APS 共享参数选择 | [运行时](../src/main/java/org/ywzj/rvp/vehicle/RVP_ApsRuntimeManager.java)注释约定按骨块声明顺序取首个可用模块 | [设备解析](../src/main/java/org/ywzj/rvp/weapon/damage/RVP_VehicleHitboxFactorManager.java)的 `resolveApsDevices` 返回 `HashMap`，不能保证声明顺序。当前各车内部的容量、补弹和冷却值一致，待用异值配置核对选择顺序和模块失效后的切换 |
| 反制设备存档与恢复 | [APS](../src/main/java/org/ywzj/rvp/vehicle/RVP_ApsStateSavedData.java)、[干扰物](../src/main/java/org/ywzj/rvp/countermeasure/server/RVP_CountermeasureStateSavedData.java)、[主动 ECM](../src/main/java/org/ywzj/rvp/ecm/RVP_EcmActiveStateSavedData.java)和 [DIRCM](../src/main/java/org/ywzj/rvp/vehicle/RVP_DircmStateSavedData.java)类说明约定主世界存档，DIRCM 加入回调注释约定保留充能 | 四处均使用传入维度的 `level.getDataStorage()`。[DIRCM 运行时](../src/main/java/org/ywzj/rvp/dircm/RVP_DircmRuntimeManager.java)离开时写入充能，加入时未见将读出的剩余值赋回通道。待核对同维重进、跨维迁移及 BFMC 对局维度回收后的实际状态 |
| 多弹种槽的直接补给 | [Gunner 司机](现状/Gunner与无人载具/Gunner_JSON配置指南.md)和[部署子车](../src/main/java/org/ywzj/rvp/uav/RVP_DeployableSupplyService.java)应维持有效武器弹药 | [司机补给](../src/main/java/org/ywzj/rvp/entity/gunner/behavior/action/RVP_GunnerSupplyActions.java)和子车补给均向索引对象写入。本体 `VehicleMultiWeapons` 从选中子项读取，未见写入同步转发。待在无库存条件下核对单层、嵌套槽的实际子项余量与装填时间，见[补给现状](现状/载具与部件/载具装备与弹药补给.md) |
| 生成补给的适用范围 | [公共配置](../src/main/java/org/ywzj/rvp/config/RVP_CommonConfig.java)说明面向生成物品放置的载具 | [生成处理器](../src/main/java/org/ywzj/rvp/event/RVP_VehicleSpawnHandler.java)仅排除客户端、非载具和读盘加载，未校验生成来源。待确认开启时是否应覆盖 BFMC 部署和其他非物品生成的载具 |
| SBW 红外告警周期 | 联动管理器的类说明和 `SCAN_INTERVAL` 约定每 4 刻扫描 | [SBW 联动入口](../src/main/java/org/ywzj/rvp/sbw/RVP_SbwThreatManager.java)在每个服务端 END 进入扫描，当前入口没有读取该间隔。待在启用 SBW 时记录同一目标的连续收包刻，再确认扫描周期 |
| 步行玩家的激光提示 | [激光服务](../src/main/java/org/ywzj/rvp/server/warn/RVP_LaserWarnService.java)向被照射的步行玩家直接发包，注释约定本人可见 | [客户端接收门](../src/main/java/org/ywzj/rvp/client/state/RVP_ClientMissileTrackAlert.java)先要求本地载具存在，再判断目标是否为本人。待对照步行端收包和画面，确认显示范围 |
| 顶层初速回退与加载期搬运 | 新配置的初速写在 `projectile_data.velocity`；禁止旧键别名与加载期迁移 | [RVP_WeaponTypes](../src/main/java/org/ywzj/rvp/all/RVP_WeaponTypes.java)仍会将顶层 `velocity` 补入 `projectile_data`；[RVP_WeaponData](../src/main/java/org/ywzj/rvp/weapon/data/RVP_WeaponData.java)的 `getProjectileVelocity`、`resolveMuzzleSpeed` 自身也支持顶层初速回退，[RVP_ProjectileData](../src/main/java/org/ywzj/rvp/weapon/data/RVP_ProjectileData.java)字段注释记载了该回退。权威包的 `052d_yu7.json`、`ddg51_mk46.json` 使用顶层初速。待确认基础字段回退与禁止加载期迁移的边界；确认前保留当前实现与这两份配置 |
| RCS 对 Gunner 索敌的作用范围 | [字段手册](RVP武器数据模型/RVP包新增参数字段说明.md)记载 `rvp_radar_rcs_factor` 不影响 Gunner AI | [GunnerTargeting](../src/main/java/org/ywzj/rvp/entity/gunner/ai/GunnerTargeting.java)的目标收集调用 `passesAspectPerception`，实际按 `RVP_AspectRcs.detectionFactor` 缩小索敌半径。待确认 Gunner 索敌是否应受隐身影响，再决定修正实现或规则；确认前保留既有规则与实现 |
| 霰弹分批时序 | 字段手册将 `canister_burst_delay_time` 约定为分批抛撒延时，单位 Tick；`canister_burst_count` 表示批次数 | [RVP_ProjectileWeapon](../src/main/java/org/ywzj/rvp/weapon/core/RVP_ProjectileWeapon.java)的 `canisterAim` 将前者用于 `canister_type=2` 的出生点前移，发射路径将后者与弹丸数相乘后同次生成。待确认应实现分批时序还是修订字段语义；当前仅记录观察 |
| 导引头扫描间隔缺省 | 主制导现行说明约定 `scan_interval_tick: null` 不主动扫描 | [主动导引头](../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_RuntimeActiveSeekerGuidance.java)、ARM、AIR、IR 制导源及[末段交接](../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_RuntimeTerminalSeekerHandoff.java)在缺省时回退为 2 Tick 扫描。待确认各制导类型和主末段的缺省规则；当前保留既有约定与实现 |
| 字段声明与生产接入范围 | 字段已声明、预留与实际生效须分别说明，不能根据配置存在就认定功能生效 | `max_lateral_accel` 当前仅由[模型解析器](../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceModelResolver.java)写入活动配置，未见运动消费。[烟幕](../src/main/java/org/ywzj/rvp/countermeasure/RVP_CountermeasureSmokeData.java)的 `rise_speed`、[HBM 特效](../src/main/java/org/ywzj/rvp/weapon/data/RVP_HbmEffectData.java)的 `suppress_native_explosion_effect` getter 未见生产调用。待确认这些字段是预留还是接入缺失，确认前保留原用途约定，不补写已生效 |
| 吊舱方块标记命中条件 | 吊舱现行说明约定命中方块后记录标记 | [RVP_TargetingPodWeapon](../src/main/java/org/ywzj/rvp/weapon/core/RVP_TargetingPodWeapon.java)的 `performBlockMark` 在射线 MISS 时取射线终点，随后仍调用 `markBlock`。待确认是否允许未命中时标记终点；当前保留命中约定，不据此放宽规则 |
| 空中投送阶段约定 | 历史技术指南约定 `air_strike` 主阶段 `base_multiplier: 1.0` | 当前解析、请求校验与通用调度未见对单阶段和倍率 `1.0` 的专用强制校验。需确认历史约定是否继续作为强制规则，再决定修正实现或说明；配置作者的现行说明见[炮火支援指南](配置/炮火支援.md) |
| GPS 雷达上行首次调度 | 已启用且归属匹配的 GPS 上行应按间隔更新实体和虚拟目标 | [上行管理器](../src/main/java/org/ywzj/rvp/weapon/gps/RVP_GPSRadarUplinkManager.java)两条路径对未记录时间取 `Long.MIN_VALUE` 后直接相减，正常非负 gameTime 首次计算会溢出为负并被间隔门跳过。待修复调度并补边界验证；文档不据存在更新方法就声称上行已可用 |
| 光学 TV／ATV 的虚拟中段准入 | [虚拟中段现状说明](现状/弹体与制导/导弹虚拟中段弹道.md#1-运行链)记载支持全部正式导弹制导类型 | [导弹实体](../src/main/java/org/ywzj/rvp/entity/projectile/RVP_MissileEntity.java#L138)的 `tryEnterVirtualMidcourse()` 会提前跳过光学 TV 和 ATV。待确认光学弹的准入规则，再核对显式开启虚拟中段后的实际行为 |
| 维修高度限制 | `require_max_altitude` 的既有用途为离地高度上限 | [维修触发](../src/main/java/org/ywzj/rvp/maintenance/server/RVP_MaintenanceRuntimeManager.java)实际比较载具 Y 减世界最小建造高度，没有读取地表。待确认并修复高度参照；负值关闭限制不受该分歧影响 |
| 载具本体原版队伍约束 | [敌我识别协作](现状/载具与部件/RVP与BFMC敌我识别协作.md)规定 BFMC 活动世界按本局阵营解释关系 | 本体 `DamageSystem.hurt` 仍检查原版同队禁伤，`AllEvents.onEntityMount` 仍可按原版队伍限制同乘。BFMC 与原版队伍冲突时，最终结果需结合本体配置复测，本体源码未改 |
| L2 既有角度与姿态断言 | [阶段限制用例](../src/gameTest/java/org/ywzj/rvp/gametest/RVP_GuidanceGameTests.java)和[姿态用例](../src/gameTest/java/org/ywzj/rvp/gametest/RVP_SACLOSPIPAttitudeGameTests.java)定义各自的期望 | 2026-12-12 的 `bd926f1f` 独立对照和统一敌我识别版本均有三项一致失败，见[验收记录](实施记录/2026-12-12/统一敌我识别验收.md)。待单独核对相应测试输入和实际状态，不据失败放宽断言 |
| 末段搜索移交测试的目标一致性 | 末段捕获后的实际目标实体及目标点应与测试输入一致 | `terminalSearchHandsOffOnce` 在[早期验证批次](实施记录/2026-12-07/普通吊舱动态基座与有限轴修复验证.md#l2)已因“实体目标或目标点错误”失败，在 [2026-12-10 双轴全范围验证的 74 条批次](实施记录/2026-12-10/普通吊舱双轴全范围验证.md#4-命令与结果)仍为唯一失败。待单独隔离世界输入和实际目标状态后确认原因，不能将全量 L2 记为通过 |
| HITL 转速原始值与类型 | 配置值须能由实际字段类型表达，不能把原始 JSON 当作生效结果 | 根包三种 HITL_CLOS_TV 配置 `hitl_max_turn_deg_per_tick: 2.5`，当前 [HITL 数据模型](../src/main/java/org/ywzj/rvp/weapon/data/RVP_GuidanceDataHITL.java)和活动配置使用整数。待确认应取整数参数还是支持浮点；未改代码或权威配置 |
| PIP／PPN 批量对照构建接线 | 文档复现命令必须有实际构建读取方 | [build.gradle](../build.gradle)未注册旧 `guidanceManeuverComparison`，也未读取 `projectileGuidance`。矩阵、评分器与基线脚本存在，不能声称旧命令可复现当前矩阵，见[现状对照说明](现状/弹体与制导/PIP与PPN连续机动对照.md) |
| PPN 专项回放的输入与接管覆盖 | [PPN 专项回放](../src/test/resources/projectile-ppn-simulation/README.md)读取根目录权威包。ARH/AIR 在自主捕获后才进入 PPN | 两条 AIM-120D 场景引用 `rvp:f16_aim120d`，当前权威包缺对应文件，整目录导出触发 `NoSuchFileException`。[回放目标脚本](../src/test/java/org/ywzj/rvp/entity/projectile/RVP_ProjectileEntitySimulation.java#L162)提供实体意图，原样运行的 ARH/AIR 场景缺少捕获事件，预测段仍走 PIP。待确认替代武器 ID 和捕获输入的复现方式 |
| 发射声采样文件 | 声音事件与实际采样须同时存在 | 当前权威包 `rvp:missile_start_med` 登记的三条采样文件缺失，见[声音资源核查](现状/渲染与声音/声音距离与播放列表.md)。待确认补文件或调整登记，不以事件存在替代可播放结论 |
| 干扰物轮间隔 | `launch_interval_tick` 约定相邻发射轮的 Tick 间隔 | [状态机](../src/main/java/org/ywzj/rvp/countermeasure/RVP_CountermeasureStateMachine.java)每 Tick 先递减并返回，回零后的下一 Tick 才发射，因此配置 4 时相邻轮实际间隔 5 Tick。待确认并修复计时边界；保留字段间隔约定 |
| 弹体场景自动验收入口 | 构建执行、测试入口存在与场景断言实际执行必须分别说明 | [RVP_ProjectileInertiaSimulationTest](../src/test/java/org/ywzj/rvp/projectile/simulation/RVP_ProjectileInertiaSimulationTest.java)的动态测试工厂整段被注释，原 14 个场景与 4 个捕获补充用例不被当前默认 test/build 发现，私有断言仍保留。待确认是否恢复入口；回放导出不代替这些断言 |

## 目录与后续维护

文档分类与维护步骤见[文档治理](规范/文档治理.md)。当前专题按[现状总索引](现状/README.md)分类维护；新计划按 `docs/plan/<创建日期>/` 放置，正式批次记录按 `docs/实施记录/<创建日期>/` 放置。新增条款或字段时更新对应现行说明和本索引。

字段手册保留武器、载具、部件、UI 和 Forge 配置查询。配置版本入口见[配置字段与现行 Schema](现状/配置/配置字段与现行Schema.md)，运行排障见[调试与验证](现状/开发与验证/调试与验证.md)，炮火支援的字段全表继续在[现行指南](配置/炮火支援.md)维护。

## 归档入口

- 2026-12-02，用户确认开启 DH 后击毁载具的残件重影修复通过实机验收。[DH 载具残件重影修复归档](归档/plan/2026-12-02/DH载具残件重影修复方案.md)
- [超视距载具与普通弹体渲染修复验收归档](归档/plan/2026-12-02/超视距载具与普通弹体渲染最小修复计划.md)：A～E 及尾迹后续全部验收于 2026-12-02 经用户确认通过；六份实施记录及 ZIP／SHA-256 原件见 [run 本地归档索引](../run/archives/2026-12-02/remote-visibility/README.md)，仅本地保存，不纳入 Git 索引或提交。
- [归档目录](归档)：保存未迁入现状的历史方案、计划与原始证据。日常配置和操作从现状页进入；历史材料按原条件追溯，原有未修复链接不能作为当前入口。
- [导弹制导重构实施计划](归档/plan/2026-12-01/RVP导弹制导重构实施计划.md)：保留第 0～4 批逐项输入、实施与自动验收记录；[证据保存说明](归档/plan/2026-12-01/RVP导弹制导重构验收证据.md)列出长期副本、摘要及历史报告边界。剩余实机项目由上面的独立清单承接。

历史计划是否已完成、历史指南是否仍然有效，均按生产调用、权威配置和相应验证证据判断。仍有待验范围的文件继续提供明确交接入口，归档位置本身不代表完成或失效。

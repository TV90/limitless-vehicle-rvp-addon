# RVP 开发文档

本入口面向 RVP 模组与载具包开发者，按任务定位项目规则、配置说明、代码和验证入口。玩家安装与操作见 [Wiki 首页](index.md)，开发边界先读 [agents.md](../agents.md)。

## 按任务阅读

| 本次任务 | 阅读入口 | 使用范围 |
| --- | --- | --- |
| 修改文档、归档或切换引用 | [文档治理](规范/文档治理.md) | 文档职责、状态区分、迁移与检查方式 |
| 新增或修改配置字段 | [数据字段说明规范](规范/数据字段说明规范.md)、[参数字段说明](RVP武器数据模型/RVP包新增参数字段说明.md) | 核对实际键名、单位、有效默认值、生效条件和调用方 |
| 新增武器、改弹道或制导 | [火炮导弹火箭数据模型](<RVP武器数据模型/RVP 火炮导弹火箭武器数据模型文档.md>)、[武器类型注册](../src/main/java/org/ywzj/rvp/all/RVP_WeaponTypes.java) | 当前注册 8 个公开类型；旧类型和旧键不作为新配置入口 |
| 配置鱼雷、激光或目标指示吊舱 | [鱼雷](<RVP武器数据模型/RVP 鱼雷武器数据模型文档.md>)、[激光](<RVP武器数据模型/RVP 激光武器数据模型文档.md>)、[吊舱](<RVP武器数据模型/RVP 目标指示吊舱数据模型文档.md>) | 专用字段完整表按专题维护，使用实际 JSON 键；通用武器字段查参数手册 |
| 配置炮火支援 | [炮火支援现行指南](配置/炮火支援.md) | schema v3、字段、运行链、示例、调参和验证入口 |
| 修改载具、挂架、骨骼模块或显示 | [参数字段说明](RVP武器数据模型/RVP包新增参数字段说明.md) | 原有各节仍为字段查询入口；具体条款需与生产读取方一起核对 |
| 修改履带或悬挂配置 | [强制前置文档及 §6 自检](归档/教训_履带悬挂左右映射_20261020.md) | 此文因 `agents.md` 明确引用继续作为作业前置；目录位置不改变其强制要求 |
| 修改 Gunner、飞控、渲染或声音 | [专题入口与核对范围](#专题入口与核对范围) | 先读当前可确认边界，再按需回查历史材料 |
| 仿真、回放或添加测试场景 | [Three.js 工作台](../tools/three-test-workbench/README.md)、[弹体插件](../tools/three-test-workbench/plugins/projectile/README.md)、[用例生成器](../tools/three-test-workbench/plugins/projectile-scenario/README.md) | 仿真与回放的环境边界按工具说明，不代替实机锁定、伤害或画面验收 |

## 配置与验证依据

- 载具包唯一权威副本为项目根 `limitless_vehicle/`，武器位于 `rvp/data/rvp/weapons/`，Gunner 位于 `rvp/data/rvp/gunner/`，炮火支援位于 `rvp/data/rvp/fire_support_profiles/`。`run/**` 只作冒烟沙盒，不能提供部署现状或配置是否过期的判断依据。
- 当前配置按对应数据类、手动解析器和权威包核对；文档与已确认规则不一致时按规则修正文档，实现与规则不一致时登记下表核验。
- [炮火支援 Schema](schemas/fire_support/fire_support_profile.schema.json)与[作者示例](examples/fire_support_profiles/default.json)已有测试读取；保留这些输入路径。样例不是权威包当前配置清单。
- 历史记录中的版本号、协议号、数量、默认值和验证结果只适用于原条件。使用前核对当前代码与配置，不能据文件标题判定功能状态。

构建入口在项目根执行，Java 17 要求见 [build.gradle](../build.gradle) 的工具链配置。以下为 Windows 本机环境示例，JDK 安装路径和短临时目录按实际环境调整：

```powershell
$env:JAVA_HOME='C:\Users\FishKing0721\.jdks\ms-17.0.16'
$env:JAVA_TOOL_OPTIONS='-Djdk.net.unixdomain.tmpdir=D:\WgameProject'
./gradlew build
```

纯文档修订检查内容、路径、链接和 `git diff --check`；涉及程序读取的示例或 Schema 时，另核对受影响的读取方。测试源码存在、旧记录通过与本轮执行通过分别说明。

## 专题入口与核对范围

以下范围于 2026-12-01 按源码与现有测试入口核对。除炮火支援现行指南外，表内归档文档保留历史身份，未逐段重新认定为当前规范。

| 主题 | 当前可确认范围与代码依据 | 历史说明或操作入口 |
| --- | --- | --- |
| 弹体、制导与虚实交接 | 当前虚拟轨迹执行入口为 [RVP_EntityTrajectoryIntegrator](../src/main/java/org/ywzj/rvp/virtualflight/server/RVP_EntityTrajectoryIntegrator.java)；逐刻对照入口见 [RVP_EntityFlightParityTest](../src/test/java/org/ywzj/rvp/entity/projectile/RVP_EntityFlightParityTest.java) | [弹体运动学](归档/弹体运动学开发与测试.md)、[数据链梳理](归档/RVP弹体-fish/导弹数据链梳理_20261107.md)、[虚拟中段方案及记录](归档/RVP弹体-fish/RVP导弹虚拟中段弹道具体实施方案.md) |
| Gunner 配置 | [加载器](../src/main/java/org/ywzj/rvp/entity/gunner/ai/profile/GunnerProfileManager.java)读取 `gunner/`；[编译器](../src/main/java/org/ywzj/rvp/entity/gunner/ai/profile/RVP_GunnerProfileCompiler.java)只接受 schema v2；[测试入口](../src/test/java/org/ywzj/rvp/entity/gunner/ai/profile/RVP_GunnerProfileCompilerTest.java) | [Gunner 历史索引](归档/RVP_gunner/README.md)、[配置指南](归档/RVP_gunner/RVP_Gunner_JSON配置现状与详细指南_20260928.md)；其中 Profile 数量和参数快照须重核 |
| 公共固定翼飞控 | 公共实现和接入存在；[Gunner 开关](../src/main/java/org/ywzj/rvp/entity/gunner/flight/RVP_GunnerFlightOptions.java)与 [UAV 开关](../src/main/java/org/ywzj/rvp/uav/RVP_UavFlightOptions.java)默认关闭新分支 | [设计与接入记录](归档/RVP_gunner/RVP通用固定翼飞行控制器与执行器设计计划_20261102.md) |
| 损伤与骨骼模块 | 模块定义及运行态见 [BoneModuleType](../src/main/java/org/ywzj/rvp/vehicle/BoneModuleType.java)和 [RVP_BoneModuleStateTable](../src/main/java/org/ywzj/rvp/vehicle/RVP_BoneModuleStateTable.java)；配置查字段手册相应小节 | [伤害倍率与爆炸](归档/RVP伤害倍率与爆炸.md)；早期模块方案只作历史参考 |
| 远距载具渲染 | 当前可见性规则见 [RVP_RemoteVehicleVisibilityPolicy](../src/main/java/org/ywzj/rvp/server/remotevisibility/RVP_RemoteVehicleVisibilityPolicy.java)及[回归测试](../src/test/java/org/ywzj/rvp/server/remotevisibility/RVP_RemoteVehicleVisibilityPolicyTest.java) | [远距渲染技术说明](归档/RVP载具渲染/RVP_载具实体超远距离渲染技术文档与调参指南_20260818.md)；旧调参表与实机记录按原条件使用 |
| 特效调参 | F8、`/rvptune` 与调参页面有生产入口，见 [RVP_TuningClient](../src/main/java/org/ywzj/rvp/client/tuning/RVP_TuningClient.java)；程序大爆炸预览不能据此认定已接真实车辆爆炸 | [游戏内调参工具](归档/RVP视觉工厂架构/RVP游戏内调参工具.md) |
| 武器发射声 | 当前 display 参数读取 `sounds.fire`、`sounds.fire_far` 和 `fire_sound`，见 [RVP_DisplayFireSound](../src/main/java/org/ywzj/rvp/config/RVP_DisplayFireSound.java)；[默认声策略](../src/main/java/org/ywzj/rvp/client/RVP_WeaponFireSoundPolicy.java)与[测试](../src/test/java/org/ywzj/rvp/client/RVP_WeaponFireSoundPolicyTest.java)关闭按类型自动接管默认发射声 | [声音历史总览](归档/RVP_声音/RVP声音距离切换与播放列表总览.md)；其中自动默认发射声段已过期，不能作为当前配置依据 |

## 待核对的实现偏差

此处保留已确认规则，登记观察依据和后续核验方式；待确认项不作为新的配置规则。

| 项目 | 应遵守的规则 | 观察依据与待核验项 |
| --- | --- | --- |
| 顶层初速回退与加载期搬运 | 新配置的初速写在 `projectile_data.velocity`；禁止旧键别名与加载期迁移 | [RVP_WeaponTypes](../src/main/java/org/ywzj/rvp/all/RVP_WeaponTypes.java)仍会将顶层 `velocity` 补入 `projectile_data`；[RVP_WeaponData](../src/main/java/org/ywzj/rvp/weapon/data/RVP_WeaponData.java)的 `getProjectileVelocity`、`resolveMuzzleSpeed` 自身也支持顶层初速回退，[RVP_ProjectileData](../src/main/java/org/ywzj/rvp/weapon/data/RVP_ProjectileData.java)字段注释记载了该回退。权威包的 `052d_yu7.json`、`ddg51_mk46.json` 使用顶层初速。待确认基础字段回退与禁止加载期迁移的边界；确认前保留当前实现与这两份配置 |
| RCS 对 Gunner 索敌的作用范围 | [字段手册](RVP武器数据模型/RVP包新增参数字段说明.md)记载 `rvp_radar_rcs_factor` 不影响 Gunner AI | [GunnerTargeting](../src/main/java/org/ywzj/rvp/entity/gunner/ai/GunnerTargeting.java)的目标收集调用 `passesAspectPerception`，实际按 `RVP_AspectRcs.detectionFactor` 缩小索敌半径。待确认 Gunner 索敌是否应受隐身影响，再决定修正实现或规则；确认前保留既有规则与实现 |
| 霰弹分批时序 | 字段手册将 `canister_burst_delay_time` 约定为分批抛撒延时，单位 Tick；`canister_burst_count` 表示批次数 | [RVP_ProjectileWeapon](../src/main/java/org/ywzj/rvp/weapon/core/RVP_ProjectileWeapon.java)的 `canisterAim` 将前者用于 `canister_type=2` 的出生点前移，发射路径将后者与弹丸数相乘后同次生成。待确认应实现分批时序还是修订字段语义；当前仅记录观察 |
| 导引头扫描间隔缺省 | 主制导现行说明约定 `scan_interval_tick: null` 不主动扫描 | [主动导引头](../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_RuntimeActiveSeekerGuidance.java)、ARM、AIR、IR 制导源及[末段交接](../src/main/java/org/ywzj/rvp/guidance/runtime/RVP_RuntimeTerminalSeekerHandoff.java)在缺省时回退为 2 Tick 扫描。待确认各制导类型和主末段的缺省规则；当前保留既有约定与实现 |
| 字段声明与生产接入范围 | 字段已声明、预留与实际生效须分别说明，不能根据配置存在就认定功能生效 | `max_lateral_accel` 当前仅由[模型解析器](../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceModelResolver.java)写入活动配置，未见运动消费；[吊舱](../src/main/java/org/ywzj/rvp/weapon/data/RVP_TargetingPodData.java)的 `team_share`、[烟幕](../src/main/java/org/ywzj/rvp/countermeasure/RVP_CountermeasureSmokeData.java)的 `rise_speed`、[HBM 特效](../src/main/java/org/ywzj/rvp/weapon/data/RVP_HbmEffectData.java)的 `suppress_native_explosion_effect` getter 未见生产调用。待确认这些字段是预留还是接入缺失，确认前保留原用途约定，不补写已生效 |
| 吊舱方块标记命中条件 | 吊舱现行说明约定命中方块后记录标记 | [RVP_TargetingPodWeapon](../src/main/java/org/ywzj/rvp/weapon/core/RVP_TargetingPodWeapon.java)的 `performBlockMark` 在射线 MISS 时取射线终点，随后仍调用 `markBlock`。待确认是否允许未命中时标记终点；当前保留命中约定，不据此放宽规则 |
| 空中投送阶段约定 | 历史技术指南约定 `air_strike` 主阶段 `base_multiplier: 1.0` | 当前解析、请求校验与通用调度未见对单阶段和倍率 `1.0` 的专用强制校验。需确认历史约定是否继续作为强制规则，再决定修正实现或说明；配置作者的现行说明见[炮火支援指南](配置/炮火支援.md) |

## 目录与后续维护

文档分类与维护步骤见[文档治理](规范/文档治理.md)。新计划按 `docs/plan/<创建日期>/` 放置；正式批次的实施记录按 `docs/实施记录/<创建日期>/` 放置。新增条款或字段时更新对应现行说明和本索引，不再不断向旧交接追加“当前规则”。

当前字段手册仍保留既有武器、载具、部件、UI 和 Forge 配置章节。炮火支援已有独立现行说明；其余主题按影响范围逐项核对，保留本页标注的历史边界。

## 归档入口

- [归档目录](归档/)：历史材料保持现有路径；原索引中的相对链接可能保留迁移前位置，追溯时以本页入口或归档内实际文件为准。
- [原开发总索引](归档/README.md)：历史功能与方案概览，不能作为当前任务的唯一阅读入口。
- [调试与修复历史记录](归档/调试与修复规范.md)：追溯原事故、降级和验证记录；当前规则以 `agents.md` 与现行规范为准。
- [字段手册历史草案摘录](归档/配置/2026-12-01/新增参数字段说明_历史草案摘录.md)：炮火支援 v1 草案及旧字段转换表，仅供历史追溯。

历史计划是否已完成、历史指南是否仍然有效，均按生产调用、权威配置和相应验证证据判断。仍有待验范围的文件继续提供明确交接入口，归档位置本身不代表完成或失效。

# RVP 与 BFMC 敌我识别协作

适用于 Minecraft 1.20.1 Forge，RVP `0.1.3_0.6.3`（协议 `70`）及 BFMC Core `0.1.2`（房间协议 `20`）。两条通道都要求客户端和服务端协议号一致。RVP 可独立运行，安装 BFMC 时使用配套版本。版本约束见 [mods.toml](../../../src/main/resources/META-INF/mods.toml)。

**服务端选择阵营来源。** 在 BFMC 活动对局世界内，玩家、士兵、车辆和历史事件使用同一局的归属。局外按各功能原有的原版队伍、乘员、放置者及 Gunner 档案判断。BFMC 不向原版队伍写入阵营，不在客户端重新推断服务端的阵营。

## 1. 在代码中使用 API

~~~mermaid
flowchart LR
    G["BFMC GameService / MatchRoom"] --> P["BfmcIffProvider"]
    V["BotBattles / VehicleSupply / CombatScores"] --> P
    P -->|"初始化时注册一次"| A["RVP_IffApi"]
    A -->|"当前世界没有活动对局"| D["RVP 独立规则"]
    A -->|"同一对局的身份"| R["OWN / FRIENDLY / HOSTILE / UNKNOWN"]
    R --> S["服务端业务和共享权限"]
    R --> N["按接收者生成战术快照"]
    N --> C["RVP_ClientIff"]
    C --> H["RVP 各显示和 BFMC 地图"]
~~~

BFMC 通过编译依赖 `rvpClasses` 直接实现 [RVP_IIffProvider](../../../src/main/java/org/ywzj/rvp/iff/api/RVP_IIffProvider.java)，由 `BattlefieldCore` 调用 `RVP_IffApi.registerProvider`。提供器不可重复注册。服务端主线程使用实际的 `ServerLevel` 选择当前活动对局。房间名、维度名、阵营名都不能单独作为对局身份。

| 场景 | 调用入口 | 使用约定 |
| --- | --- | --- |
| 新增 RVP 服务端功能 | [RVP_IffApi.relation(observer, target)](../../../src/main/java/org/ywzj/rvp/iff/api/RVP_IffApi.java) | 观察者与目标须在同一世界。使用 `friendly()` 判断本人或友军，需要确认敌方时显式判断 `HOSTILE` |
| 反辐射导弹目标判定 | `RVP_IffApi.canAntiRadiationTarget(observer, emitterVehicle)` 或 `canAntiRadiationTarget(observer, shooterVehicle, emitterVehicle)` | 与 ARM HUD 预选、发射前校验、飞行制导使用同一 ARM 敌我判定：对局内只有 `HOSTILE` 可锁定/制导，局外排除本人、本车与友方但保留未知/中立。供 BFMC 等接入方查询，不修改 RVP 内部逻辑；客户端显示仍由服务端复核 |
| 既有功能保留独立规则 | `RVP_IffApi.managedRelation(observer, target)` | 仅返回 `null` 时调用原有独立逻辑。对局内的 `UNKNOWN` 不得进入记分板、固定阵营或本地乘员分支 |
| 增加 BFMC 实体类型 | `BfmcIffProvider.View.identityOf` | 返回 [RVP_IffIdentity](../../../src/main/java/org/ywzj/rvp/iff/api/RVP_IffIdentity.java)，包含本局 UUID、阵营、可选原主人及当前标记读写资格。阵营未知时传空字符串 |
| 批量查询 | `RVP_IffApi.findMatch(level)` 和 `identityOf(match, entity)` | 同批复用同一视图，业务层不跨刻保存世界或房间引用。过期来源须通过 [allowsContact](../../../src/main/java/org/ywzj/rvp/iff/api/RVP_IffMatch.java) 拒绝重新发布 |
| 坐标授权 | [RVP_TacticalVisibility](../../../src/main/java/org/ywzj/rvp/iff/RVP_TacticalVisibility.java) | `canSee(viewer, target)` 查询一次事件，`forViewer` 复用当批已获情报。独立实体渲染仍遵循原有范围 |
| 客户端关系 | [RVP_ClientIff.relation(entity)](../../../src/main/java/org/ywzj/rvp/client/state/RVP_ClientIff.java) 或 `relation(entityId)` | 按本地观察者的有效快照查询。公共代码通过 [RVP_ClientActionsAccess](../../../src/main/java/org/ywzj/rvp/client/bridge/RVP_ClientActionsAccess.java) 读取客户端关系 |

### 关系与业务资格

| 关系 | 解释 | 业务边界 |
| --- | --- | --- |
| `OWN` | 本人、确认同方的本人当前车辆或有原主人记录的本人对象 | 不代替席位、远控和个人操作权限 |
| `FRIENDLY` | 已确认的同局同阵营 | 可按原有图层条件显示，不自动获得其它席位信息 |
| `HOSTILE` | 已确认的同局不同阵营 | 仍须具备相应的发现或标记权限才能获得战术坐标 |
| `UNKNOWN` | 无法确认、跨局、身份缺失或查询异常 | 不凭未知获得友方权限，不满足必须确认敌方的自动行为。仅排除友方的提示和被动反应继续保留 |

提供器查询异常时保留受管状态、限制重复日志并拒绝相关授权。活动战场中的非成员不能凭原版队伍获得对局情报。已分配阵营的待部署玩家保留身份，BFMC 部署地图继续用本局规则生成己方图层。

## 2. BFMC 如何解释身份

- 玩家使用同一轮次的房间成员身份。登记士兵使用 `BotBattles` 的实际登记实体。未登记的 Gunner 在车上工作时跟随整车控制方，离车后归属未知，不能通过原版档案改变车辆归属。
- 供应载具从供应阵营取得初始控制方。合法驾驶或远控接管后，使用当前控制方并在离车后保留。普通乘客不能改写控制方。无独立控制记录的关联子车只沿同局、有效、双向的母车关系继承。无主车辆保持未知。
- 车辆的供应名额、原申请人、原小队和冷却仍按原始供应记录处理。改装、登乘和部署仍需核验各自权限。
- 延迟事件使用 BFMC 发出时保存的对局、阵营、操作者和操作序号。派生对象继承有效来源，虚拟实体恢复时保留服务端持久信息。目标使用当前身份，过期对局的历史来源不得从当前主人重新认领。
- BFMC 的 `CombatScores` 负责友伤开关、重新部署保护、有效损失、奖励和惩罚。RVP 模块结算在写入前通过提供器回调检查原始事件，通知接收人单独传递。玩家的显示开关不参与判定。

## 3. 标记、地图与换局

[标记管理器](../../../src/main/java/org/ywzj/rvp/targeting/RVP_MarkedTargetManager.java) 将实体和方块按服务端世界及共享范围隔离。局内开启 `team_share` 按对局 UUID 与阵营分组，关闭时再限定本人 UUID。标记者和接收者都需要已部署、存活且非旁观。局外继续使用同维度原版队伍或个人范围。BFMC 快速标记和吊舱共用局内共享实体标记。连续刷新保留同一个标记实例，供 BFMC 识别本轮发现并结算助攻。

| 事件 | 处理 |
| --- | --- |
| 标记者阵亡 | 已发标记在原阵营保留到原定到期。待部署期间本人无权接收 |
| 标记者换边、离局、断线 | 清除归属于该玩家的局内记录。局内共享实体标记归首次发现者，队友刷新只延长时间，不转移归属 |
| 接收者重新部署 | 重新取得当前有权查看且尚未到期的内容 |
| 被标记车辆换方 | 按当前控制方重新分类，已确认友方不再当作主动标记显示 |
| 对局结束、世界卸载或断线 | 清理对应的服务端记录或客户端缓存。下一个身份不能复用旧快照 |

[战术快照服务](../../../src/main/java/org/ywzj/rvp/network/RVP_TacticalRevealSyncService.java) 常规每 5 刻更新，身份或接收资格变化在服务端刻末重新发布。友方、本人、确认敌方分别携带编号。敌方编号只在已有实体追踪或有效情报范围内发布，友方编号自身不携带位置。开火揭示和主动标记另行判定。

[观察者版本](../../../src/main/java/org/ywzj/rvp/network/RVP_IffScope.java) 由可空的对局 UUID 和递增版本组成。战术关系、方块标记、远距战术条目、HBM 代理、外置航迹、Gunner 车辆姿态和盘旋状态共用这个版本。BFMC 地图更新和终止事件也检查观察者身份。客户端切换身份时先清理旧缓存，同一版本的不同类型包可以合并，过期包不能恢复旧情报。

RVP 座舱 MAP 和 RADAR、HUD、K 键地图、红外、头顶标记、Gunner 车辆提示及 BFMC 地图读取相同的权威关系。↑ 键仅控制已有友军显示过滤。远距战术条目由服务端逐人授权，兼作传感器输入的代理和独立渲染数据仍需另行检查地图可见性。BFMC 保留战斗和部署地图的现有图层。

## 4. 验证入口与边界

- L1 使用 [API 回归](../../../src/test/java/org/ywzj/rvp/iff/RVP_IffApiTest.java)、[协议回归](../../../src/test/java/org/ywzj/rvp/network/RVP_TacticalRevealIffPacketTest.java)和[客户端版本回归](../../../src/test/java/org/ywzj/rvp/client/state/RVP_ClientIffTest.java)。
- L2 使用 [共享范围](../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_TargetingPodMarkersGameTests.java)、[实际战术坐标列表](../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_RemoteAmmoAuthorizationGameTests.java)、[盘旋权限](../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_LoiterIffGameTests.java)和 [Gunner 身份](../../../src/gameTest/java/org/ywzj/rvp/gametest/RVP_GunnerClassificationGameTests.java) 的真实服务端场景。测试提供器仅在同步场景内生效。
- BFMC 执行 `iffChecks` 和隔离服探针。原生客户端使用 `run/network-flow-qa/qa.py` 的 `iff` 场景。QA 探针的状态断言与真人多端画面验收分别记录。
- 载具本体仍有独立的原版队伍禁伤、登乘限制及原生显示逻辑。混合原版队伍的服务器需要同时核对本体配置。RVP 与 BFMC 未修改本体。

[2026-12-12 验收记录](../../实施记录/2026-12-12/统一敌我识别验收.md)列出配套产物、已验证范围、全量测试的失败项及未覆盖场景。


## 文档与代码注释

- docs目录下为项目文档，入口见 [docs/README.md](docs/README.md)；新计划放在 `docs/plan/<创建日期 YYYY-MM-DD>/`。按任务阅读，文档维护见 [文档治理](docs/规范/文档治理.md)；纯文档修订检查内容、路径和链接，涉及程序读取的示例或 Schema 时核对实际读取方。
- 现行文档和代码注释只描述当前确认的规则、计划、实现及验证状态，明确标注预留、待实施和待验证的范围。更新决策时直接替换旧口径，删除作废方案、过期状态和 AI 代码助手的修改过程。日期可用于标识适用版本或验收证据。
- 发现代码、配置或验证结果与现行规则可能不一致时，保留已确认规则，在[待核对的实现偏差](docs/README.md#待核对的实现偏差)单列观察、依据和待确认项。结论确认后再按结论修复实现或更新规则，禁止把未确认的偏差写成业务规则。

## 开发约定

- 本项目为`ywzj_vehicle`的Submod`limitless-vehicle-rvp-addon`,均在Gradle,Minecraft 1.20.1-Forge下开发
- 命名时武器名称要使用AntiRadiation、TVMissile这种正规写法，并且如GPS等缩写不要写成Gps
- 代码中必须包含清晰的中文注释，每个使用的字段也必须注释，在方法中调用其他本项目(`limitless-vehicle-rvp-addon`)以及本体(`ywzj_vehicle`)的方法时必须注释调用目的
- 自动测试必须按 [RVP 测试分层规范](docs/规范/测试分层.md)组织。JUnit 保留为 L1，依赖真实服务端世界的行为用 Forge GameTest 做 L2，按改动运行并分别记录结果。
- 按需使用子agent。
- 客户端复测默认复用 D 盘同一个隔离实例 `D:/ywzj/ywzj/ywzj_rvp/build/test-client`。退出测试客户端后，仅覆盖或替换本轮涉及的 JAR、载具包资源和配置。版本对照在同一实例中依次切换，只有运行环境无法复用时才重建。此约定仅适用于隔离测试实例，正式客户端和权威载具包仍按各自的同步约定处理。

**每次仅作必要更改**

**不要改** `ywzj_vehicle` 本体源码；新逻辑写在 `limitless-vehicle-rvp-addon`。

**禁止硬编码武器 ID**：不得在实体/渲染类里用 `weaponId.getPath().equals("某武器名")` 区分弹种；用 `fire_data.canister_count` 等 JSON 字段。弹体须用 RVP 类型化 `EntityRenderer`（不可直接注册本体 `BulletEntityRenderer`），绘制逻辑见 `VehicleProjectileRenderLogic`。

**禁止旧版 JSON 迁移**：`RVP_WeaponTypes` 等加载器只接受当前 schema；勿写 `legacy*`、`migrate*` 或旧键别名。改历史 JSON 用 `scripts/`，不要塞进 Java。

**Bedrock 模型**：只在载具包 `assets/rvp/models/bedrock/` 与 display JSON 的 `model` 配置；禁止在 Java 里维护模型 ID 白名单（已删除 `RVP_BedrockModels`）。

**结构模型修改铁律（2026-08-16 事故后订立）**：任何对载具**结构模型**（`data/rvp/models/bedrock/vehicle/*.structure.json`，含骨层级 / 骨枢轴 pivot / cube 几何 / 父级关系）的修改，**必须先向用户请示，获确认后才可动手；且动手前必须先备份原文件**（复制为 `*.structure.json.bak` 或 `*.structure.原始时间戳.json`），改动完成后再核对。禁止擅自重构骨层级、移动骨枢轴或批量改写 cube——结构模型是资产，牵一发动全身，误改会导致整车模型/发射点/受击盒全乱。宁可只做 JSON 配置层/Java 代码层方案，也不要直接动结构模型骨结构。

**`RVP_*Data` JavaDoc**：每个 `@SerializedName` 字段须有清晰中文说明（单位、默认、生效条件），详细要求与 `RVP_FireData` 字段示例见 [数据字段说明规范](docs/规范/数据字段说明规范.md)。

**Mixin 使用纪律（非必要禁止，默认拒绝）**：
- 默认禁止新增任何 Mixin 类或注入点；论证责任在提出方，未给出充分理由前一律拒绝。
- 新增 Mixin 前必须逐级排除替代方案（有任一可行即不得用 Mixin）：
  1. JSON 数据字段（`RVP_*Data` 数据模型可表达的行为，优先在数据层配置）
  2. 继承/接口/组合（`ywzj_vehicle` 的可覆写方法、接口实现、`DistExecutor` 分端）
  3. Forge 事件总线（`MinecraftForge`/`ModBus`，含渲染/刻/Tick/网络注册事件）
  4. 网络包 + 独立管理类（S2C/C2S 包 + `RVP_*` 独立系统）
  5. `@Accessor`/`@Invoker` 访问器（仅需读私有字段/调 protected 方法时，放 `org.ywzj.rvp.accessor`，不新建 mixin 类）
- 只有确需修改本体/原版字节码且上述全不可行时才允许 Mixin，且：
  - 改动面必须最小化：只允许最小 `@Inject`（HEAD/RETURN 转发），**禁止 `@Overwrite` 整方法、禁止整段 `@Redirect`**；确需改写核心逻辑时先向用户提出非 Mixin 替代。
  - Mixin 只做转发/最小拦截，业务逻辑一律放非 `mixin` 包的辅助类，禁止把共享状态放进 Mixin 类。
  - 新增前先检查现有 Mixin 是否已覆盖/可合并，避免重复注入或叠加改动同一方法。
- 新 Mixin（含新注入点、`@Accessor` 扩展）必须先向用户说明：目标类/方法、注入方式、为何无可替代，**经用户确认后才可编写**。
- 公共数组（`mixins`）的 Mixin 会让目标类在服务端变 dirty → Forge 重算字节码帧 → 目标类方法中若有 `@OnlyIn(CLIENT)` 类型引用（`LocalVehiclePlayer`、`Minecraft`、客户端粒子等）会触发服务端加载崩溃。
- Mixin 及任何共享/公共代码中**禁止直接引用 `@OnlyIn(CLIENT)` 类型**；必须经 `org.ywzj.rvp.client.bridge.RVP_ClientActionsAccess` 桥接（服务端 NOOP、客户端真实现），新增桥接方法见 `RVP_IClientActions`。
- 公共数组 Mixin 的目标类必须是双端安全的；纯客户端行为放 `client` 数组。

**Git 提交策略（2026-11-06 订立）**：只提交**代码**（`src/` 下 Java 源码及必要的构建配置）；**载具包**（`limitless_vehicle/` 资产，仅
limitless_vehicle/rvp/assets/rvp/sounds.json
limitless_vehicle/rvp/assets/rvp/sounds
limitless_vehicle/rvp/assets/rvp/display/weapon
limitless_vehicle/rvp/data/rvp/vehicles
limitless_vehicle/rvp/data/rvp/gunner
limitless_vehicle/rvp/data/rvp/fire_support_profiles
limitless_vehicle/rvp/data/rvp/weapons
纳入git管理）其他的一律不纳入git管理。提交前核对 `git status` 暂存清单，禁止 `git add .` 误带载具包其他资产。

**载具包权威副本铁律（2026-09-29 订立，run 目录误诊事故后；2026-10-08 迁移修订；2026-10-12 再修订：权威包/同步包合并）**：载具包**唯一权威副本 = 项目根 `limitless_vehicle/`**（**开发/修改/新增载具与武器配置一律在此进行**；Git 跟踪范围按上文“Git 提交策略”所列白名单，其余载具包资产不进 Git；用户游戏目录由用户自行同步、保持最新）。原 `limitless_vehicle_authoritative/` **自 2026-10-12 起废止**——不再是权威副本、内容停更，其磁盘目录的处置（删除/归档）由用户决定，排查与开发一律不再参考它。`run/**`（run/server、run/client_1 等）下的副本是**冒烟测试沙盒**，全是陈年旧包——**排查、对比、诊断、修复一律只看项目根 `limitless_vehicle/`**，禁止把 run 目录当部署现状、禁止从它取载具数据下结论、也不需要"同步 run 目录"。"数据过期"类结论必须先核对权威副本本身。

**新增武器清单（2026-10-14 订立）**：加一把机载武器 = **2~3 个文件** ——① `limitless_vehicle/rvp/data/rvp/weapons/<id>.json`（本体数据；子母弹**再加**一发子弹药 JSON，母弹 `submunition_data.releases[].payloads[].weapon_id` 指向它）；② `limitless_vehicle/rvp/assets/rvp/display/weapon/<id>.json`（`type: ywzj_rvp:weapon` + `bedrock_backend: rvp` + `model`/`texture` + `sounds.fire`/`sounds.reload`；同类武器可直接照抄）；③ 挂到载具上：挂架车走 `rvp_custom_mounts` 条目（配 `model`/`texture`/`ammo_slot`），炮塔/机炮车走站 `weapons` 数组。⚠️ **武器显示名走 JSON 内 `name`/`name_CN`，不需要写 lang**。⚠️ **子弹药不需要 display 文件**（`<id>_sub` / `_m73` 这类挂 `rvp_weapon` 的子体只被母弹引用）。

**履带 / 悬挂相关改动的强制前置（2026-10-20 订立）**：任何涉及 `track` 部件、`suspension` 部件、`suspensions` 分侧、`render_bone`、履带采样 / 链板 / 负重轮 的改动，**动手前必须先完整读一遍 [履带悬挂左右映射及自检](docs/现状/载具与部件/履带悬挂左右映射及自检.md)，并跑完该文档 §6 的自检脚本（输出必须全部 OK）**。原因：**不同载具的轮组编号方式各不相同**（本批 t90m/ztz100/t84bm 是「右轮 1-6 / 左轮 7-12」对「右臂 1-6 / 左臂 9-14」，差两个号是因为右侧最后一对主动轮、左侧第一对诱导轮**没有算进负重轮**）⇒ 左右与轮↔臂的对应都是**几何属性而非编号属性**，**只能逐台读模型、禁止按编号恒等映射、更禁止套固定偏移**；曾因「按编号恒等映射 + 只看一侧就验收」导致 t90m / ztz100 / t84bm 左侧负重轮错位、左侧履带少一个采样点，而右侧完全正常，极难从现象反推。

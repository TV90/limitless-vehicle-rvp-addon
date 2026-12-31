
## 文档与代码注释

- docs目录下为项目文档，入口见 [docs/README.md](docs/README.md)；新计划放在 `docs/plan/<创建日期 YYYY-MM-DD>/`。按任务阅读，文档维护见 [文档治理](docs/规范/文档治理.md)；纯文档修订检查内容、路径和链接，涉及程序读取的示例或 Schema 时核对实际读取方。
- 现行文档和代码注释只描述当前确认的规则、计划、实现及验证状态，明确标注预留、待实施和待验证的范围。更新决策时直接替换旧口径，删除作废方案、过期状态和 AI 代码助手的修改过程。日期可用于标识适用版本或验收证据。
- 发现代码、配置或验证结果与现行规则可能不一致时，保留已确认规则，在[待核对的实现偏差](docs/README.md#待核对的实现偏差)单列观察、依据和待确认项。结论确认后再按结论修复实现或更新规则，禁止把未确认的偏差写成业务规则。

## 开发约定

- 本项目为`ywzj_vehicle`的Submod`limitless-vehicle-rvp-addon`,均在Gradle,Minecraft 1.20.1-Forge下开发
- 命名时武器名称要使用AntiRadiation、TVMissile这种正规写法，并且如GPS等缩写不要写成Gps
- 代码中必须包含清晰的中文注释，每个使用的字段也必须注释，在方法中调用其他本项目(`limitless-vehicle-rvp-addon`)以及本体(`ywzj_vehicle`)的方法时必须注释调用目的
- 自动测试必须按 [RVP 测试分层规范](docs/规范/测试分层.md)组织。JUnit 保留为 L1，依赖真实服务端世界的行为用 Forge GameTest 做 L2，按改动运行并分别记录结果。
- **禁止在自动测试中硬编码具体载具或装备的实装参数。** 不新增、也不保留仅用于核对某款载具或装备当前伤害、射程、速度、弹容量、装填时间等平衡数值的用例。
  - 通用功能测试优先使用独立构造的最小样本和测试专用 ID。样本可设置固定输入和预期结果，不依赖真实型号、资产路径或当前配装。
  - 确需验证实车装配、部件联动或真实世界交互时，可指定具备所需能力的车型。弹药参数、武器槽位、部件关系和部署选项等从当前配置或实际装配动态读取，断言业务行为。例如，单发后检查余弹比发射前少一发，不写死剩余弹数。
  - 保留按载具包遍历的通用配置合法性与资源引用检查。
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

**Git 提交策略（2026-12-06）**：主项目只跟踪代码、构建配置、工具和文档。**载具包全部由私有仓库 [rvp-asset](https://github.com/fishking0721/rvp-asset) 管理**，包括武器、车辆、Gunner、炮火支援、显示配置和声音；主项目的 `/limitless_vehicle/` 整体忽略，不再保留资产白名单，也不提交 Junction 节点。资产改动必须在资产仓库根执行 Git 提交和推送，不能在主项目重复提交。提交前核对暂存范围，禁止 `git add .` 混入其他任务的改动。

**载具包权威来源（2026-12-06）**：**唯一权威来源 = `rvp-asset/pack/`**。Windows 开发工作区把主项目根 `limitless_vehicle/` 建成指向该目录的 **Junction**；经此入口修改的是同一份文件，构建、测试和工具继续使用原路径。开始资产任务前核对联接目标，并阅读资产仓库的 `AGENTS.md`。Git 命令始终在实际资产仓库根执行，不在 Junction 入口执行。接入与迁移步骤见 [Windows 目录联接指南](https://github.com/fishking0721/rvp-asset/blob/main/docs/windows-junction.md)。旧本地目录只作归档，禁止反向覆盖新权威包；`run/**`、游戏安装目录和已废止的 `limitless_vehicle_authoritative/` 都不是开发依据。文档中的“根权威包”指通过该联接读取的资产仓库内容。切换到仍跟踪旧资产的主项目版本前，先按指南断开联接，防止 Git 恢复旧文件时改写权威资产。

**新增武器清单（2026-10-14 订立）**：加一把机载武器 = **2~3 个文件** ——① `limitless_vehicle/rvp/data/rvp/weapons/<id>.json`（本体数据；子母弹**再加**一发子弹药 JSON，母弹 `submunition_data.releases[].payloads[].weapon_id` 指向它）；② `limitless_vehicle/rvp/assets/rvp/display/weapon/<id>.json`（`type: ywzj_rvp:weapon` + `bedrock_backend: rvp` + `model`/`texture` + `sounds.fire`/`sounds.reload`；同类武器可直接照抄）；③ 挂到载具上：挂架车走 `rvp_custom_mounts` 条目（配 `model`/`texture`/`ammo_slot`），炮塔/机炮车走站 `weapons` 数组。⚠️ **武器显示名走 JSON 内 `name`/`name_CN`，不需要写 lang**。⚠️ **子弹药不需要 display 文件**（`<id>_sub` / `_m73` 这类挂 `rvp_weapon` 的子体只被母弹引用）。

**履带 / 悬挂相关改动的强制前置（2026-10-20 订立）**：任何涉及 `track` 部件、`suspension` 部件、`suspensions` 分侧、`render_bone`、履带采样 / 链板 / 负重轮 的改动，**动手前必须先完整读一遍 [履带悬挂左右映射及自检](docs/现状/载具与部件/履带悬挂左右映射及自检.md)，并跑完该文档 §6 的自检脚本（输出必须全部 OK）**。原因：**不同载具的轮组编号方式各不相同**（本批 t90m/ztz100/t84bm 是「右轮 1-6 / 左轮 7-12」对「右臂 1-6 / 左臂 9-14」，差两个号是因为右侧最后一对主动轮、左侧第一对诱导轮**没有算进负重轮**）⇒ 左右与轮↔臂的对应都是**几何属性而非编号属性**，**只能逐台读模型、禁止按编号恒等映射、更禁止套固定偏移**；曾因「按编号恒等映射 + 只看一侧就验收」导致 t90m / ztz100 / t84bm 左侧负重轮错位、左侧履带少一个采样点，而右侧完全正常，极难从现象反推。

## Bedrock 显示模型的法线和分件接缝

- Blockbench 导出使用 `blockbench_plugins/Meshy/meshy.js` 中的法线修复逻辑。关闭跳过法线。局部法线随顶点做相同的元素旋转与 X 轴镜像，忽略平移并归一化。圆滑时按 60° 阈值逐角平均相邻面，平面模式取当前面的法线。已经导出的 Bedrock 坐标不要再次镜像。
- 每次生成、改拓扑或重导后，用 Python 3.10+ 和 NumPy 运行 `python scripts/rvp_mesh_normals.py 模型.json`。检查模式发现待修复项时返回 1。加 `--root 输入根目录 --out 独立输出目录` 生成副本。保留原文件，核对后再同步。程序默认保留合格的自定义法线，大范围反向的网格会整体重建。仅需全面重算时显式加 `--rebuild`。
- 连续外表面跨分件时核对两侧重合点的法线与贴图采样。脚本对同名主件和 `_hurt` 子件单独配对近共面外表面，内壁、切口、硬边保持独立。完整和隐藏子件两种状态都要看。退化面另行检查，法线脚本保留其几何。
- 验收实际游戏用 JSON 和对应 PNG。用 Bedrock 加载器复核三角形、顶点、UV、朝向和层级，并在相同光照下看接缝。纯法线修复只能改变法线表与面角法线索引。Blockbench 预览不能替代游戏导出的光照检查。

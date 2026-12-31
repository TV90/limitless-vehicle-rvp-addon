# RVP 包新增参数字段说明

本手册面向扩展包开发者，提供已登记的 JSON / TOML 字段查询入口。配置变更按[数据字段说明规范](../规范/数据字段说明规范.md)核对实际声明与运行调用；专题状态及待核对项见[开发总索引](../README.md)。

- **武器配置**：`data/rvp/weapons/<id>.json`
- **武器显示配置**：`assets/rvp/display/weapon/<id>.json`（模型/贴图，格式沿用本体武器显示）
- **载具显示配置**：`assets/<namespace>/display/vehicle/<id>.json`（RVP 独有扩展：LOD 模型、隐藏骨骼、透明模式等，见 §2.11）
- **载具配置**：`data/<namespace>/vehicles/<id>.json`（顶层扩展 + `parts[]` 内部件扩展）
- **Gunner 配置**：`data/<namespace>/gunner/<id>.json`
- **UI 预设**：`data/<namespace>/ui_presets/<name>.json`
- **Forge 配置**：`config/ywzj_rvp-server.toml` / `ywzj_rvp-common.toml` / `ywzj_rvp-client.toml`

JSON 文件本身不能写注释，字段解释以本文档和 `org.ywzj.rvp.weapon.data.RVP_*Data` 类中的中文注释为准。

**2026-10-30 光源执行口径修订**：当前不提供武器光源 JSON 配置，炮口、爆炸和发动机的颜色、
半径、强度与寿命统一由 `RVP_LightParameters.java` 控制；已撤回先前新增的三个光源对象读取入口。
参数依据与验证步骤见 [RVP 动态光源使用与验证 §3](../现状/渲染与声音/动态光源使用与验证.md#3-光源参数统一由代码控制)。
客户端全局画质设置仍位于 `config/ywzj_rvp-lighting-client.toml`；P5 真正方块光在代码层固定关闭，
不再注册可开启它的服务端光源 TOML，已有旧配置也不能启用。无需改动载具包。

**延伸阅读（更易读的分主题文档）**

| 文档 | 内容 |
| --- | --- |
| [README.md](../README.md) | 文档索引、路径约定、代码入口 |
| [弹体运动学](../现状/弹体与制导/弹体运动学开发与测试.md) | `projectile_data` 三条弹道分支、本体对照、调试 |
| [伤害倍率与爆炸](../现状/弹体与制导/伤害倍率与爆炸.md) | `direct_damage_factor`、爆炸伤害 |
| [子母弹与边界测试](../现状/弹体与制导/子母弹系统与Mi28边界测试.md) | `submunition_data` 链式战斗部 |

运行时路径约定：

- 开发与诊断的唯一权威来源：`rvp-asset/pack/`；主包通过项目根 `limitless_vehicle/rvp/` Junction 入口读取，资产改动在资产仓库提交。`run/**` 只作冒烟沙盒，接入方法见[Windows 联接指南](https://github.com/fishking0721/rvp-asset/blob/main/docs/windows-junction.md)。
- 运行时载具包目录：`.minecraft/limitless_vehicle/rvp/`
- 武器 JSON：`data/rvp/weapons/<id>.json`（资源 ID 为 `rvp:<id>`）
- 显示配置：`assets/rvp/display/weapon/<id>.json`

---

## 0. 通用写法约定

- **`*_data` 分组**：弹道、引信、制导、落点/爆炸等一律写在 `*_data` 分组字段内（`fire_data` / `projectile_data` / `fuse_data` / `collision_data` / `effects_data` / `detonate_data` / `submunition_data` / `dispenser_data` / `guidance_data` / `misc_data` / `laser_data` / `targeting_pod_data`）。
- **当前配置写法**：伤害写在 `collision_data.direct_damage`，初速写在 `projectile_data.velocity`，散布优先写在 `fire_data.spread`。当前读取链在分组未提供初速、直击伤害或散布时分别取顶层 `velocity`、`damage`、`inaccuracy`；初速还存在加载期归一化，见[实现偏差](../README.md#待核对的实现偏差)。
- **区间写法（`RVP_Range`）**：形如 `"[[0,500]]"` 或 `[[0,500]]`，可含并集（`"[[0,100],[200,300]]"`）；边界可为数字、`null` 或字符串 `"inf"`（对应一侧无界，有限端点计入区间）。用于 `turning_factor`、`altitude_drag_factor`、`missile_name_on_hud`、`lock_angle_gate`、`guidance_*_range` 等 Map 键。
- **枚举大小写不敏感**：如 `fire_mode: "full_auto"`、`guidance_type: "arh"` 均可解析。

---

## 1. 武器配置（`data/rvp/weapons/<id>.json`）

### 1.1 公开武器类型

当前注册以下 8 个公开类型，新配置按表中类型填写：

| 类型 | 用途 |
| --- | --- |
| `rvp:missile` | 导弹类弹体。通过 `guidance_data.guidance_type` 选择主制导，通过 `terminal_guidance` 配置可选末段；可用类型见 §1.13。 |
| `rvp:rocket` | 火箭弹类弹体。 |
| `rvp:machinegun` | 机枪、机炮、霰弹、鸭弹等弹丸。 |
| `rvp:bomb` | 重力炸弹、GPS 滑翔弹、集束弹。 |
| `rvp:torpedo` | 鱼雷，出管弹道与入水后的水中运动分别配置；见[鱼雷字段说明](<RVP 鱼雷武器数据模型文档.md>)。 |
| `rvp:laser` | 瞬时射线武器。 |
| `rvp:dispenser` | 投放器/布撒器载荷（配置了 `dispenser_data.item` 时仅布撒、不走路径爆炸链）。 |
| `rvp:targetingpod` | 目标指示吊舱，用于实体和坐标标记，可选写入 GPS 目标或提交内联火力支援。 |

公开类型及其注册以 [RVP_WeaponTypes](../../src/main/java/org/ywzj/rvp/all/RVP_WeaponTypes.java)为准；制导方式通过相应数据字段配置，不按武器 ID 增加 Java 分支。

### 1.2 基本结构

```json
{
  "type": "rvp:missile",
  "name": "Example",
  "shoot_interval": 500,
  "reload": { "time": 80, "ammo": "ywzj_vehicle:ammo_missile" },
  "fire_data": { "spread": 0 },
  "projectile_data": { "velocity": 2.5 },
  "misc_data": {},
  "fuse_data": {},
  "collision_data": { "direct_damage": 80 },
  "effects_data": {},
  "detonate_data": { "explosion_data": {} },
  "submunition_data": {},
  "guidance_data": { "guidance_type": "NONE" }
}
```

### 1.3 顶层 RVP 字段（武器级）

| 字段 | 说明 |
| --- | --- |
| `name` | 武器显示名（本体 `BaseVehicleWeaponData` 基类字段）。作为翻译 key 包装；未命中 lang 时原样显示。右下角弹药 HUD、切枪提示、选弹界面、NCTR、战术地图共用。 | （本体字段） |
| `name_CN` | 可选中文名（2026-09-28 数据文件双语名）：客户端语言为 `zh_*` 且本字段非空时显示本名，其它语言显示 `name`。数据文件自含、无需 lang 条目；经资产同步客户端自动可得。 | `""` |
| `show_msl_indicator` | 是否在 HUD 中显示导弹指示器（菱形框 + 距离）；默认 `false`。 |
| `tactical_map_icon` | 战术地图上该武器弹药显示的自定义图标名（如 `rvp:textures/...` 或短名）；空字符串表示使用默认。 |
| `sub_type` | 可选子类型标记（如 `incendiary`），仅配置可读性；**落点逻辑请用 `detonate_data`**。 |
| `rvp_fire_control_sensor_mode` | 武器自身的火控传感器模式标记（字符串）。可选值：空（默认，不覆盖）/ `eo_ccip`（强制按电光传感器做 CCIP 弹道求解，常用于对地机炮）。 |
| `fire_control_sensor_type_override` | 可选，按当前武器覆盖所属 `WeaponUnit` 的火控传感器类型。枚举值与本体 `WeaponUnitData.FireControlSensorType` 一致：`none` / `ir` / `rf` / `eo` / `loc` / `ccip`。适合“同一武器站切不同武器时，火控传感器模式也随武器变化”的场景。 |
| `crosshair_style_override` | 可选，按当前武器覆盖所属 `WeaponUnit` 的 HUD 准星样式（与部件级 `crosshair_style` 同枚举）。枚举值与本体 `WeaponUnitData.CrosshairStyle` 一致：`none`（隐藏准星）/ `circle` / `square` / `cross` / `big_cross`。适合“同一武器站内不同挂架武器需要不同准星”的场景；未配置沿用武器站 `crosshair_style`。仅影响 HUD 准星，不影响开镜（scope）分划。 |
| `seeker_color` | 可选，导引头圈 HUD 颜色覆盖（RGB 十六进制字符串，如 `"0x30FF30"` / `"#FFAA00"`）。配置后该武器被选中时导引头圈用此颜色绘制，锁定时统一红色指示；未配置走本体机型基色（直升机绿 / 固定翼白）。仅客户端渲染消费。 |
| `parent_weapon_unit_aim_override` | 可选布尔，覆盖所属武器站的 `parent_weapon_unit_aim`：`true`=弹着点预测与准心锚定到母武器站，`false`=使用自身挂架位置；未写=继承站级静态配置。仅客户端消费（弹着点预测与准心显示锚定方向）。 |
| `lock_tone_sound` | 可选，本武器锁定敌人时播放的导引头锁定音（`SoundEvent` 资源位置字符串，如 `"ywzj_rvp:ir_track_alarm"` / `"ywzj_vehicle:missile_launch"`）。不配置则消费方回退全局默认（`RVP_Sounds.IR_TRACK_ALARM`）。仅客户端消费（`RVP_ClientSeekerTone`）。 |
| `workshop_icon` | 工坊图标 PNG，相对 `apricityui:apricity/icons/workshop/`；默认空串，按武器 ID 查找。 |
| `ccip_marker_data` | 客户端 CCIP 地面落点标记外观；缺省或 `null` 使用下表默认值。 |
| `ccip_average_launch_points` | 默认 `false`，分别计算各发射点的 CCIP 再取平均；`true` 时先平均发射点，再只做一次解算。 |
| `laser_from_optical_sight` | 默认 `false`；开启后 LBR 光束及操作手照射链使用武器站观瞄起点。 |
| `cold_launch_exempt` | RVP 弹体是否跳过武器站冷发射。`true` 跳过，`false` 使用武器站设置；缺省或 `null` 时火箭弹、炸弹豁免，其他类型使用武器站设置。 |
| `launch_speed_range` | 发射平台三维速率范围（格/Tick）；RVP 弹体在耗弹前检查，`null` 不限制。 |
| `deployment_data` | 可部署（待发）配置对象（见下文 `deployment_data` 小节）；默认未配置，只对 `RVP_BombEntity`（`rvp:bomb`）生效；未配置或 `enabled=false` 保持原有炸弹碰撞起爆行为。 |

`rvp_bolt_indices` 是武器顶层的可选整数数组。填写武器站 `bolts` 中以 0 开始的发射点索引，写入顺序即选点顺序。省略时使用武器站的原有发射点。多枪口或各弹箱分别使用自己的发射点时，由服务端结合当前弹量选点。

#### `ccip_marker_data` 落点标记外观

客户端在地面载具火箭弹或空中载具航弹使用 CCIP 时读取。颜色写 AARRGGBB 十六进制串，允许 `0x`、`#` 前缀。六位 RGB 补不透明 alpha，非法值回退默认。

| 字段 | 含义 | 默认值 |
| --- | --- | --- |
| `radius_scale` | 圆环半径相对武器爆炸半径的比例 | `0.5` |
| `height_clamp` | 贴地高度相对落点地表的最大偏差（格） | `2.5` |
| `surface_lift` | 圆环抬离地表的高度（格） | `0.08` |
| `min_ring_screen_fraction` | 远距圆环的软下限，占屏幕高度比例 | `0.02` |
| `ring_width_per_block` / `ring_min_width` / `ring_max_width` | 圆环线宽随距离增加的系数（格/格）及最小、最大宽度（格） | `0.008` / `0.12` / `1.5` |
| `line_width_per_block` / `line_min_width` / `line_max_width` | 引线线宽随距离增加的系数（格/格）及最小、最大宽度（格） | `0.0035` / `0.04` / `0.5` |
| `line_height_screen_fraction` | 引线目标高度占屏幕高度的比例 | `0.35` |
| `line_min_height` / `line_max_height` | 引线最小、最大高度（格） | `4` / `400` |
| `ring_color` / `line_bottom_color` / `line_top_color` | 圆环颜色、引线底色与顶色 | `0xC800FF00` / `0xC800FF00` / `0x3000FF00` |

#### `deployment_data` 可部署（待发）配置

顶层对象，默认未配置（`null`）。只被 `RVP_BombEntity`（`rvp:bomb`）读取；未配置或 `enabled=false` 时炸弹沿用原有撞方块/实体起爆并移除的行为，其他弹种不读取此对象。

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `enabled` | 部署总开关；`false` 时其余字段逐项无效。 | `false` |
| `stick_to_block` | 撞方块时不再起爆或消失，改在命中面沿法线外移 0.05 格的方块外侧停住并进入已部署态。 | `true` |
| `stick_to_vehicle` | 撞到载具（含 PartEntity，按碰撞根归并）时不起爆、不结算直击伤害，改为附着宿主并跟随载具位置与转向移动；普通生物仍按原直击逻辑结算。 | `true` |
| `arm_ticks` | 进入已部署态后的武装等待 Tick 数（负值按 `0`）；达到后才允许接近触发，遥控起爆不受此限。 | `0` |
| `proximity_trigger` | 接近触发开关；已武装且 `trigger_radius > 0` 时每服务端 Tick 以弹体位置取膨胀 `trigger_radius` 的 AABB 搜索目标，命中第一个合法目标即按原生起爆链（自定义落点效果 + `FuseDetonation.NORMAL` 爆炸）起爆并移除，只触发一次。 | `false` |
| `trigger_radius` | 接近触发搜索半径（格，负值或非有限值按 `0`）；`0` 不触发。 | `0.0` |
| `trigger_targets` | 接近触发目标类别：`living`=LivingEntity（不含载具），`vehicle`=AbstractVehicle 碰撞根；未知值忽略，空列表不触发任何目标。 | `["living","vehicle"]` |
| `owner_immune` | `true` 时接近触发忽略 owner 本身、owner 当前乘坐载具与弹体发射来源载具。 | `true` |
| `deploy_on_spawn` | `true` 时服务端首个 Tick 直接把炸弹置为已部署态，不依赖落地命中，适用于放置式地雷。 | `false` |
| `chain_detonation` | 被殉爆开关；`true` 时该已部署待发弹（`RVP_BombEntity`）会参与殉爆：任意 RVP 武器弹体（`RVP_BaseBullet`，含炮射弹药、火箭、导弹、炸弹等）在服务端真实爆炸结算后，会把本次爆炸实际半径（`resolveDetonationRadius`）内其他处于已部署待发态且同样开启本开关的 `RVP_BombEntity` 入队，延迟 2 Tick 后由服务端队列按 UUID 再次确认存活并走各自原生外部起爆链（保留各自 `weaponData`/owner/爆炸配置，不走 APS/拦截）；本开关不限制爆源类型或爆源开关。按（世界, UUID）去重，每颗最多入队一次；未配置或 `false` 的已部署弹不会被殉爆。 | `false` |

已部署态行为：跳过飞行运动、制导、碰撞、引信、区块路径与默认重力，不再参与 APS、弹间直击拦截及近炸目标筛选；遥控起爆（`RVP_BombEntity#rvp$detonateExternally` 或 `RVP_ProjectileSpawner#detonate`）在飞行态与已部署态均可用且不触发 `on_aps_intercept`；寿命沿用顶层 `life`，耗尽时按 `fuse_data.detonate_on_life_end` 原生起爆或消失；已部署状态、武装起始刻与附着宿主锚点随实体 NBT 保存。附着宿主不能触发自己车上的待发弹接近引爆，但待发弹被其他目标压炸、殉爆、武器爆炸或弹药直击起爆时，爆炸正常伤害宿主（无宿主排除）。已部署待发弹的殉爆队列仅存在于服务端内存，不持久化，世界卸载/服务器停止时清空；`tickDeployed` 不覆盖实体朝向，外部对服务端调用 `setYRot`/`setXRot` 由原版跟踪旋转包同步到客户端。

示例（武器 JSON 顶层对象片段）：

```json
{
  "deployment_data": {
    "enabled": true,
    "stick_to_block": true,
    "stick_to_vehicle": true,
    "arm_ticks": 0,
    "proximity_trigger": false,
    "trigger_radius": 0.0,
    "trigger_targets": ["living", "vehicle"],
    "owner_immune": true,
    "deploy_on_spawn": false,
    "chain_detonation": false
  }
}
```

### 1.4 `fire_data` 开火参数

| 字段 | 说明 |
| --- | --- |
| `require_lock` | 是否要求发射前已有锁定。默认 `true`。GPS、ARM、TV、MCLOS 等通常会手动设为 `false`。 |
| `fire_mode` | 开火模式枚举 `RVP_EnumFireMode`。JSON 须写枚举名，如 `FULL_AUTO`，大小写不敏感；无法识别时默认为 `FULL_AUTO`。 |
| `spread` | 发射角度散布（度）。为空时回退使用武器顶层 `inaccuracy`（经 `RVP_WeaponData#getInaccuracy()` 读取）。 |
| `spread_min` | 机枪动态散布起始值（度）。仅 `rvp:machinegun` 生效，默认 `null`（按 `spread` 上限的十分之一解析）；有值时限制在 `0` 与 `spread` 上限之间。 |
| `spread_growth` | 机枪每次成功出弹增加的散布比例（`spread` 与 `spread_min` 差值的百分比/发）。仅 `rvp:machinegun` 生效，默认 `10`，负值按 `0`；默认值表示连射 10 发从起始值涨到上限。 |
| `spread_recovery` | 机枪停火后每秒恢复的散布比例（差值的百分比/秒）。仅 `rvp:machinegun` 生效，默认 `30`，负值按 `0`；持续恢复并保留中间精度给下一发。 |
| `spread_recovery_delay` | 机枪停火后开始恢复精度前的延迟（Tick）。仅 `rvp:machinegun` 生效，默认 `6`（0.3 秒），负值按 `0`。 |
| `burst_count` | 点射模式每轮发射数量。默认 `1`。 |
| `burst_delay` | 点射模式轮间间隔（毫秒）。默认 `0`。 |
| `charge_tick` | `CHARGE`/`RAILGUN` 的蓄满时间，或 `MINIGUN` 的转速爬升时间（tick）。默认 `10`。 |
| `charge_decay_tick` | 从满蓄力/满转速衰减回零所需时间（tick）。默认 `2`。 |
| `charge_power_scale` | 按蓄力/转速比例线性放大伤害或初速（`1` = 不放大）。 |
| `heat_count` | 武器级过热：每次成功开火增加的热量。仅当 `max_heat_count > 0` 时生效，默认 `0`。 |
| `max_heat_count` | 武器级过热上限。大于 `0` 时启用过热；当前热量达到或超过该值后禁止继续开火，直到冷却到上限以下。默认 `0`，表示关闭武器级过热。 |
| `overheat_extra_heat` | 武器级过热惩罚热量。开火后达到或超过 `max_heat_count` 时额外追加，用于模拟过热锁死后需要更久冷却。默认 `30`。 |
| `heat_label` / `heat_label_CN` | 可选过热 HUD 文本或翻译键。缺省读取为空串；中文界面优先用中文项，空时沿用通用项。 |
| `heat_decay_accel` | 停火超过 20 Tick 后每停火一秒增加的冷却速率（热量点/Tick），默认 `0`，负值按零，最终冷却速率最高 20 热量点/Tick。 |
| `max_off_axis_shoot_angle` | 最大离轴发射角（度）。为空时保持旧版“任意角度均可发射”的行为。 |
| `canister_count` | 单次开火的子弹丸数量。`<= 0` 时按 `1` 处理。 |
| `canister_type` | 多弹丸散布类型：`0` 位置散布，`1` 角度散布，`2` 角度散布并沿弹道前向错位以模拟时间散布。 |
| `canister_distribution` | 多弹丸分布方式：`uniform`（默认）/ `normal`（中心聚集）/ `cluster_center`（强中心聚集）/ `cluster_edge`（外缘优先）/ `ring`（环带）。 |
| `canister_shape` | 多弹丸散布形状：仅 `circle`（默认）/ `square` 有效。 |
| `canister_diff` | 多弹丸散布半径/角度强度。默认 `0.3`。 |
| `canister_burst_delay_time` | 当前仅在 `canister_type: 2` 时用作弹丸序号乘以前移步距（格）；默认 `0`，负值按 `0`。 |
| `canister_burst_count` | 弹丸总数乘数，默认与下限均为 `1`。同一发射上下文同步生成这一组弹丸。 |

#### `fire_mode` 开火模式

| 值 | 行为 |
| --- | --- |
| `FULL_AUTO` | 按住开火键，按 `shoot_interval` 连射（机炮/导弹默认）。 |
| `SEMI_AUTO` | 每次按下开火键发射一轮；按住不连射。 |
| `BURST` | 按下后锁定连射；每轮点射发射 `burst_count` 发（间隔仍受 `shoot_interval` 约束），轮与轮之间间隔 `burst_delay`（毫秒）；松开停止。当前轮内续发由弹体武器实现。 |
| `CHARGE` | 长按蓄力，蓄满自动发射并立即重新蓄力，无需松开鼠标。 |
| `MINIGUN` | 长按提升转速，足够转速后连射；松开转速缓慢下降，不必每次满转速。 |
| `RAILGUN` | 单击开始蓄力，蓄力中再按无效；蓄满自动发射且不可打断。 |

蓄力激光示例：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"fire_data": {
  "fire_mode": "CHARGE",
  "charge_tick": 10,
  "charge_decay_tick": 2,
  "charge_power_scale": 2.0
}
}
```

多弹丸散布示例：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"fire_data": {
  "fire_mode": "FULL_AUTO",
  "canister_count": 12,
  "canister_type": 1,
  "canister_diff": 1.5,
  "canister_burst_delay_time": 0
}
}
```

### 1.5 `projectile_data` 弹体运动学

运行时按武器 `type` 与 `has_rocket_engine` 进入**一条**弹道分支（详见 [弹体运动学开发与测试.md §2](../现状/弹体与制导/弹体运动学开发与测试.md#2-运行时走哪条弹道)）：

| 分支 | 条件 | 本体参考 |
| --- | --- | --- |
| 机炮积分 | `rvp:machinegun` | `BulletEntity` |
| 推力积分 | `has_rocket_engine` 且 mass、motor_burn_time 与推力（`thrust` 或 `thrust_curve`）有效 | `MissileEntity#tickMove` |
| 简化弹道 | 其余 | gravity + drag（+ 可选 constant_speed） |

#### 字段一览

| 字段 | 说明 |
| --- | --- |
| `velocity` | 弹体初速/飞行速度（覆盖武器顶层 `velocity`）；为空时使用顶层 `velocity`。 |
| `gravity` | 空中每 tick 垂直加速度，负数向下。 |
| `gravity_in_water` | 水中每 tick 垂直加速度。 |
| `drag` | 空中水平阻力（MCH `DragInAir`）：每 tick 从 `motionX`/`motionZ` 减去 `(分量/|v|)*drag`，不改 `motionY`。 |
| `drag_in_water` | 水中水平阻力，公式同 `drag`（MCH 水中默认无 `DragInAir`；RVP 用本字段可选开启）。 |
| `inherit_vehicle_velocity` | 发射时是否继承载具当前速度。 |
| `constant_speed` | 是否保持恒定速度，仅改变方向。适合导弹、火箭。 |
| `rotate_to_motion` | 是否让实体朝向跟随运动方向。默认 `true`。 |
| `max_speed` | 最大速度限制，0 表示不限制。 |
| `min_speed` | 最小速度限制，0 表示不限制。 |
| `turning_factor` | 旧版 MCHR 风格方向插值参数表。类型为 `Map<RVP_Range<Integer>, Float>`，key 为飞行 Tick 区间，value 为 0～1 的转向因子；仅未配置 `rvp_maxg` 时约束实体与虚拟制导，区间未命中时使用 0.5。 |
| `rvp_maxg` | 可选 RVP 最大法向过载，单位 G，默认不配置；优先于 `turning_factor`。气动转向启用时表示设计动压点过载上限；负数和非有限值按 0 G 安全处理，0 表示不允许转向。 |
| `rvp_aero_steering` | 气动转向总开关，阶段 S2 默认 `false`。关闭时完整保留旧版 `turning_factor` / 常量 `rvp_maxg` 转向且不结算诱导阻力；显式 `true` 时实体与虚拟链共同启用动压减载。 |
| `rvp_attack_angle_limit_deg` | 可选总攻角控制上限，单位度，默认 null（关闭）。仅 RVP 导弹、`rvp_aero_steering=true` 且值为有限 `(0,90)` 时生效；非法值关闭。启用后机头轴与速度轴独立，机头姿态优先于 `rotate_to_motion`，升力按 `sin(攻角)/sin(上限)` 缩放可用 G，诱导阻力按该载荷平方结算。当前机头执行器为无滚转、俯仰/偏航双轴模型，持续保存角度与角速度，利用既有质量、动压和转向参数计算有效惯量响应；有效惯量是无量纲经验系数，不新增 JSON 参数或开关。未配 `rvp_maxg` 且 `turning_factor>=1` 的瞬转弹豁免；显式 G 优先（含 0 G）。智能引信精确追点接管期间保持原行为。此上限限制制导阶段的机头偏角，不硬裁剪后续重力/外力产生的瞬时夹角。详见 [双轴有效惯量实现](../现状/弹体与制导/攻角双轴有效惯量模型.md)。 |
| `rvp_induced_drag` | 可选诱导阻力系数，无量纲，默认 null；仅 `rvp_aero_steering=true` 时生效。null 复用有效 `drag_coefficient`，0 显式关闭。 |
| `rvp_ref_speed` | 可选动压参考速度，单位格/Tick，默认 null；依次回退 `max_speed`、武器初速、3.0。显式 0 关闭动压减载。 |
| `rvp_turn_rate_limit` | 单 Tick 绝对转角上限，单位度/Tick，默认 0；仅 `rvp_aero_steering=true` 且为正值时生效，0 表示不限制。 |
| `cold_launch_steering_lead_tick` | 冷发射时允许比点火提前开始转向的飞行 Tick 数，默认 `0`，负数按零；至少保留首个飞行刻沿弹射方向。 |
| `rvp_launch_steering_ticks` | 配置了显式 `rvp_maxg` 的实体气动转向起飞加成窗口（飞行 Tick），默认 `0`。 |
| `rvp_launch_steering_multiplier` | 窗口内的过载与常规转角上限倍率，同倍率反比降低动压参考速度；缺省、非有限或小于 1 时为 `1`。 |
| `rvp_launch_turn_rate_limit` | 窗口内每 Tick 转角的独立上限（度/Tick）；仅正有限值覆盖加成后的常规上限，默认 `null`。 |
| `block_collision_safe_tick` | 起飞后跳过方块碰撞的飞行 Tick 数。正值优先，缺省 `0` 使用运行时默认：有部署配置的 Gunner 发射平台为 10，其他为 0。 |
| `has_rocket_engine` | 是否装备火箭发动机，默认 `false`。为 `false` 时不启用推力运动学。 |
| `engine_nozzle_offset` | 可选尾焰喷口偏移（实体空间 `[x,y,z]`，格；Z- 为弹尾），默认 `[0,0,-0.5]`。生效条件：`has_rocket_engine=true` 且发动机燃烧中——用于客户端导弹尾焰渲染位置（复用本体火箭尾焰模型/动画/贴图）。 |
| `flame_scale` | 可选尾焰渲染缩放，默认 `0.2`（对标本体 PL-12：caliber 未配置被钳制为 200，200/1000=0.2）。生效条件同 `engine_nozzle_offset`。 |
| `mass` | 弹体质量；发射总质量与 `thrust` 共同决定加速度，空气阻力计算时仅当质量小于 1 才按吨换算为千克；仅在 `has_rocket_engine` 为 true 时生效。 |
| `fuel_mass` | 燃料质量（`mass` 的一部分），默认 `0`（禁用变质量）。`> 0` 且 `mass > 0` 时，主燃烧期间弹体质量由 `mass` 线性递减至干质量 `mass - fuel_mass`，使发动机后半程加速度随质量下降而增大（对齐真实火箭燃耗）；第二脉冲按干质量工作。 |
| `thrust` | 发动机推力（一级推力；配置 `second_pulse` 时即第一段推进）。 |
| `thrust_curve` | 按点火后 Tick 分段的推力表，类型 `Map<RVP_Range<Integer>, Float>`（key 为 `"[[起,止]]"` Tick 区间、含端点、`inf` 表无穷），默认不配置。配置后曲线为权威：区间内取匹配值、区间外推力为 0；燃烧总窗口仍由 `motor_burn_time` 决定，曲线只塑造窗口内推力形状（助推/续航分级）。 |
| `motor_burn_time` | 发动机燃烧时间（tick）（一级燃烧时间；配置 `second_pulse` 时即第一段时长）。 |
| `second_pulse` | 是否启用双脉冲推进（第二段推力）。仅 IR/ARH/SARH/ARM/**GPS** 制导导弹生效（2026-09-15 起 GPS 加入——弹道/准弹道导弹两级推进，如 9M723 一级助推+二级接力；未配置本字段的 GPS 导弹行为不变）。触发评估仅在一级燃尽（`motor_burn_time` 耗尽）后开始。 |
| `second_pulse_trigger_speed` | 第二段触发：导弹速度 ≤ 阈值时满足（0 表示不按速度触发）。 |
| `second_pulse_trigger_distance` | 第二段触发：距离锁定目标 ≤ 阈值时满足（0 表示不按距离触发；仅在存在锁定目标实体或锁定坐标时可判定）。 |
| `second_pulse_trigger_speed_ratio` | 第二段触发：当前速度 ≤ `本值 × 当前生效极速` 时满足（0 表示关闭）。当前生效极速 = `max_speed × altitude_max_speed_factor(当前高度)`，与速度钳制同一口径，因此低空极速高、高空极速低时都在同一相对速度触发；`max_speed` 未配置（不限速）时本条件不生效。 |
| `second_pulse_trigger_apex` | 第二段触发：高抛弹道顶端点火开关，默认 `false`。按竖直速度过零判定——上一 Tick 仍在爬升（vy > 0）、本 Tick 竖直速度已降到容差以内即满足。仅在第二段触发窗口内有效，即一级燃尽后弹体仍在爬升；若顶点早于燃尽，本条件不会点火。 |
| `second_pulse_trigger_apex_tolerance` | 顶端点火容差，单位格/Tick（竖直速度），默认 `0.05`；`0` 表示严格过零。高抛弹道常不能精确达到理论顶点，正容差让点火略提前。 |
| `second_pulse_thrust` | 第二段推力（与 `mass` 决定加速度）。 |
| `second_pulse_burn_time` | 第二段燃烧时间（tick）。 |
| `second_pulse_overload_shutdown` | 第二段推力过载熄火开关，无单位，默认 `false`。仅 `has_rocket_engine=true` 且 `second_pulse=true` 时生效；开启后，二段燃烧期间按 `second_pulse_overload_window_tick` 统计每 Tick 实际速度方向转角的滑动平均（度/Tick），当窗口满且平均值严格大于 `second_pulse_overload_limit` 时立即结束二段推力且不可重新点燃。 |
| `second_pulse_overload_limit` | 第二段推力过载熄火阈值，单位度/Tick，默认 `0`（不生效）；仅 `second_pulse_overload_shutdown=true` 且为有限正值时参与判定。 |
| `second_pulse_overload_window_tick` | 第二段推力过载熄火滑动窗口，单位 Tick，默认 `40`；非正值按默认 `40`，有效范围 `1～1200`。样本只在二段点火后的二段燃烧期累计，窗口满后每 Tick 用最近窗口平均判定。 |
| `self_destruct_distance` | 自毁距离（米，2026-09-29）：沿弹道累计飞行路程达到该值即自毁。未配置按武器类别取默认——机枪/机炮（`MACHINEGUN`）默认 1024，其它类别 0（不自毁）；显式 `0` = 关闭（含显式关闭机枪默认）。 |
| `self_destruct_explode` | 自毁行为（仅 `self_destruct_distance` 生效时有意义）：`false`（默认）= 弹体直接消失；`true` = 按弹药自身引信语义在精确越界点引爆（继承 ON_FUSE 子母弹等引信配置；无爆炸配置时退化为消失）。 |
| `ignition_delay_tick` | 点火延迟，单位 tick，默认 `0`；仅控制火箭发动机何时开始产生推力。延迟期间按普通出弹/载机速度无推力滑行，不会单独启用 `WeaponUnit` 的冷发射速度或点火前姿态锁定。若实际发射位配置了 `cold_launch_time_tick`，发动机实际点火时刻取 `max(cold_launch_time_tick, ignition_delay_tick)`：冷发射结束而该延迟尚未结束的剩余时间属于普通无推力等待段。GPS PRESET 与冷发射窗口重叠时，窗口内一旦生成过 PRESET 制导速度，运动层会持续保留该接管方向，不再被冷发射竖直速度或单 Tick 制导抖动覆盖。带终端段且发射时已落入终端距离门的 PRESET 弹，也会等窗口结束后再切换终端 ARH。 |
| `drag_coefficient` | 速度平方阻力系数；推进弹体每 Tick 按 `drag_coefficient × |v|² / dragMass × altitude_drag_factor` 沿速度反方向扣速，其中 `mass < 1` 时 `dragMass = mass × 1000`，否则 `dragMass = mass`。仅火箭发动机分支读取。 |
| `altitude_drag_factor` | 高空空气阻力倍率表。类型为 `Map<RVP_Range<Float>, Float>`，key 为 **世界 Y 坐标区间**，value 为水平阻力倍率；缺省或 JSON `null` 时使用下述默认大气表，显式空表、未命中区间或 value 非法时按 `1.0` 处理。 |
| `altitude_max_speed_factor` | 高度分层极速倍率表。类型为 `Map<RVP_Range<Float>, Float>`，key 为 **世界 Y 坐标区间**，value 为极速倍率（该区间**上边界**处的节点值）；实际极速 = `max_speed × 当前高度倍率`，高度在相邻节点之间线性过渡（全曲线连续无跳变）。**不存在默认分层表**：缺省、JSON `null`、显式空表或 value 非法时按 `1.0` 处理（极速不随高度变化）。仅导弹实体运动链与虚拟弹道链消费；CCIP/火箭预测/无制导弹道不读取。 |
| `collision_box_size` | 弹体碰撞箱边长（宽=高，格），**默认 0.0625（1/16 格，与实体注册尺寸一致，未配置零变化）**，有效配置钳 `[0.0625, 16]`。写于 `projectile_data` 内。调大后弹体 AABB 随之放大：**直击命中（弹幕拦弹）的几何窗口随之放大**（近炸触发半径不受影响——探测盒按发射方弹体自身膨胀）；命中结算、方块碰撞与弹间碰撞均按新尺寸判定（大碰撞箱导弹穿弹幕时撞上拦截弹即爆，等效被拦截）；渲染模型不受影响（渲染走模型不走 AABB）。用途：让慢速大弹（如 KD-88A 类）可以被机炮直击拦截。 | `float` | `0.0625` |
| `wind_data` | `RVP_WindData` 嵌套对象，默认创建一份禁用配置；JSON 为 `null` 时读取端同样回退为禁用对象。当前只用于 RVP 子弹药的服务器权威风漂，字段见下表。 |
| `deployment_horizontal_half_life_ticks` | 子弹药部署水平速度半衰期，单位 Tick，默认 `0`。正有限值启用分量化弹道；非正或非有限值按 0。仅由 `RVP_SubmunitionSpawner` 显式初始化的速度散布/父弹继承 X/Z 生效，包含分层圆锥径向与云心水平径向分量；Y、风偏和显式附加速度不参与该衰减。 |
| `deployment_vertical_half_life_ticks` | 子弹药部署纵向速度半衰期，单位 Tick，默认 `0`。正有限值启用分量化弹道；非正或非有限值按 0。仅由 `RVP_SubmunitionSpawner` 显式初始化的速度散布 Y 生效；重力、`payloads_velocity[1]`、风偏和其他外力不参与该衰减。 |

`altitude_drag_factor` 的运行规则：

- 缺省或 JSON `null` 时，使用下述默认大气表并在相邻锚点之间线性插值。显式配置 `{}` 可恢复全高度 `1.0`。
- 显式表仍按区间直接取值，不插值；未命中任何区间或命中非法倍率时回退 `1.0`。
- `y` 采样的是**世界坐标**，不是离地高度。
- 推力弹道会把倍率乘到 `drag_coefficient`；简化弹道会把倍率乘到 `drag`。
- 启用 `rvp_aero_steering` 时，同一倍率还用作气动转向的空气密度因子。

`altitude_max_speed_factor` 的运行规则（2026-10-10 起为节点线性插值、全曲线连续无跳变；最初版本为区间平顶取值）：

- **不存在默认分层表**：缺省、JSON `null`、显式空表或 value 非法（≤0/非有限）一律按 `1.0`，即极速平值不随高度变化。
- **节点线性插值**：每档倍率是该档**上边界**处的节点值，高度在相邻节点之间线性过渡，低于首节点取首档值——节点值即配置值（例：`{ "[[512,inf]]": 1.3, "[[256,512]]": 1.15, "[[128,256]]": 1.05, "[[-64,128]]": 0.9, "[[-inf,-64]]": 0.8 }` 在 y=−64 恰为 0.8、y=32 为 0.85、y=128 恰为 0.9、y=192 为 0.975、y=256 恰为 1.05）。
- 上界无穷的尾档：从上一节点起、按前一档宽度线性过渡到尾档值并保持（上例尾档 1.3 在 512+256=768 处达成）。
- 非法倍率档整档跳过（不产生 1.0 回退），剩余合法节点照常生效。
- `y` 采样的是**世界坐标**。
- 倍率只缩放钳制上限（`max_speed`），不影响 `min_speed` 与二脉冲触发速度；`max_speed=0`（不限制）时倍率无效果。
- 仅导弹实体运动链与虚拟弹道链消费；CCIP、火箭预测、无制导弹道不读取。虚拟态直接执行实体运动方法，阻力和极速倍率均按每刻当前世界高度读取，不在发射高度冻结。

示例：

`projectile_data` 对象片段（合并到武器的 `projectile_data` 内）：

```json
{
"altitude_max_speed_factor": { "[[-64,100]]": 0.8, "[[100,inf]]": 1.15 }
}
```


默认表为 2026-10-09 调整后的实验分层表（锚点间线性插值；此前为 10 锚点 NASA 近似表，已弃用）。低于 Y-64 固定为 `2.0`，高于 Y1000 固定为 `0.014`。

| 世界 Y 锚点 | 默认倍率 |
| ---: | ---: |
| -64 | 2.000 |
| 64 | 1.500 |
| 320 | 0.500 |
| 550 | 0.250 |
| 1000 | 0.014 |

子弹药分量化部署的速度关系为：

```text
deploymentXZ(t) = deploymentXZ(0) × 2^(-t / halfLifeTicks)
deploymentY(t) = deploymentY(0) × 2^(-t / verticalHalfLifeTicks)
totalVelocity = baseVelocity + deploymentXZ(t) + deploymentY(t) + windContribution
```

`deploymentXZ(0)` 由散布速度 X/Z 与可选母弹水平继承组成，`deploymentY(0)` 仅由散布速度 Y 组成；`gravity` 与 `payloads_velocity` 属于基础速度。碰撞、穿透等外部改速会通过上一合成速度差并入基础速度。`max_speed`/`min_speed` 钳制时四个分量同比缩放，保持下一 Tick 重组连续。基础 `drag` 只处理基础速度中的水平分量，不阻尼部署 X/Z、散布 Y 或独立风偏。

示例：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"projectile_data": {
  "velocity": 3.2,
  "has_rocket_engine": true,
  "mass": 84,
  "thrust": 7.5,
  "motor_burn_time": 90,
  "second_pulse": true,
  "second_pulse_trigger_distance": 120,
  "second_pulse_thrust": 5.2,
  "second_pulse_burn_time": 24,
  "altitude_drag_factor": {}
}
}
```

示例中的显式空表用于关闭默认高度倍率。删除 `altitude_drag_factor` 键即可启用默认大气表；配置非空表可完全覆盖默认表。

#### `wind_data` 弹体风漂

`parent_facing_reverse` 只在 RVP 子弹药生成时捕获风向：以**释放 Tick 母弹当前旋转朝向的反向**为基准并固化到子体，之后不会继续跟随母弹转向。`north:<角度>` 则在任意 RVP 弹体初始化时固化世界水平风向，因此首发弹体和子弹药均可使用。

默认未启用任何部署半衰期时，风漂保持既有总速度收敛语义。配置任一正数部署半衰期后，服务器改为维护独立风偏贡献：基础弹道、部署 X/Z、散布 Y 与风偏分别积分，风偏从零向目标速度收敛后相加，不会把初始散布速度直接拉向风速。客户端只显示同步后的权威弹道，不自行计算。

| 字段 | 类型 | 缺省值 | 归一化与生效条件 |
| --- | --- | --- | --- |
| `enabled` | boolean | `false` | 总开关；只有本字段为 `true`、方向模式有效、归一化后 `speed > 0` 且 `response > 0` 时，`RVP_WindData.isEnabled()` 才返回 true。 |
| `direction_mode` | string | `parent_facing_reverse` | 接受 `parent_facing_reverse`（忽略大小写），或 `north:<有限角度>` 固定世界水平风向。固定角以北方 `-Z` 为 0°、顺时针为正：`north:+90` 为东 `+X`，`north:-90` 为西 `-X`，±180 为南 `+Z`；角度可超出 ±360 并按周期等价。未知前缀、缺失角度、NaN/Infinity 均令风漂禁用，不迁移、不回退。 |
| `speed` | float（格/tick） | `0.1` | 目标风速；有限值取 `max(value, 0)`，NaN/Infinity 按 `0`。它是速度收敛目标，不是每 Tick 直接追加的加速度。 |
| `response` | float | `0.03` | 每 Tick 向目标风速收敛的比例，有限值钳制到 `0..1`，NaN/Infinity 按 `0`；`0` 禁用风漂，`1` 表示单 Tick 直接收敛。 |
| `vertical_factor` | float | `0` | `parent_facing_reverse` 捕获风向时保留母弹反向朝向 Y 分量的比例，有限值钳制到 `0..1`，NaN/Infinity 按 `0`。固定 `north:<角度>` 永远是水平风向，不使用本字段。 |
| `turbulence` | float（格/tick） | `0` | 每 Tick 追加到 X/Z 速度的平滑确定性扰动幅度；有限值取 `max(value, 0)`，NaN/Infinity 按 `0`。扰动由实体 UUID 与飞行 Tick 派生，同一实体可复现。 |
| `turbulence_frequency` | float（周期/tick） | `0.02` | 扰动方向的基础旋转频率；有限值钳制到 `0..0.5`，NaN/Infinity 回退 `0.02`，仅 `turbulence > 0` 时生效。实体种子会再施加 `0.85..1.15` 的稳定频率倍率，避免同批子体同步摆动。 |

扰动初始相位与频率倍率均由实体稳定种子派生。默认总速度模式仍在收敛后追加扰动；分量化部署模式则把扰动放入有界风偏目标：

```text
phase = seedPhase + 2π × turbulence_frequency × seedRateScale × flightTick
turbulenceVelocity = turbulence × (cos(phase), 0, sin(phase))
windTarget = capturedWind × speed + turbulenceVelocity
```

固定风向转换公式：

```text
angle = direction_mode 中 north: 后的顺时针角度
fixedWind = normalize(sin(angle), 0, -cos(angle))
```

典型配置：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"projectile_data": {
  "gravity": -0.045,
  "drag": 0.008,
  "wind_data": {
    "enabled": true,
    "direction_mode": "parent_facing_reverse",
    "speed": 0.11,
    "response": 0.035,
    "vertical_factor": 0.0,
    "turbulence": 0.006,
    "turbulence_frequency": 0.02
  }
}
}
```

固定东方风向只需把模式改为：

`projectile_data.wind_data` 对象片段（合并到对应风漂对象内）：

```json
{
"direction_mode": "north:+90"
}
```

#### 火箭发动机与推进回退

**何时启用推力：** `has_rocket_engine: true`，且解析后 `mass > 0`、`motor_burn_time > 0`，且推力有效（`thrust > 0` 或配置了非空 `thrust_curve`）。否则打日志并退回简化弹道。

**参数写在哪儿：**

1. 推荐全部写在 `projectile_data`。
2. 若弹体内**未写**某键，加载时 `resolvePropulsionFallback` 从武器 JSON **顶层**补全（字段名与本体 `VehicleMissileWeaponData` 相同）。
3. 弹体内**写了**的键一律以弹体为准（含写 `0` 的情况）。

`has_rocket_engine` 为 **false** 时，不跑推力积分；仍可用 `gravity` / `drag` / `constant_speed` 等简化弹道。

**推力有效时的每 tick 近似：** 先按本 Tick 解析推力与质量——`thrust(tick)` 取 `thrust_curve` 区间值或标量 `thrust`，`mass(tick)` 取变质量线性递减值或标量 `mass`——再 `Δv += lookDir * (thrust(tick)/mass(tick))`（燃烧期内）→ 二次阻力 `Δv -= 方向(v) * (drag_coefficient * |v|² / dragMass) * altitude_drag_factor`，其中 `mass(tick) < 1` 时 `dragMass = mass(tick) × 1000`，否则 `dragMass = mass(tick)`。燃尽后推力停止，阻力使用主燃烧结束时的干质量继续计算。`constant_speed` 不参与；`max_speed` / `min_speed` 仍可钳制速度。

> **单位约定（RVP 游戏单位）**：`thrust / mass` 直接作为每 tick 加速度（格/tick²），不再像本体 `MissileEntity#tickMove` 那样除以 `TICKS_PER_SECOND_SQUARED`（400）。推力、质量阶段解析与速度增量统一由 `RVP_PropulsionMath` 实现，实体链（`tickMissileMove`/`tickHitlTvMove`）、火箭弹道预测（`RVP_RocketBallistics`）与虚拟中段积分（`integrateForces`）共用，避免推进模型漂移。

**加载期归一化：** 顶层或弹体出现 `mass`/`thrust`/`motor_burn_time` 时会自动补 `has_rocket_engine: true`（若未显式配置）。

#### `rvp:machinegun` 与官方机炮弹速

`rvp:machinegun` **不走** 导弹/火箭那套推进逻辑，而是与官方 `ywzj_vehicle:cannon` 的 `BulletEntity` 一致：

- **RVP 包内请只写** `projectile_data.velocity` 作为炮口初速（与官方 `auto_cannon` 顶层 `velocity: 16` 同量级，常用 **16**）。
- 未写时，加载期会从顶层 `velocity` 自动补入 `projectile_data.velocity`；两者都未写时机枪默认 **16**，不做倍率换算。
- 每 tick：`位置 += 速度`；`速度 *= (1 - friction)`；`速度.y -= gravity`。
- `projectile_data.gravity`：取绝对值作为向下重力（与 `BulletEntity.gravity` 同号约定）。
- `projectile_data.drag`：映射为线性摩擦 `friction`（默认 **0.01**）。

`projectile_data.max_speed`、`min_speed`、`constant_speed` 对机枪**不生效**（机枪只用 `velocity` + `gravity` + `drag`）。

#### `torpedo_data` 鱼雷（`rvp:torpedo`，2026-10-06）

`torpedo_data` 写在武器 JSON 顶层，仅由 `rvp:torpedo` 消费。完整字段、单位、默认值和水中运动边界统一见[鱼雷专篇](<RVP 鱼雷武器数据模型文档.md#rvp_torpedodata>)。

出管运动仍配置 `projectile_data`；水下爆炸参数见[爆炸字段](#detonate_dataexplosion_data)，入水与水中尾迹参数见[特效字段](#18-effects_data-特效)。

鱼雷的水中控制字段均位于 `projectile_data.torpedo_data`。完整入水流程见[鱼雷运行与配置](../现状/弹体与制导/鱼雷运行与配置.md)。

| 字段 | 默认值 | 生效条件与单位 |
| --- | --- | --- |
| `water_speed` | `1.5` | 水中巡航速度，格/tick。非正值回退默认值。 |
| `water_entry_lerp_tick` | `10` | 实际入水速度过渡到水中巡航速度的时间，tick。小于等于 0 时立即使用巡航速度。 |
| `depth_damping` | `0.8` | 水中每 tick 的竖直速度保留比例，范围 0～1。 |
| `water_entry_min_depth` | `0.5` | 入水检查点位于弹体中心上方的距离，格。检查点在水中才进入水中状态。负值回退默认值。 |
| `require_aim_water` | `false` | 开启后服务器要求瞄准射线命中流体方块才允许发射。 |
| `require_aim_water_range` | `150` | 启用瞄水门时的射线距离上限，格。非正值回退默认值。 |

### 1.6 `fuse_data` 引信

| 字段 | 说明 |
| --- | --- |
| `delay_tick` | 定时引信：飞行 tick ≥ 该值时引爆；0 表示不启用。 |
| `programmable_airburst` | 可编程空爆（MCH）：按 **R（火控锁定键）** 对**弹道落点**（瞄准镜绿框处，非屏幕中心射线）测距，弹体沿弹道飞行 **测距 + `airburst_offset` 米** 时引爆；未测距或测距无效（≤`airburst_measure_min` 或 ≥`airburst_measure_max`）不触发。 |
| `airburst_offset` | 可编程空爆附加距离（米），默认 **3**（对齐 MCH「测距 + 3m」）。 |
| `airburst_measure_min` / `airburst_measure_max` | 有效测距范围（米），默认 **5** / **300**。 |
| `airburst_explosion_damage` / `airburst_explosion_radius` | 可编程空爆触发的爆炸参数；未写时使用 `detonate_data.explosion_data`。 |
| `proximity_radius` | 近炸引信检测半径（格）。正值优先；缺省或非正值时，如果爆炸组启用了 `proximity_fuze`，读取爆炸组的正半径，其余情况关闭。 |
| `proximity_fuse_tick` | 近炸解保 tick：出生后至少经过该 tick 才启用；**-1** 表示不限制。 |
| `proximity_fuse_height` | 近炸目标最低高度（格，MCH `ProximityFuseHeight`）：目标 `onGround` 或脚下该深度内有实心方块时**不触发**；默认 **20**。 |
| `proximity_fuse_anti_torpedo` | 反鱼雷近炸引信（2026-10-03，反潜深弹/反鱼雷拦截弹用），默认 **false**。开启后近炸**不受离地高度限制**（水中/贴水底目标可触发，`proximity_fuse_height` 贴地保护门旁路），且**仅鱼雷弹体**（`rvp:torpedo` 武器弹体）可触发——地面/空中目标、载具、其它弹药一律不触发。需 `proximity_radius > 0` 配合；未开启时行为与现状完全一致。 |
| `proximity_fuse_require_radar_lock` | 近炸是否要求目标为当前有效雷达锁定目标；默认 **false**（任何可伤实体均可触发，现行为）。开启后仅"发射武器站根的手动雷达锁（`RadarUnit.lockedEntity`，玩家锁定键写入）或外置雷达锁（外置雷达控制器 / AI 炮手写入）"锁定的目标可触发近炸——判定口径与 SARH 半主动照射源一致；雷达 TWS 自动跟踪与导引头自锁带来的目标**不算数**。ECM 干扰期近炸本就被诱饵干扰抑制关闭，无需重复配置。 |
| `proximity_fuse_damage` | 近炸对触发目标实体的直接伤害（MCH `ProximityFuseDamage`）；0 表示仅爆炸。 |
| `proximity_fuse_explosion_damage` / `proximity_fuse_explosion_radius` | 近炸引信触发的爆炸参数；未写时使用 `detonate_data.explosion_data`。 |
| `ground_proximity_fuse_distance` | 近地引信高度（格），默认 `0` 表示禁用。沿世界系绝对 `-Y` 检测可碰撞方块并忽略流体；会扫掠本 Tick 完整运动段，使高速弹体在撞地前的准确高度触发。建筑和树叶等有碰撞体的方块同样算地面。 |
| `ground_proximity_fuse_arm_tick` | 近地引信独立解保 tick，默认 `0`；弹体计时达到该值后才进行近地检测，不要求弹体必须下降。 |
| `detonate_on_life_end` | 生命周期结束时是否爆炸；false 时只消失。 |
| `entity_collision_safe_tick` | 实体碰撞安全引信 tick；生效期间忽略实体碰撞与实体近炸，但仍会撞地。未写时 `rvp:missile` 默认 `3`、`rvp:bomb` 默认 `20`，其它弹种默认 `0`。 |

> **反鱼雷近炸（2026-10-03）**：`proximity_fuse_anti_torpedo=true` 时触发实体收窄为仅鱼雷弹体
>（按 `weapon_kind=torpedo` 精确判），且贴地保护门（`proximity_fuse_height`）整体旁路——
>深弹可部署在水线以下等待鱼雷接近引爆。
> **近炸触发实体过滤（2026-09-13 起，无需配置）**：机枪弹丸不再触发任何 RVP 近炸引信——RVP 弹体按 `weapon_kind` 精确判 `machinegun`（同基类的导弹/火箭/航弹不受影响，"近炸拦截敌方导弹"能力保留）；本体侧按 `BulletEntity`（机炮弹专用类）精确判。干扰物（`RVP_Decoy`）、贴地目标（`proximity_fuse_height`）、已直击/已近炸目标的排除维持不变。

手动可编程空爆用 `airburst_measure_entities` 控制是否对实体碰撞箱测距（布尔值、默认 `true`）。设为 `false` 时只测方块，AHEAD 自动解算使用自己的目标链。

#### AHEAD 自动可编程空爆（`rvp:machinegun` 等）

AHEAD 由引信自动编程：母弹飞行中按“预瞄点 − `ahead_burst_offset_meters`”解出空爆距离，到点后母弹自毁并释放子弹药（开花细节由 `submunition_data` 与子弹药自身 JSON 决定）。**不在**顶层写 `ahead_data`，全部写在 `fuse_data`：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `ahead_enabled` | 是否启用 AHEAD 自动编程逻辑。 | `false` |
| `ahead_burst_offset_meters` | 相对预瞄点提前多少米开花；实际编程公式为 `programmedDistance = leadDistance - ahead_burst_offset_meters`。 | `3` |
| `ahead_require_lock` | 是否要求必须存在锁定目标且能解出预瞄圈；为 `false` 时，无法解出预瞄圈会回退到当前 `AimContext.position` 的瞄点距离。 | `true` |
| `ahead_min_ground_clearance` | 可编程空爆点的最低离地高度（米）；低于该值时取消 AHEAD 空爆，让母弹继续飞行/撞击，避免对地过强。`0` 表示不限制。 | `0` |

#### 攻顶引信（`top_attack_*`）

攻顶分两层，勿混淆：

- **弹道层** `guidance_data.top_attack_height`——决定导弹是否拉起攻顶、攻到多高（见 1.13 `guidance_data` 公用字段表）。
- **起爆层** `fuse_data.top_attack_*`（本小节）——决定**何时引爆**：向弹体正下方探测目标，探测到后起爆。

攻顶引信检测弹体正下方（世界系绝对 `-Y` 轴，**不随弹体姿态变化**）半锥角区域内的实体；命中后触发引信，复用近炸全额伤害与 `on_fuse` 子母弹链路。

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `top_attack_fuse_enabled` | 是否启用攻顶引信。 | `boolean` | `false` |
| `top_attack_fuse_distance` | 从弹体向正下方的最大检测距离（米）。 | `float` | `6` |
| `top_attack_fuse_fov` | 检测半锥角（度）：实体与正下方方向的偏移角上限。 | `float` | `25` |
| `top_attack_fuse_delay_tick` | 探测到目标后延时起爆的 tick 数；`0` = 立即触发。 | `int` | `0` |
| `top_attack_fuse_arm_tick` | 解保 tick：出生后至少经过该 tick 才启用；`0` = 不限制。 | `int` | `0` |
| `top_attack_smart_enabled` | **智能引信**（默认开启）：探测命中后不立即引爆，而是记录检测点（目标 AABB 中心），解除当前制导并改飞向「检测点正上方 ±`top_attack_smart_target_radius` 圆内、高度为触发时刻导弹高度」的目标点，到达后再引爆，缓解 `fov` 圈过大导致的偏爆。 | `boolean` | `true` |
| `top_attack_smart_target_radius` | 智能引信目标点水平随机半径（米）。 | `float` | `0.5` |
| `top_attack_smart_arrive_horizontal` | 智能引信到达判定：水平距离 ≤ 该值（米）**且**垂直高度差 ≤ `top_attack_smart_arrive_vertical` 时引爆。 | `float` | `0.5` |
| `top_attack_smart_arrive_vertical` | 智能引信到达判定：垂直高度差 ≤ 该值（米）。 | `float` | `1.0` |

> `top_attack_smart_*` 仅在 `top_attack_fuse_enabled: true` 时有意义。除两个布尔开关外，其余字段取负值时按 `0` 处理（getter 统一 `Math.max(x, 0)`）。

### 1.7 `collision_data` 直击、衰减与碰撞

| 字段 | 说明 |
| --- | --- |
| `direct_damage` | **直接命中伤害**；未写时使用武器顶层 `damage`。 |
| `direct_damage_factor` | 按目标类别缩放直击、激光与近炸直伤；见 [RVP伤害倍率与爆炸.md](../现状/弹体与制导/伤害倍率与爆炸.md)。 |
| `incendiary_data` | 可选的直击燃烧配置。对生物直击和造成有效直伤的装甲击穿生效。 |
| `damage_decay` | 伤害衰减规则数组（见下表）；`domain=distance` 相乘，`domain=angle` 分段互斥，再相乘。 |
| `living_penetration` | 可穿透的 **生物**（`LivingEntity`）数量：每穿过一只仍造成一次伤害；`0` 表示命中生物后立即引信/消失。`N` 表示除首次命中外还可再穿透 `N` 只生物（共可伤害 `N+1` 只）。 |
| `wall_penetration` | 飞行途中可 **摧毁并穿过** 的实心方块最大数量（参考本体航空炸弹逐格破块；装饰性方块如树叶/玻璃可穿过且不扣次数）；`0` 表示命中实心方块后立即结算。不可破坏方块（如基岩）会阻挡穿透。 |
| `penetration_damage_multiplier` | 每完成一次穿透后，后续命中伤害的连乘倍率（如 `0.9`：第 1 次命中满伤，穿透 1 次后第 2 次 ×0.9，再穿透 ×0.9²）。默认 `1` 不衰减。 |
| `penetration_speed_multiplier` | 每完成一次穿透后弹速的连乘倍率（如 `0.9` 表示该次穿透后速度变为原来的 0.9）。默认 `1`。 |
| `bounce` | 弹跳次数，0 表示不跳弹。 |
| `bounce_strength` | 每次弹跳后速度保留比例（如 `0.8` = 反射速度 ×0.8）。未写且 `bounce > 0` 时默认 `0.6`。 |
| `bounce_fuse_tick` | 第一次弹跳后多少 tick 自动引信（引爆或消失，取决于 `detonate_data.explosion_data.explode`）；`0` 不启用。 |
| `bounce_incidence_angle` | 入射角阈值（度）：速度方向与撞击面法线夹角 **≥** 该值时才跳弹（如 `50` = 掠射跳弹、近垂直击中不跳）；`0` 表示不限制角度。 |
| `bounce_on_vehicle` | 击中载具（`AbstractVehicle`）时是否跳弹；默认 `false`（仅对方块等地形跳弹）。 |
| `bounce_min_block_hardness` | 方块跳弹硬度下限：仅当方块 `getDestroySpeed` **严格大于** 该值时才跳弹；默认 `2.1`（如石头约 1.5 不跳、铁块约 5 可跳）。不影响载具跳弹。 |
| `hit_potion_effects` | 直击命中药水效果数组（2026-09-22，MCH `AddPotionEffect` 移植）：命中载具→对**全体乘员**满时长施加；命中普通生物→对其本体满时长施加。见下 `hit_potion_effects` 条目字段。 |

#### `incendiary_data` 子字段

| 字段 | 说明 | 默认 |
|---|---|---|
| `ignite_chance` | 有效直击触发燃烧的概率，范围 0～1。 | 0 |
| `total_damage` | 完整燃烧的基础总伤害，单位为伤害点。应用目标的直击类别倍率后，每满 20 tick 结算一份。 | 0 |
| `duration_ticks` | 持续 tick 数，至少配置 20 才会点燃。 | 0 |

重复点燃增加火焰位置和粒子，沿用首次燃烧的剩余时间和结算次数。燃烧中的载具快修以半速推进，入水熄灭。

例如，25% 概率点燃并每秒造成 30 点基础伤害，持续 3 秒，配置为 `"incendiary_data": { "ignite_chance": 0.25, "total_damage": 90, "duration_ticks": 60 }`。20、40、60 tick 各结算一次。

#### `direct_damage_factor` 子字段

| 字段 | 说明 |
| --- | --- |
| `player` | 对玩家倍率，默认 `1` |
| `living` | 对非玩家生物倍率，默认 `1` |
| `vehicle_default` | 对未单独列出的 `AbstractVehicle` 倍率，默认 `1` |
| `vehicles` | 对象：键为实体类型 ID（如 `ywzj_vehicle:rotary_wing_vehicle`），值为倍率 |

#### 载具侧 `rvp_armor_type` 装甲类型（2026-10-20）

写在**载具 JSON 顶层**（`data/rvp/vehicles/<id>.json` 的 RVP 扩展字段，非武器侧）：

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"rvp_armor_type": "ywzj_vehicle:wheeled_vehicle"
}
```

- 语义：该载具被命中时，攻击方武器的 `direct_damage_factor` 与 `explosion_damage_factor` 里
  `vehicles` 查表按**装甲类型实体 ID** 进行（`vehicles` 未列该 ID 时回落 `vehicle_default`），
  等效于"这台履带车的装甲按轮式车类别结算"。
- 生效范围：直击 / 近炸直伤 / 激光 / 武器侧爆炸倍率四条路径（查表收口
  `RVP_DamageFactor.getFactor`）。**不影响**受击侧命中箱系数、装甲（armor_min/max）、
  本车 `vehicle_explosion_damage_factor` 与 `player`/`living` 倍率。
- 值必须为合法实体类型 ID（`namespace:path`）；非法值载入时 WARN 并按未配置处理；
  未配置 = 行为与改动前完全一致。

#### 载具侧 `rvp_max_incidence_angle` 入射角上界（2026-10-21）

写在**载具 JSON 顶层**（`data/rvp/vehicles/<id>.json` 的 RVP 扩展字段，非武器侧）：

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"rvp_max_incidence_angle": 35
}
```

- 语义：命中该载具（含部件实体归并到根载具）时，入射角在**记录点**钳到
  `min(实际角, 上界)`（单位度，合法区间 [0,90]）——该载具碰撞箱的角度上界，
  替代已撤销的 ERA 全局上界 `eraMaxIncidenceAngle`。
- 生效范围：**直击角度衰减（`damage_decay` 的 `angle` 分段）、跳弹门槛判定
  （`bounce_incidence_angle`）、调试包**统一使用钳后角度——
  跳弹同样受上界约束（上界 < 跳弹阈值时该载具上不会跳弹）。
  爆炸伤害不消费入射角（2026-10-21 定版：入射角衰减仅作用于直击伤害）。
- 未配置 = 90 = 不钳制（与改动前行为一致）；方块命中不适用（恒不钳制）；
  非法值载入时 WARN 并按未配置处理。
- 与 ERA 无关：无论命中骨是否挂 ERA 都按上界钳制（是否配 ERA 骨只影响 ERA 模块消耗逻辑）。

#### `damage_decay` 规则

> **作用范围（2026-10-21 定版）**：`angle` 入射角分段**仅作用于直击伤害**；碰撞引信爆炸只吃
> `distance` 距离衰减（不再乘入射角衰减），空炸/近炸爆炸两者都不吃。

| `domain` | 说明 |
| --- | --- |
| `distance`（默认） | 已飞行距离（米）；多条**相乘**。直击伤害与碰撞引信爆炸伤害均生效。 |
| `angle` | 入射角（度）；多条**分段互斥**。**仅直击伤害生效**。 |

| `type` | 参数 | 说明 |
| --- | --- | --- |
| `constant` | `start_distance`, `end_distance`, `start_factor` | 区间内固定系数。 |
| `segmented` | `segments`: `[[起点, 系数], ...]` | 取满足 `起点 <= 采样值` 的**最后一段**系数（常用于**距离**）。 |
| `linear` | `start_distance`, `end_distance`, `start_factor`, `end_factor` | 区间内线性插值；距离衰减未写 `start_factor` 时起点为 `1`。 |
| `exponential` / `exp` | `rate`, `min_factor` | `exp(-rate × 距离)`（**距离**）。 |
| `curve` / `polynomial` | `start_distance`, `end_distance`, `start_factor`, `end_factor`, `power` | 在 `[start,end]` 上按 `t^power` 插值（**入射角**常用）。 |

30mm 低速榴弹示例（距离 + 入射角 + 跳弹）：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"collision_data": {
  "direct_damage": 30,
  "damage_decay": [
    { "domain": "distance", "type": "segmented", "segments": [[100, 0.9], [200, 0.8]] },
    { "domain": "angle", "type": "constant", "start_distance": 50, "end_distance": 60, "start_factor": 0.9 },
    { "domain": "angle", "type": "linear", "start_distance": 60, "end_distance": 70, "start_factor": 0.9, "end_factor": 0.8 },
    { "domain": "angle", "type": "curve", "start_distance": 70, "end_distance": 80, "start_factor": 0.8, "end_factor": 0.5, "power": 2 }
  ],
  "bounce": 2,
  "bounce_incidence_angle": 80
}
}
```

最终系数 = 距离衰减 × 入射角衰减 × 穿透衰减（若有）。爆炸参数写在 `detonate_data.explosion_data`（与 `direct_damage` **无关**）。

#### `hit_potion_effects` 直击命中药水（2026-09-22，MCH `AddPotionEffect` 移植）

条目字段（`RVP_PotionEffectEntry`，与 `explosion_data.potion_effects` 共用，可写多条叠加）：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `effect` | 药水注册 ID，如 `slowness` / `minecraft:poison`（缺省命名空间自动补 `minecraft:`）；无效 ID 该条静默跳过。 | 必填 |
| `duration_ticks` | 基础时长（tick）。直击按该值**满时长**施加。 | `100` |
| `amplifier` | 效果等级（0 计数：0 = 效果 I）。 | `0` |
| `targets` | 目标过滤：`all` / `players` / `hostile` / `non_allied`（排除发射者本人与其载具乘员）。 | `all` |

示例（毒镖弹：直击中毒 II + 缓速）：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"collision_data": {
  "hit_potion_effects": [
    { "effect": "minecraft:poison", "duration_ticks": 200, "amplifier": 1 },
    { "effect": "minecraft:slowness", "duration_ticks": 150 }
  ]
}
}
```

### 1.8 `effects_data` 特效

| 字段 | 说明 |
| --- | --- |
| `trajectory_particle` | 飞行轨迹粒子；默认 `minecraft:cloud`，写 `none` 可关闭。 |
| `impact_particle` | 命中粒子。空或 `minecraft:block` = MCH 默认：方块破碎粒子 + 白烟（`CLOUD`）；`none` 关闭。分布与 MCH `spawnBlockPar` 一致（破碎：`flak_particles_*`；白烟：命中点 ±1 格高斯偏移、速度 `gaussian/200`）。激光命中走 `MCH_WeaponLaser#spawnBlockPar`（无破碎，仅 cloud/smoke/flame）。 |
| `explosion_particle` | 爆炸粒子。空或 `minecraft:explosion` / `explosion_emitter` = 原版 `EXPLOSION_EMITTER` + `EXPLOSION`；`none` 仅关闭额外粒子（`VehicleExplosion` 音效/烟雾仍由本体处理）。 |
| `impact_trail_particles` | 命中瞬间补渲轨迹粒子开关，默认 `false`（字段缺省或 JSON 为 `null` 均按关闭）。弹体在命中 Tick 即死亡、飞行时间过短且从未广播过轨迹粒子时，为 true 才在命中点补一簇 `trajectory_particle`；不改变持续飞行轨迹、碰撞或伤害。 |
| `penetrate_impact_trail_particles` | 穿透后直接丢弃弹体的补渲开关，默认 `false`。开启后按轨迹粒子机制补渲，独立于普通命中开关。 |
| `flak_particles_crack` | MCH `FlakParticlesCrack`：方块破碎粒子基数（实际 +0~2），默认 10。 |
| `num_particles_flak` | MCH `NumParticlesFlak`：白烟数量，默认 3。 |
| `flak_particles_diff` | MCH `FlakParticlesDiff`：破碎粒子速度散布（步枪约 0.1，反坦克约 0.6），默认 0.3。 |
| `caliber` | 弹体口径（毫米），默认 `7.62`；RVP 炮口烟按此字段以 `45 mm` 分为灰色即时烟/白色延迟烟，殉燃炮口喷火也要求 `>=45 mm`。开启 `vehicle_impact_sparks` 后还控制命中火星的尺寸、数量与飞溅速度（视觉口径限制 1～200 mm）。不用于曳光宽度。 |
| `vehicle_impact_sparks` | 布尔值，默认 `false`。穿甲弹填 `true`，HE 等高爆弹保持 `false`；只在弹体直接命中载具表面时产生飞溅火星，无额外命中闪光，跳弹及未造成伤害的接触也触发。用命中装甲碰撞盒的表面朝向和跳弹前来弹方向采样：以反射方向为中心，正面命中散射半角 60°，擦板命中逐渐收窄到 12°，朝板内的采样方向折回板外；使用真实几何入射角，不受伤害角度上限影响。近炸、爆炸波及、地面和生物命中不触发。与 `impact_particle` 独立，不推测武器名称、ID 或爆炸能力。服务端广播到命中点 192 格内，客户端每 tick 最多新增 160 颗火星；联机时客户端和服务端须使用同版 RVP 模组。 |
| `tracer_caliber` | 曳光/弹体视觉口径（毫米），默认回退 `caliber`，再回退 `7.62`；仅 RVP 弹体 Renderer 的曳光宽度消费。 |
| `tracer_r` / `tracer_g` / `tracer_b` | **仅机枪**：曳光 `energySwirl` RGB，0–1。默认 `1` / `0.85` / `0.2`。 |
| `tracer_length_scale` | 机枪曳光长度倍率，默认 `1.0`，有效范围 `0..8`；`0` 关闭曳光长度，非法值回退 `1.0`。 |
| `wire_link_enabled` | **线导视觉线**（导弹类弹体）：导弹与发射武器站枢轴间绘制一根原版钓鱼线风格的黑色细线（客户端世界渲染，正常游戏视角可见，非实体碰撞）。默认 `false` 关闭。线缆**中段受重力下垂呈曲线**（二次贝塞尔，下垂量随线长自动增大，约线长的 8%，钳制 0.4~12 格），端点精确连接导弹与发射枢轴并实时更新。导弹失去制导时线缆**立即消失**（失制导情形包括：HITL 链路切断 `hitlLinkSevered`、RADIO 信号源链路被遮挡 `hitlLinkBlocked`、`hitlLife` 耗尽，以及引导段结束 `guidance_type` 回到 `NONE`）；导弹消失（爆炸/自毁/生命周期结束）后，残留线缆将在 **20 tick** 内渐隐消失。 |
| `particle_projectile_data` | `RVP_ParticleProjectileData` 嵌套对象，默认创建一份禁用配置；JSON 为 `null` 时读取端同样回退为禁用对象。启用后 RVP 类型化 Renderer 跳过弹体模型，由客户端实体 Tick 生成主体和路径尾迹，字段见下表。 |

#### `particle_projectile_data` 纯粒子弹体

该对象只控制客户端视觉，不参与服务器碰撞、直击、点火或爆炸判定。`enabled: true` 会使类型化 Renderer 跳过 Bedrock/fallback 模型；因此 `particle_type` 未被专用发射器识别时会出现“模型隐藏但无粒子”。当前实现仅识别稳定数据 ID `rvp:white_phosphorus`，其贴图资产位于 `assets/ywzj_rvp/textures/nuclear/particle_base.png`；数据 ID 不随资产目录改变。

| 字段 | 类型 | 缺省值 | 归一化与生效条件 |
| --- | --- | --- | --- |
| `enabled` | boolean | `false` | 纯粒子弹体总开关；为 true 时隐藏模型，并仅在 `particle_type` 被客户端专用发射器识别时生成粒子。 |
| `particle_type` | string | `""` | 粒子数据 ID；读取时去除首尾空白。当前必须写 `rvp:white_phosphorus`，空值或其他 ID 不生成主体和尾迹。 |
| `full_bright` | boolean | `true` | 主体与尾迹是否使用全亮光照；为 false 时使用环境光。 |
| `body_scale` | float | `0.4` | 主体尺寸倍率；有限值取 `max(value, 0)`，NaN/Infinity 回退 `0.4`。 |
| `body_start_scale` | float | `0` | 主体出生尺寸倍率；0 表示关闭尺寸生长并直接使用本次 `body_flicker` 目标尺寸。正有限值取 `max(value, 0)`，实际出生尺寸为 `min(body_start_scale, 目标尺寸)`，避免反向缩小；仅在 `body_lifetime_ticks >= 2` 时生效。 |
| `body_lifetime_ticks` | int（tick） | `3` | 单个主体粒子寿命，读取时至少为 `1`。寿命至少为 2 时，启用的 `body_start_scale` 会按平滑曲线增长并在最后一个可见 Tick 到达目标尺寸；主体生成频率由 `body_sample_interval_ticks` 决定，距离超过 512 格时有效采样间隔至少为 2。 |
| `body_color` | string（RGB） | `#FFC247` | 主体出生颜色；接受 `#RRGGBB` 或 `RRGGBB`，必须正好 6 位十六进制，不接受 8 位 ARGB，非法值回退 `#FFC247`。 |
| `body_end_color` | string（RGB） | `""` | 主体寿命末端颜色；空值或非法值沿用归一化后的 `body_color`，因此旧配置保持单色。有效时主体颜色按归一化年龄从 `body_color` 线性渐变至该值。 |
| `body_flicker` | float | `0.08` | 随机样本中的主体尺寸浮动比例，有限值钳制到 `0..1`，NaN/Infinity 回退 `0.08`；不改变亮度。实际主体尺寸会随位置状态保存，并成为下一 Tick 对应尾迹的出生尺寸。 |
| `body_horizontal_flicker` | float（格） | `0` | 随机样本分别为 X、Z 生成 `[-value, +value]` 的独立均匀目标偏移，主体从上一实际偏移沿平滑步进曲线移动到目标；有限值取 `max(value, 0)`，NaN/Infinity 回退 0。只改变客户端粒子坐标，Y、实体弹道、碰撞、点火和伤害不变。 |
| `body_flicker_interval_ticks` | int（tick） | `1` | 主体尺寸与 X/Z 随机目标点的刷新周期，读取时至少为 1；同时也是水平偏移从上一实际位置平滑到新目标的过渡时长。1 表示每 Tick 重抽并立即到达；增大后尺寸刷新更慢、位置移动更柔和。它不直接决定主体生成频率，颜色年龄渐变和尾迹出生率不受影响。 |
| `body_sample_interval_ticks` | int（tick） | `1` | 主体粒子的生成采样间隔，读取时至少为 1。1 表示近距离每 Tick 生成；2 表示约每秒 10 次。只降低主体出生率，不改变随机样本刷新、颜色年龄曲线或近距离尾迹每 Tick 沉积。超过 512 格时有效间隔至少为 2。 |
| `trail_enabled` | boolean | `true` | 是否在连续客户端 Tick 中把上一主体位置沉积为一个尾迹粒子；首 Tick、静止 Tick、追踪中断或距离超过 512 格时不生成。 |
| `trail_initial_extra_count` | int | `0` | 每个初段成功移动尾迹 Tick 在原始尾迹外追加的粒子数，限制为 `0..16`；0 关闭。只有连续追踪、距离不超过 512 格、弹体真实移动且尾迹启用时才生效。 |
| `trail_initial_extra_ticks` | int（有效尾迹 tick） | `0` | 初段增密覆盖的成功移动尾迹 Tick 数，限制为 `0..100`；0 关闭。首 Tick、静止、追踪中断、超距或尾迹关闭均不消耗计数。 |
| `trail_initial_spread` | float（格） | `0` | 附加点相对原尾迹点的球体积均匀散布半径，有限值限制为 `0..16`，NaN/Infinity 回退 0。0 关闭初段增密，保持单个原始尾迹且不消耗散布随机数。 |
| `trail_lifetime_ticks` | int（tick） | `24` | 单个尾迹粒子寿命，读取时至少为 `1`。 |
| `trail_lifetime_start_on_landing` | boolean | `false` | 是否把同一弹体所有尾迹的寿命起点推迟到对应主体落地。false 保持每个尾迹从出生 Tick 立即计时；true 时飞行期间冻结尾迹年龄，检测到弹体 `onGround`、碰撞结束、被移除或客户端追踪释放后统一从年龄 0 开始按 `trail_lifetime_ticks` 计时。只影响客户端粒子生命周期。 |
| `trail_hot_phase_ticks` | int（tick） | `0` | 尾迹出生后的高温火光阶段时长；读取时取 `max(value, 0)`，0 禁用并完全沿用旧颜色曲线。正值启用时按独立视觉年龄把 `trail_hot_color` 平滑混合回既有尾迹颜色，不增加粒子数。 |
| `trail_hot_color` | string（RGB） | `#FFC247` | 高温阶段出生颜色；格式规则同 `body_color`，非法值回退橙黄色 `#FFC247`。仅在 `trail_hot_phase_ticks > 0` 时可见。 |
| `trail_end_scale` | float | `0.02` | 尾迹消失尺寸倍率；有限值取 `max(value, 0)`，NaN/Infinity 回退 `0.02`。 |
| `trail_start_alpha` | float | `0.9` | 尾迹出生透明度，有限值钳制到 `0..1`，NaN/Infinity 回退 `0.9`。 |
| `trail_end_alpha` | float | `0` | 尾迹消失透明度，有限值钳制到 `0..1`，NaN/Infinity 回退 `0`。 |
| `trail_start_color` | string（RGB） | `#FFFFFF` | 尾迹出生颜色；格式规则同 `body_color`，非法值回退白色。 |
| `trail_end_color` | string（RGB） | `#FFFFFF` | 尾迹消失颜色；格式规则同 `body_color`，非法值回退白色。 |

主体尺寸与 X/Z 目标偏移组成一组随机样本。尺寸目标为 `body_scale × (1 + [-body_flicker, +body_flicker] 随机量)`；若 `body_start_scale > 0` 且寿命至少 2 Tick，单个主体从较小出生尺寸使用 `smoothstep(t)=t²(3-2t)` 长到该目标，否则直接以目标尺寸生成。X/Z 从上一实际偏移使用相同平滑曲线移动，并在 `body_flicker_interval_ticks` 周期末准确到达目标；下个周期从该实际位置继续移动，不发生目标刷新瞬间的坐标跳变。追踪 Tick 中断时从权威位置重新起步并重抽，避免复用过期位置。`body_sample_interval_ticks` 只决定哪些 Tick 真正创建主体粒子，不影响这组视觉状态的逐 Tick 更新。尾迹不再对“上一位置 → 当前位置”的线段插值补点：每个移动中的实体在上一视觉状态的实际平滑位置沉积一个原始尾迹粒子，超过 512 格不生成，因此主体降采样不会让尾迹同步断续。移动判定始终比较连续 Tick 的权威弹体位置，避免静止弹体只因 `body_horizontal_flicker` 改变而堆积假尾迹。若初段增密数量与 Tick 数均大于 0，前 `trail_initial_extra_ticks` 个成功沉积 Tick 还会在原始点周围追加 `trail_initial_extra_count` 个尾迹；半径使用 `cbrt(U) × trail_initial_spread`、方向按球面均匀采样，因此附加点在球体积内均匀分布而不堆积于球心。尾迹出生尺寸继承对应主体的随机目标尺寸，而非启用后的较小出生尺寸，再平滑过渡到 `trail_end_scale`；原始点和附加点完整复用尺寸、透明度、颜色、高温阶段、寿命、全亮和落地寿命门。启用高温阶段后，同一个尾迹粒子在出生时使用 `trail_hot_color`，并在 `trail_hot_phase_ticks` 内按 smoothstep 降低热色权重、平滑回到当时的基础颜色，因此形成贴近主体的短火光段而不增加第二层粒子。高温阶段使用不受寿命门冻结的独立视觉年龄；启用 `trail_lifetime_start_on_landing` 后，飞行期间尺寸、透明度和基础冷却曲线仍冻结，但火色会按真实客户端 Tick 正常结束。同一弹体的尾迹共享一个只弱引用弹体的客户端计时门；落地或实体结束后门永久打开并统一开始正常衰减，避免尾迹持有已移除实体。该模式不会增加每 Tick 出生率，但粒子峰值存量会额外包含全部可见飞行阶段尾迹。尺寸生长和高温阶段均不增加粒子数量。三个初段字段默认均为 0，未配置时不生成附加点且不额外消耗随机数。`trail_spacing` 与 `trail_start_scale` 均已从当前 schema 删除，旧 JSON 中的同名未知键只会被 Gson 忽略，不提供迁移或别名。

`trail_initial_extra_count`、`trail_initial_extra_ticks` 与 `trail_initial_spread` 必须同时大于 0 才启用初段增密；任一字段关闭时保持旧行为，不生成附加点也不额外消耗随机数。

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"effects_data": {
  "trajectory_particle": "none",
  "impact_particle": "none",
  "explosion_particle": "none",
  "particle_projectile_data": {
    "enabled": true,
    "particle_type": "rvp:white_phosphorus",
    "full_bright": true,
    "body_scale": 0.42,
    "body_start_scale": 0.08,
    "body_lifetime_ticks": 3,
    "body_color": "#FF8A1F",
    "body_end_color": "#FF2400",
    "body_flicker": 0.8,
    "body_horizontal_flicker": 0.15,
    "body_flicker_interval_ticks": 4,
    "body_sample_interval_ticks": 2,
    "trail_enabled": true,
    "trail_initial_extra_count": 4,
    "trail_initial_extra_ticks": 10,
    "trail_initial_spread": 0.8,
    "trail_lifetime_ticks": 26,
    "trail_lifetime_start_on_landing": true,
    "trail_hot_phase_ticks": 4,
    "trail_hot_color": "#FFC247",
    "trail_end_scale": 0.03,
    "trail_start_alpha": 0.90,
    "trail_end_alpha": 0.0,
    "trail_start_color": "#FFB52E",
    "trail_end_color": "#7A3512"
  }
}
}
```

#### 导弹原生尾焰（`missile_native_trail_*`）

导弹/火箭类弹体飞行时由本体粒子发射器生成的尾焰，可用以下字段覆盖（全部可选）：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `missile_native_trail_enabled` | 是否启用原生尾焰。 | `true` |
| `missile_native_trail_particle` | 覆盖尾焰粒子 ID（空 = 保持本体默认）。 | `""` |
| `missile_native_trail_step` | 尾焰沿弹道采样步长（格）。 | `0.5` |
| `missile_native_trail_particle_scale` | 尾焰粒子尺寸倍率覆盖（服务端广播的粒子不带尺寸，此项控制客户端缩放）。 | `null`（保持默认） |
| `missile_native_trail_particle_style` | 尾焰风格预设：`rvp_smoke`（MCHR 翻滚烟团）/ `rvp_rocket_flame`（HBM 固体发动机橙焰 + 灰白凝结云）/ `rvp_kerosene_black_smoke`（液氧煤油黑烟技术储备款）；空 = 保持本体默认。 | `""` |
| `missile_native_trail_ground_wash` | 发射段贴地烟浪：发动机燃烧且距地不足 20 格时，在弹体地面投影点生成贴地横向冲刷灰烟团。 | `null`（`rvp_rocket_flame` / `rvp_kerosene_black_smoke` 推导为开启，其余关闭） |
| `missile_native_trail_launch_boost` | 一级燃烧窗口内粒子尺寸加粗倍率：发射时全额加粗、随飞行进度线性回落到 1.0（最终尺寸 = `particle_scale` × 本倍率），只影响发射段。 | `null`（不启用） |
| `missile_native_trail_spawn_interval_tick` | 粒子生成间隔（tick）。 | `1` |
| `missile_native_trail_density_scale` | 粒子密度倍率。 | `1` |
| `missile_native_trail_offset` | 粒子相对弹体尾部的偏移距离（格）。 | `3` |
| `missile_native_trail_alpha_hold_ratio` | 凝结云 alpha 保持期占寿命的比例（`0~1`，仅 `rvp_rocket_flame`）：`alpha 保持 = min(保持期, 总寿命 × 本比例)`，保持期内 alpha 恒 0.75。`1.0` 为原始行为；调小可让浓烟提早开始淡出，同时总寿命不变。 | `null`（代码默认 `1.0`） |
| `missile_native_trail_hold_min_ticks` | 凝结云保持期保底（tick，仅 `rvp_rocket_flame`）：保持期 = `max(距发动机燃尽 tick + 20, 本值)`，保持期结束才开始淡出；调小它可显著缩短尾迹存留时间。 | `null`（代码默认 `108`） |
| `missile_native_trail_fade_ticks` | 凝结云淡出基础时长（tick，仅 `rvp_rocket_flame`）。总寿命 = 保持期 + 本值 + `[0, fade_random_ticks)`。 | `null`（代码默认 `120`） |
| `missile_native_trail_fade_random_ticks` | 凝结云淡出随机增量上限（tick，仅 `rvp_rocket_flame`）；`0` 表示该段尾迹同步消失。 | `null`（代码默认 `60`） |
| `missile_native_trail_extra_flame` | 是否追加火焰粒子。 | `true` |
| `missile_native_trail_extra_smoke` | 是否追加烟尘粒子。 | `true` |

机枪飞行曳光与本体相同：固定 `ywzj_vehicle:entity/basic_bullet` + `textures/entity/basic_bullet.png`（`effects_data.caliber` 是弹体口径，`tracer_caliber` 控制曳光宽度，`tracer_length_scale` 控制曳光长度，`tracer_*` 控制颜色）。导弹/炸弹飞行模型见 `assets/rvp/display/weapon/<id>.json`。

机枪曳光示例：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"effects_data": {
  "trajectory_particle": "none",
  "impact_particle": "minecraft:block",
  "caliber": 30,
  "tracer_caliber": 30,
  "tracer_length_scale": 1.0,
  "tracer_r": 1.0,
  "tracer_g": 0.5,
  "tracer_b": 0.1
}
}
```

常用短名：`none`、`smoke`、`flame`、`cloud`、`block`、`explosion`、`explosion_emitter`。也可写完整粒子 ID。

#### 水中尾迹（`water_trail_*`，仅 `rvp:torpedo`）

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `water_trail_particle` | 水中尾迹粒子 ID，沿弹后生成、空气中不生成。客户端本地判定入水状态，通过强制粒子通道生成；`null` 或空串关闭。粒子尺寸仍影响远距观感。 | `minecraft:bubble` |
| `water_trail_count` | 水中尾迹每 tick 粒子数量；≤0 按默认处理。 | `2` |
| `water_entry_particle` | 入水瞬间生成的水花粒子 ID；`null` 或空串关闭。 | `minecraft:splash` |
| `water_entry_sound` | 入水音效 SoundEvent ID；`null` 或空串无声，客户端本地按距离衰减。 | 空串 |

### 1.9 `detonate_data` 落点效果与爆炸

弹体在**方块命中、实体命中、引信/近炸/空爆结束**时，于落点执行爆炸与下列自定义效果（服务端）。

| 字段 | 说明 |
| --- | --- |
| `effects_before_explosion` | 为 `true`（默认）时先执行下方自定义效果再爆炸；为 `false` 时先爆炸再自定义效果。 |
| `explosion_data` | 爆炸参数（`RVP_Explosion`，继承本体 `Explosion` POJO 字段）。与 `collision_data.direct_damage` 无关。 |
| `fire_data` | 点燃空气格。`radius`：水平扩散格数（0=仅命中面邻格）；`chance`：每格概率 0–1；`soul_fire`；`on_block` / `on_entity` 是否在方块/实体命中时触发。 |
| `potion_cloud_data` | 生成原版药水云。`effect`（如 `slowness` / `minecraft:poison`）、`amplifier`、`duration_ticks`（作用于实体）、`cloud_duration_ticks`、`radius`、`radius_per_tick`、`targets`。 |
| `potion_effect_data` | 对范围内实体**直接**上 buff，不生成云；字段同上（忽略 `cloud_duration_ticks`）。 |
| `place_block_data` | 放置方块。`block`、`radius`、`chance`、`replace_mode`：`air_only` / `replaceable` / `always`。 |
| `lightning_data` | 召唤闪电。`damage`：是否造成伤害（false 为纯特效）。 |
| `ignite_entity_data` | `radius`、`seconds`（着火秒数）、`targets`。 |
| `knockback_data` | `radius`、`strength`、`targets`。 |
| `clear_plants_data` | `radius`：清除草、花、树叶等可替换植物。 |
| `hbm_effect_data` | 大威力爆炸视觉/特效（见下）。 |
| `visual_effect_data` | 当前 schema 的通用爆炸视觉配置数组；默认空，不改变旧武器行为。已注册 `rvp:thermobaric` 最小视觉工厂，支持火球、压力波、地面冲击环、马赫杆和烟云。 |

`targets`（范围类效果共用）：`living`（默认）、`players`、`hostile`、`non_allied`（排除 owner 与发射载具乘员）、`all`。

#### `detonate_data.explosion_data`

| 字段 | 说明 |
| --- | --- |
| `explode` | 是否产生爆炸效果。 |
| `damage` | 爆炸伤害。 |
| `radius` | 爆炸半径（杀伤半径，同时决定客户端视觉档位）。 |
| `rvp_nuclear_visual` | 布尔值，默认 `false`。设为 `true` 后，用本体风格蘑菇云和 HBM 折射冲击波作为主爆炸视觉，优先于 `hbm_effect_data`、`visual_effect_data` 和自动冲击波。蘑菇云按引信、水下覆盖后的杀伤半径缩放（`12 + min(半径, 200) × 0.6`，200 格后尺寸封顶，总时长 72 秒且前 6 秒保持本体起爆节奏）。实体伤害照常取 `damage` 等爆炸字段，方块按 `destroy_block`、`destroy_radius` 等字段走普通爆破。 |
| `proximity_fuze` / `proximity_radius` | 近炸回退开关和半径；`fuse_data.proximity_radius` 为正时优先，否则开关为真且此处半径为正时生效。 |
| `proximity_radius_ammo_factor` | （`fuse_data.proximity_radius_ammo_factor`，2026-10-05）对**弹药目标**的近炸触发窗口倍率：载具 AABB 动辄数格半轴而弹药 AABB 仅 1/16 格，等效触发距离几乎就是 `proximity_radius` 本身，高速交汇拦截窗口太小；弹药目标触发即无条件强制引爆（无伤害结算），本倍率只放大拦截触发窗口、不影响伤害。 | `1.0` |
| `damage_in_water` | 水下爆炸伤害（2026-10-06 鱼雷批）：水中结算时替换 `damage`，**不受水衰减**；`explosion_damage_factor` 在水下组同样生效。未写 = 复用 `damage`。 |
| `radius_in_water` | 水下爆炸杀伤半径。未写时保留原结算半径。启用方块破坏且未指定 `destroy_radius` 时，方块破坏也沿用实际结算半径，水体抗性仍参与方块判定。 |
| `destroy_block` | 是否破坏方块。 |
| `potion_effects` | 爆炸药水效果数组（2026-09-22，条目字段同 `collision_data.hit_potion_effects`，见 §1.7）：爆炸结算后对杀伤半径内全体 `LivingEntity`（含载具乘员——乘员按各自离爆心距离判定）施加，**时长按离爆心距离线性衰减到 30%**：爆心 = `duration_ticks` 满时长 → 杀伤半径（`radius`）边缘衰减到 30%（`90t` 配 300t 的例子）；缩放后不足 20 tick 不施加。`destroy_radius` 双爆炸场景只随杀伤爆炸施加一次。与 `collision_data.hit_potion_effects`（直击满时长）独立；与 `potion_effect_data`（落点范围均匀时长）互补共存。 |
| `explosion_sound` | 自定义爆炸音效事件 ID（2026-09-22，如 `rvp:114514`，需在 `sounds.json` 注册）。经默认爆炸视觉事件的 `preset_data` 通道下发客户端，替换按武器类别选择的 `mchr_explosion_*_near/far` 爆音；传播距离与音高抖动仍按原类别档案。未写 = 使用类别默认音色。 |
| `destroy_radius` | **独立地形破坏半径**（可选，`Float`，2026-09-20 新增）。三态语义：<br>• **未写（null，默认）**：继承 `radius`——单爆炸，行为与历史版本完全一致；<br>• **`0`**：不破坏地形（只伤人，`destroy_block` 视为 false）；<br>• **`> 0` 且 ≠ `radius`**：走「地形爆炸 A + 杀伤爆炸 B」双爆炸——A 按 `destroy_radius` 破坏方块（伤害 0，toml 配置 `explosion.craterDepthRules` 的弹坑深度按此半径生效），B 按 `radius` 只做实体杀伤与视觉档位（不碰方块）。`destroy_radius > radius` 时保留半径更大的本体视觉，另一发由视觉抑制机制屏蔽（`suppress_native_explosion_effect` 时两者都抑制，由视觉工厂接管）。<br>注：>32 的破坏半径走本体核爆炸批量路径（分 tick 破坏 + 烧灼转化），服务端负载显著高于 ≤32 的即时路径。<br>**强制即时路径（2026-09-20）**：RVP 弹体爆炸默认（`explosion.forceImmediateExplosionDestruction=true`，服务端配置）**不再被本体 32 阈值截断进核爆炸批处理**——任意破坏半径都走 ≤32 的即时路径（GridCollectionTask + 单 tick 即时破坏，无烧灼方块替换、无跨 tick 服务端持续负载，表现为单 tick 一次性 hitch）；本体的爆炸与其它 mod 不受影响，配置改 false 恢复本体阈值行为。 |

9M723 示例（杀伤 64、地形爆破 33）：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"detonate_data": {
  "explosion_data": {
    "explode": true,
    "damage": 2400,
    "radius": 64,
    "destroy_block": true,
    "destroy_radius": 33
  }
}
}
```

燃烧弹示例（先点火再小爆炸）：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"detonate_data": {
  "effects_before_explosion": true,
  "explosion_data": {
    "explode": true,
    "damage": 8,
    "radius": 0.8,
    "destroy_block": false
  },
  "fire_data": { "radius": 2, "chance": 0.85 },
  "ignite_entity_data": { "radius": 2.5, "seconds": 6, "targets": "living" }
}
}
```

#### `detonate_data.smoke_screen_data` 爆心烟幕

对象省略时关闭。配置后在实际爆炸结算时于爆心生成一次 RVP 烟幕，沿用烟幕的红外遮蔽逻辑。

| 字段 | 默认值 | 生效条件与单位 |
| --- | --- | --- |
| `size` | `5` | 云团各轴的完整边长，单位格。必须为有限正数。 |
| `lifetime_tick` | `80` | 自爆炸起算的存续时间，单位 tick。非正值关闭。 |

#### `rvp_nuclear_visual` 的附加火场与声音

启用 RVP 核爆后，服务端在地形破坏完成后，以最终杀伤半径的一半为水平半径采样地表。128 格和 170 格两档对应 64 格和 85 格的火场。只使用已加载区块，按碰撞面高度落在弹坑、半砖或坡地上。水下起爆、流体表面以及与爆心高差超过火场半径的地表不生火。

火场持续 200 tick，接触点燃概率为 100%。每轮燃烧持续 100 tick，每 20 tick 结算一次，基础总伤害为 50。目标倍率沿用 250-1，轮式、舰船、固定翼和旋翼为 10 倍，履带为 4 倍，其他为 1 倍。上述数值暂时写在代码中。与 `napalm_data` 同时配置时只生成核爆火场。核爆使用项目内已有的 HBM 核爆声 `ywzj_rvp:nuclear_explosion`，按距离延迟播放一次。

#### `detonate_data.napalm_data` 地面火场

炸弹实际爆炸时生成一次火场。范围是以爆心为中心的水平圆盘，半径优先读取 `area_radius`，缺省使用本次爆炸实际结算半径。只采样已加载区块中爆心高度以下 16 格内的第一层碰撞面，水及其它流体不承载火场。

| 字段 | 说明 |
|---|---|
| `area_radius` | 地面火场和接触点燃的半径，单位格，取值大于 0 至 64。缺省继承本次爆炸实际半径，超出范围关闭火场。爆炸伤害和方块破坏仍由 `explosion_data` 单独配置。 |
| `area_duration_ticks` | 火场时长，缺省为 0，表示关闭。上限为 12000 tick。 |
| `burn` | 复用 `collision_data.incendiary_data` 的 `ignite_chance`、`total_damage` 和 `duration_ticks`。每 20 tick 结算一次燃烧，复用爆炸配置中的目标类别倍率，水中熄灭。 |

生物脚底或载具底部实际接触地表才可点燃。燃烧期间重复接触不会增加一次燃烧的持续时间或伤害次数。火场仍在时，上一轮燃烧结束后可重新点燃。配置点燃概率时，每次连续停留只对失败的结果掷一次，离开后重新进入可再掷。地面火附着在车底，无穿透命中部位时只扣整车血量。

火场视觉使用爆心火星和持续地表火焰，取代默认 MCHR、HBM 和爆炸冲击波。服务端向最多距火场边缘 1024 格的玩家发送地表快照，客户端按距离降低密度并逐步放大火焰。

```json
{
  "detonate_data": {
    "explosion_data": { "explode": true, "radius": 12, "damage": 0, "destroy_block": false },
    "napalm_data": {
      "area_duration_ticks": 160,
      "burn": { "ignite_chance": 1.0, "total_damage": 30, "duration_ticks": 60 }
    }
  }
}
```

此例的地面火场持续 8 秒。点燃一次后每秒造成 10 点基础燃烧伤害，持续 3 秒。

#### `detonate_data.hbm_effect_data` 大威力爆炸特效

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `enabled` | 总开关。 | `false` |
| `real_explosion` | 真实爆炸预设：`none`（默认）/ `vnt`（HBM 标准爆炸，自带视觉特效）/ `nuclear`（核爆）。 | `none` |
| `visual_preset` | 视觉特效预设：`none`（默认）/ `nuclear`（或 `nuke`，蘑菇云）/ `shell`（小规模爆炸）/ `bomb`（大规模爆炸）。 | `none` |
| `visual_scale` | 视觉规模倍率（≥0.1）。 | `1.0` |
| `visual_density` | 粒子密度（0.1–1.0）。 | `1.0` |
| `visual_backend` | 视觉后端：`auto` / `hbm` / `rvp`。 | `auto` |
| `visual_sound` | 是否播放视觉特效音效。 | `true` |
| `suppress_native_explosion_effect` | HBM 分组当前仅声明此字段。生产侧按 HBM 效果是否成功应用，以及通用视觉项的结果决定是否屏蔽本体视觉。 | `true` |
| `nuclear_sound` / `nuclear_flash` / `nuclear_shake` | 核爆音效 / 闪光 / 屏幕震动。 | `true` |
| `effect_yield` | 当量（≥0）。 | `0.0` |
| `spawn_frag` | 是否抛撒破片。 | `false` |
| `white_phosphorus` | 白磷燃烧效果。 | `false` |
| `chlorine_yield` | 氯气当量（>0 启用）。 | `0.0` |
| `destroy_block` | 是否破坏方块。 | `true` |

##### `detonate_data.hbm_effect_data` 视觉数值推导公式（现网生效值，2026-09-03）

`visual_preset` 的几何/数量参数由 `visual_scale`（几何缩放）与 `visual_density`（数量密度，0.1–1.0）在桥接层（HBM 后端）与自研回退后端以**同一公式同步推导**（两后端铁律一致）。以下均为现网生效公式与钳制区间：

| 参数 | 公式 | 钳制区间 | 生效档位 |
| --- | --- | --- | --- |
| `shellCloudCount` 烟团数 | round(10 × density) | [4, 80] | shell |
| `shellCloudScale` 烟团尺寸 | 2.0 × scale | [0.4, 16] | shell |
| `shellCloudSpeed` 烟柱速度 | 0.5 × scale（线性） | [0.15, 4] | shell |
| `shellDebrisCount` 碎屑数 | round(15 × density) | [0, 120] | shell（保持原样，不随 scale 缩） |
| `bombCloudCount` 烟团数 | round(30 × density) | [8, 180] | bomb（仅受 density，不随 scale 缩） |
| `bombCloudScale` 烟团尺寸 | 6.5 × scale | [1, 32] | bomb |
| `bombCloudSpeed` 烟柱速度 | 2.0 × scale（线性） | [0.35, 6] | bomb |
| `bombWaveScale` 冲击波 | 97.5 × scale（=65×1.5，2026-09-03 放大 1.5 倍） | [12, 330]（同比例放大） | bomb |
| `bombDebrisCount` 碎块数 | round(25 × scale × density) | [2, 160] | bomb |
| `bombDebrisSize` 碎块边长 | round(16 × scale) | [4, 64] | bomb |
| `bombDebrisRetry` 簇填充重试 | 固定 50（不随 scale/density 缩） | — | bomb |
| `bombDebrisVelocity` 碎块抛速 | 1.25 × √scale（保留 sqrt） | [0.2, 4] | bomb |
| `bombDebrisHorizontalDeviation` 碎块水平散布 | 3.0 × scale | [0.5, 12] | bomb |
| `bombSoundRange` 音域 | 350 × scale（线性） | [80, 800] | bomb |
| `shellSoundRange` 音域 | 200 × scale（线性） | [60, 600] | shell |

公式说明：
- 烟柱速度与音域采用**线性** scale（原 √scale 会拉细烟柱，线性缩放才保持烟柱高宽比恒 ≈4.4）；
- 碎块抛速**保留 √scale**（碎块为固定重力无摩擦弹道，射程 ∝ v²/g，sqrt 缩放才能等比缩小抛物线）；
- 碎块采样重试固定 50（控制簇内部填充密度，属"簇质量"而非"数量/尺寸"，不随 scale 缩放）；
- **`bombDebrisCount` 新公式（2026-09-03 修订）**：由原 `round(25 × density)` 改为 `round(25 × scale × density)`，同时受 scale 钳制（几何越小碎块越少），下限 2 避免为 0；烟团数与 shell 碎屑数维持原公式不变。例：`visual_scale=0.3`、`visual_density=1.0` 时碎块数 = round(7.5) = 8。

生效条件：`visual_preset` 实际生效（经 `RVP_HbmEffectBridge.apply` / `RVP_HbmVisualService`）时，上述公式才参与推导；`real_explosion = vnt` 时其自带视觉，`visual_preset` 不生效。

#### `detonate_data.visual_effect_data[]` 通用爆炸视觉

2026-10-24 新增类型 `rvp:wilson_mach_shockwave`：复用下表通用字段，无新 JSON 键；至少广播 8192 格且云量不随距离减少，默认 220 tick、384 云团，完整威尔逊效果同时最多 4 个，普通纯冲击前沿同时最多 16 个。配置示例、尺寸上限与测试命令见 [威尔逊云与马赫杆现状](../现状/渲染与声音/威尔逊云与马赫杆冲击波.md#3-武器配置与预算)。

该数组只选择视觉算法和表现参数，不改变 `explosion_data` 的伤害、最终半径或方块破坏。不得使用武器 ID 判断效果类型。单项 `preset_data` 规范化后的 UTF-8 载荷不得超过 8 KiB；非法或超限配置会放弃自定义视觉并保留本体普通爆炸视觉。

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `enabled` | 启用该项；还要求 `effect_type` 是合法资源 ID。 | `false` |
| `effect_type` | 客户端效果工厂类型，如 `rvp:thermobaric`。 | 空 |
| `preset` | 客户端预设资源 ID；工厂不识别时由工厂回退。 | `rvp:default` |
| `scale` | 视觉尺寸倍率；接受非负有限值，不设业务上限。 | `1.0` |
| `density` | 服务端视觉密度倍率；接受非负有限值，不设业务上限，具体温压粒子数量仍不会突破对应 `max_*` 配置。 | `1.0` |
| `duration_ticks` | 整个视觉实例的结束时间/总寿命覆盖（tick，从事件起点计）；`-1` 使用预设中最晚的阶段结束时间，非负整数直接覆盖，`0` 表示不创建可见实例。 | `-1` |
| `broadcast_range` | 同维度网络广播距离（格）；负值按 0，非有限值回退默认。 | `8192.0` |
| `sound` / `flash` / `shake` | 是否允许声音、闪光、镜头震动；客户端设置仍可进一步关闭。 | `true` |
| `suppress_native_explosion_effect` | 视觉事件成功发布后是否屏蔽本体普通爆炸视觉；不影响伤害与方块破坏。 | `true` |
| `suppress_rvp_default_explosion` | 屏蔽 RVP 内置默认爆炸视觉（`rvp:mchr_explosion`），该武器改走本体爆炸视觉。读取不受 `enabled` 门控——条目可只作屏蔽标记存在（不配 `effect_type`）。 | `false` |
| `experimental` | 当前视觉事件的类型化实验配置对象；缺失或为 `null` 时所有实验均关闭。它与 `preset_data` 同级，不属于预设 schema。 | `{}` |
| `preset_data` | 与 `preset` 相同 schema 的稀疏 JSON 覆盖；由对应客户端工厂类型化校验。 | `{}` |

`experimental` 当前接受以下字段：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `dynamic_particle_budget` | 实验性动态粒子预算。当前仅 `effect_type: "rvp:thermobaric"` 消费；为 `true` 时火球、粒子凝结云和后燃烟云按各自几何覆盖面积与实际 billboard 有效面积求出饱满所需数量，再受 `density`、对应 `max_*` 和距离 LOD 钳制。地面冲击环与马赫杆是顶点几何，不参与 billboard 覆盖率预算。其它视觉类型忽略该字段。 | `false` |

##### `rvp:thermobaric` / `rvp:thermobaric_standard` 温压预设字段

客户端先按 `preset` 读取同名资源预设，缺失时依次回退标准资源预设与内建默认值，再应用武器 `preset_data` 中通过校验的覆盖项。`enabled`、`effect_type`、`preset` 分别默认 `false`、空、`rvp:default`。未知字段或类型、范围错误的字段会单独回退，不影响同一对象内其他合法覆盖。顶层 `scale`、`density`、`duration_ticks` 仍拥有更高优先级。

| 字段 | 说明 | 内建默认值                                                                   |
| --- | --- |-------------------------------------------------------------------------|
| `core_color` / `flame_color` / `smoke_color` | 点火核心、主火球/早期云团、后期烟云的 `#RRGGBB` 颜色。 | `#FFE0B0` / `#FF6820` / `#332A27`                                       |
| `show_core` / `show_dust_ring` / `show_cloud` | 分别控制主火球、地面冲击环与马赫杆、后燃烟云是否显示；`show_dust_ring` 字段名保留历史兼容性。每项均独立生效。 | 均为 `true`                                                               |
| `show_pressure_wave` | 是否显示压力波光学球壳。 | `false`                                                                 |
| `show_condensation_cloud` | 是否显示使用 `WHITE_TEXTURE` 双层球壳实现的凝结云墙；与粒子凝结云独立。 | `false`                                                                 |
| `show_condensation_cloud_particles` | 是否显示仅使用 `PARTICLE_TEXTURE` billboard 实现的粒子凝结云；与球壳凝结云独立。 | `true`                                                                  |
| `condensation_cloud_particle_max_count` | 完整视觉密度下粒子凝结云允许显示的最大粒子数量；接受非负整数、不设业务上限，实际数量还会乘以顶层 `density` 并受 `thermobaric_lod` 下调。 | `768`                                                                  |
| `condensation_cloud_particle_scale` | 粒子凝结云的贴图尺寸缩放倍率；接受非负有限值，不设业务上限。 | `6.0`                                                                   |
| `condensation_cloud_particle_spawn_thickness_factor` | 粒子凝结云在 start tick 的墙体厚度倍率；接受非负有限值、不设业务上限。厚度按 `visualRadius × lerp(formationProgress, 1.25 × factor, 0.12)` 计算，只改变起始厚度，full tick 及以后恢复原有厚度；不影响数量、贴图尺寸、扩张、裁切、淡出、寿命或可选凝结云球壳。 | `1.0` |
| `thermobaric_lod` | 温压火球、粒子凝结云、地面冲击环/马赫杆、后燃基础云团和连接粒子共用的嵌套四档距离 LOD；地面冲击几何按档位降低环的分段数。结构见下表。压力波和可选白色凝结云球壳不受其影响。 | 见下表 |
| `condensation_cloud_cut_speed_factor` | 粒子凝结云与可选凝结云球壳在 full tick 后从当前球体 Y 轴最高点向下连续裁切的速度倍率；接受非负有限值、不设业务上限。`0` 关闭裁切，`1.0` 恰好在派生阶段结束时裁切至最低点；只改变裁切进度，不改变径向速度、淡出或寿命。 | `0.75` |
| `pressure_wave_fade_speed_factor` | 压力波光学球壳、粒子凝结云与可选凝结云球壳从 full tick 到派生结束 tick 的线性淡出速度倍率；接受非负有限值、不设业务上限。`0` 不启用线性淡出，`1.0` 恰在派生结束 tick 淡至透明，大于 `1.0` 提前淡完，`0..1` 只完成部分淡出；不改变径向速度、裁切或寿命。 | `0.0` |
| `max_clouds` | 完整视觉密度下三层基础后燃烟云允许生成的最大云团数量；接受非负整数，不设业务上限。为保证爆心覆盖层与中心上升层连续，客户端可基于固定锚点派生额外连接粒子，派生数量最多为基础烟云数的四分之一且绝不超过 64，不计入本字段。 | `1024`                                                                   |
| `max_fireball_clouds` | 完整视觉密度下温压火球允许生成的最大团状云数量；接受非负整数，不设业务上限。 | `150`                                                                   |
| `max_dust_segments` | 完整视觉密度下地面冲击几何允许使用的最大方向采样/环段数量；接受非负整数，不设业务上限。字段名保留历史 dust_ring 兼容性。 | `425`                                                                   |
| `dust_ground_radial_samples` | 地面冲击环和马赫杆沿扩散半径预采样的地表层数；接受非负整数，不设业务上限，`0` 关闭地表采样。 | `9`                                                                     |
| `pressure_rings` / `pressure_segments` | 压力波及凝结云球壳的纬向/经向细分数；接受非负整数，不设业务上限，任一为 `0` 时不提交球壳。 | `16` / `32`                                                             |
| `core_start_tick` / `core_full_tick` / `core_fade_duration_ticks` | 主火球的绝对开始时刻、完整成形时刻、完整成形后到消失的持续时间（tick）；均接受非负整数，不设业务上限。 | `0` / `20` / `40`                                                        |
| `pressure_wave_start_tick` / `pressure_wave_full_tick` | 球形压力波、粒子凝结云与可选凝结云球壳的绝对开始、完整成形时刻（tick）；均接受非负整数、不设业务上限。派生阶段时长自动等于成形时长，结束 tick 为 `full + (full - start)`。两种凝结云从开始到 full tick 匀速扩张，随后保持相同径向速度继续外扩，结束半径为 full tick 半径两倍；压力波光学球壳共用派生寿命并保留其独立扩张表现。是否线性变淡由 `pressure_wave_fade_speed_factor` 控制。 | `10` / `25` |
| `dust_ring_start_tick` / `dust_ring_full_tick` | 地面冲击环和马赫杆的绝对开始时刻，以及环到达 `dust_radius_factor` 配置半径并立即开始消散的时刻（tick）；均接受非负整数、不设业务上限。环从开始到 full tick 匀速扩张，之后以相同径向速度继续外扩并线性变淡；消散时长自动等于成形时长，结束时半径为 full tick 半径的两倍。地面高度按爆心中心 X/Z 的碰撞地表采样；爆心离地高度不超过 20 格时允许生成，超过 20 格时直接跳过地表采样、环段创建和两种几何绘制。20 格阈值由代码字段 `RVP_ThermobaricEffectInstance.MAX_DUST_RING_AIRBORNE_HEIGHT`（`20.0F`）控制，不属于 `preset_data` JSON schema；客户端暂时无法识别地面时保留原行为。 | `10` / `25`                                                       |
| `cloud_start_tick` / `cloud_full_tick` / `cloud_fade_duration_ticks` | 后燃烟云的绝对开始时刻、开始消散时刻、开始消散后到消失的持续时间（tick）；大型云团从 `cloud_start_tick` 到 `cloud_full_tick + cloud_fade_duration_ticks` 共用一条连续动画时钟，持续上升、翻滚、卷吸和平流。`cloud_full_tick` 仅启动独立淡出进度：稳定径向层级最外侧的云团先向外扩散和变淡，随后逐层向内，淡出结束时全部消失。均接受非负整数、不设业务上限，顶层 `duration_ticks>=0` 可覆盖实例寿命。 | `0` / `90` / `140`                                                       |
| `cloud_color_change_start_tick` / `cloud_color_change_end_tick` | 后燃烟云从 `flame_color` 向 `smoke_color` 线性变色的绝对开始、结束时刻（tick）；开始前保持火焰色，结束后保持烟色。均接受非负整数、不设业务上限；结束早于开始时钳制为开始时刻并立即变色。 | `30` / `85` |
| `pressure_radius_factor` | 压力波与凝结云在 `pressure_wave_full_tick` 时相对最终爆炸半径的半径倍率；接受非负有限值，不设业务上限。凝结云派生结束时半径为该半径的两倍。 | `3.5`                                                                   |
| `dust_radius_factor` | 地面冲击环最大半径相对最终爆炸半径的倍率；接受非负有限值，不设业务上限。字段名保留历史 dust_ring 兼容性。 | `5.0`                                                                   |
| `cloud_radius_factor` | 烟云横向半径相对最终爆炸半径的倍率；接受非负有限值，不设业务上限。高倍率造成爆心覆盖层与中心上升层实际分离时，客户端按几何间隙自动生成粒子连接链，不按武器 ID 或固定倍率阈值分支。 | `1.7`                                                                   |
| `cloud_rise_factor` | 后燃烟云最终最高升起高度相对最终爆炸半径的直接倍率；接受非负有限值、不设业务上限，配置值本身不钳制到 `0..1`。实际高度为最终爆炸半径乘该字段，再乘独立且限制在 `0..1` 的内部完成度；例如 `5.0` 表示最高五倍半径。高倍率下中心上升层仍必须通过自动派生粒子与爆心覆盖层保持连续。 | `1.5`                                                                   |
| `cloud_rise_speed_factor` | 后燃烟云竖直基础升起速度的无量纲倍率；接受非负有限值、不设业务上限。大于 `1.0` 时更早到达高度上限，小于 `1.0` 时可能在消失前未到顶，`0` 停止基础升起；不改变淡出、变色或寿命。 | `12.0` |
| `cloud_roll_speed_factor` | 后燃烟云翻滚、卷吸、连续湍流及水平平流速度的无量纲倍率；接受非负有限值、不设业务上限。空间包络完整后周期相位仍继续推进，`0` 冻结对应运动；不改变基础升起、淡出、变色或寿命。 | `1.0` |
| `near_sound` / `far_sound` / `tail_sound` | 近音、远音、尾音资源 ID。24 格内主音立即播放，更远按 `ceil(distance / 17.15)` tick 延迟；`distance <= max(24, 4 × visualRadius)` 选择近音，否则选择远音。尾音从主音实际播放起按事件 seed 确定性延迟 3–6 tick。声音使用动态可变范围事件，因此资源包可直接覆盖或提供自定义 ID。 | `rvp:thermobaric_near` / `rvp:thermobaric_far` / `rvp:thermobaric_tail` |

`thermobaric_lod` 使用以下嵌套结构：

| 路径 | 说明 | 默认值 |
| --- | --- | --- |
| `near.max_distance` | 近档最大爆心距离（格），接受非负有限值；边界距离属于近档。 | `512.0` |
| `near.particle_ratio` | 近档粒子保留比例，范围 `0..1`。 | `1.0` |
| `medium.max_distance` | 中档最大爆心距离（格），接受非负有限值；边界距离属于中档。 | `756.0` |
| `medium.particle_ratio` | 中档粒子保留比例，范围 `0..1`。 | `0.7` |
| `far.max_distance` | 远档最大爆心距离（格），接受非负有限值；边界距离属于远档。 | `1024.0` |
| `far.particle_ratio` | 远档粒子保留比例，范围 `0..1`。 | `0.35` |
| `beyond.particle_ratio` | 超过 `far.max_distance` 后无上界档位的粒子保留比例，范围 `0..1`。 | `0.0` |

`preset_data` 可以只覆盖一个档位或一个子字段；其余值继续继承所选 preset。合并后距离自动规范化为 `near <= medium <= far`，粒子比例自动规范化为 `near >= medium >= far >= beyond`。未知档位、未知子字段、错误类型或非法范围只回退对应局部字段，不影响同对象内其它合法值。各粒子组按完整数量乘当前档比例计算目标数量，正比例且原数量非零时至少保留一个；LOD 在粒子姿态计算、透明排序和顶点提交前生效。

`experimental.dynamic_particle_budget` 默认为 `false`，关闭时严格使用上述原有完整数量与 LOD 逻辑。显式开启后先按 `capacity = min(max_*, round(max_* × density))` 得到火球、粒子凝结云和后燃烟云的粒子容量。客户端资源重载时从实际 `particle_base.png` 按 `Σ(alpha / 255) / pixelCount` 计算贴图有效覆盖率；当前内置贴图为 `116 / 256 = 0.453125`，读取失败回退该值。单个 billboard 的有效面积为 `(2 × halfSize)² × textureCoverage`；实现按稳定候选顺序累计实际有效面积，取满足 `geometryArea × overlapFactor` 的最短前缀，再依次受容量和距离 LOD 钳制。地面冲击环和马赫杆使用独立的顶点几何分段逻辑，不读取该贴图覆盖率；固定火球核心以 `3` 为容量且仅在实验开启时应用 `density`。

三类粒子几何模型分别为：粒子凝结云使用未裁切可见球面 `4πr² × (1 - cutProgress)`，重叠系数 `2.50`，粒子实际尺寸包含 `condensation_cloud_particle_scale`；火球以实际核心外包半径计算 `4πr²`，重叠系数 `1.50`；后燃云以最大水平包络半径 `a` 与垂直半包络 `b` 计算 `π × a × max(a,b)`，重叠系数 `3.00`。凝结云在 full tick 后继续随外扩和裁切重算；火球与后燃云冻结 full tick 的面积需求。地面冲击环和马赫杆不进入粒子覆盖率预算，按独立的几何分段数绘制；后燃云仍优先保留连接锚点，派生连接粒子不计入 `max_clouds`。

阶段 C 客户端资源与反馈规则：客户端资源包可在 `assets/<namespace>/visual_effects/*.json` 提供稀疏预设，例如 `rvp:thermobaric_standard` 对应 `assets/rvp/visual_effects/thermobaric_standard.json`。字段按“内建安全默认值 < 资源预设 < 武器 `preset_data` < 顶层 `sound`/`flash`/`shake` 开关 < 客户端性能与无障碍上限”合并；F3+T 重载后只影响新建实例，已有实例继续持有旧快照。未知、缺失或完整解析失败的预设回退内建标准值，单个非法字段只回退该字段。

`ywzj_rvp-client.toml` 的 `[thermobaric]` 配置如下。质量只影响创建实例时生成的粒子列表，压力波与球壳不受影响；活动实例不会因运行中改档而重建。声音与反馈倍率在触发或渲染时读取，三项互相独立，`0` 即关闭。

| 客户端配置项 | 说明 | 默认值 |
| --- | --- | --- |
| `thermobaricQuality` | `LOW` / `MEDIUM` / `HIGH` 分别将作者粒子密度乘以 `0.50` / `0.75` / `1.00`；不会增强作者预算。 | `HIGH` |
| `thermobaricSoundVolume` | 温压声音音量倍率，范围 `0..1`。 | `1.0` |
| `thermobaricFlashIntensity` | 立即闪光强度倍率，范围 `0..1`。 | `1.0` |
| `thermobaricShakeIntensity` | 声波抵达后镜头震动强度倍率，范围 `0..1`。 | `1.0` |

主火球和后燃烟云的消失时刻等于 `*_full_tick + *_fade_duration_ticks`。压力波与两种凝结云的结束时刻为 `pressure_wave_full_tick + (pressure_wave_full_tick - pressure_wave_start_tick)`；地面冲击环和马赫杆同样使用 `dust_ring_full_tick + (dust_ring_full_tick - dust_ring_start_tick)`。对应 `full_tick <= start_tick` 时没有有效移动周期，不绘制该阶段。若其它阶段的 `*_full_tick` 早于对应 `*_start_tick`，客户端会把阶段切换时刻钳制到开始时刻；其中后燃烟云的 `cloud_full_tick` 仅表示开始消散。不接受旧版结束时间/总持续时间键。

主火球在 `core_full_tick` 后由外向内线性变灰、轻微内敛收缩并线性降低透明度；地面冲击环为白色，从生成到消失持续线性变窄，并在 `dust_ring_full_tick` 后立即以原速度继续外扩和线性变淡，不使用随机径向加速；马赫杆与冲击环共用生命周期并从环边缘向上淡出。压力波光学球壳在 `pressure_wave_full_tick` 后继续使用服务端同步种子生成的稳定随机漂移参数。粒子凝结云与可选球壳在 full tick 前后保持同一径向速度；三者共同按 `pressure_wave_fade_speed_factor` 决定是否及多快线性淡出，默认 `0` 时保持透明度，并按 `condensation_cloud_cut_speed_factor` 共用自顶向下裁切边界。后燃烟云从开始到消失持续上升、翻滚、卷吸和平流，并分别使用 `cloud_rise_speed_factor` 与 `cloud_roll_speed_factor` 缩放两类运动时钟；`cloud_full_tick` 始终启动按稳定径向层级从外向内传播的淡出，实验性动态预算开启时还冻结该时刻按云团最大视向轮廓计算出的覆盖需求，但仍不切换运动曲线。凝结云先于其它温压子效果提交，避免近距离观察时外层透明云错误覆盖其它特效，同时仍遵守世界几何的深度遮挡。

爆心覆盖层与中心上升层会从基础云团中按角度、径向距离和原始索引确定一对跨帧固定锚点。若锚点当前 billboard 已重叠则不追加粒子；若存在实际三维间隙，则沿中心线派生连接粒子，并在达到内部数量上限时扩大粒子尺寸以维持连续覆盖。该行为没有新增 JSON 字段，不改变伤害、寿命、颜色或原三层运动曲线。

温压弹配置示例
武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"detonate_data": {
        
  "visual_effect_data": [
  {
    "enabled": true,
    "effect_type": "rvp:thermobaric",
    "preset": "rvp:thermobaric_standard",
    "scale": 1.0,
    "density": 1.0,
    "duration_ticks": -1,
    "broadcast_range": 1536.0,
    "sound": true,
    "flash": true,
    "shake": true,
    "suppress_native_explosion_effect": true,
    "experimental": {
      "dynamic_particle_budget": false
    },
      "preset_data": {
        "core_color": "#FFE0B0",
        "flame_color": "#FF6820",
        "smoke_color": "#332A27",
        "max_fireball_clouds": 150,
        "max_clouds": 1024,
        "condensation_cloud_particle_max_count": 768,
        "condensation_cloud_particle_scale": 6.0,
        "condensation_cloud_particle_spawn_thickness_factor": 1.0,
        "thermobaric_lod": {
          "near": {
            "max_distance": 512.0,
            "particle_ratio": 1.0
          },
          "medium": {
            "max_distance": 756.0,
            "particle_ratio": 0.7
          },
          "far": {
            "max_distance": 1024.0,
            "particle_ratio": 0.35
          },
          "beyond": {
            "particle_ratio": 0.0
          }
        },
        "condensation_cloud_cut_speed_factor": 0.75,
        "core_start_tick": 0,
        "core_full_tick": 20,
        "core_fade_duration_ticks": 40,
        "cloud_color_change_start_tick": 30,
        "cloud_color_change_end_tick": 85,
        "pressure_wave_start_tick": 10,
        "pressure_wave_full_tick": 25,
        "pressure_wave_fade_speed_factor": 0.0,
        "dust_ring_start_tick": 10,
        "dust_ring_full_tick": 25,
        "max_dust_segments": 425,
        "cloud_start_tick": 0,
        "cloud_full_tick": 90,
        "cloud_fade_duration_ticks": 140,
        "pressure_radius_factor": 3.5,
        "dust_radius_factor": 5,
        "cloud_radius_factor": 1.7,
        "cloud_rise_factor": 1.5,
        "cloud_rise_speed_factor": 12.0,
        "cloud_roll_speed_factor": 1.0
      }
    }
  ]
}
}
```

##### `rvp:mchr_explosion` 内置默认爆炸（MCHR 风格）

RVP 武器（机枪/火箭/导弹/炸弹）爆炸的**默认视觉**，不需要任何 `visual_effect_data` 配置即生效。服务端 `RVP_DefaultExplosionVisualService` 在 `RVP_BaseBullet.triggerExplosion` 默认路径广播 `effectType = rvp:mchr_explosion`，客户端 `RVP_DefaultExplosionEffectFactory`（注册 `rvp:mchr_explosion`）消费。

默认爆炸音也由该客户端事件驱动：事件内部携带类型化 `weapon_kind`，客户端按 `MACHINEGUN` / `ROCKET` / `MISSILE` / `BOMB` 选择独立声音事件，再根据听者距离选择近音或远音。24 格内立即播放，超过 24 格后按 343 格/秒计算声波抵达延迟；非爆炸型类别按爆炸半径回退到火箭或导弹档案。该内部参数不对载具包开放，也不使用武器 ID 判断。

**自定义爆炸音效（2026-09-22）**：`detonate_data.explosion_data.explosion_sound`（音效事件 ID）是唯一开放的事件 `preset_data` 内部键——服务端把它编码进事件载荷，客户端解码后用它替换上述近/远音选择（传播距离、音高抖动仍按武器类别档案）；未配置时行为不变。粒子数值仍不可配。

粒子表现（复刻 MCHR `MCH_Explosion.effectExplosion`）：
- `rvp:mchr_smoke`（`RVP_MchrSmokeParticle`）：翻滚灰黄大烟（`big_smoke_0..11` 帧），逐帧放大、缓上浮、转白；
- `rvp:mchr_flare`（`RVP_MchrFlareParticle`）：曳光火星（`nuclear/flare.png` 光斑，拖烟）；
- 另含原版大十字闪光、方块碎屑（`BlockParticleOption`）、水中水花。

**粒子数值全部按 `baseExplosionRadius` 内置自动计算，不开放任何用户可配置的 `preset_data` / 粒子参数**（尺寸、数量、颜色、寿命均不可配）。顶层 `scale` / `density` 忽略（内置按半径推导）。

**屏蔽矩阵**（任一成立即不播放默认视觉，改走本体/其它特效；`RVP_BaseBullet.java` 触发处）：
- `hbm_effect_data` 生效（HBM 全权接管）；
- `visual_effect_data` 其它特效发布成功（如温压，已完整替代爆炸视觉）；
- 任一 `visual_effect_data` 条目 `suppress_rvp_default_explosion: true`（显式走本体视觉）。

仅屏蔽默认视觉的写法（条目无 `effect_type`、不启用）：
武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"detonate_data": {
  "visual_effect_data": [
    { "suppress_rvp_default_explosion": true }
  ]
}
}
```

### 1.10 `submunition_data` 子母弹 / 空中布撒

飞行中或撞击/引信时生成**弹体实体**或**任意注册实体**（对应 MCH `spawnBulletInAir` 等能力）。

与 `dispenser_data`（**落点**方块/物品布撒）不同：本分组在**飞行过程**或**撞击/引信**时生成载荷。

#### 顶层

| 字段 | 说明 |
| --- | --- |
| `releases` | 释放方案数组；见下表。为空则关闭子母弹。 |

`gps_release_max_distance`（格，默认 `0`）为近地引信和子弹药布撒共用的 GPS 距离门。正值要求本发已有装订坐标，且当前点位于该坐标的三维距离内；负值或非有限值按 `0` 处理。

#### `releases[]` 单条释放方案

`releases[]` 条目还支持 `spawn_forward_offset`（2026-10-03）：子体生成点相对"触发点"沿父弹弹道方向的**前推距离**（格），默认 `0`；仅当触发点提供了锚点时生效。

`on_entity_hit` 在母弹命中结算后立即生成子弹体。子弹体从自己的第一个实体 tick 开始扫掠和结算伤害。以此实现两段伤害的穿甲弹，第二段还要经过子弹体的实际碰撞。`delay_tick` 是 `in_flight` 首波的等待时间。

| 字段 | 说明                                                                        |
| --- |---------------------------------------------------------------------------|
| `triggers` | 触发器列表，见下表。默认 `["in_flight"]`。                                             |
| `delay_tick` | `in_flight`：首波前倒计时 tick。                                                  |
| `interval_tick` | `in_flight`：波次间隔；0 = 剩余次数同一 tick 打完。                                      |
| `release_events` | 释放波次数（每波对每个 payload 各生成 `count` 枚）。为 0 时取各 payload `count` 之和。            |
| `per_tick` | 每个间隔 tick 触发几波（MCH `spawnBulletPerNum`），默认 1。                             |
| `payloads` | 本波要生成的弹药列表，见下表。                                                           |
| `parent_action` | 本方案完成后母弹行为：`continue`（默认）、`discard_after_release`、`discard_on_first_spawn` |
| `release_cloud_enabled` | 是否把本 release 生成的全部 payload 初始位置散布到三维椭球体积内；默认 `false`。释放云本身只改变服务端权威生成位置；若 payload 使用 `cloud_radial_horizontal`，该最终位置还会作为水平外散方向的输入。 |
| `release_cloud_radius` | 释放云轴半径对象；必须使用当前 schema 的 `{"horizontal": 4.0, "vertical": 4.0}` 格式。`horizontal` 为 X/Z 共用半径，`vertical` 为 Y 半径，单位格，默认均为 `4.0`；仅开关为 true 时生效。每轴负值按 0，NaN/Infinity 回退 4.0。两轴均为 0 时保持母弹位置。 |

释放云先使用均匀球面方向与 `cbrt(random)` 归一化半径在单位球体积采样，再令 X/Z 乘 `horizontal`、Y 乘 `vertical`，得到单位体积密度均匀的轴对齐椭球。生成顺序为“母弹当前位置 + release 云偏移 + payload 位置散布”，因此仍可与 `payloads[].spread` 的 `canister_type: 0` 叠加；释放云自身不增加速度，但 `cloud_radial_horizontal` 会读取叠加完成后的出生偏移并生成水平径向速度。关闭或两个轴半径都为 0 时不消耗额外的云位置随机数；单轴为 0 时只压扁该轴且仍采样。多波释放分别以当波发生时的母弹位置为中心，`rvp_weapon` 和 `entity` payload 行为一致。

##### `triggers` 取值

| 值 | 说明 |
| --- | --- |
| `in_flight` | 飞行中按 `delay_tick` / `interval_tick` 释放。 |
| `on_impact` | 致死撞击（方块或实体，穿透耗尽后）。 |
| `on_block_hit` | 仅方块撞击。 |
| `on_entity_hit` | 仅实体撞击。 |
| `on_fuse` | 定时/近炸/空爆等引信引爆前（在爆炸链之前）。 |
| `on_aps_intercept` | 母弹被 APS/弹间硬杀伤拦截引爆前触发：子体按母弹被拦截瞬间的速度方向释放并继承该速度，因此母弹被拦截后子弹药仍沿原弹道继续飞行。释放数量与其它触发一致，遵循本 release 的 `release_events` / `per_tick` / `interval_tick`。 |

#### `releases[].payloads[]` 单种载荷

| 字段 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `kind` | string | `rvp_weapon` | 载荷类型：`rvp_weapon` 生成 RVP 武器弹体，`entity` 生成已注册实体。空值或未知值按 `rvp_weapon` 处理。 |
| `weapon_id` | string | `""` | 仅 `kind: rvp_weapon` 生效。RVP 武器 ID；完整 ID 如 `rvp:xxx`，短名自动使用 `rvp` 命名空间，空值克隆母弹武器 ID。 |
| `entity_type` | string | `""` | 仅 `kind: entity` 生效。已注册实体类型 ID，如 `minecraft:arrow`；为空或无法解析时不生成。 |
| `entity_nbt` | SNBT string | `""` | 仅 `kind: entity` 生效。实体创建并定位后通过 `Entity#load` 载入；为空或 SNBT 解析失败时忽略。 |
| `count` | int | `1` | 每个释放事件为本载荷条目生成的实例数；小于 0 按 0 处理。 |
| `spread` | object | 新建默认散布对象 | 位置/速度散布配置，见下表；JSON 为 `null` 时同样回退为默认对象。 |
| `inherit_parent_velocity` | bool | `true` | 未启用发射角度逻辑时，是否把母弹当前速度作为基础速度。 |
| `inherit_parent_horizontal_velocity` | bool | `false` | 是否只继承母弹 X/Z。为 true 时覆盖 `inherit_parent_velocity` 的父弹继承方式，在散布完成后追加 `(parent.x,0,parent.z) × velocity_scale`；不继承 Y，也不缩放 `launch_speed`。发射角度模式同样可用。 |
| `inherit_vehicle_velocity` | bool | `false` | 未启用发射角度逻辑时，是否在基础速度上叠加发射载具当前速度；母弹无发射载具时无效。 |
| `velocity_scale` | float | `1` | 速度倍率，读取时最小为 `0.01`。普通模式会缩放已继承的合成速度；发射角度模式且 `launch_speed <= 0` 时，用它缩放母弹当前速率。 |
| `payloads_velocity` | double[3] | `[0,0,0]` | 世界系附加速度 `[x,y,z]`，单位格/tick；在基础速度、发射角和 `spread` 计算完成后最后叠加。数组长度不是 3 或任一分量不是有限数时按零向量处理。 |
| `payloads_velocity_factor` | float | `0` | `payloads_velocity` 的随机浮动比例；读取时限制到 `0..1`，非有限数按 0。每枚子体独立抽取 `[1-factor,1+factor]` 的共同倍率，因此不改变向量方向。 |
| `launch_yaw` | float（度） | `0` | 发射 yaw；`0=南/+Z`，顺时针为正，`-90=东`、`90=西`。`relative` 模式相对母弹参考姿态叠加，`absolute` 模式使用世界系固定角。 |
| `launch_pitch` | float（度） | `0` | 发射 pitch；`90=正下`、`-90=正上`。角度基准由 `launch_angle_mode` 决定。 |
| `launch_angle_mode` | string | `relative` | 发射角度基准；仅精确值 `absolute`（忽略大小写）使用世界系绝对角度，其余值按 `relative`，即相对母弹参考姿态叠加。 |
| `launch_speed` | float（格/tick） | `0` | 发射初速，读取时最小为 0。大于 0 时直接作为定向发射速率；为 0 时使用“母弹当前速率 × `velocity_scale`”。`cloud_radial_horizontal` 使用该基础速度的长度作为水平外散基速。 |
| `power_scale` | float | `1` | 数据字段读取时最小为 `0.01`；当前 `RVP_SubmunitionSpawner` 生成链未消费该值，现阶段不改变子体伤害或初速。 |
| `allow_submunition` | bool | `false` | 仅 RVP 弹体生效。为 `true` 时，子体可执行**其自身武器 JSON** 的 `submunition_data`；多级火箭/链式战斗部必须在父级载荷条目开启。默认关闭以阻止叶子弹继续开舱。详见 [子母弹系统与Mi28边界测试.md](../现状/弹体与制导/子母弹系统与Mi28边界测试.md)。 |
| `damage_multiplier` | float / null | `null` | 仅 RVP 弹体生效。非 `null` 时乘算子体初始化后的直击伤害，最终伤害最小为 `0.01`。 |
| `suppress_explosion` | bool | `false` | 仅 RVP 弹体生效。为 `true` 且子体存在爆炸配置时，以禁用爆炸的配置替换它。 |

发射角度逻辑的启用条件是 `launch_yaw != 0`、`launch_pitch != 0` 或 `launch_speed > 0` 中至少一项成立。启用后：

- 子体方向取 `launch_yaw` / `launch_pitch` 解析结果，不再使用普通速度继承方向。
- `inherit_parent_velocity` 和 `inherit_vehicle_velocity` 均不参与定向基础速度合成；但显式 `inherit_parent_horizontal_velocity=true` 时，散布后仍追加母弹 X/Z × `velocity_scale`。
- `launch_speed > 0` 时直接使用该速率；否则使用母弹当前速度长度乘 `velocity_scale`。
- `spread` 以解析后的发射方向为中心应用，最后再叠加 `payloads_velocity`。

未启用发射角度逻辑时，先按两个继承开关合成速度，再乘 `velocity_scale`、应用 `spread`，最后叠加 `payloads_velocity`。如果合成并缩放后的速度接近零，则回退为沿母弹运动方向的 `0.5` 格/tick 基础速度。

近地开舱并向下抛撒的典型配置：

```json
{
  "fuse_data": {
    "ground_proximity_fuse_distance": 20.0,
    "ground_proximity_fuse_arm_tick": 10
  },
  "submunition_data": {
    "enabled": true,
    "releases": [{
      "triggers": ["on_fuse"],
      "release_events": 1,
      "parent_action": "discard_after_release",
      "payloads": [{
        "kind": "rvp_weapon",
        "weapon_id": "rvp:cluster_bomblet",
        "count": 12,
        "payloads_velocity": [0.0, -3.0, 0.0],
        "payloads_velocity_factor": 0.25
      }]
    }]
  }
}
```

#### `payloads[].spread` 散布

| 字段 | 类型 | 默认值 | 说明 |
| --- | --- | --- | --- |
| `mode` | string | `box` | `box`、`canister`、`stratified_cone` 或 `cloud_radial_horizontal`。两个专用速度模式优先于 canister；其他值不会自动迁移。注意完整默认对象的 `canister_diff=0.3`，所以 `mode=box` 但未把 `canister_diff` 设为 0 时，运行时仍会进入 canister 判定。 |
| `box_spread` | float | `0` | 非 canister 模式下的轴向速度随机扰动幅度，读取时最小为 0；Y 轴扰动为 X/Z 的一半。 |
| `canister_type` | int | `1` | 读取时限制到 `0..2`：`0` 改变生成位置，`1` 和 `2` 在当前子弹药散布器中都执行角度散布。 |
| `canister_diff` | float | `0.3` | canister 散布强度，读取时最小为 0；`type: 0` 时用于位置偏移，`type: 1/2` 时作为角度散布量。大于 0 会启用 canister，即使 `mode` 仍为 `box`。 |
| `canister_distribution` | string | `uniform` | canister 采样分布；取值与 `fire_data` 的散布分布一致。 |
| `canister_shape` | string | `circle` | canister 形状；由 `RVP_EnumSpreadShape.forCanister` 解析，方形时使用网格分配。 |
| `cone_half_angle` | float | `60` | `stratified_cone` 圆锥半角（度），限制 0～180。 |
| `cone_radial_speed` | float/null（格/tick） | `null` | `stratified_cone` 的最大径向展开速度；null、NaN 或 Infinity 沿用 payload `launch_speed`，有限值取 `max(value, 0)`。配置后只缩放 X/Z 径向分量，向下分量仍由 `launch_speed` 控制，可实现“快速撒开、缓慢下落”。 |
| `cone_axis` | string | `world_down` | 圆锥轴；当前 getter 对任何输入都返回 `world_down`，即世界 Y 负方向。 |
| `radial_distribution` | string | `uniform_area` | 径向分布；当前 getter 对任何输入都返回 `uniform_area`，实现按圆锥内均匀立体角采样。 |
| `cone_azimuth_mode` | string | `golden_angle` | `stratified_cone` 的水平方位来源。`golden_angle` 保持按子体序号推进黄金角的既有行为；`spawn_radial` 使用最终出生位置相对当波释放中心的 X/Z 外向方向。未知值或 null 回退 `golden_angle`，不提供旧键别名。 |
| `azimuth_jitter` | float | `0` | 方位角分层内扰动比例；有限值钳制到 `0..1`，NaN/Infinity 按 `0`。扰动范围为单个方位角分层宽度乘该比例。 |
| `radial_jitter` | float | `0` | 径向分层内扰动比例；有限值钳制到 `0..1`，NaN/Infinity 按 `0`，实际径向扰动还会除以子体总数。 |
| `cloud_direction_jitter` | float（度） | `0` | `cloud_radial_horizontal` 的水平外散方向扰动角；每枚子体在基础云心外向方位上独立抽取 `[-value,+value]`，有限值限制为 `0..90`，NaN/Infinity 按 0，因而不会反向指回云心。 |
| `cloud_speed_jitter` | float | `0` | `cloud_radial_horizontal` 的速度随机比例；每枚子体把外散基速乘以 `[1-value,1+value]` 内的独立均匀随机倍率，有限值限制为 `0..1`，NaN/Infinity 按 0。 |

`cloud_radial_horizontal` 在位置散布全部完成后，使用“最终出生位置 − 当波母弹释放位置”的 X/Z 投影作为基础外向方向，再应用方向与速度扰动。若投影长度接近 0、只有 Y 偏移或包含非有限值，会随机选择一个有限水平单位方向。该模式输出 Y 恒为 0；散布与父弹水平继承形成的 X/Z 会进入部署分量并受 `deployment_horizontal_half_life_ticks` 衰减，纵向运动由 `payloads_velocity`、重力和其他基础弹道外力负责。

`submunition_data.releases[].payloads[]` 对象片段（合并到单个子体载荷条目内）：

```json
{
"spread": {
  "mode": "cloud_radial_horizontal",
  "cloud_direction_jitter": 15.0,
  "cloud_speed_jitter": 0.25
}
}
```

`stratified_cone` 始终按 `pelletIndex/pelletCount` 计算圆锥纵向层级；默认 `cone_azimuth_mode=golden_angle` 时继续用黄金角推进水平方位。显式使用 `spawn_radial` 时，改用“最终出生位置 − 当波母弹释放位置”的 X/Z 投影作为水平外向方向，release 云偏移和 payload 位置偏移都会纳入计算；投影接近零或含非有限值时按子体序号的黄金角稳定兜底。`azimuth_jitter` 在两种方位模式下都会继续作用于基础方位，配置为 0 可确保 `spawn_radial` 严格沿云心向外。未配置 `cone_radial_speed` 时，径向和向下分量都使用输入基础速度，输出速度长度与旧行为一致；配置后按下式解耦：

```text
velocity = worldDown × cos(theta) × launch_speed
         + radialDirection × sin(theta) × cone_radial_speed
```

若要求权威弹道斜向下快速散开，应省略 `cone_radial_speed`，让径向与向下分量共同使用 `launch_speed`，保持圆锥速度模长一致。只有确实需要独立 X/Z、Y 尺度时才配置该字段；例如 `launch_speed=0.2`、`cone_radial_speed=1.5` 会产生近水平高速、向下低速的轨迹。若同时配置 `canister_type: 0` 且 `canister_diff > 0`，位置阶段仍会应用 canister 偏移；只需要纯分层圆锥时应保持 `canister_type: 1`（默认）或显式把 `canister_diff` 设为 `0`。

`submunition_data.releases[].payloads[]` 对象片段（合并到单个子体载荷条目内）：

```json
{
"spread": {
  "mode": "stratified_cone",
  "cone_half_angle": 72.0,
  "cone_axis": "world_down",
  "radial_distribution": "uniform_area",
  "cone_azimuth_mode": "spawn_radial",
  "azimuth_jitter": 0.0,
  "radial_jitter": 0.08
}
}
```

#### 示例场景

| 场景 | 配置要点                                                                                              |
| --- |---------------------------------------------------------------------------------------------------|
| 子母火箭 / 集束炸弹 | `triggers: ["in_flight"]`，多 `payloads` 指向子战斗部 `weapon_id`，`parent_action: discard_after_release`。 |
| 释放并引爆母弹 | 使用`continue`配合`on_fuse`即可，会继续走弹体引信结算爆炸链                                                           |
| 多级火箭 | 多段 `releases`，不同 `delay_tick`，`parent_action: continue`。                                          |
| 星光导弹分弹头 | 一条 `in_flight`，`release_events: 3`，`payloads` 指向 `rvp:starstreak_dart`，`canister` 散布。             |
| APFSDS 弹托 | `in_flight` + `entity` 载荷（装饰实体）+ `rvp_weapon` 穿甲杆，`discard_on_first_spawn` 仅脱托。                   |
| 撞击抛洒 | `triggers: ["on_impact"]`，`release_events: 1`。                                                    |

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"submunition_data": {
  "releases": [
    {
      "triggers": ["in_flight"],
      "delay_tick": 20,
      "interval_tick": 0,
      "release_events": 8,
      "parent_action": "discard_after_release",
      "payloads": [
        {
          "kind": "rvp_weapon",
          "weapon_id": "rvp:cluster_bomblet",
          "count": 1,
          "spread": { "mode": "canister", "canister_diff": 2.5, "canister_distribution": "cluster_center" }
        }
      ]
    }
  ]
}
}
```

### 1.11 `dispenser_data` 落点布撒物品（任意武器类型）

对应 MCH `DispenseItem` / `DispenseRange`。**导弹、炸弹、火箭、机枪弹等**均可配置；弹体命中或引信引爆时在落点按**形状 + 密集度 + 分布**采样若干格，对有效方块尝试原版 `useOn` / `use`（骨粉、火把、TNT、萤石等），顺序与 `detonate_data.effects_before_explosion` 一致（相对爆炸先后）。`rvp:dispenser` 类型在配置了 `item` 时仅布撒、不走路径爆炸链。可与 `submunition` 组合：母弹飞行中抛洒多枚子弹药，每枚弹体各自执行一次布撒采样。

| 字段 | 说明 |
| --- | --- |
| `item` | 物品 ID，如 `minecraft:bone_meal`。 |
| `damage` | 物品损伤值（可选）。 |
| `place_radius` | 布撒半径（格），默认 1，最大 24。别名：`radius`、`spread_radius`。 |
| `y_radius` | 竖直半高（格）。未写时：`circle`/`square` 为 0（单层）；`cylinder` 为与 `place_radius` 相同；`sphere`/`cube`/`diamond` 使用 `place_radius` 作为竖直范围。 |
| `density` | 密集度 **1–100**。100 = 形状内每个候选格都尝试放置；1 = 仅尝试 **1** 格；中间值为 `round(候选格数 × density/100)`，至少 1 格。 |
| `shape` | 布撒范围形状（见下表）。 |
| `distribution` | 当 `density` &lt; 100 时，从候选格中**选哪些格**的分布（见下表）。`density` = 100 时忽略，全部候选格都会尝试。 |
| `place_on_impact` | 为 `true` 时启用布撒逻辑（默认 `true`）。 |
| `surface_only` | 为 `true` 时仅对**顶面**（上方为空气）的方块尝试放置，适合骨粉/火把/TNT；为 `false` 时对形状内任意非空气格尝试（适合圆柱全高度布灯等）。 |

#### `shape` 形状

| 值 | 说明 |
| --- | --- |
| `circle` | 水平圆盘：`x² + z² ≤ r²`，竖直范围 `|y| ≤ y_radius`。 |
| `square` | 水平正方形：`|x|,|z| ≤ r`，竖直 `|y| ≤ y_radius`。 |
| `sphere` | 球体：`x² + y² + z² ≤ r²`。 |
| `cube` | 轴对齐立方体：`|x|,|y|,|z| ≤ r`。 |
| `cylinder` | 水平圆盘 + 竖直柱：`x² + z² ≤ r²`，`|y| ≤ y_radius`（未写 `y_radius` 时等于 `r`）。 |
| `diamond` | 八面体（曼哈顿距离）：`|x|+|y|+|z| ≤ r`。 |

#### `distribution` 分布（`density` &lt; 100）

| 值 | 说明 |
| --- | --- |
| `uniform` | 在候选格中均匀随机抽取；圆/柱 footprint 为圆盘均匀；`square` footprint 为轴对齐矩形内均匀。 |
| `normal` | 优先靠近落点中心的格（按到原点距离升序取前 N 个）。 |
| `cluster_center` | 同 `normal`，更强中心聚集。 |
| `cluster_edge` | 优先形状外缘的格。 |
| `ring` | 偏好水平半径约 70% 处的环带（适合 `circle`/`cylinder`/`square`）。 |

#### 换弹与物品

`reload.ammo` 写对应物品 ID；载具储物舱需备弹。任意原版/模组物品均可，实际效果取决于该物品的 `useOn` 实现。

#### 示例

**满密度球形骨粉（MI-28 默认绿化）：**

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"dispenser_data": {
  "item": "minecraft:bone_meal",
  "place_radius": 4,
  "y_radius": 1,
  "density": 85,
  "shape": "sphere",
  "distribution": "uniform",
  "place_on_impact": true,
  "surface_only": true
}
}
```

**单点测试（密集度 1）：**

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"dispenser_data": {
  "item": "minecraft:glowstone",
  "place_radius": 6,
  "density": 1,
  "shape": "circle",
  "distribution": "uniform",
  "surface_only": true
}
}
```

**环带分布：**

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"dispenser_data": {
  "item": "minecraft:redstone_block",
  "place_radius": 5,
  "density": 35,
  "shape": "circle",
  "distribution": "ring",
  "surface_only": true
}
}
```

布撒武器请关闭爆炸：`"detonate_data": { "explosion_data": { "explode": false } }`。引信建议 `"detonate_on_life_end": true`，以便空中引信到期也能布撒。

**落点解析（0.5.21+）**：引信在空中到期时，会先向下射线/柱扫描找到地表锚点，再按水平偏移 + `surface_only` 逐列找可放置顶面；火把/打火石/方块类物品在 `useOn` 失败时会走直接放置回退。`surface_only: true` 时形状自动投影为水平 footprint（不再在弹体高度的一层空气上采样）。

### 1.12 `misc_data` 杂项

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `missile_name_on_hud` | 导弹在 HUD 上显示的名称，按距目标距离区间映射（距离单位：米）。 | `Map<RVP_Range<Float>, String>` | `{"[[0,500]]":"MSL","[[500,inf]]":null}` |
| `missile_name_on_radar` | 导弹在雷达上的显示名称，按距离区间映射。 | `Map<RVP_Range<Float>, String>` | `{"[[20,inf]]":"MSL"}` |
| `ammo_radar_rcs_factor` | **弹药分角度雷达信号因子 `[迎头, 侧向, 尾向]`**（2026-09-17 取代旧 `signal_intensity_factor_on_radar` 均匀倍率，字段名含 ammo 与载具的 `rvp_radar_rcs_factor` 区分）：雷达探测该弹药的距程 = 雷达 `max_scan_distance` × 按弹体速度方向插值的方向因子（与战机同款 sin³ 曲线，迎头最小、侧掠居中、尾向最大，可 >1 增透）；未配置等效 `[1,1,1]`（与旧默认 1.0 行为一致），单档钳 `[0.01, 10]`。 | `float[3]` | `[0.08, 0.35, 0.18]`（隐身巡航弹）／`[1, 1, 1]`（默认） |
| `artillery_map` | 启用炮兵地图。驾驶席地图从实际转台的水平限位绘制射界，亮线跟随炮向。弧顶距离按当前选装、发射口、俯仰限制及弹药运动配置估算，基准为水平车身和等高地面。距离只标在弧顶，选点能否命中仍由实际地形和姿态解算。 | `boolean` | `false` |

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"misc_data": {
  "missile_name_on_hud": {
    "[[0,500]]": "MSL",
    "[[500,inf]]": null
  },
  "missile_name_on_radar": {
    "[[20,inf]]": "MSL"
  },
  "ammo_radar_rcs_factor": [0.08, 0.35, 0.18],
  "artillery_map": false
}
}
```

### 1.13 `guidance_data` 制导数据模型

`guidance_data` 必须为对象，主制导参数直接写在本对象中，可选末端参数写在 `terminal_guidance`；旧分段包装键会在加载时报错，不进行转换。

本文档以下表格中的字段名使用 **JSON 写法**（全小写 + 下划线）。Java 类中的对应模型分别为：

- `RVP_GuidanceData`（主模型）
- `RVP_GuidanceDataSACLOS`（`guidance_type: SACLOS`）
- `RVP_GuidanceDataHITL`（HITL_TV / HITL_CLOS_TV）
- `RVP_GuidanceDataGPS`（`guidance_type: GPS`）
- `RVP_GuidanceDataARM`（`guidance_type: ARM`）
- `RVP_TerminalGuidanceData`（`terminal_guidance`）

**角度约定：**

- `max_lock_angle` 是**完整 FOV**，运行时会自动除以二，转换为单侧半角。
- `max_guidance_angle` 和 `max_off_axis_lock_angle` 是相对轴线的**单侧角度**，运行时不再除以二。

#### `guidance_data` 公用字段

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `guidance_type` | 主制导类型。公开值见下方表格。 | `RVP_EnumGuidanceType` | `NONE` |
| `allow_missile_view` | TV/ATV 是否允许操作手查看弹载画面；观察不授予手动操控权。 | `boolean` | `false` |
| `missile_view_video_modes` | TV/ATV 弹头观察可选画面，首项为默认；支持 `COLOR`、`BW`、`THERMAL` 或具体热像类型。省略时沿用原画面配置。 | `List<String>` | `null`（读取为空列表） |
| `missile_view_fixed_zoom` | 弹头观察固定倍率（倍）；`0`、负数或非有限值均使用自由缩放。 | `float` | `0` |
| `recognition_lock_threshold` | TV/ATV 图像锁定最低置信度，无单位；读取钳制到 `[0.05,1]`，非有限值回退默认。 | `float` | `0.65` |
| `recognition_hold_ticks` | TV/ATV 光学目标短时遮挡保留时间（Tick），负值按 `0`。 | `int` | `12` |
| `recognition_hud_style` | TV/ATV 识别框样式：`NONE` 隐藏，`WHITE` 仅已锁定白框，`YOLO` 显示识别与锁定框；仅影响画面。 | 枚举 | `YOLO` |
| `guidance_tick_range` | 制导时间范围；`null` 表示立即开始且永不结束。 | `RVP_Range<Integer>` | `null` |
| `guidance_target_distance_range` | 弹药跟踪时，与制导目标点/记忆点的距离范围（格）。 | `RVP_Range<Float>` | `null` |
| `seeker_search_distance_range` | 主 `AIR` 首次捕获、重捕获与候选扫描的距离区间（格）；`null` 时沿用 `guidance_target_distance_range`，不改变持续跟踪包线。 | `RVP_Range<Float>` | `null` |
| `guidance_altitude_range` | 弹药跟踪时，与制导目标点/记忆点的离地高度范围（格）。支持并集区间。 | `RVP_Range<Float>` | `null` |
| `lock_target_distance_range` | 载具火控锁定时，与制导目标点/记忆点的距离范围（格）。 | `RVP_Range<Float>` | `null` |
| `lock_altitude_range` | 载具火控锁定时，与制导目标点/记忆点的离地高度范围（格）。支持并集区间。 | `RVP_Range<Float>` | `null` |
| `enable_ir_hmd` | 是否启用红外弹头瞄。当前仅红外系弹药使用。 | `boolean` | `true` |
| `max_guidance_angle` | 发射后最大跟踪角（单侧角度，度）。IR/AIR/ARH/SARH 的持续跟踪和执行前检查以弹头方向为轴；GPS、电视、SACLOS、驾束及人工操控沿用速度轴。HITL 人手直控指令超角时钳制到锥边，自动制导超角仍拒绝。此角不提高气动 G 或攻角上限。 | `int` | `60` |
| `scan_interval_tick` | 消费该字段的主段导引头使用的扫描间隔（Tick）。显式值最小为 1，缺省的有效值为 2；各导引头的开机及捕获条件分别判断。 | `Integer` | `null` |
| `max_lock_angle` | 导引头搜索视场角（完整 FOV，度）。用于“开机但未锁定”的扫描阶段。 | `int` | `5` |
| `max_off_axis_lock_angle` | 锁定后允许保持的最大离轴角（单侧角度，度）；未配置时发射包线回退为 `max_guidance_angle`。 | `Integer` | `null`（有效回退通常为 `60`） |
| `off_axis_stacks_with_station_rotation` | 头瞄离轴角是否与**武器站旋转叠加**。`false`（默认）：离轴锥以武器站**中立安装轴** `worldVec(0,0)` 为基准，忽略武器站自身 `xRot/yRot` 伺服旋转，炮塔转动**不**扩大 IR 锁定覆盖。`true`：离轴锥以武器站**当前朝向** `worldVec()`（含 `xRot/yRot`）为基准，离轴范围与武器站已转过的角度**叠加**——炮塔转到哪，离轴锥中心跟到哪。用于地对空红外导弹。HUD 限位圈与锁定保持判定共用本基准（2026-09-15 修复：此前限位圈恒按 `true` 基准绘制、与 `false` 判定锥错位，导致大离轴"圈内却脱锁"、锁定音消失）。 | `boolean` | `false` |
| `predict_target_pos` | 是否启用比例制导/预测拦截。 | `boolean` | `false` |
| `predict_target_pos_gain` | 比例制导增益系数（收敛速度）。 | `float` | `3.0` |
| `predict_target_pos_start_tick` | 预测制导生效的起始 tick（发射后多久才开始预测）。 | `int` | `10` |
| `ppn_lead_feedforward_ticks` | 有效实体寻的由 PIP 接管至 PPN 的持续时间（飞行 Tick）。IR/SARH 从首次有效寻的计时，ARH/AIR 从实际自主捕获后的首次有效寻的计时。PIP 权重从 1 平滑降至 0，普通高抛弹在捕获后的同一窗口内收回 PIP 辅助瞄点的高度。窗口结束后持续 PPN。`0` 表示立即接管。 | `float` | `10` |
| `max_lateral_accel` | 最大横向加速度的配置占位，默认 `0`。当前仅进入活动制导配置，运动链未读取该值。 | `float` | `0` |
| `top_attack_height` | 攻顶最大高度；`null` 为不启用，可填负数（如潜射武器）。 | `Float` | `null` |
| `loft_height_above_target` | 普通高抛相对于实时目标的辅助高度（格），正值启用，同配时优先于 `top_attack_height`。ARH/AIR 自主捕获后只在接管窗口内保留渐退的辅助高度。 | `float` | `0` |
| `loft_end_distance` | 普通高抛退出水平距离（格），到达或小于该值时偏移归零，负值按 0。 | `float` | `0` |
| `loft_blend_distance` | 普通高抛基础回落区间（格）。正值时允许根据当前速度和气动能力提前开始回落，区间最长为基础值的两倍。关闭气动沿用基础区间，零或负值时距离权重直接切换。启用气动时另受退出前可用时间、机头响应、转弯半径和弹目高差限制。详见[普通高抛](../现状/弹体与制导/实体寻的PPN与高抛衔接.md#一般高抛)。 | `float` | `0` |
| `loft_overhead_min_launch_distance` | IR 高抛的最小发射水平距离（格），`>0` 且配置高抛高度时启用：达到距离门的发射先接近目标上方，再进入俯冲。负数或非有限值按 `0`。 | `float` | `0`（关闭该分支） |
| `loft_dive_turning_factor` | 上述 IR 高抛俯冲段的转向插值强度，无单位，读取钳制 `[0,1]`；`0` 时沿用弹体原转向强度。 | `float` | `0` |
| `anti_ship_seeker` | 反舰导引头（2026-10-05）：`true` 时该弹只能攻击 **RCS 综合值 ≥500**（`SCAN_SEA_RCS_THRESHOLD`，与 scan_sea 海面搜索同门限）的大型目标（舰船）。五重收口：①客户端发射终检拒射（锁定目标不足/无锁定，提示 `ui.rvp.target_rcs_below_sea_threshold`）；②服务端 dispatchShots 权威终检（防改包客户端，不耗弹）；③ARH/AIR 指定目标截获拒绝（雷达/RF 硬锁指定的不达标目标不会被导引头自动套上）；④主动段开机自由扫描只寻的达标载具；⑤SARH 照射目标不达标转惯性直飞。适用 ARH/AIR/SARH 等主段型（TERMINAL 段暂不消费）；非载具目标一律视为不满足。 | `boolean` | `false` |
| `cruise_start_tick` | 多少 tick 后进入巡航段。激光架束、人在回路、指令线类通常不使用。 | `Integer` | `null` |
| `cruise_end_horizontal_dist` | 距目标水平距离小于该值后退出巡航，进入末端。 | `float` | `10` |
| `cruise_gravity_scale` | 巡航段重力系数。 | `float` | `1.0` |
| `cruise_leveling_factor` | 巡航段自动改平强度。 | `float` | `0.15` |
| `lock_angle_gate` | 火控锁定角度门。key 为载机距目标距离区间，value 为允许的目标运动方向夹角区间。 | `Map<RVP_Range<Float>, RVP_Range<Float>>` | `null` |
| `guidance_angle_gate` | 弹药跟踪角度门。key 为弹药距目标距离区间，value 为允许的目标运动方向夹角区间。 | `Map<RVP_Range<Float>, RVP_Range<Float>>` | `null` |
| `angle_gate_lock_out_tick` | 超出角度门后，经过多少 tick 才真正脱锁。 | `int` | `20` |
| `active_radar_activation_range` | 主动类导引头开机距离。适用于 `ARH/AIR/ARM`。 | `int` | `256` |
| `relay_lost_self_destruct_ticks` | ARH/AIR 中继段连续失援时的滑行自毁上限（Tick）；`≤0` 关闭，缺省为 15 秒。 | `int` | `300` |
| `enable_inertial_guidance` | 是否启用惯性制导。脱锁后仍朝最后记忆点前进。 | `boolean` | `false` |
| `terminal_guidance` | 末端制导配置。`null` 表示不启用。 | `RVP_TerminalGuidanceData` | `null` |

**子类型字段约束**（由 `RVP_GuidanceDataAdapter` 校验）：

- `gps_spread_radius` / `gps_modes` / `multi_max_points` / `radar_update_interval_second` 仅 `GPS` 可用。
- `radiation_pulse_memory_tick` / `arm_memory_tick` / `arm_locked_emitter_bonus` 仅 `ARM` 可用。
- `hitl_*` / `signal_source` 仅 `HITL_TV` / `HITL_CLOS_TV` 可用；`TV` 不能填写这些手控字段。
- `semi_correction_*` 仅 `SACLOS` 可用。
- `seeker_lock_dwell_tick` / `seeker_dwell_grace_tick` / `seeker_lock_hold_grace_tick` 仅 `IR` 可用。
- 写了以上子类型字段但未写 `guidance_type`（或类型不匹配）会在加载时报错。有 `terminal_guidance` 时显式写主段 `guidance_type`（可写 `NONE`），加载器在此路径校验并归一化末段类型。

#### 高度范围与头瞄 HUD 的约定

- `guidance_altitude_range` / `lock_altitude_range` 使用 `RVP_Range<Float>`，支持并集区间。
- 旧版“正值代表对空、负值代表对地”的 `lock_min_height` 思路，已由范围表达式接管。
- 当前 HUD 判定依然保留“低空/地面目标”与“空中目标”的区分习惯：
  - 类似 `[[30,inf]]` 的范围可视为空对空导引头逻辑。
  - 类似 `[[inf,10]]` 或低空区间可视为空对地/近地导引头逻辑。
- 对地 IR 头瞄在开镜且尚未锁定时，按武器站当前轴线与 `max_lock_angle / 2` 的扫描半角绘制范围框。确认锁定后收起范围框，四角框和十字随目标移动。


#### `guidance_type` 公开值

| 枚举值 | 说明 |
| --- | --- |
| `NONE` | 无制导。 |
| `MCLOS` | 可解析的人工指令线类型，当前生产源返回制导失败。鼠标驾控由 `HITL_CLOS_TV` 提供。 |
| `SALH` | 半主动激光制导（照射点跟踪）。 |
| `SACLOS` | 视线指令制导。启用 `semi_correction_*` 后为“半自动修正”模型（模拟射手遥测 + 弹性修正），见下方 SACLOS 小节。 |
| `LBR` | 激光驾束。沿发射方光束轴上的投影点前方制导，由武器站实时瞄准驱动。 |
| `LH` | 激光点制导（载具照射点）。 |
| `TV` | 独立电视光学寻的；可用 `allow_missile_view` 开启弹头观察，观察不授予手动操控权。 |
| `HITL_TV` | 人在回路电视制导。 |
| `HITL_CLOS_TV` | 人在回路指令线电视制导。 |
| `ATV` | 主动电视制导（末端）。 |
| `IR` | 红外制导。 |
| `AIR` | 主段支持雷达中继、主动红外捕获及失援后的记忆回退（受相应配置门控）；写在末段时按 `IR` 执行。 |
| `SARH` | 半主动雷达制导。 |
| `ARH` | 主动雷达制导。 |
| `GPS` | GPS/坐标制导。 |
| `ARM` | 反辐射制导。 |

> `IOG` 是历史枚举值，**新 schema 不公开**，`guidance_type: IOG` 会在加载时报错。

#### `RVP_GuidanceDataSACLOS`（`SACLOS`）

SACLOS 采用“射手瞄准线 + 半自动修正”模型，可选启用弹性修正：

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `semi_correction_enabled` | 是否启用半自动修正（模拟射手遥测修正的平滑追踪）。 | `boolean` | `false` |
| `semi_correction_stiffness` | 修正刚度：越大弹体越快地压向瞄准线。 | `float` | `0.05` |
| `semi_correction_damping` | 修正阻尼：抑制震荡。 | `float` | `0.05` |
| `semi_correction_wobble` | 弹体抖动幅度（模拟指令噪声/摆动）。 | `float` | `0.5` |

#### `RVP_GuidanceDataHITL`（HITL_TV / HITL_CLOS_TV）

**操控模型（2026-09-10 起，HITL_CLOS_TV 鼠标直控）**：虚拟摇杆——鼠标增量累加为**相对弹体朝向的转向偏移**（上限 ±45°），舵量目标 = 弹体当前朝向 + 偏移。偏移保持 = 持续转向（摇杆拉住不放）；偏移回中（反向甩鼠标）= 直飞。偏移恒在锥角内，不会触发超角拒转。

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `hitl_handheld` | 允许没有载具武器站的手持发射者进入 HITL 视角，需为 HITL 制导弹药且由该玩家拥有。 | `boolean` | `false` |
| `hitl_max_turn_deg_per_tick` | 导引头每 tick 最大转动角度，类似方向机速度。 | `int` | `2` |
| `signal_source` | 制导信号源：`FIBER` / `RADIO`。仅这两个值有效，非 `FIBER` 一律按 `RADIO` 处理。无线电可被方块遮挡，光纤不可。 | `String` | `RADIO` |
| `hitl_max_control_dist` | 最大控制距离（格）。 | `int` | `600` |
| `hitl_max_control_tick` | 最大控制时长（tick）。从发射起倒计时，**收到操作手的有效转向/指定输入时自动重置**（2026-09-10 起）——持续操控即持续可控，完全不操作才会在超时后脱离。 | `int` | `200` |
| `hitl_max_look_offset` | HITL 视角最大偏转角度。 | `int` | `30` |
| `hitl_video_modes` | 可用画面模式（可写多个，玩家可循环切换）：`COLOR` / `MONO`（或 `BW`、`BLACK_WHITE`、`BLACKWHITE`、`MONOCHROME`）/ `THERMAL`（或 `IR`）。列表第一个有效模式为初始画面；无法识别的值被忽略，全部无效时回退为彩色画面。 | `List<String>` | `["MONO"]` |
| `hitl_right_click_detonate` | 开启后人在回路视角下鼠标右键从“退出视角”变为“**提前引爆导弹**”。 | `boolean` | `false` |
| `hitl_remote_view` | 显式开启的远程相机附加窗口；完整子字段见下一节，省略或禁用时不申请窗口。 | `RVP_HitlRemoteViewData` | `null` |

#### `guidance_data.hitl_remote_view`（2026-11-02，显式开启的远程相机）

仅 `HITL_TV` / `HITL_CLOS_TV` 可配置此对象；`TV` 等其他制导类型配置它会报错。缺少对象、对象为 `null`、缺少 `enabled` 或 `enabled=false` 都维持原行为。仅扩大 `hitl_max_control_dist` 不会开启此能力。

| 字段 | 单位、作用与边界 | 默认值 |
| --- | --- | --- |
| `enabled` | 必须显式 `true`，才申请导弹相机周围的区块与真实实体同步 | `false` |
| `radius_chunks` | 水平区块半径，2～32；最终取服务器专用 `max_radius_chunks` 上限。普通身体视距不再限制远程窗口，客户端实际绘制仍受本地渲染距离限制。方形区块数 `(2r+1)^2` | `6`（169 区块） |
| `load_chunks_per_tick` | 单会话每 tick 新申请的实体 ticking 票据中心数，1～32，服从全服预算 | `1` |
| `send_chunks_per_tick` | 单会话每 tick 首次发送的完整区块包数，1～32，服从全服预算 | `2` |
| `prefetch_chunks` | 沿水平运动方向额外请求 0～2 区块的预取，不扩大发送窗口 | `1` |
| `link_check_interval_ticks` | `RADIO` 无线电遮挡检查间隔，1～20 tick；只读已加载地形 | `5` |
| `require_loaded_radio_path` | `RADIO` 射线经过未知地形时是否阻断；`true` 要求整条路径已加载，`false` 跳过未知段，但仍检查已加载地形障碍 | `false` |

启用后，`hitl_max_control_dist` 是操作者到导弹的直线硬上限，受服务器 `max_control_distance_blocks` 限制；超过就结束观察。会话采用客户端每 10 tick 心跳、100 tick 失联清理，替代原来无输入就消耗 `hitl_max_control_tick` 的机制；这不会延长弹体 `life`、燃料或物理射程。`RADIO` 原有 ECM、遮挡连续 40 tick 断链仍保留，`FIBER` 仅跳过无线电遮挡。

全服预算在 `config/ywzj_rvp-hitl-remote.toml`：默认最多 4 会话，半径上限 8，距离上限 4096 格，每 tick 新票据中心 4、首发区块包 8、未就绪中心 64、每会话额外实体 256。中心票据带有 Minecraft 邻域依赖，不能把中心数当作实际生成区块数。退出、销毁、死亡、离车、跨维度、超距、断线都会撤销会话并释放票据。

2048 格（128 区块）控制距离片段见 [HITL 相机示例说明](../examples/hitl_remote_view/README.md)。半径 32 的大窗口参数见[测试配置与使用步骤](../examples/hitl_remote_view/radius32/README.md)；历史武器清单和协议号按原测试记录追溯，当前参数以根权威载具包为准，双端使用相同版本。会话结束后恢复普通视距，身体区块订阅不扩大。

#### `RVP_GuidanceDataGPS`（`GPS`）

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `gps_spread_radius` | GPS 打击散布半径（格），使用正态分布。 | `float` | `0` |
| `gps_modes` | GPS 目标模式列表（可写多个，玩家按**火控稳定器键** / GPS 面板 / 战术地图循环切换，大小写不敏感、无法识别的值忽略、去重、最多取前 4 个；缺省或全部无效回退默认）。可用值：<br>• `SINGLE`——单点：R 键锁定即覆盖装订点，所有发射弹打同一点；<br>• `MULTI`——多点：R 键追加进目标列表，发射按序轮转分配到不同点，上限见 `multi_max_points`；<br>• `FAST`——**快速打击**（需 CCIP 系传感器：武器级 `rvp_fire_control_sensor_mode: "eo_ccip"` 动态模式，或站级静态 `fire_control_sensor_type: ccip`，任一即可）：进入模式时清空全部 GPS 点、R 键不可标点；按**开火键**=观瞄射线命中方块处写入装订点并立即发射，射线落空则拒止发射并提示；<br>• `RADAR`——**雷达上行**（需 RF 传感器）：进入模式时清空全部 GPS 点、R 键走本体雷达锁定；发射瞬间把确认雷达硬锁目标（含外置雷达锁）的位置写为 GPS 目标点，并按 `radar_update_interval_second` 周期持续在途改靶——**已发射弹（实体态与超视距虚拟态）落点随锁定目标持续修正**；锁目标离地超过 25 格时不标记/不更新（反舰弹道导弹打水面舰船场景不受影响），锁丢失停止更新、保持最后坐标。 | `List<String>` | `["SINGLE","MULTI"]` |
| `multi_max_points` | `MULTI` 模式目标点上限：标满后再标点为滑动窗口——新点成为末位、其余点依次前移、最旧的点丢弃。 | `int` | `8` |
| `radar_update_interval_second` | `RADAR` 模式在途改靶间隔（秒）：雷达锁定期间按该周期把锁目标当前位置写入已发射弹的 GPS 目标点（写"修正真值"，不重掷 `gps_spread_radius` 散布）。当前实体和虚拟上行首次更新会因时间差溢出被间隔门跳过，见[实现偏差](../README.md#待核对的实现偏差)。 | `float` | `5` |

**模式门禁与循环规则（2026-10-02）**：`FAST` 与 `RADAR` 受武器传感器门禁——`FAST` 要求 CCIP 系传感器（`eo_ccip` 动态模式或静态 `ccip`），`RADAR` 要求传感器为 `RF`；同一武器站传感器单选，eo_ccip/静态 ccip 均不解析为 RF，两者互斥，故**最多可配置 4 种、最多同时生效 3 种**。循环切换只在"已配置 ∩ 过门禁"的序列内进行，不满足门禁的模式被跳过；服务端对模式切换包做同规则校验（非法切换忽略并回发当前状态）。 | | |

#### `RVP_GuidanceDataARM`（`ARM`）

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `radiation_pulse_memory_tick` | 对雷达辐射脉冲的短时记忆时长。 | `int` | `30` |
| `arm_memory_tick` | 完全失去辐射源后，对最后有效辐射源的持续记忆时长。 | `int` | `60` |
| `arm_locked_emitter_bonus` | 对已被火控锁定/预选辐射源的优先级加权。值越高，越不容易被视场内其他辐射源抢走目标。 | `float` | `1.0` |

#### `RVP_GuidanceDataIR`（`IR`）

IR 锁定需要同一目标连续处于包线内；追踪中的短时越界与已锁定后的越界分别使用下列宽限。玩家与 AI 炮手共用这些参数；非 IR 类型填写会在加载时报错。

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `seeker_lock_dwell_tick` | 连续跟踪达到多少 Tick 后落锁；`0` 表示捕获即锁，负值按 `0`。 | `Integer` | `null`（有效 `20`） |
| `seeker_dwell_grace_tick` | 追踪期短暂掉出包线的宽限 Tick；期间驻留进度不涨不降，超过后清零，负值按 `0`。 | `Integer` | `null`（有效 `3`） |
| `seeker_lock_hold_grace_tick` | 落锁后超出保持包线仍保活的 Tick；超时掉锁，负值按 `0`。 | `Integer` | `null`（有效 `6`） |

无头瞄时，驻留包线按 `max_lock_angle / 2` 围绕武器站当前瞄准轴；有头瞄时，按 `max_off_axis_lock_angle` 围绕中立安装轴，可由 `off_axis_stacks_with_station_rotation` 叠加武器站旋转。两种都须满足锁定距离、离地高度与视线条件。

`guidance_data.launch_seeker_direction_part` 接收本站载具的武器站 ID。配置有效时，IR 发射前的搜索、保锁和离轴判定使用该站当前朝向。发射点和出筒方向由实际发射站决定。省略时使用当前发射站的导引头基准。

#### `terminal_guidance`（`RVP_TerminalGuidanceData`）

末端制导数据写在 `guidance_data.terminal_guidance` 中。

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `guidance_type` | 末端制导类型。只允许 `NONE/ATV/AIR/ARH/ARM/IR`。 | `RVP_EnumGuidanceType` | `NONE` |
| `retain_main_guidance_until_capture` | IR（含 AIR）、ARH、ARM 末段搜索时是否保留主制导完整参数和干扰规则；真实捕获后单向交接，脱锁不退回主段。`false` 为进入末段即接管。 | `boolean` | `true` |
| `seeker_search_distance_range` | IR（含 AIR）、ARH、ARM 末段首次捕获、重捕获和候选扫描距离区间（格）；`null` 沿用末段 `guidance_target_distance_range`，不改变持续跟踪包线。 | `RVP_Range<Float>` | `null` |
| `seeker_search_half_angle` | IR（含末段 AIR）和 ARH 的自主搜索半角，单位度，以弹头朝向为轴，用于候选扫描、首次捕获和重新捕获。有限值限制在 `0`～`180`，`0` 仅允许轴向捕获。缺省、`null` 或非有限值使用 `max_lock_angle / 2`。捕获后持续跟踪使用 `max_guidance_angle`，干扰物检测使用 `max_lock_angle`。 | `Float` | `null` |
| `active_radar_activation_range` | 末端主动类导引头开机距离。 | `int` | `256` |
| `max_lock_angle` | 末端导引头的基础完整视场角，单位度，用于干扰物检测及缺省搜索视场。 | `int` | `5` |
| `guidance_target_distance_range` | 末端制导目标距离范围。 | `RVP_Range<Float>` | `null` |
| `guidance_start_tick` | 多少 tick 后切入末端制导。 | `Integer` | `null` |
| `guidance_start_dist` | 距目标多少格后切入末端制导。 | `Float` | `null` |
| `guidance_start_horizontal_dist` | 距目标水平距离多少格后切入末端制导。 | `Float` | `null` |
| `guidance_altitude_range` | 末端制导目标离地高度范围。 | `RVP_Range<Float>` | `null` |
| `max_guidance_angle` | 末端导引头最大跟踪角（单侧角度）。 | `int` | `60` |
| `scan_interval_tick` | 末端导引头扫描间隔（Tick）。末段搜索读取自己的配置，显式值最小为 1，缺省的有效值为 2。 | `Integer` | `null` |
| `predict_target_pos` | 末端是否启用比例制导/预测拦截。 | `boolean` | `false` |
| `top_attack_height` | 末端攻顶高度。 | `Float` | `null` |
| `guidance_angle_gate` | 末端跟踪角度门。 | `Map<RVP_Range<Float>, RVP_Range<Float>>` | `null` |
| `angle_gate_lock_out_tick` | 末端超角度门后延迟脱锁 tick。 | `int` | `20` |
| `enable_inertial_guidance` | 末端是否允许惯性制导。 | `boolean` | `false` |

霹雳-10 和 AIM-9X 的 `guidance_data` 配置片段如下。自主搜索为 45° 半角（90° 全角），捕获后为 135° 跟踪半角（270° 全角）。干扰物探测球半径为 30 × 0.5 = 15 格。

```json
{
  "interference_data": {
    "seeker_fov_shrink_factor": 0.5
  },
  "terminal_guidance": {
    "guidance_type": "IR",
    "max_lock_angle": 270,
    "seeker_search_half_angle": 45,
    "max_guidance_angle": 135
  }
}
```

#### `interference_data`（`RVP_InterferenceData`，仅对 IR/AIR/SARH/ARH 生效）

干扰物干扰数据写在 `guidance_data.interference_data` 中。

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `seeker_jam_limit` | 导引头允许的干扰物数量。热焰弹或箔条从最后一次探测起计入 20 tick，数量超过该阈值则触发脱锁。配置闭眼时长的 IR 导弹触发闭眼，其余制导按各自的转锁规则处理。 | `int` | `8` |
| `seeker_fov_shrink_factor` | 干扰物探测锥的视场倍率，也乘到目标中心探测球的基础半径 30 格。 | `float` | `1.0` |
| `seeker_shut_off_time` | 导引头关闭时长，单位 tick。进入关闭期即清空本发弹的干扰物计数，睁眼后重新累积。IR 导弹受热焰弹有效干扰时保存正在跟踪的瞄准点，飞向该固定坐标。关闭结束后按扫描间隔复捕，真实目标通过捕获检查后才恢复实时跟踪。再次受干扰时重计时并沿用固定坐标。未设置时无额外关闭期。 | `Integer` | `null` |
| `chaff_resistance` | 导引头对箔条目标的锁定抗性（0~1）：ARH/AIR 开启导引头后可锁箔条，但按此值施加评分罚分（越大优先级越低，非完全不可锁）。默认 `0.5`，具备相当的抗箔条能力。 | `float` | `0.5` |
| `seeker_angle_gate_head_on` | 迎头角度门，单位度。目标速度与弹目视线的夹角不超过本值、且目标朝弹体飞时，目标沿视线方向的多普勒分量明显大于刚抛撒正在减速的干扰物，导引头可按多普勒区分；此时干扰物计数超过 `seeker_jam_limit` 也不脱锁。门开期间计数记忆照常累计，几何转为侧向（门关）时立即按记忆结算。`0` 关闭该侧，读取时钳制到 `0`～`90`。IR/AIR 作用于热焰弹，ARH 作用于箔条。 | `float` | `0` |
| `seeker_angle_gate_tail_chase` | 尾追角度门，单位度。规则同 `seeker_angle_gate_head_on`，用于目标背离弹体飞的一侧；两侧各用独立阈值。目标近似静止（悬停）时不存在多普勒差，两侧门都不生效。 | `float` | `0` |
| `seeker_angle_gate_afterburner_head_on` | 加力迎头角度门，单位度。仅当目标为固定翼战斗机（本体 `FixedWingVehicle`）且有动力、油门超过 100%（本体加力状态）时，替代 `seeker_angle_gate_head_on` 生效；非加力状态、直升机/地面载具仍用常规角度门。未配置时默认等于已经配置的 `seeker_angle_gate_head_on`；读取时钳制到 0～90，显式非法值按 0 关闭。 | `float` | 等于 `seeker_angle_gate_head_on` |
| `seeker_angle_gate_afterburner_tail_chase` | 加力尾追角度门，单位度。规则同 `seeker_angle_gate_afterburner_head_on`，用于目标背离弹体飞的一侧；未配置时默认等于已经配置的 `seeker_angle_gate_tail_chase`，显式值钳制到 0～90。 | `float` | 等于 `seeker_angle_gate_tail_chase` |

#### PRESET 弹道导弹弹道（弹道导弹巡航）

弹道导弹（`guidance_type: GPS`）可启用 **PRESET 抛物线弹道**。**总开关为 `preset_cruise_altitude`**：`> 0` 即启用，`0`（默认）禁用。以下字段均写在 `guidance_data` 顶层。

**弹道形态（2026-10-23）**：实体与虚拟数学路径共用“起终点高度连线 + 中段抬升”的曲线，基础高度为 `lerp(点火后起点Y, 目标Y, p) + apogee×4p(1−p)`，p 为水平进度。前视点还执行高度超前补偿；进入俯冲后直接收敛到三维目标点。攻角模式（机头与实际速度方向分开计算）按转弯半径和响应路程调整短射程抬升、前视与俯冲时机，不突破原气动限制。带 `terminal_guidance` 的武器目前不具备虚拟中段资格，不能仅添加 `virtual_midcourse_data` 强行启用。

| 字段 | 说明 | 类型 | 默认值 |
| --- | --- | --- | --- |
| `preset_cruise_altitude` | 中段相对起终点高度连线的抬升上限（格）。**`> 0` 启用 PRESET**，`0` 禁用；基础抬升为 min(本值, 水平射程×0.5)。攻角模式把后者提高到至少“两倍转弯半径 + 响应路程”，仍受本值约束；实际飞行可能因惯性超出曲线高度。 | `float` | `0` |
| `preset_max_ascent_lead` | 中段前视距离基准（格）：攻角模式先取 max(本值, 响应路程)，再取 min(该结果, 剩余水平距离×0.3)，随后执行高度超前补偿。 | `float` | `64` |
| `preset_ascent_radius` | 上升段完成判定半径（格）。**当前抛物线实现未消费**（旧巡航式三段制遗留字段，随配置透传虚拟端）。 | `float` | `24` |
| `preset_dive_radius` | 俯冲段最小启动水平距离（格）。 | `float` | `24` |
| `preset_dive_altitude_factor` | 俯冲距离 = 高度差 × 该因子。 | `float` | `0.75` |
| `preset_dive_lead_factor` | 转弯提前量系数：俯冲候选距离 = 近似转弯半径×本值；攻角模式另加响应路程。半径沿用共享气动限制计算。 | `float` | `1.5` |
| `preset_cruise_altitude_gain` | 巡航段高度闭环 P 增益。**当前抛物线实现未消费**（旧巡航闭环遗留字段）。 | `float` | `0.002` |
| `preset_cruise_vertical_damping` | 巡航段高度闭环 D 阻尼。**当前抛物线实现未消费**（遗留字段）。 | `float` | `0.05` |
| `preset_cruise_max_vertical_component` | 垂直分量占速率的比例上限（0~1）。**当前抛物线实现未消费**（遗留字段）。 | `float` | `0.5` |
| `preset_tactical_maneuver_amplitude` | 中段横向蛇形摆动幅度（格）；`0` 关闭。攻角模式按转弯及响应路程在俯冲前提前淡出，短射程可能全程被抑制，以免横摆延续到落点。 | `float` | `0` |

> 除 `preset_cruise_altitude` 外，以上参数**仅在 PRESET 启用**（巡航高度 > 0）时生效。全部字段取负值时按 `0` 处理（getter 统一 `Math.max(x, 0)`）。
> **俯冲启动**：距目标水平距离 ≤ max(`preset_dive_radius`, 非负高度差×`preset_dive_altitude_factor`, 转弯半径×`preset_dive_lead_factor` + 响应路程)，或已水平越过目标。攻角模式上升时先检查转向高度是否足够，避免短射程垂发立即压向地面。俯冲继续修正三维目标偏差，仅在已越过且三维距离不超过一刻路程时保持原速度方向，不再把“高空水平接近”误判为已经命中。
> **冷发射与雷达交接**：PRESET 点火前不接管转向。带末段的 GPS PRESET 统一等待冷发射/点火窗口结束、弹道初始化、进入下降且目标通过末段角度限制，再检查配置的切段条件。进入 ARH/AIR 后，启用了惯性回退且尚无实体制导意图时保留 PRESET 坐标控制；取得实体目标后按既有实体路径处理。普通雷达自由搜索策略保持原有规则。

#### 示例

GPS 滑翔炸弹 + 末端红外：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"guidance_data": {
  "guidance_type": "GPS",
  "guidance_tick_range": "[[0,inf]]",
  "gps_spread_radius": 1.0,
  "cruise_start_tick": 20,
  "cruise_end_horizontal_dist": 80,
  "cruise_gravity_scale": 0.5,
  "cruise_leveling_factor": 0.15,
  "terminal_guidance": {
    "guidance_type": "IR",
    "guidance_start_dist": 100,
    "max_lock_angle": 40,
    "max_guidance_angle": 60,
    "scan_interval_tick": 2
  }
}
}
```

SACLOS 反坦克导弹（半自动修正）：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"guidance_data": {
  "guidance_type": "SACLOS",
  "semi_correction_enabled": true,
  "semi_correction_stiffness": 0.06,
  "semi_correction_damping": 0.04,
  "semi_correction_wobble": 0.3,
  "max_guidance_angle": 30,
  "max_off_axis_lock_angle": 45
}
}
```

人在回路 TV 导弹：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"guidance_data": {
  "guidance_type": "HITL_CLOS_TV",
  "hitl_max_turn_deg_per_tick": 2,
  "signal_source": "RADIO",
  "hitl_max_control_dist": 1200,
  "hitl_max_control_tick": 400,
  "hitl_max_look_offset": 30,
  "hitl_video_modes": ["MONO", "THERMAL"]
}
}
```

反辐射导弹：

武器 JSON 顶层对象片段（合并到对应武器文件）：

```json
{
"guidance_data": {
  "guidance_type": "ARM",
  "max_lock_angle": 35,
  "max_guidance_angle": 60,
  "scan_interval_tick": 2,
  "active_radar_activation_range": 256,
  "radiation_pulse_memory_tick": 30,
  "arm_memory_tick": 60,
  "arm_locked_emitter_bonus": 1.0
}
}
```

### 1.14 `laser_data`（`rvp:laser`）

激光是瞬时射线武器，不生成弹体。`laser_data` 的射程、致盲参数、默认值与有效边界统一见[激光专篇](<RVP 激光武器数据模型文档.md#rvp_laserdata>)；通用字段在激光上的适用范围、伤害和射击门控也在该专篇维护。

致盲字段是 `blind_hit_count`、`blind_hit_window_tick` 和 `blind_duration_tick`。

#### `laser_data.visual_data` 激光光束（客户端）

客户端光束完整字段表见[激光光束外观](<RVP 激光武器数据模型文档.md#rvp_laservisualdata字段laser_datavisual_data>)。光束终点由射线检测决定，不穿墙；观察者视角通过深度测试遮挡。

光束外观字段包括 `color`、`width`、`duration_tick`、`pulsate`、`render_start_distance`、`segment_length`。

### 1.15 `targeting_pod_data`（`rvp:targetingpod`）

目标指示吊舱执行实体或方块标记，可将方块标记写入 GPS 目标点。`targeting_pod_data` 的完整字段、默认值、标记流程和联动边界统一见[吊舱专篇](<RVP 目标指示吊舱数据模型文档.md#rvp_targetingpoddata>)。

`targeting_pod_data.team_share` 默认 `true`，独立运行时按同维度原版队伍共享。BFMC 对局内要求同一局、同阵营、已部署、存活且非旁观，生命周期见[敌我识别协作](../现状/载具与部件/RVP与BFMC敌我识别协作.md)。

#### `rvp_fire_support` 内联火力支援（2026-10-13 吊舱×火力支援整合）

内联条目写在 `targeting_pod_data.rvp_fire_support[]`，为空时不提供内联打击。条目字段及运行时隐藏 profile 的边界统一见[内联火力支援](<RVP 目标指示吊舱数据模型文档.md#内联火力支援rvp_fire_support>)；此处保留组合配置示例。

内联配置支持 `display_CN`、`call_duration_ticks`、`max_target_distance_m`、`max_rounds`、`rounds_per_call`、`interval_ticks`、`scatter_radius_m`、`inbound_heading_degrees` 和 `delivery`。

#### `rvp:targetingpod` 示例

```json
{
  "type": "rvp:targetingpod",
  "laser_data": { "range": 512 },
  "targeting_pod_data": {
    "mode": "both",
    "spot_range": 200,
    "spot_angle": 15,
    "mark_duration": 600,
    "target_filter": ["vehicle", "player"],
    "block_range": 400,
    "write_gps_target": true
  }
}
```

### 1.16 `virtual_midcourse_data` 虚拟中段弹道

```json
{
  "virtual_midcourse_data": {
    "enabled": true,
    "entry_min_flight_tick": 100,
    "entry_min_distance_from_launch": 800.0,
    "entry_min_target_distance": 1600.0,
    "restore_target_distance": 768.0,
    "restore_lead_tick": 60,
    "restore_ticket_radius": 1,
    "restore_wait_timeout_tick": 200,
    "virtual_update_interval_tick": 1,
    "max_virtual_flight_tick": 12000,
    "target_update_mode": "FIXED_SNAPSHOT",
    "on_restore_timeout": "DISCARD"
  }
}
```

字段如下。每个 `@SerializedName` 字段按项目约束编写与 `RVP_WeaponData` 同级的 JavaDoc，说明单位、默认值和生效条件。

| 字段 | 类型 | 单位/默认值 | 说明 |
| --- | --- | --- | --- |
| `enabled` | boolean | `false` | 是否允许该武器进入虚拟中段；必须显式开启 |
| `entry_min_flight_tick` | int | tick，`0` | 达到该有效飞行 Tick 后才允许虚拟化；区块等待 Tick 不计入 |
| `entry_min_distance_from_launch` | float | 格，`800` | 离发射点足够远后才进入虚拟态，保留可观察的真实助推段 |
| `entry_min_target_distance` | float | 格，`1600` | 距目标仍足够远时才值得虚拟化，防止短程导弹频繁切换 |
| `restore_target_distance` | float | 格，`768` | 距末段目标小于该值时开始恢复准备 |
| `restore_lead_tick` | int | tick，`2` | 根据当前速度提前计算恢复点的时间余量 |
| `restore_ticket_radius` | int | 区块半径，`1` | 恢复点周围 Ticket 半径，建议限制为 0～2 |
| `restore_wait_timeout_tick` | int | tick，`200` | 恢复区块长期无法 ready 时的最大等待时间 |
| `virtual_update_interval_tick` | int | tick，`1` | 虚拟积分间隔；第一版固定钳制为 1，后续才允许批量积分 |
| `max_virtual_flight_tick` | int | tick，`12000` | 单次虚拟态最长持续时间，不得超过弹体剩余 `life` |
| `cruise_altitude` | double/null | 世界 Y，`null` | 当前 schema 保留字段，生产实体/虚拟运动链均不消费；实际巡航统一配置 `guidance_data`，避免切换虚拟态后改变轨迹 |
| `target_update_mode` | enum | `FIXED_SNAPSHOT` | `FIXED_SNAPSHOT` 或第二阶段的 `DATALINK` |
| `on_restore_timeout` | enum | `DISCARD` | 第一版只建议 `DISCARD`；不得在未加载目标处直接爆炸 |

校验规则：

- `restore_target_distance` 必须小于 `entry_min_target_distance`，建议至少留出 256 格迟滞区间。
- `restore_lead_tick × 当前水平速度` 与 `restore_target_distance` 取较大值作为实际恢复触发距离。
- `restore_ticket_radius` 最大为 2，避免单枚导弹恢复时请求过多区块。
- `max_virtual_flight_tick <= weapon life`；运行时最终使用两者较小值。
- 虚拟态直接执行实体的制导与运动方法；`projectile_data` 的转向、攻角、推进、二脉冲、阻力与高度倍率按实体时序现读，不再冻结成另一套积分参数。
- GPS 巡航统一读取 `guidance_data.cruise_start_tick`、`cruise_leveling_factor` 等实体配置；PRESET 保留实际点火参考点，虚拟态不能另配一条巡航高度曲线。
- 冷发射/延迟点火未结束、水中、部署分量或实时干扰期间继续保留实体；普通 GPS 配置了目标离地高度门、近地引信或距离自毁时也不进入虚拟段。PRESET 自身不执行该高度门。
- 不添加旧键别名、`legacy*` 或迁移逻辑；历史 JSON 由 `scripts/` 批量修改。

`rvp_maxg`、`turning_factor` 与 `rvp_aero_steering` 等既有字段共同构成实体态、虚拟态共用的弹体机动契约，不读取本体 `max_g`。2026-11-03 虚拟中段改为直接调用实体运动链，生产实现为 **`rvp_entity / 1`**，单条快照格式 **1→2**，新增保存实际点火参考点、当前速率、上一刻竖直速度和风向等完整运动记忆；xRot/yRot 与 `pitchRateDeg/yawRateDeg` 仍原样交接。**格式 1 的旧在途记录直接拒绝读取，不自动迁移；格式 2 中实现标识或版本不匹配的记录以 `INCOMPATIBLE_INTEGRATOR` 终止。请在没有在途虚拟弹时升级。** 15 类用例逐刻对照完整生产实体 Tick，并覆盖存档重建、改靶和恢复后连续运动；自由飞行以相同外部输入和有效飞行刻为比较条件，虚拟段不模拟未加载地形、水中或沿途干扰。详见[虚拟中段现行实现与验证边界](../现状/弹体与制导/导弹虚拟中段弹道.md#5-存档版本与热重载)。

机头转角新增预算：`maxTurn = 90° × baseResponse × 动压系数`，其中显式 G 时 `baseResponse=0.5`，否则使用当前 `turning_factor`。每轴比例响应先受此预算限制，再推进惯量；平滑后的角速度与三维总机头转角仍受此预算限制。它与 `rvp_turn_rate_limit` 的航迹转角限制不同，实体、PIP/固定点逆解和虚拟态使用同一公式；前视估计也计入新预算。攻角上限仍表示机头与速度轴之间的总偏角，不是每刻机头转角。

---

## 2 载具 JSON 扩展字段

以下字段直接写在**载具 JSON 顶层**（与 `parts`、`weapons` 等同级），由 RVP 的 `VehicleDataManagerMixin` 等读取。多数为客户端/服务端独立读取，未在列表特别说明时均属于可选字段。

### 2.1 显示与命名

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `ui_preset` | UI 预设 ID（字符串），指向 UI 预设文件里的预设名；决定载具 HUD 布局与样式。详见 §4。 | 空 |
| `nctr_name` | NCTR（敌我识别）显示名称字符串。 | `?` |
| `show_skeleton` | 观瞄时是否显示骨骼俯视图。 | `true` |
| `tactical_map_icon` | 战术地图与轻量炮兵地图的载具图标名，对应 `assets/ywzj_rvp/textures/gui/map_icon/<name>.png`（可写裸名如 `aa_h`，也可写 `ywzj_rvp:textures/...`）；留空按载具类型默认（履带/轮式 = `mbt`、旋翼 = `atkheli`、固定翼 = `jet`、舰船 = `ship`）。由 `RVP_VehicleSupplementListener` 解析、`RVP_TacticalMapScreen#resolveVehicleIcon` 读取。 | 空 |
| `hide_passenger` | 是否隐藏乘客渲染（由 `RVP_VehicleHitboxFactorManager` 读取）。 | `false` |
| `rvp_hide_in_creative` | 是否从创造模式物品栏隐藏该载具的生成物（载具页与搜索页一并生效）。用于仅由母车部署的辅助载具（雷达车 / 随车无人机）：载具实体、数据与母车放飞链路完全不变。由 `RVP_VehicleSupplementListener` 解析、`RVP_CreativeTabEvents` 在客户端移除。 | `false` |

#### 雷达隐身与弹舱 RCS

`rvp_radar_rcs_factor` 写在载具 JSON 顶层；`parts[].open_radar_rcs_multiplier` 写在 `parts[]` 中 `type: "ywzj_vehicle:weapon_bay"` 的弹舱部件对象内。两者均不属于武器的 `guidance_data`。

| 字段路径 | 说明 | 默认值 |
| --- | --- | --- |
| `rvp_radar_rcs_factor` | 载具顶层 RVP 扩展字段，分角度 RCS 雷达隐身（借鉴 MCH-Reforged）。`[front, side, rear]` 三档因子：方位角 = 载具 yRot 前向与"载具→雷达站"水平连线夹角，段内（0~90°、90~180°）按 sin³ 缓动插值（曲线强度 CURVE_POWER 类内常量可调）。雷达有效发现距离 = `max_scan_distance` × 因子（× 本体 `radar_cross_section` × 开启弹舱 `open_radar_rcs_multiplier` 连乘）。作用范围：玩家车客户端雷达探测表（mechanical/phase 通用）与来袭 ARH 主动雷达弹导引头获取距离；Gunner 在收集载具及其乘员候选时也用该因子缩小感知距离；RADAR_SEARCH 告警和 AIR 主动红外沿用各自探测规则；已锁定目标跟踪保持不乘因子。各因子与弹舱增幅连乘后**封顶 1**（隐身只能回退到不隐身基准，不会反向增透）。缺省 `[1,1,1]`。 | `[1,1,1]` |
| `parts[].open_radar_rcs_multiplier` | 弹舱部件条目字段（weapon_bay 的 parts 条目）：该弹舱**开启时**的 RCS 增幅倍率，逐弹舱独立设置（如隐身化侧弹舱 1.2、主弹舱 3.0），多弹舱全开连乘，连乘结果与分角度因子相乘后**封顶 1**。缺省 `1.0`（开舱无影响）。 | `1.0` |

Gunner 索敌的用途约定见[待核对的实现偏差](../README.md#待核对的实现偏差)。

### 2.2 武器槽位过热（写在武器条目内）

过热字段**不是**写在载具顶层，而是写在 `parts[].weapons[]` 的**武器对象条目**内（与 `id`、`secondary` 等同级），按「部件 id + 主/副通道 + 槽位索引」匹配（解析见 `RVP_VehicleWeaponHeatConfigCache`）：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `vehicle_max_heat_count` | 该武器槽位的过热上限；`> 0` 时启用该槽位过热，热量达到上限后禁止继续开火，直到冷却到上限以下。 | `0` |
| `vehicle_heat_count` | 初始热量值。 | `0` |
| `vehicle_overheat_extra_heat` | 过热惩罚热量：开火后达到或超过上限时额外追加，模拟过热锁死后需要更久冷却。 | `30` |
| `vehicle_heat_decay_accel` | 停火超过 20 tick 后，空闲时间每多一秒增加的冷却速率，单位为热量点/tick。基础速率为 1，最终速率最多 20。负值按 0 读取。 | `0.0` |
| `vehicle_heat_label` / `vehicle_heat_label_CN` | 槽位热量提示名称，中文界面优先读 `_CN`。空串使用 HUD 的默认文案。 | 空串 |

载具 `parts[]` 部件对象片段（合并到对应武器站内）：

```json
{
"weapons": [
  {
    "id": "rvp:machinegun",
    "vehicle_max_heat_count": 100,
    "vehicle_heat_count": 0,
    "vehicle_overheat_extra_heat": 30
  }
]
}
```

> 注意：这是**武器槽位级**过热，与武器 JSON 内 `fire_data.heat_count` / `max_heat_count`（武器自身过热）相互独立；武器射速由本体字段 `shoot_interval`（武器 JSON 顶层）控制。

### 2.3 碰撞箱受击倍率与 ERA（`hitbox_*`）

由 `RVP_VehicleHitboxFactorManager` 读取。基于 `structure_model` 的骨骼 OBB 做射线命中判定，对命中骨骼应用伤害倍率或 ERA 规则：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `structure_model` | 结构模型资源 id（与 §2.8 物理/结构共用同一键）。未配置时退化为仅用默认倍率。 | `null` |
| `hitbox_damage_factor_default` | 未命中任何已配置骨骼时的默认受击倍率。**仅作用于弹体直击伤害**（爆炸伤害不走此参数）。 | `1.0` |
| `hitbox_damage_factor` | 对象：`骨骼名 → 倍率`。直击命中该骨骼时使用对应倍率。 | 空对象 |
| `explosion_damage_factor_default` | **（武器侧）**爆炸伤害对载具的倍率（2026-09-20 拆分新增）：作用于本体核心距离衰减之后的爆炸伤害（面板 300 → 命中偏差衰减 270 → ×2 = 540），仅载具目标乘算（生物不乘）；与受击载具侧 `vehicle_explosion_damage_factor` 独立相乘。 | `1.0` |
| `vehicle_vehicle_explosion_damage_factor_default` | 受击载具的默认爆炸伤害倍率。当前解析器使用带两个 `vehicle_` 的键，仅在爆炸路径上使用。 | `1.0` |
| `vehicle_explosion_damage_factor` | **（载具侧，受击方）**对象：`骨骼名 → 倍率`（2026-09-20 拆分新增）。爆炸伤害按「爆心 → 载具中心」线段命中的最近骨骼取对应倍率（天然命中面向爆心的装甲面）。**与直击倍率完全独立**，未配置不缩放。 | 空对象 |
| `hitbox_era` | **已废弃（0.5.24+ 删除，写了无效）**：迁移到 `bone_modules.<骨>` 条目（`modules: ["era"]` + `min_damage` + `explosion`），倍率统一写顶层 `hitbox_damage_factor`。见下文现代写法。 | — |
| `hitbox_display_name` | 对象：`骨骼名 → 显示名`。命中展板标题（"命中主炮 -x%"）、辅助设备面板行别名、维修队列行共用；未配置骨回退载具名翻译 key（`entity.<ns>.<path>`）。 | 空对象 |
| `hitbox_display_name_CN` | 可选对象：`骨骼名 → 中文名`（2026-09-28 数据文件双语名）。客户端语言 `zh_*` 时上述所有消费点优先显示本表别名，未配置的骨回退英文表。 | 空对象 |
| `core_distance_scale_multiplier` | 核心距离缩放倍率。 | `1.0` |
| `armor_min_damage` | 直击装甲扣减值，单位伤害点。命中箱减伤在扣减前应用，命中箱增伤在扣减后应用。启用 RVP 装甲时，本体的 `damage_threshold` 退出常规装甲结算。 | `0`（未配置） |
| `armor_max_damage` | 常规直击经过装甲和命中箱倍率后的单次伤害上限，单位伤害点。RVP 装甲保留 0.1 点擦伤。 | `0`（无上限） |
| `hitbox_max_incidence_angle_default` | 缺少骨级专用设置时使用的直击入射角上限，单位度。范围 0～90，90 表示采用实际入射角。 | `90` |
| `hit_indicator_rvp` | 是否用 RVP 展板和部件通知反馈本载具的受击结果。关闭时由本体命中提示接管。 | `true` |

#### ERA 现代写法（`bone_modules` 条目，2026-09-27 倍率统合后）

ERA 与全部骨骼模块统一写在 `bone_modules.<骨>` 条目（详见各模块章节与 §2.16–2.18）：

| 字段（`bone_modules.<骨>` 条目） | 说明 | 默认值 |
| --- | --- | --- |
| `modules` | 模块类型数组，按具体设备选择 `era`、`radar`、`engine`、`barrel`、`aps`、`jammer`、`dircm`、`countermeasure`、`ecm_passive`、`ecm_active`、`maintenance`、`turret_traverse`、`eodas` 或 `irst`。 | 缺省 `[era]` |
| `min_damage` | **累计失效阈值**（2026-09-28 全模块累计化，原"单发直击门槛"废除）：命中该骨的**实际到骨伤害**累计达到本值即该骨模块失效——小口径蹭伤可攒、大口径一发照旧超阈。未配置（∞）＝该模块不可被直击打坏。 | `inf` |
| `explosion` | ERA 触发特效规模系数。 | `0` |
| `smoke` | 失效冒烟开关（§2.18）。 | `true` |
| `<设备子对象>` | `dircm` / `maintenance` / `engine` / `barrel` / `aps` / `jammer` / `ecm_*` 等按模块配置，见各自章节。 | — |

> **倍率统合（2026-09-27）**：每骨直击倍率唯一来源 = 顶层 `hitbox_damage_factor`；条目内**不再支持 `damage_factor` 字段（写了无效）**，`hitbox_era` 兼容解析已删除。
>
> **全模块累计化（2026-09-28）**：全部模块（含 ERA）失效均由**累计实际到骨伤害**达到 `min_damage` 驱动（原单发直毁废除；引擎/炮管阈值仍在各自子对象）；爆炸百分比破坏仅 ERA 保留（HE 炸多块）。辅助设备面板各模块行显示**虚拟血量**"现存/阈值"（阈值−已累计，经 S2CBoneDamageProgress 差分同步）；累计中间量不持久化（停服清零，失效状态随失效表保持）。

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"structure_model": "rvp:t90m_structure",
"hitbox_damage_factor": {
  "turret": 0.6,
  "turret_barrel": 0.4,
  "ERA0": 0.3
},
"bone_modules": {
  "ERA0": { "modules": ["era"], "min_damage": 100.0, "explosion": 2 },
  "Engine": { "modules": ["engine"], "engine": { "threshold_light": 550, "threshold_heavy": 800 } },
  "turret_barrel": { "modules": ["barrel"], "barrel": { "threshold": 300 } }
},
"hitbox_display_name": { "turret_barrel": "Main Gun" },
"hitbox_display_name_CN": { "turret_barrel": "主炮" }
}
```

> 机制说明：直击命中 ERA 骨骼且伤害超过 `min_trigger_damage` 时消耗该骨骼（同骨骼冷却期内不再触发）并播放松散特效；附近爆炸（非直击）按爆炸半径阈值表按百分比破坏 ERA（≤5 格不破坏、5–8 格 10%、8–12 格 25%、12–18 格 50%、>18 格全毁，直击至少 1 块保底）。配置过 `physics_info.physics_only_bone(s)` 时，若命中只落在“仅物理”碰撞体上则本次伤害判定被禁用。
>
> **入射角上界（2026-10-21 改版）**：原 `eraMaxIncidenceAngle` 全局配置与"仅直击衰减受钳"语义已撤销。现为载具侧字段 `rvp_max_incidence_angle`（见上方载具侧小节）：命中该载具时入射角在记录点钳到 `min(实际角, 上界)`（默认 90=不钳制），**直击角度衰减与跳弹判定（`bounce_incidence_angle`）同受上界约束**，与 ERA 是否激活无关。

### 2.4 主动防护系统（`bone_modules.<骨>.aps`，模块 `APS`）

写在 `bone_modules.<骨块名>` 条目的 `aps` 子对象（`modules` 数组需含 `"aps"`）。每个配置了 `aps` 的传感器骨骼拥有**一个拦截通道**（如 `aps_sensor_left` / `aps_sensor_right` 分侧覆盖），配多骨骼即多通道。

**启用条件**：`launcher_part` 非空且 `ammo_max > 0`（无独立 enabled 开关）。工作流程：按 `scan_interval_tick` 周期扫描 `detect_radius` 内、速度处于 `[projectile_speed_min, projectile_speed_max]`、位于 `facing_part`/`facing_yaw` 定义的扇区内、且弹体飞行方向与「弹体→归属 APS 探测器」连线夹角 ≤ 75°（来袭弹药判定，与光电干扰机同口径；探测器随炮塔旋转）的来袭射弹 → `intercept_delay_tick` 延迟后拦截（消耗 1 发弹药，随后 `reload_one_tick` 补弹、`cooldown_tick` 通道冷却）。

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `launcher_part` | 拦截弹发射部件 id（必填，空 = 通道不启用）。 | 空 |
| `facing_part` | 朝向参考部件 id（扇区中心以其朝向为基准）。 | 空 |
| `facing_yaw` | 扇区中心相对参考部件的偏航角（度）。 | `0.0` |
| `scan_fov` | 探测扇区完整视场角（度，运行时按 ±半角判定）。 | `120.0` |
| `detect_radius` | 探测半径（格）。 | `32.0` |
| `intercept_radius` | 拦截生效半径（格，≥0.1）。 | `8.0` |
| `ammo_max` | 拦截弹药上限（`0` = 通道不启用）。 | `0` |
| `reload_one_tick` | 每发拦截弹药补充耗时（tick，≥1）。 | `600` |
| `cooldown_tick` | 相邻两次拦截的通道冷却（tick，≥1）。 | `20` |
| `intercept_delay_tick` | 探测到目标到实际拦截的延迟（tick，≥0）。 | `2` |
| `scan_interval_tick` | 探测扫描间隔（tick，≥1）。 | `10` |
| `projectile_speed_min` | 可拦截射弹最小速度。 | `1.0` |
| `projectile_speed_max` | 可拦截射弹最大速度（< min 时取 min）。 | `80.0` |
| `exclude_owner_projectile` | 是否不拦截本车自己发射的射弹。 | `true` |

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"bone_modules": {
  "aps_sensor_right": {
    "modules": ["aps"],
    "aps": {
      "launcher_part": "aps_r",
      "facing_part": "turret",
      "facing_yaw": 45.0,
      "scan_fov": 120,
      "detect_radius": 16.0,
      "intercept_radius": 8.0,
      "ammo_max": 4,
      "reload_one_tick": 600,
      "cooldown_tick": 20,
      "intercept_delay_tick": 2,
      "scan_interval_tick": 1,
      "projectile_speed_min": 1.0,
      "projectile_speed_max": 80.0,
      "exclude_owner_projectile": true
    }
  }
}
}
```

配置字段按所属行为写在 `behaviors[].config` 中；实际资源目录为 `data/<namespace>/gunner/`。字段与默认值须结合 [Profile 编译器](../../src/main/java/org/ywzj/rvp/entity/gunner/ai/profile/RVP_GunnerProfileCompiler.java)核对；详细背景见 [Gunner 配置指南](../现状/Gunner与无人载具/Gunner_JSON配置指南.md)。

### 2.5 自动盘旋（`rvp_loiter_*`）

固定翼自动盘旋配置（独立于可部署 UAV 系统）。`rvp_loiter_enabled: true` 即启用，其余全部可选。旋翼与地面载具不参与盘旋；部署旋翼机无人驾驶时使用本体悬停，重新接管后恢复手动飞行：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `rvp_loiter_enabled` | 总开关。 | `false` |
| `rvp_loiter_radius` | 盘旋半径（格）。 | `120.0` |
| `rvp_loiter_altitude_offset` | 盘旋高度相对初始高度偏移（格）。 | `40.0` |
| `rvp_loiter_auto_on_takeoff` | 起飞后自动进入盘旋（固定翼同时自动启动引擎并满油门）。 | `false` |

> **2026-10-06 精简**：旧版另有的 `rvp_loiter_terrain_clearance` / `rvp_loiter_min_safe_altitude` / `rvp_loiter_fixed_wing_min_bank` / `rvp_loiter_bank` / `rvp_loiter_direction` 五键已从 schema 删除（算法参数收敛为 `RVP_LoiterConfig` 常量），旧 JSON 多写的这些键被静默忽略。爬升/转场/进场阶段超时、地形采样间隔与范围、震荡半径扩张等内部算法参数同样已固化为常量（见源码 `RVP_UavLoiterTickService`）。

### 2.6 可部署 UAV（`deployable_uav_*`）

启用 `deployable_uav_enabled: true` 并配置 `deployable_uav_options` 候选列表；每台母车同时只允许一个部署实例。列表项含 `id`、`name`、`vehicle_id`、`role`、`spawn_offset`、`spawn_yaw_mode`、`initial_speed`，完整说明与示例见 §8.3。

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `deployable_uav_enabled` | 总开关。 | `false` |
| `deployable_uav_options` | 辅助载具候选列表，每项的 `id`、`vehicle_id` 必填。 | `[]` |
| `deployable_uav_default_option` | 默认候选的稳定 `id`。 | 首个合法项 |
| `deployable_uav_allow_control_switch` | 公共策略：是否允许真人切入辅助载具。 | `true` |
| `deployable_uav_auto_link_datalink` | 公共策略：自动建立数据链。 | `true` |
| `deployable_uav_redeploy_cooldown_tick` | 公共策略：终结起点开始计时的冷却，单位 tick。未确认回传仍锁定部署。 | `0` |
| `deployable_uav_auto_loiter_on_switch_back` | 公共策略：切回本车时固定翼辅助载具自动进入盘旋。旋翼/地面载具忽略。 | `true` |
| `deployable_uav_signal_range` | 公共策略：水平信号距离，单位格；非正数无限。 | `2048` |
| `deployable_uav_allowed_seat_indexes` | 公共策略：允许操纵部署功能的母车座位索引。 | 空列表，仅驾驶位 0 |

2026-11-02 起，原平铺的载具 ID、角色、偏移、朝向、初速改放到每个候选内；Java 不兼容旧键。一次性转换脚本为 `scripts/migrate_deployable_uav_options.ps1`，转换前必须备份。单实例已是固定规则，旧 `deployable_uav_single_instance` 不再控制行为。

部署旋翼机在放出时启动旋翼并按本体静态升力设置总距初值；切回母车、主动离机或重载后无人驾驶时进入本体悬停。重新接管只退出本服务自动设置的悬停，之后仍可按 Z 使用常规→自动总距→悬停循环。悬停沿用本体回平和垂直速度阻尼，消耗燃油，不是锁定世界坐标；地形障碍及极限飞行状态仍需实机验证。候选的 `auto_loiter_on_switch_back: false` 不关闭该旋翼安全悬停。

### 2.7 起落架自动收放（`rvp_auto_landing_gear*`）

顶层 `rvp_auto_landing_gear: true` 即启用：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `rvp_auto_landing_gear` | 总开关。 | `false` |
| `rvp_auto_landing_gear_retract_speed` | 收起速度阈值（km/h）：速度超限且离地高于 `retract_height` 时自动收起。 | `100` |
| `rvp_auto_landing_gear_deploy_speed` | 放下速度阈值（km/h）。 | `50` |
| `rvp_auto_landing_gear_deploy_height` | 放下判定高度（格）：速度低于 `deploy_speed` 且离地低于该高度时自动放下。 | `25` |
| `rvp_auto_landing_gear_retract_height` | 收起判定高度（格）：离地高于该高度才允许自动收起，防止低空误收。 | `50` |

**手动收放覆盖**：玩家一旦手动操作起落架（收放按键），该载具即进入**手动覆盖模式**，自动收放逻辑完全停用（覆盖式，最高优先级），直到该载具销毁。

#### 固定翼极速（`rvp_max_speed_kmh`）

载具 JSON 顶层可选数值，单位为 km/h，与 HUD 三维合速度一致。服务端在物理结算后按比例限制速度，保留飞行方向，加力与俯冲同样受限。未填写、非数字、非有限值或非正值均不启用。苏-25SM3 设为 150。

#### 直升机自动总距（`rvp_auto_collective`）

`rvp_auto_collective` 是载具 JSON 顶层对象，与 `parts`、`physics_info` 同级，不属于武器的 `guidance_data`。对象内字段的完整路径为 `rvp_auto_collective.enabled`、`rvp_auto_collective.threshold_climb`、`rvp_auto_collective.threshold_descent` 和 `rvp_auto_collective.rate_per_tick`。

| 字段路径 | 说明 | 默认值 |
| --- | --- | --- |
| `rvp_auto_collective` | 直升机自动总距模式参数（2026-10-05，顶层嵌套对象，**未配置 = 该载具不支持**）。字段：`enabled`（默认 true，写了本块即启用）、`threshold_climb`（爬升介入阈值，格/tick，默认 0.3）、`threshold_descent`（下坠介入阈值，默认 0.3）、`rate_per_tick`（总距调整速率，点/tick，默认 1.0）。V 键三态循环（常规→自动总距→悬停→常规）切到自动总距态后：`RVP_AutoCollectiveHandler` 在 VehicleMoveEvent 每 tick 镜像本体悬停阻尼语义（`vy = airSpeed.y - G`）——爬升过快收总距、下坠过快补总距，**不锁姿态**（区别于悬停模式），玩家按 SPACE/SHIFT 时让位、悬停开着时跳过。现役直升机未配置零变化。 | 无 |

### 2.8 物理与结构扩展

由 `RVP_VehicleExtendedConfigManager` 读取：

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"physics_info": {
  "ground_contact_part_ids": ["wheel_l", "wheel_r"],
  "physics_only_bone": "main_body",
  "physics_only_bones": ["b1", "b2"]
},
"structure_model": "yourmod:models/vehicle/fighter.obj"
}
```

| 字段 | 说明 |
| --- | --- |
| `physics_info.ground_contact_part_ids` | 视为“地面接触”的部件 id 列表（用于离地判定）。 |
| `physics_info.physics_only_bone` | 单根“仅物理”骨骼名（与 `physics_only_bones` 合并读取）。 |
| `physics_info.physics_only_bones` | 多根“仅物理”骨骼列表。配置后命中只落在这些骨骼上时，受击伤害判定被禁用（见 §2.3）。这些骨骼的碰撞盒会被移出 `vehicleCubeOBBs`，因此不显示在碰撞箱俯视图 UI 中；F3+B 调试渲染中会以**灰色线框**单独标出。 |
| `structure_model` | 结构模型资源 id，同时被物理系统与 hitbox/ERA（§2.3）使用。 |
| `physics_info.turn_depth_scale` | 舰船转向 depth 倍率（`RVP_VesselTurnDepthMixin` 逐字段读取；仅服务端）。未配置/非法 = `1.0` 不缩放。 |
| `rvp_persistent_chunk_lease` | 该载具是否持续保活所在区块（`true` 启用）：服务端每 tick 提交本体临时区块票，仅影响加载，不影响渲染/碰撞/物理。 | `false` |

#### 干扰物/观瞄/音频杂项

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `audio_info.camera_relative_fire_sound_distance` | 开火声相机相对 distance 因子（倍）。`0` = 关闭（保持本体原版定位播放）；`>0` = 启用，非骑乘可听半径 ≈ 该值 × 16 格，骑乘者声音恒渲染在相机 8 格内。 | `0` |
| `rvp_helipads` | 舰船直升机停机坪骨骼名列表（顶层字符串数组或单字符串）。骨骼需存在于结构模型（具名骨 + cube 定坪位/尺寸），世界系 OBB 按舰船实时位姿现算；消费方为直升机着舰系统（`RVP_HeliDockManager`）。 | 空 |

#### 武器槽位分组（写在武器条目内）

以下两个字段写在 `parts[].weapons[]` 的武器对象条目内，用于把多个槽位组合成一组（同一挂点多武器）：

| 字段 | 说明 |
| --- | --- |
| `modding_only_multi` | `true` 时该槽位为“仅 mod 使用”的多联挂架槽；要求条目内 `ids` 数组至少 2 个武器。 |
| `merge_into_previous_slot` | `true` 时该槽位合并到上一槽位（不占独立循环位）。 |
| `save_id` | 该槽位的存档标识字符串（`RVP_VehicleExtendedConfigManager` 按「部件 id + 槽位索引」登记）。用于多武器槽位在存档/改装工具侧的稳定标识，避免仅靠索引在改配置后错位。 | 空 |
| `rvp_full_salvo_immune` | 该武器条目**免疫**所在武器站的 full_salvo 齐射接管（2026-10-05；未配置 = 本体原行为参与齐射）。 | `false` |

载具 `parts[]` 部件对象片段（合并到对应武器站内）：

```json
{
"weapons": [
  {
    "ids": ["rvp:missile", "rvp:missile"],
    "modding_only_multi": true
  },
  {
    "ids": ["rvp:rocket"],
    "merge_into_previous_slot": true
  }
]
}
```

> 联动规则：若槽位 A 为 `modding_only_multi` 且槽位 B（A 的下一个索引）为 `merge_into_previous_slot`，则 A、B 构成“分组槽位”（共享武器循环）；仅 A 为 modding 而 B 未合并时，A 在运行时武器循环中被跳过。

#### `wing_sweep` 可变后掠翼

写在载具顶层。载具具备 `wing_sweep_manual` 与 `wing_sweep_form` 两个控制部件时，由 RVP 驱动后掠。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `lift_to_drag_k_factor` | `1` | 后掠状态下的升阻参数倍率。 |
| `drag_k_factor` | `1` | 后掠状态下的阻力参数倍率。 |
| `agility_factor` | `1` | 后掠状态下按速度计算的转向能力倍率。 |
| `auto_speed_threshold` | `2.5` | 自动后掠的收拢速度阈值，单位格/tick。 |
| `auto_speed_threshold_hysteresis` | `0.9` | 展开速度阈值占收拢阈值的比例，取值大于 0 且小于 1。两阈值之间保持当前状态。 |

`rvp_obb_top_ignore_incidence` 是载具顶层布尔开关，默认 `true`。命中 OBB 顶面时允许按直击路径豁免入射角衰减。

### 2.9 自定义挂架（`rvp_custom_mounts`）

客户端渲染自定义挂架/导弹模型，数组形式，见源码 `RVP_CustomMountConfig`：

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"rvp_custom_mounts": [
  {
    "part_unit_id": "wing_hardpoint_1",
    "attach_bone": "hardpoint_1",
    "weapon_id": "rvp:missile",
    "model": "yourmod:models/ammo/aim120.obj",
    "texture": "yourmod:textures/models/aim120.png",
    "rack_bones": ["rack_1"],
    "missile_bones": ["msl_1"],
    "replace_weapon_display": true,
    "ammo_slot": 0,
    "offset": [0, -0.2, 0],
    "rotation_deg": [0, 0, 0],
    "scale": [1, 1, 1]
  }
]
}
```

| 字段 | 说明 |
| --- | --- |
| `part_unit_id` | 挂点所在部件 id（必填）。 |
| `attach_bone` | 挂点骨骼名；与 `attach_part_unit_id` 二选一（必填其一）。 |
| `attach_part_unit_id` | 直接挂在某部件 id 上（替代骨骼）。 |
| `weapon_id` | 绑定的武器类型 id（必填）。 |
| `model` / `texture` | 自定义显示模型/贴图资源 id（必填）。 |
| `rack_bones` / `missile_bones` | 挂架骨骼列表 / 导弹骨骼列表。 |
| `replace_weapon_display` | 是否替换原武器显示模型。默认 `true`。 |
| `ammo_slot` | 弹药槽位索引。默认 `0`。 |
| `offset` / `rotation_deg` / `scale` | 位置偏移 / 旋转（度）/ 缩放，均为 3 元数组。 |

`round_robin_ammo_hide` 写在 `rvp_custom_mounts` 的挂架配置对象内，默认 `false`。开启时，按挂点轮射顺序交替隐藏挂载弹体。每条目恰有一根出弹骨时生效，其余配置按原有顺序隐藏。

#### `rvp_moving_structure` 轮式载具上装与转向联动

在载具数据顶层按需配置。省略时保持原有部件工厂。适用于共用底盘和驾驶室、两套上装由同一个多选槽切换的轮式载具。

| 字段 | 读取方式 |
| --- | --- |
| `switch_part` | 承载联动的开关部件 ID，与部署配置的 `part_unit_id` 对应。 |
| `owner`、`slot` | 持有多选槽的武器部件 ID 和从零开始的站内索引。 |
| `unit` | 上装武器部件 ID。读取其结构骨和同名的 `_barrel` 俯仰子组。 |
| `alternate` | 选项 1 使用的备用结构资源 ID。两份结构中对应组的盒数、顺序必须一致，只替换当前载具实例中有差异的局部碰撞箱。 |
| `supports` | 支腿部件 ID 数组。上装或任一支腿损坏时，部署状态机按收回曲线处理。 |
| `steering` | 转向绑定数组。`part` 指向悬挂部件，`multiplier` 为转角倍率，`limit` 为左右最大转角，单位为度。更新父级主销，车轮滚动与悬挂位移仍由本体处理。 |

以上字段均需填写。没有支腿或转向绑定时，对应数组填 `[]`。PHL-191 的多选槽为 `seat` 的第 0 槽，实际发射部件为 `launcher`。

### 2.10 发射器部署（`rvp_launcher_deploy`）

把武器站定义为“发射器部署”（可展开/收纳并带动俯仰）结构，支持单个对象或数组（多条配置），完整字段见源码 `RVP_LauncherDeployConfig`：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `enabled` | 本条配置开关（`false` 时忽略）。 | `true` |
| `id` | 配置 id；缺省时用 `part_unit_id` 或 `launcher_N`。 | — |
| `part_unit_id` | 所属部件 id（与 `weapon_unit_ids` 至少填一个）。 | 空 |
| `weapon_unit_ids` | 关联武器站 id 列表（字符串或数组）。 | `[]` |
| `pitch_part_unit_id` | 俯仰部件 id；缺省取 `weapon_unit_ids[0]` 或 `part_unit_id`。 | — |
| `free_aim_yaw_part_unit_id` | 展开到位后启用自由瞄准的水平转台部件 ID。水平转台和 `pitch_part_unit_id` 可指向同一个武器部件，此时俯仰子组须直接挂在该部件的回转组下。使用两个部件时，俯仰部件的结构父骨须为该转台。视线与炮兵地图共用两轴，限位和转速取各自 `rot_info`。收起时从当前角度回到运输姿态。启用时忽略 `obb_yaw_follow`，显示脚本直接读取两轴。留空继续锁定展开角。 | 空 |
| `pitch_group` | 俯仰分组：结构骨骼名（如 `launcher`）或 `<骨骼名>_barrel`（指向该部件的炮管 xTurn 分组）；不匹配任何骨骼时回退 xTurn 分组。缺省自动取部件 xTurn 分组。 | 空 |
| `deploy_speed_max` | 展开最大速度。 | `2.0` |
| `retract_speed_min` | 收纳最小速度（默认 `deploy_speed_max + 0.5`）。 | — |
| `deploy_time_tick` | 展开耗时（tick）。 | `60` |
| `retract_time_tick` | 收纳耗时（tick）。 | `40` |
| `require_player_present` | 需要乘员在位才允许展开。 | `true` |
| `auto_deploy` | 开火时自动展开。 | `true` |
| `auto_retract` | 停止开火/闲置自动收纳。 | `true` |
| `block_fire_when_closed` | 未展开时禁止开火。 | `true` |
| `block_fire_when_deploying` | 展开过程中禁止开火。 | `true` |
| `block_fire_when_retracting` | 收纳过程中禁止开火。 | `true` |
| `block_fire_when_speeding` | 高速移动时禁止开火。 | `true` |
| `apply_pitch_after_weapon_tick` | 在武器 tick 之后应用俯仰。 | `false` |
| `stowed_pitch` | 收纳俯仰角（度）。 | `0.0` |
| `deployed_pitch` | 展开俯仰角（度）。 | `88.0` |

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"rvp_launcher_deploy": {
  "part_unit_id": "launcher_unit",
  "weapon_unit_ids": ["launcher_unit"],
  "deploy_time_tick": 60,
  "retract_time_tick": 40,
  "auto_deploy": true,
  "auto_retract": true,
  "block_fire_when_closed": true,
  "stowed_pitch": 0,
  "deployed_pitch": 88
}
}
```

### 2.11 载具显示配置（`display/vehicle`）

载具模型/贴图与渲染行为配置文件：`assets/<namespace>/display/vehicle/<id>.json`。本体 `BaseDisplayPojo` 的字段（`model`、`texture`、`animations`、`special_bone_effects` 等）全部可用；RVP 通过 `RVP_BaseDisplayPojo` 及客户端资源读取逻辑支持下列扩展字段。

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `rvp_shared_aircraft_sight` | 固定翼双座共用光轴时使用。观瞄中换座传递当前俯仰和偏航。本机观瞄隐藏飞机和外部挂载，座舱保留完整机体。两座需使用相同的观瞄轴心和转角范围。 | `false` |
| `rvp_afterburner_height_ratio` | 程序尾焰的局部高宽比，取值 (0, 1]。内焰和外焰同时压扁，长度不变。 | `1` |
| `rvp_procedural_afterburner` | RVP 固定翼外观可选。开启时按载具的 `attributes.afterburner_offsets`、喷口转角和加力状态绘制自发光喷流，夜视和热成像下增强亮度，点火时先亮内焰再伸展外焰（24 刻），关断时用 9 刻淡出，不照亮环境。每喷口近景最多 5 个四边形，64 格外最多 2 个，192 至 256 格淡出。关闭时使用原加力模型。 | `false` |
| `rvp_afterburner_bones` | 程序尾焰跟随骨骼列表，按 `attributes.afterburner_offsets` 顺序对应每个喷口。条目为显示模型骨名，有效时程序尾焰使用该骨骼的全局变换（同时带动根部位置与方向），不再叠加脚本喷口转角；列表缺省、条目留空或骨骼不存在时，该喷口沿用固定坐标和脚本角度。 | `[]` |
| `bedrock_backend` | Bedrock 模型渲染后端：`vehicle`（默认，本体后端）/ `rvp`（RVP 增强后端）。 | `vehicle` |
| `no_cull_bones` | 骨骼名列表：渲染时对这些骨骼**不做面剔除**（半透明/镂空模型防误剔）。 | `[]` |
| `state_hidden_bones` | 状态机隐藏骨骼规则数组（见下）。 | `[]` |
| `distance_hidden_bones` | 距离 LOD 隐藏骨骼规则数组（见下）。 | `[]` |
| `workshop_payloads` | 改装工坊为选中的装备显示独立立式弹体，省略时沿用整车预览。 | `[]` |
| `launch_cover_effects` | 客户端按发射出口生成端盖碎片，省略时关闭。由 `RVP_PodCoverLibrary` 在资源重载时读取。 | `[]` |
| `lod_models` | 整模型 LOD 规则数组：距离/离地达到阈值时用低面数模型整体替换渲染（见下）。 | `[]` |

#### `workshop_payloads[]` 工坊立式弹体展示

在载具显示 JSON 中声明需要展示的装备。选中该项后，工坊在车辆左侧竖立一枚弹体，使用独立的烘焙实例、原有武器模型和贴图。未配置、缺少显示资源或切到其他面板时只绘制原有预览。此字段与破盖效果相互独立。

```json
{
  "workshop_payloads": [
    {"weapon": "rvp_sponsor:phl191_fire_dragon_280_370mm"},
    {"weapon": "rvp_sponsor:phl191_fire_dragon_480_750mm"}
  ]
}
```

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `weapon` | 工坊选项解包后的武器 ID，同一辆车每个 ID 登记一次。 | 必填 |
| `display` | 武器显示资源 ID，指向 `assets/<namespace>/display/weapon/<id>.json`。 | 同 `weapon` |
| `scale` | 相对原模型的正数倍率，车辆与弹体共用取景比例。 | `1` |
| `rotation` | 竖立前的局部 XYZ 旋转修正，单位为度。默认将模型 +Z 轴转向上方。 | `[0, 0, 0]` |
| `auto_rotate` | 是否绕竖轴自动旋转，每圈约 18 秒。关闭后仍可手动旋转。 | `true` |

悬停只更新详情。左键拖动展品或底座可单独旋转，松开 1.5 秒后恢复自动旋转。其余场景区域保留车辆旋转和右键平移，滚轮同步缩放。复位视角同时恢复车辆与弹体朝向。窗口改尺寸时保留当前选项和已创建的菜单，只更新布局。9P157 的两个武器 ID 共用同一套弹体显示资源，展品外观相同。

#### `launch_cover_effects[]` 程序化破盖

每组填写实际发射部件的 `part_unit`、该部件 `bolts` 内从零开始的 `bolt_indices`、逐项对应的 `cover_bones` 和外形 `shape`（圆形用 `circle`，矩形用 `rectangle`）。两个数组须等长且非空，同一部件的出口下标不能重复。多选武器绑定到乘员席时，仍填写实际发射部件。武器配置的 `rvp_bolt_indices` 决定当前选装使用哪些出口。

每个出口需要独立的 `poly_mesh` 盖骨。可选的 `front_axis` 指定 Bedrock 模型空间的出口方向，默认 `+z`，反向填 `-z`。前后盖共骨时，客户端沿该轴分离两端，只切割出口侧外表面并沿用主贴图 UV。固定口沿和筒壁应放在其他骨上。

客户端根据弹体出生位置匹配出口，短暂遮挡对应盖骨。载具脚本继续负责空载与重装显隐。相机离出口超过 96 格时不新建碎片，生成数量还受客户端粒子预算限制。

#### `radar_scan_gates` 雷达展开后的启转条件

写在轮式或履带载具的显示配置。对象以扫描动画引用名为键，基座展开到允许位置后才播放对应扫描动画。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `switchable` | 省略 | 同一动画控制器中基座收拢动画的引用名，应与扫描动画引用名不同。 |
| `max_progress_s` | `0` | 允许扫描的最大基座收拢进度，单位秒。0 表示基座完全展开。 |
| `sweep_return_s` | `0` | 扫描首尾同姿态时的最远归位时间，单位秒。0 使用动画原回放速度。 |

#### 武器开火声音 `fire_sound`

写在 `assets/<命名空间>/display/weapon/<武器 ID>.json` 顶层，近、远音轨使用同一文件的 `sounds.fire` 与 `sounds.fire_far`。有效配置需包含近音轨，范围、音量与音调都必须为有限正数。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `max_distance` | `0` | 开火声音最远通知距离，单位格。0 使用原生播放。 |
| `far_distance` | `0` | 启用远音轨时的切换距离，单位格，须大于 0 且小于 `max_distance`。 |
| `volume` | `1` | 播放音量倍率。样本距离衰减由 `sounds.json` 配置。 |
| `pitch` | `1` | 播放音调倍率。 |

#### 弹药光源 `has_light` / `light_color` / `light_radius` / `light_intensity`

写在 `assets/<命名空间>/display/weapon/<武器 ID>.json` 顶层，对应本体 `AmmoDisplayPojo` 光源字段；RVP 的武器显示继承本体 `AmmoDisplay`，用于本体 0.6.4 动态光照的枪口闪光与弹体光源。写在载具 display 中不生效。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `has_light` | `true` | 是否启用该弹药的光源；`false` 时开火与弹体均不产生动态光。 |
| `light_color` | `[1, 0.72, 0.32]` | 光源颜色（线性 RGB，`[r, g, b]` 每分量 0–1）；任一分量越界时回退默认颜色。 |
| `light_radius` | 按口径自动 | 光源半径（格）。省略时按口径自动取 `clamp(sqrt(口径mm × 0.54), 2, 12)`；显式值须在 0–64 之间，越界回退默认 5 格。 |
| `light_intensity` | `0.32` | 光源强度，范围 0–8；越界回退默认值。半径或强度 ≤ 0、颜色为零向量时不发光。 |

#### `state_hidden_bones[]`（`RVP_StateHiddenBone`）

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `state` | 触发状态。目前支持 `landing_gear_up`（起落架收起）。 | — |
| `bones` | 该状态下隐藏（不渲染）的骨骼名列表。 | `[]` |
| `delay_ticks` | 进入状态后延时多少 tick 才隐藏（保证收起动作动画完整播放）；状态退出立即恢复渲染。 | `0` |

#### `distance_hidden_bones[]`（`RVP_DistanceHiddenBone`）

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `distance` | 玩家与载具距离超过该值（方块）时隐藏对应骨骼。 | `50` |
| `bones` | 隐藏的骨骼名列表。 | `[]` |

#### `lod_models[]` 整模型 LOD（`RVP_LodModel`）

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `model` | LOD 低模资源 ID（**必填**，如 `yourmod:entity/lod/vehicle_low`）。 | — |
| `model_air` | 离地（飞行）状态使用的 LOD 模型 ID；缺省与地面共用 `model`。 | — |
| `texture` | LOD 贴图资源 ID；缺省沿用原贴图。 | — |
| `dynamic` | 使用主模动画和脚本的同名骨姿态。常规实体和远距代理均支持。 | `false` |
| `distance` | 地面状态下的进入阈值（方块）。 | `32` |
| `air_distance` | 离地状态下的进入阈值（方块），通常小于 `distance`——飞行时 LOD 更早生效。 | `16` |
| `air_height` | 离地判定高度（方块）：载具相对地面高于该值视为离地。 | `10` |
| `zoom_distance` / `zoom_air_distance` | 缩放中（载具镜/RVP 武器缩放/原版望远镜）的显式进入阈值（方块）；缺省沿用 `distance × 全局缩放系数`（系数见 §6.3 `lod.lodZoom*`）。`-1` 表示未配置。 | `-1` |

> LOD 切换带滞后防抖：进入某级使用配置阈值，退回使用 `0.85 × 阈值`，避免边界抖动。

动态低模与主模的活动骨使用相同的名称、父级、局部轴、绑定角和枢轴。低模可以省略静态内饰和细节。姿态在本车主模实例上求值一次，按同名骨传递位移、旋转、缩放、显隐和发光标记。渲染只提交所选档。低模灯罩可用 `light_<灯具部件ID>` 命名，随本体灯具的有效状态切换全亮。灯罩用低模自己的图集，不额外挂载车模。

服务端载具 JSON 的可选顶层字段 `rvp_remote_visuals` 只影响已获准显示的远距代理。按需声明需要展现的弹仓和灯具，默认省略。以下设置同步 launcher 站第 0 个武器的余量和本车灯具亮灭，同时由已有部署阶段、进度和开关动画时长恢复支腿等联动骨。

```json
"rvp_remote_visuals": {
  "weapon_slots": { "launcher": 0 },
  "lights": true
}
```

`weapon_slots` 的键是实际武器站 ID，值是从零开始的物理站内武器索引，每站指定一个。多选槽即使余量为零也同步当前选中序号。客户端先恢复该车的选项和局部结构，再更新选中子项的余量。该扩展使用网络协议 89，客户端和服务端须配套更新。灯具和弹量使用已有视觉快照的可选尾段，未启用时沿用原字节布局。代理仅表现画面，不生成额外实体。双端使用匹配版本验证包含尾段的快照。远距策略、可见性、地面目标高度限制及 Billboard 选择继续生效。

#### `special_bone_effects[]` 屏骨条目尺寸档位（`ywzj_rvp_screen_size`，2026-10-14 座舱屏）

配置了座舱屏（`texture` 填 `rvp:cockpit/<类型>`）的 `special_bone_effects[]` 条目可加自定义字段 `ywzj_rvp_screen_size`：屏纹理边长档位 `256` / `512` / `1024`（其它值归档到最近档；同 RL 多载具取最大）。缺省 `512`。显存占用 256 档 ≈ 256KB、512 档 ≈ 1MB、1024 档 ≈ 4MB。

#### 方形水平仪屏骨

在显示模型上用独立的正方形屏面骨，例如 `illum_attitude_screen`。在 `display/vehicle` 的 `special_bone_effects` 数组内给该骨绑定 `rvp:cockpit/attitude`。只选屏面，不选外框、按键或玻璃。沿用已有的屏幕距离、分辨率和 UV 规则。

```json
{
  "bone": "illum_attitude_screen",
  "texture": "rvp:cockpit/attitude",
  "type": "transparent",
  "ywzj_rvp_screen_size": 512,
  "ywzj_rvp_screen_uv_mode": "fill"
}
```

方屏按机体俯仰和滚转绘制，每 5 度一格、每 10 度标数。屏面可见时每游戏刻最多刷新一次。未绑定时不申请专用渲染目标。若模型已按整幅画面展开 UV，可省略 `ywzj_rvp_screen_uv_mode`，使用默认的 `model`。同一屏面只绑定一个内容源。左下角的圆形驾驶员水平仪独立工作，不需要屏骨。

#### `special_bone_effects[]` 内 RVP 透明模式扩展

`special_bone_effects` 为本体字段，RVP 在其条目中扩展透明渲染模式：

| 字段 | 说明 |
| --- | --- |
| `ywzj_rvp_transparent_mode` | 透明渲染模式：`cockpit_depth_fix`（配合同条目的 `bone` 字段，修复半透明座舱盖等特殊骨骼的深度渲染问题）。 |

```json
{
  "model": "yourmod:models/vehicle/fighter.json",
  "texture": "yourmod:textures/vehicle/fighter.png",
  "bedrock_backend": "rvp",
  "no_cull_bones": ["canopy_glass"],
  "state_hidden_bones": [
    { "state": "landing_gear_up", "bones": ["gear_front", "gear_rear"], "delay_ticks": 20 }
  ],
  "distance_hidden_bones": [
    { "distance": 80, "bones": ["antenna"] }
  ],
  "lod_models": [
    { "model": "yourmod:models/bedrock/fighter_lod2.json", "distance": 120, "air_distance": 60 }
  ],
  "special_bone_effects": [
    { "bone": "canopy_glass", "ywzj_rvp_transparent_mode": "cockpit_depth_fix" }
  ]
}
```

### 2.12 骨骼模块定向红外对抗（DIRCM，`bone_modules.dircm`）

写在 `bone_modules.<骨块名>` 条目的 `dircm` 子对象（`modules` 数组需含 `"dircm"`）。每个配置了 `dircm` 的骨骼拥有**一个火力通道**：同时只能照射一个目标；配多个骨骼即多通道（如左右各一，配合 `facing_yaw ±90` 分侧覆盖）。照射骨骼被击毁后该通道失效。

**触发与干扰语义**：
- 扇区+距离+来袭角内的所有 RVP 导弹/火箭/炸弹（`RVP_BaseBullet`，机炮弹除外）都会**触发**（占用通道并建立激光光束）；
- 光束建立瞬间完成干扰判定——仅 **IR / AIR / HITL_TV / HITL_CLOS_TV** 制导的弹体被干扰（丢制导 + 清目标 + 强制偏转远离载具）；其余弹体不干扰但同样占通道、消耗充能；
- 干扰时强制把截获目标改写为弹体正下方地面点，且 **6 秒内禁止重新指定目标**（HITL 弹对地直飞无法重新截获）；
- HITL 弹为**临时干扰**：电视（HITL_TV）3 秒、指令线（HITL_CLOS_TV）6 秒后恢复制导能力（需操作员重新指定才重锁），期间其操作员视角叠加「中心→四周」白闪滤镜；
- ARH/SARH 雷达导引头不受影响（DIRCM 是红外对抗，对雷达导引头无效）；不干扰同阵营与自己发射的弹药。

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `laser_part` | 激光照射武器部件 id（`ywzj_vehicle:weapon` 型，兼作光束起点、失效锚点与动画联动锚点）。必填；缺省视为未启用。 | `null` |
| `facing_part` | 探测扇区朝向跟随的部件 id（随该部件旋转）；缺省跟随车体朝向。直升机建议不填（不随观瞄站转动）。 | `null` |
| `facing_yaw` | 扇区朝向水平偏置角（度）：正值朝车头右侧（-X）、负值朝左侧（+X）。左右双通道用 `±90`。 | `0.0` |
| `scan_fov` | 探测扇区全角（度），半角 = 值/2。 | `120.0` |
| `detect_radius` | 探测/照射距离（格），同时是光束断开阈值。 | `2000.0` |
| `approach_angle` | 来袭角判定（度，半角）：弹体飞行方向与「弹→车」连线夹角超过该值不触发（只照朝本车飞来的威胁）。 | `60.0` |
| `beam_tick` | 激光光束美术特效持续时长（tick）。干扰在光束建立瞬间即生效，本字段只控制特效跟踪时长。 | `20` |
| `charge_tick` | 一次照射后的充能时长（tick），期间通道不可用。 | `300` |
| `scan_interval_tick` | 扫描节流间隔（tick）。 | `5` |
| `exclude_owner_projectile` | 是否忽略本车自己发射的弹体。 | `true` |

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"bone_modules": {
  "dircm_l": {
    "modules": ["dircm"],
    "dircm": {
      "laser_part": "dircm_l",
      "facing_yaw": -90.0,
      "scan_fov": 120,
      "detect_radius": 192.0,
      "approach_angle": 60,
      "beam_tick": 20,
      "charge_tick": 300,
      "scan_interval_tick": 5,
      "exclude_owner_projectile": true
    }
  },
  "dircm_r": { "...": "同上，facing_yaw: 90.0" }
}
}
```

> 配套：`laser_part` 引用的部件须为 `parts` 内的 `ywzj_vehicle:weapon` 型部件（`structure_bone` 指向结构模型对应骨骼）；动画脚本可用 `getPartXRot/getPartYRot(<laserPart>)` 让发射器随动。调试：`/rvpdebug scanviz` 会以白色粒子（END_ROD）勾勒 DIRCM 干扰锥。

### 2.13 快速维修（`bone_modules.__vehicle__.maintenance`，模块 `MAINTENANCE`）

写在 `bone_modules.<骨块名>` 条目的 `maintenance` 子对象（`modules` 数组需含 `"MAINTENANCE"`）。**规范写法挂虚拟骨骼 `__vehicle__`**（载具级能力、永不可被击毁，与无骨骼 ECM 同构）；也可绑定实体骨（如发动机）——骨块被直击打掉则维修模块失效，快修无法触发（模块失效后无法用快修复自身，该能力即告失去）。顶层 `maintenance` 块保留为别名（自动映射到 `__vehicle__`，等价）。

按键默认 **`;`**（`key.ywzj_rvp.use_maintenance.desc`，可在按键设置改；2026-09-25 由 G 迁移）。触发校验：未被摧毁 / 冷却与生效期均就绪 / 触发者处于本车一号位 / 高度限制（当前实现基准见下表）。HUD 在干扰物信息组（热诱/箔条/ECM/烟雾）末尾按缺省递补显示"维修"行（维修中显示"维修中 Xs"倒计时 + wrench 扳手音效循环）。冷却与生效剩余经载具实体 NBT 持久化（随存档）。

**时序（2026-09-28 定版）**：按下 → 进入生效期（每 tick 回血 + 音效）→ 生效结束瞬间**才开始冷却计时**并**恢复骨骼模块**——按下维修的瞬间不恢复任何部件（防"边打边修"瞬时白嫖）。

生效结束瞬间执行**骨骼模块渐进恢复**（详见 [快速维修现状](../现状/载具与部件/快速维修.md)）：

- **设备类**：按完整维修队列筛选当前失效且可修的设备骨，恢复 `ceil(已毁数 × device_recover_chance)` 个，失效数大于 2 时至少恢复 2 个，上限为失效数；当前默认比例 0.30。命中配额的同骨可修模块一起恢复，正常部件也保留排序位置；
- **ERA**：按完整 ERA 队列筛选失效骨，恢复数量向上取整且至少 `era_recover_min`，上限为已毁数；与设备分配独立名额，不随机洗牌补足；
- `TRACK` 无功能消费点，**不在缺省白名单**且配置加入也不会被维修；
- `MAINTENANCE` 自身不恢复；本次真正修复的骨清空累计，其余有有效阈值的骨扣减阈值的三分之一，不再全车清零。

| 字段（`maintenance` 子对象） | 说明 | 默认值 |
| --- | --- | --- |
| `use_time_ticks` | 生效时长（tick），每 tick 回 `heal_per_tick_percent`% 最大血量。 | `80` |
| `wait_time_ticks` | 冷却时长（tick）。 | `300` |
| `heal_per_tick_percent` | 每 tick 回复量占最大血量百分比（80t × 0.25% = 一次恢复 20%）。 | `0.25` |
| `heal_parts` | 生效期是否同步回部件血量（每部件 +10% 上限，对齐扳手）。 | `false` |
| `require_max_altitude` | 启用时比较载具 Y 减世界最小建造高度（格），`< 0` 不限；离地高度约定见[待核对偏差](../README.md#待核对的实现偏差)。 | `-1` |
| `module_repair` | 模块渐进恢复子对象；缺省即下表默认值。 | `null` |

| 字段（`module_repair` 子对象） | 说明 | 默认值 |
| --- | --- | --- |
| `repairable_types` | 允许维修的模块类型白名单；空 = 除 `TRACK` 外全部（含 `ERA/RADAR/ENGINE/ENGINE_DAMAGED/BARREL/APS/JAMMER/DIRCM/COUNTERMEASURE/ECM_PASSIVE/ECM_ACTIVE/MAINTENANCE`）。 | 空（全类型） |
| `era_recover_fraction` | ERA 单次维修恢复比例（对已毁块数向上取整）。 | `0.25` |
| `era_recover_min` | ERA 单次维修至少恢复块数。 | `1` |
| `device_recover_chance` | 设备确定性数量比例，向上取整；失效数大于 2 时至少修 2 个，按完整队列优先。 | `0.30` |

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"bone_modules": {
  "__vehicle__": {
    "modules": ["MAINTENANCE"],
    "maintenance": {
      "use_time_ticks": 80,
      "wait_time_ticks": 300,
      "heal_per_tick_percent": 0.25,
      "heal_parts": false,
      "require_max_altitude": -1,
      "module_repair": {
        "repairable_types": [],
        "era_recover_fraction": 0.25,
        "era_recover_min": 1,
        "device_recover_chance": 0.25
      }
    }
  }
}
}
```

> 骨骼模块失效状态经 `S2CBoneModuleState` 同步客户端（JS 动画 `rvp_isEraActive`/`isModuleActive` 据此显隐渲染骨），快修恢复后同通道自动恢复显示；RADAR 恢复自动开机，ENGINE/ENGINE_DAMAGED/BARREL 恢复同时清对应累计表（防残存累计立即再跨阈值）。失效状态随独立存档持久化（跨退出重进，全链主世界单实例）。
>
> **焊枪部件修复**（2026-09-28）：手持本体焊枪（`ywzj_vehicle:repair_tool`）对准损坏部件骨骼持续照射 5 秒（100t，3 格内、须持续对准同一骨）→ 恢复该骨全部失效模块（快修同款联动）；载具/部件回血由本体焊枪自带。与快修系统相互独立。

---

### 2.14 干扰物（`countermeasure`，热焰/箔条/烟雾）

载具 JSON 顶层 `countermeasure` 块，键为子系统类型：`flare`（热焰弹）/ `chaff`（箔条）/ `smoke`（烟雾弹）。每个键是一个**系统对象**（`RVP_CountermeasureSystemData`）；键名大小写不敏感，`type` 字段缺省由所属键决定。系统启用条件：`total > 0` 且至少一个 `launcher_parts`。触发键位：热焰 H、箔条/ECM 左 Alt、烟雾 H（客户端按各自系统配置过滤）。

#### 系统对象字段（`flare` / `chaff` / `smoke`）

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `type` | 干扰物类型 `FLARE` / `CHAFF` / `SMOKE`，大小写不敏感；缺省由所属键决定。 | 空（随键） |
| `launcher_parts` | 发射装置部件 id 列表（本体 `WeaponUnit` 部件），作为出膛点与发射动画锚点。 | `[]` |
| `total` | 干扰物总数（弹舱容量）；`0` = 禁用该系统。 | `32` |
| `per_round` | 一轮发射数 m。 | `4` |
| `burst_rounds` | 总发射轮数 n（一次按键最多发射的轮数）。 | `8` |
| `launch_interval_tick` | 轮间发射间隔（tick）。 | `4` |
| `reload_tick` | 装填时间（tick），从 0 装填到 total。 | `200` |
| `decoy` | 干扰物实体属性（见下）。 | 见下 |
| `smoke` | 烟雾云属性；**仅 `SMOKE` 系统生效**（见下）。 | 见下 |
| `radar_jam_radius` | 箔条对雷达锁定的干扰判定半径（格）；**仅 `CHAFF` 生效**。 | `8.0` |
| `radar_jam_count` | 被锁定目标周围箔条数 ≥ 该值时雷达脱锁；**仅 `CHAFF` 生效**。 | `3` |
| `radar_jam_cooldown_tick` | 脱锁后目标短时间内不能被雷达选中/锁定（仍可被扫描）的时长（tick）；**仅 `CHAFF` 生效**。 | `60` |
| `bone_modules` | 关联的 `bone_modules` 骨块名列表：非空时对应骨块 `COUNTERMEASURE` 模块全部被击毁则本系统失去抛洒功能；为空不联动骨块。 | `[]` |
| `allowed_seat_indexes` | 允许使用本系统的座位索引数组（`0` = 一号位/驾驶位，按部件声明顺序编号）。**空/缺省时仅一号位可用**；非授权座位按键静默拒绝，且 HUD 行与锁定告警中的干扰物/ECM 释放文案不显示。gunner AI 自动干扰不受限。 | `[]`（仅一号位） |

#### `decoy` 子对象（`RVP_CountermeasureDecoyData`）

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `lifetime_tick` | 单发干扰物存活 tick（有效干扰窗口）。 | `160` |
| `speed` | 出膛初速（m/tick，沿发射装置瞄准方向，叠加载具速度）。 | `0.5` |
| `gravity` | 下落加速度（热焰弹建议 `0.02` 漂浮更久；箔条建议 `0` 悬浮）。 | `0.02` |
| `drag` | 空气阻力系数，速度按 `velocity *= (1 - drag)` 衰减。 | `0.05` |
| `spread` | 发射散布半径（格，发射时随机偏移）。 | `1.0` |
| `glow_color` | 发光颜色（`0xRRGGBB`），作用于 billboard 贴图颜色倍乘。 | `0xFFFFFF` |
| `halo_scale` | 光晕/billboard 尺寸倍率（光圈大小）。 | `1.0` |

#### `smoke` 子对象（`RVP_CountermeasureSmokeData`，仅 `SMOKE` 系统）

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `lifetime_tick` | 云团存活 tick（含弹道飞行段），到点消散。 | `100` |
| `radius` | 云团最终半径（格），AABB 从 0 随时间膨胀到该值；需显著大于导弹近炸半径。 | `10.0` |
| `speed` | 出膛初速（格/tick，沿发射装置瞄准方向，叠加载具速度）。 | `1.0` |
| `gravity` | 下落加速度（格/tick²），用于出膛弹道飞行段。 | `0.05` |
| `explode_tick` | 出膛后延迟该 tick 爆炸生成烟雾云。 | `10` |
| `rise_speed` | 烟雾预留上升速率（格/Tick）；已有字段声明，当前烟幕运动未读取。 | `0.03` |
| `opacity` | 遮蔽强度 0~1（预留：后续分级遮蔽/视线衰减，当前仅作数据保留）。 | `1.0` |
| `drift` | 风/随机飘移幅度（格/tick，预留）。 | `0.0` |

配置示例（热焰 + 箔条 + 烟雾）：

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"countermeasure": {
  "flare": {
    "launcher_parts": ["decoy_flare_barrel"],
    "total": 32, "per_round": 4, "burst_rounds": 8,
    "launch_interval_tick": 4, "reload_tick": 200,
    "decoy": { "lifetime_tick": 160, "speed": 1.0, "gravity": 0.052, "drag": 0.02, "spread": 0.6, "glow_color": 16711680, "halo_scale": 1.6 }
  },
  "chaff": {
    "launcher_parts": ["decoy_flare_barrel"],
    "total": 32, "per_round": 4, "burst_rounds": 8,
    "launch_interval_tick": 4, "reload_tick": 200,
    "radar_jam_radius": 8, "radar_jam_count": 2, "radar_jam_cooldown_tick": 60,
    "decoy": { "lifetime_tick": 100, "speed": 1.0, "gravity": 0.052, "drag": 0.02, "spread": 2.5, "glow_color": 16777215, "halo_scale": 0.7 }
  },
  "smoke": {
    "launcher_parts": ["turret_smoke_grenade_l", "turret_smoke_grenade_r"],
    "total": 4, "per_round": 2, "burst_rounds": 2,
    "launch_interval_tick": 4, "reload_tick": 250,
    "smoke": { "lifetime_tick": 100, "radius": 10.0, "speed": 1.0, "gravity": 0.01, "explode_tick": 10, "rise_speed": 0.0, "opacity": 1.0, "drift": 0.0 },
    "decoy": { "glow_color": 16777215, "halo_scale": 4.0 }
  }
}
}
```

> 干扰物系统完整数据模型见 [干扰物数据模型](../现状/载具与部件/干扰物数据模型.md)。

---

### 2.15 观瞄 CRT 语法糖与射弹原点分离

`rvp_scope_reticle` CRT 观瞄中央线框。可选 `china_scope`（中国）、`russia_scope`（俄罗斯）、`soviet_scope`（苏联）、`usa_scope`（美国）、`usa_1957_scope`（美式黑色刻线、黑色读数）、`germany_scope`（德国）、`france_scope`（法国）。省略或未识别时使用当前观瞄的默认准星。

**`optical_sight_type` CRT 语法糖（2026-10-14/20，解析期归一）**：武器条目 `optical_sight_type` 支持两个非枚举糖值——
`crt_ui`：关闭 CRT 屏幕后处理、保留 CRT 观瞄 HUD（不改写会因本体枚举无此值静默退化为 1x1 小点）；
`crt_ui_operator`：在 `crt_ui` 基础上自动补 `rvp_optical_sight_follow_pitch: true`，让开镜相机挂点走炮口骨（xTurnGroup）跟随炮管俯仰（对齐本体 operator 的位置行为）。两者解析期均落成合法值 `"crt"`。
`rvp_optical_sight_follow_pitch` 也可作为独立布尔字段显式配置（不写 = false）。

#### 观瞄视角射弹原点分离（`rvp_sight_fire_disguise`，写在武器站字段内）

启用后：玩家处于观瞄视角（SCOPE）操作本站开火时，实际弹体从**观瞄相机坐标**射出（方向不变），
消除观瞄相机离炮闩枢轴过远带来的抵近射击偏差；客户端在前 `disguise_ticks` 内把弹体模型/曳光
平移渲染成"从炮口射出"的伪装弹道，随后 `blend_ticks` 内平滑合流真实弹道。
**字段缺失 = 功能关闭**，站上全部弹种（含 `modding_only_multi` 变体）自动继承。

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `rvp_sight_fire_disguise` | 武器站级对象，见下；不写 = 关闭。 | 无 |
| `rvp_sight_fire_disguise.disguise_ticks` | 伪装持续 tick：真实弹出生后渲染平移到"炮口出发平行弹道"的时长。 | `1` |
| `rvp_sight_fire_disguise.blend_ticks` | 合流 tick：伪装位置向真实弹道 smoothstep 过渡时长（0 钳为 1）。 | `3` |
| `rvp_sight_fire_disguise.max_distance` | 服务端防滥用距离帽：观瞄射出点距载具原点超过该值（格）的覆盖请求被拒绝。 | `32.0` |
| `rvp_sight_fire_disguise.camera_depression_compensation_deg` | 观瞄期间增加的俯角上限，单位度。正值增加下压范围，0 或负值关闭。 | `0` |

载具 `parts[]` 武器站对象片段（合并到对应武器站内）：

```json
{
"rvp_sight_fire_disguise": { "disguise_ticks": 1, "blend_ticks": 3, "max_distance": 32.0 }
}
```

### 2.16 引擎部件（`bone_modules.<骨>.engine`，模块 `ENGINE` / 运行时标记 `ENGINE_DAMAGED`）

写在 `bone_modules.<骨块名>` 条目的 `engine` 子对象（`modules` 数组需含 `"engine"`，骨名通常为结构模型的引擎骨如 `Engine`）。引擎部件**不由单发伤害直毁**，而由**累计直击伤害**（实际到骨伤害口径：乘命中倍率、过装甲层后的最终入账值）分级驱动：

- 累计 ≥ `threshold_light` → **重创档**（`ENGINE_DAMAGED` 写入失效表）：极速/转向上限 ×`power_multiplier_damaged`（默认 0.5，坦克 50→25 KPH）、动力/加速度 ×0.75（保留起步能力）；可正常驾驶、炮塔/武器/雷达不受影响；
- 继续累计 ≥ `threshold_heavy` → **瘫痪档**（`ENGINE` 模块失效）：全部动力字段 ×0.0001 趴窝；不关发动机、不压 POWER（方向机/高低机照常）。

**两档均无时间衰减、永久状态**；随失效表持久化（跨退出重进保持）；重创档即失效设备——维修面板失效置顶、可入维修顺序队列指定优先级、快修按设备配额恢复。全程不碰 `ENGINE_ON`/POWER（`hasPower()` 门保持原样）。服务端每 tick 经 `VehicleMoveEvent` 覆写动力字段为本体 JSON 配置值×倍率（配置每 tick 直读，本体重注入下一 tick 即被纠正）；NaN/除零多重防护（瘫痪倍率 0.0001 而非 0）。诊断：`/rvpdebug engine on` 写 `logs/rvp_engine_debug.log`（入账/累计/阈值逐发对账）。

已配 18 台陆地载具：履带坦克 550/800、步战/防空/轮式 450/700（Java 缺省仅兜底）。

| 字段（`engine` 子对象） | 说明 | 默认值 |
| --- | --- | --- |
| `threshold_light` | 重创档累计伤害阈值（实际到骨伤害，无衰减）。 | `60` |
| `threshold_heavy` | 瘫痪档累计伤害阈值（≥ 重创档，写反自动抬升）。 | `150` |
| `power_multiplier_damaged` | 重创档极速/转向上限倍率（动力路恒 ≥0.75，不随此字段）。 | `0.5` |

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"bone_modules": {
  "Engine": {
    "modules": ["engine"],
    "engine": { "threshold_light": 550, "threshold_heavy": 800 }
  }
}
}
```

> 通用单发直毁路径跳过 ENGINE，分档使用引擎专用累计阈值；当前爆炸波及也有设备累计入账路径，不能继续按“仅直击”配置与验收。阈值、累计和状态持久化按当前管理器核对，详见[模块现状](../现状/载具与部件/雷达引擎与骨骼模块.md)。

### 2.17 炮管部件（`bone_modules.<骨>.barrel`，模块 `BARREL`）

写在 `bone_modules.<骨块名>` 条目的 `barrel` 子对象（`modules` 数组需含 `"barrel"`）。骨名遵循本体约定：**`structure_bone + "_barrel"`**（如 `turret` 站 → `turret_barrel`）；结构模型无该骨时回退 `structure_bone` 本名（同轴机枪站形态）。弹炮结合车机炮骨（`turret_barrel`）与导弹发射管（`missile_barrel`）分属不同武器站，互不波及。

**单档累计语义（无衰减永久）**：命中炮管骨的实际到骨伤害累计 ≥ `threshold` → `BARREL` 模块失效（进失效表：持久化、面板炮管栏目红框置顶、维修顺序队列可指定优先级、失效冒烟、快修设备 ceil 配额）→ **整个炮管所在武器站禁止射击**：

- 覆盖玩家 + gunner AI（gunner 在索敌/选弹层直接跳过坏炮管站）+ 全部 RVP 武器类型与弹种（服务端 `Multi` 委托子武器必经 gate，**切弹种无法绕过**）；
- BURST/AHEAD 连发中段炮管被打坏即中断剩余弹；装填与切弹不拦（修好装填态保留立即可射）；
- 拒绝射击时动作栏提示 `ui.rvp.barrel_destroyed`（"炮管损坏，请先维修"）；其它武器站不受影响。

快修恢复并清理本次修复炮管的累计。当前列装以根权威包各载具 `bone_modules` 为准，配置与消费方见[雷达引擎与骨骼模块](../现状/载具与部件/雷达引擎与骨骼模块.md)。

| 字段（`barrel` 子对象） | 说明 | 默认值 |
| --- | --- | --- |
| `threshold` | 炮管彻底损坏累计伤害阈值（实际到骨伤害，无衰减永久）。 | `300` |
| `threshold_light` | 可选受损档阈值（2026-09-28 两档炮管）：累计达到 → 炮管受损，此后每次射击 1/3 正常（散布 ×10）/ 1/3 哑火 / 1/3 炸膛（爆炸特效 + 直接彻底损坏）。**缺省 0 = 单档**（无受损档，直接损坏）。 | `0` |
| `linked_bones` | 炮管关联骨名数组（2026-12-16，n 对一写法）：结构模型中额外的炮管 OBB 骨名列表，命中这些骨时不再独立建炮管部件，而是累计到声明它的主炮管骨（通常 `structure_bone + "_barrel"`）并共用同一套 `BARREL` / `BARREL_DAMAGED` 状态、阈值与武器站门控。关联骨可单独配置 `hitbox_damage_factor` / `hitbox_display_name`（未配时继承主炮管骨倍率/别名）；不能与自身 `bone_modules` 条目重名（重名时按旧写法保持独立）。不写即旧写法单骨，行为不变。 | `[]` |

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"bone_modules": {
  "turret_barrel": {
    "modules": ["barrel"],
    "barrel": { "threshold": 300 }
  }
}
}
```

多骨关联写法（n 对一，可选；2026-12-16）：把额外炮管 OBB 骨名写进主炮管条目的 `barrel.linked_bones`。命中这些关联骨（如炮闩 OBB `turret_barrel_2`）时，伤害累计与 `BARREL` / `BARREL_DAMAGED` 状态都归到主炮管骨 `turret_barrel`，武器站停火/受损门控、维修面板和快修/焊枪都视为同一炮管部件；旧写法不写 `linked_bones` 保持原行为。倍率/显示名可按关联骨名单独配置，未配时继承主炮管骨。

```json
{
"bone_modules": {
  "turret_barrel": {
    "modules": ["barrel"],
    "barrel": {
      "threshold": 300,
      "threshold_light": 120,
      "linked_bones": ["turret_barrel_2", "turret_breech"]
    }
  }
}
}
```

> `turret_barrel` 命中判定使用武器站实时炮管组 OBB（随炮塔/炮管转动；2026-09-28 修复了旧版静态 bind-pose 残留命中盒问题）。

### 2.18 部件失效冒烟开关（`bone_modules.<骨>.smoke`）

`bone_modules.<骨块名>` 条目的顶层布尔字段（2026-09-28）：该骨模块失效后是否在骨的实时命中 OBB 内生成损坏黑烟（引擎骨：重创黑烟/瘫痪火星火焰；含炮管/雷达/APS 等全部模块）。**缺省 `true`**（不写即冒烟）。

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"bone_modules": {
  "turret_barrel": { "modules": ["barrel"], "barrel": { "threshold": 300 }, "smoke": false }
}
}
```

> 黑烟使用 RVP 损坏烟渲染类型（深度只测不写）；配 `hideBone` 联动（JS 动画 `rvp_isModuleActive`）的部件建议关烟（如带 hurt 受损骨的坦克主炮）。

### 2.19 残件隐藏渲染骨（`rvp_part_hidden_bones`，2026-10-07）

载具 JSON **顶层**对象（与 `parts` 同级），由 `VehicleDataManagerMixin` 在数据包 apply 阶段解析进 `RVP_PartHiddenBonesCache`，**残件（脱落部件/飞头）渲染器** `RVP_VehiclePartRender` 消费：渲染该部件残件前，把列出的渲染模型骨 `BoneState.visible` 置 `false`——渲染库在画几何与子树递归之前检查该标志，**本骨连同整棵子树一并跳过**。用途：坦克飞头后炮口焰骨（如 `turret_muzzle_flash`）会跟着残件画出来（残件不走整车渲染的 `setSpecialBoneVisible(false)`、也不跑动画，`static` 动画压不下去），本字段在数据层隐藏之。

载具 JSON 顶层对象片段（合并到对应载具文件）：

```json
{
"rvp_part_hidden_bones": {
  "turret": ["turret_muzzle_flash"]
}
}
```

| 项 | 说明 |
| --- | --- |
| 键 | `parts[].id`（部件 id，通常为飞头部件 `turret`）。 |
| 值 | **渲染模型**（bedrock geometry）里的骨名数组，可多个；只对该键写明的部件生效。 |
| 影响范围 | 仅残件渲染（含被隐藏骨的射线检测，`rayTraceCubes` 同样跳过）；整车渲染、动画、命中判定零变化；未配置载具零变化。 |

**同步与验收边界**：当前专服客户端已由 `S2CVehicleRvpConfig` 调用 `RVP_VehicleSupplementListener.applyFromJsonMap` 填充静态隐藏表；动态隐藏快照另行处理。是否生成残件还取决于实际部件与损伤配置，单机和专服画面须分别验收，不沿用旧“专服未下发”结论。

**当前配置**以根权威包 `rvp_part_hidden_bones` 为准；静态隐藏、动态快照、挂架补画与同步入口见[残件隐藏渲染骨现状](../现状/载具与部件/残件隐藏渲染骨.md)。

### 2.20 EODAS 与 IRST 被动红外搜索

在载具顶层的 `bone_modules.<受击骨>` 中，把 `eodas` 或 `irst` 加入 `modules`，同时设置 `infrared_search`。设备接入模块损伤与维修，骨上的 `min_damage` 控制累计失效阈值。扫描范围使用机体坐标，俯仰负值向上，正值向下。EODAS 额外提供座舱穿透滤镜，标记功能也适用于第三人称。

| `infrared_search` 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `range` | `0` | 探测半径，单位格。须为有限正数，实际扫描还受客户端原生视距和已加载区块限制。 |
| `yaw_half_angle` | `180` | 机鼻两侧的水平半角，单位度，取值大于 0 且不超过 180。 |
| `min_pitch` | `-90` | 俯仰下界，单位度，须不小于 -90。 |
| `max_pitch` | `90` | 俯仰上界，单位度，须不大于 90 且大于 `min_pitch`。 |

三个角度取默认值时为全向。识别阈值固定为严格超过 50%。载具采用可见度 30%、参考画幅投影尺寸 30%、热量 40%，导弹采用可见度 30%、距离 30%、热量 40%。这组权重由代码提供，车包可配置扫描距离、角度与受击骨。

### 2.21 炮塔方向机

在 `bone_modules.<受击骨>.modules` 声明 `turret_traverse`，并为同一条目填写以下 `turret_traverse` 对象。阈值使用累计到骨伤害点。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `part_id` | 必填 | 本车武器站的 `parts[].id`。 |
| `threshold_light` | `200` | 一级受损阈值，须为有限正数。 |
| `threshold_heavy` | `600` | 二级损坏阈值，正值须大于一级阈值。填写 0 仅启用一级。 |

### 2.22 主动电子战（`bone_modules.<骨>.ecm_active`，模块 `ECM_ACTIVE`）

写在 `bone_modules.<骨块名>` 条目的 `ecm_active` 子对象（`modules` 数组需含 `"ecm_active"`）。释放后进入主动干扰状态并在冷却结束后恢复，状态按载具运行；加入/离开世界有独立存取。部署式车载无人机干扰对部署子车生效，目标须为当前局敌对/非同阵营（BFMC 等提供器优先，局外按同 team 玩家/同 faction gunner 判定），已干扰目标不刷新剩余时长。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `active_duration_ticks` | `200` | 主动干扰持续时长（tick），≥1。 |
| `cooldown_ticks` | `600` | 冷却时长（tick），≥0；与持续时间并行计时，不叠加。 |
| `decoy_count` | `4` | 释放时生成的假目标数量，钳制到 0～20。 |
| `decoy_lifetime_ticks` | `200` | 假目标存活时长（tick），≥1。 |
| `ammo_jam_radius` | `300.0` | 弹药干扰半径（格），≥0。 |
| `vehicle_jam_radius` | `400.0` | 载具干扰半径（格），≥0。 |
| `gps_offset_meters` | `20.0` | GPS 制导弹药落点随机偏移半径（米），≥0。 |
| `fake_lock_min` | `5` | RWR 伪造锁定源数量下限，≥1。 |
| `fake_lock_max` | `10` | RWR 伪造锁定源数量上限，≥下限。 |
| `fake_lock_duration_ticks` | `120` | 伪造锁定持续时长（tick），≥1。 |
| `fake_lock_sources` | 内置 10 种 | 伪造锁定 `radartype` 文案池，空/缺省使用默认池。 |
| `radar_unlock` | `true` | 是否对被干扰载具执行雷达脱锁（清雷达/武器站锁与待定锁）。 |
| `arm_priority_ticks` | `100` | 反辐射导弹高优先级窗口（tick），≥0。 |
| `arm_memory_jitter_meters` | `7.0` | 反辐射导弹记忆落点随机抖动半径（米），≥0。 |
| `nctr_names` | 内置 9 种 | 假目标 NCTR 假标识池，可单独覆盖。 |
| `allowed_seat_indexes` | `[]`（仅一号位） | 允许手动触发主动 ECM 的座位索引数组；空/缺省仅驾驶位（0），gunner 自动触发不受此限。 |
| `uav_jam_duration_ticks` | `100` | 对部署式车载无人机的单次干扰时长（tick，100 tick = 5 秒），≥0；0 关闭无人机干扰。 |
| `uav_jam_radius` | `20.0` | 对部署式车载无人机的干扰球半径（格/米，以 ECM 载具为球心），≥0；0 关闭；Gunner 自动 ECM 也按该半径检测敌对部署式子车。 |

## 3 部件 JSON 扩展

### 3.1 武器站部件扩展

**飞机观瞄站**：权威包沿用本体 `ywzj_vehicle:weapon`，不需要额外开关或站名单。固定翼站具有非空且非 `NONE` 的观瞄类型、启用 `with_focus_locker`，且扣除部件固定俯仰角后的范围越过 ±90° 时，默认进入 RVP 会话及双端单次机构推进；限位、转速、供电和损伤仍约束实际角。`crt_ui` 只指定 CRT 的显示配置，不是接管开关。完整条件与验收入口见 [飞机观瞄吊舱与视角控制](../现状/Gunner与无人载具/飞机观瞄吊舱与视角控制.md)。
武器站观瞄字段可以写在载具 `parts[]` 对应的武器站对象内。

| 字段 | 默认值 | 生效条件 |
| --- | --- | --- |
| `rvp_scope_reticle` | 省略 | CRT 观瞄中央线框。可选 `china_scope`（中国）、`russia_scope`（俄罗斯）、`soviet_scope`（苏联）、`usa_scope`（美国）、`usa_1957_scope`（美式黑色刻线、黑色读数）、`germany_scope`（德国）、`france_scope`（法国）。省略或未识别时使用当前观瞄的默认准星。 |
| `with_night_vision` | `false` | 提供夜视模式，与同层的 `with_thermal_imager` 分别配置。 |
| `thermal_imager_type` | `["high", "white_hot"]` | 已启用热像时生效。数组写法 `[清晰度x, 热成像颜色a, 热成像颜色b...]`：首项清晰度为 `low`（低清）、`medium`（中清）、`high`（高清）；后续颜色可选 `white_hot`（白热）、`black_hot`（黑热）、`green_low_light`（绿色微光）、`blue_low_light`（青蓝微光）、`yellow_purple`（紫黄铁红）、`red_hot`（酒红）。载具默认使用清晰度 x 下首先声明的颜色 a；`[清晰度x, 颜色a, "all"]` 可用该清晰度全部颜色且默认 a；`[清晰度x, "all"]` 可用全部颜色且默认白热。省略或格式非法回退 `["high", "white_hot"]`；已移除极低清与旧字符串写法。热像颜色只在改装界面切换，未在改装界面改过时使用默认色 a（本体热成像键只开关热像，不再循环切换颜色）。 |
| `rvp_focus_lock_snap_radius` | `0` | 焦点锁定时吸附到附近载具的半径，单位格。0 关闭吸附。 |
| `rvp_rear_depression_block` | 省略 | 按武器站局部偏航限制俯角。`center_yaw_deg` 为受限扇区中心，默认 180°。`half_angle_deg` 为核心半角，默认 28°。`min_elevation_deg` 为核心区最低仰角，默认 0°（水平），范围 0–90°，受本站机械上限约束。`blend_deg` 是核心区两侧向外恢复正常俯角的宽度，默认 8°，0 表示直接切换。正最低仰角的普通非稳定站还在转向的同一刻校验过渡，按高低机速度抬炮。陆盾 3000 炮位默认朝后，中心 171°、核心半角 42°、过渡 4°、最低仰角 20°，−143° 至 +125° 保留完整行程。 |

**可越过竖直方向的飞机观瞄站**：部件 `type` 使用 `ywzj_rvp:optical_weapon`。
它继承本体武器站，使用统一光学运动、实际视线和独立 C2S/S2C 快照；鼠标灵敏度与机械加速度有专用配置。机械仍受本车转速和范围约束。当前根权威包没有该部件类型实例，不能据代码已注册认定现有飞机已经切换。
普通武器站继续使用原类型。详情见 [飞机观瞄吊舱与视角控制](../现状/Gunner与无人载具/飞机观瞄吊舱与视角控制.md)。

**空座武器接管**在载具 JSON 根级配置，省略时关闭。MI-28 使用 `"rvp_fallback_weapons": {"auto_cannon": "sighting_system2"}`。AH-64 将 `auto_cannon` 交给 `sighting_system`，AH-1Z 和直-10 将 `weapon0` 交给 `sighting_system`。键是直接挂载单件武器的非座位子站 ID，值是可接管的武器座位 ID。原席位由 `weapons[].part_unit_id` 确定。原席空闲时，接管席通过正常切武选择同一件武器，沿用原弹量、热量和装填进度。原席有玩家或 AI 入座时收回控制权，正在使用该炮的主驾恢复先前武器，需重新按下开火键。瞄准和火控使用操纵席的配置。

以下字段写在武器站**部件 JSON**内（`parts` 数组某部件的同级字段，由 `WeaponUnitPojoMixin` 注入）：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `rvp_fire_control_mode` | 火控模式标记：空（默认，不覆盖本体默认）；`rvp_rf` 要求当前传感器为RF，为RVP机炮启用弹道预瞄，为RVP导弹启用雷达硬锁目标三态跟踪，其他武器保留原软火控；`rvp_ballistic_lead` 为RVP机炮启用与传感器解耦的通用弹道提前量火控，可复用本体IR/EO/RF实体锁定链。 | `""` |
| `rvp_coincidence_rangefinder` | 开启后在第一人称炮镜内按测距键，80 个游戏刻后显示距离，按测距时选定的弹药自动抬表。读数和抬表角保持到下一次测距，不持续追踪目标。未命中、切弹或火控损坏时归零。与激光测距同时配置时优先合像测距，不发送激光告警。 | `false` |
| `rvp_laser_rangefinder` | 开启时，选择 `MACHINEGUN` 弹种，在第一人称观瞄内可用本体导引头键测距。第三人称和座舱视角使用常规自动火控。观瞄准星居中，意图圈按武器站的目标角投影。射线仅在视距及已加载地形内判定。载具取命中的 OBB 中心，敌对载具收到激光告警。结果延迟 10 个游戏刻显示，距离固定为按键时的读数，空白距离显示 `---`，抬炮角显示为正角。炮管随准星保留本次装表，遇到机械限位时限制实际补偿。切换弹种或测距落空时归零，离开观瞄清除本次测距。FCS 损坏期间测距卡显示受损，再按测距键可手动归零。 | `false` |
| `rvp_fire_control_modes` | 预瞄圈火控三态**开放子集**（字符串数组，6 键循环只在此子集内轮转）：合法值仅 `auto`（自动锁预瞄圈）、`semi`（半自动叠加鼠标偏置）、`manual`（手动）三个，大小写不敏感、重复项自动去重，其余值一律视为非法。未配置或全非法值 = 三种全有（存量载具零变化）；子集不含半自动时，初始模式取数组首个合法项。写法对齐 `guidance_data.hitl_video_modes`。 | 未配置（三种全有） |
| `rvp_rf_off_axis_deg` | `rvp_rf` 火控离轴限制（度）。机炮获得有效提前量解时按历史规则使用该值的 `0.1` 倍；RVP导弹的 `SEMI_AUTO` 双轴锁存及其他非机炮软修正使用原值。 | `10.0` |
| `rvp_fire_control_off_axis_deg` | `rvp_ballistic_lead` 通用弹道提前量火控离轴限制（度），仅当前武器为RVP `machinegun` 且IR/EO/RF锁定链有效时生效；执行器按配置原值使用。 | `10.0` |
| `rvp_disable_crt_effect` | CRT 开镜时以 RVP CRT UI Lite 替换本体后处理，不关闭 CRT HUD；`crt_ui` 和 `crt_ui_operator` 在未显式设置时补 `true`。 | `false` |
| `rvp_follow_parent_only_part_unit_ids` | 仅跟随父级部件旋转的部件 id 列表。 | `[]` |
| `rvp_structure_bolt_bones` | 多挂点武器的**挂点骨骼名列表**。本体 `initStructureModel` 只为 `xTurnBone`（`structure_bone + "_barrel"`）构建**一个** Bolt，左右两侧挂架（如 `variable_agm_1_barrel` / `variable_agm_2_barrel`）只有第一个挂点有 Bolt，导致挂架渲染偏移到单侧。列出全部挂点骨骼后，`WeaponUnitDataMixin` 会自动跳过本体已处理的 `xTurnBone`，为其余骨骼计算偏移并**补充 Bolt**。 | `[]` |
| `rvp_optical_sight_pivot` | 观瞄基准枢轴（`[x, y, z]`，**渲染模型骨块 pivot 像素值**，内部 `/16` 转方块单位）。默认观瞄位置 = `结构骨枢轴 + opticalSightOffset`；配置本字段后改为 `渲染骨枢轴/16 + opticalSightOffset`，用于“观瞄点相对某个渲染骨骼（如机枪观瞄镜）而非武器站结构骨枢轴”的场景（T84BM 机枪观瞄即以 `guanmiao` 骨骼为基准）。未配置时为 `null`（不生效）。 | `null` |
| `rvp_optical_sight_pivot_follow_yaw` | 需先配置 `rvp_optical_sight_pivot`。为 `true` 时，开镜视点先绕已配置的观瞄枢轴（按渲染模型 X 轴镜像，旋转角取武器站当前插值偏航 `getViewYRot`）随武器站偏航旋转，再应用炮塔等父部件姿态；用于观瞄骨随武器站偏航旋转的周视镜（如 HSTV-L、K2、BTR-90A、T84BM 的车长站）。`false`/未配置时沿用原算法：视点只随父部件旋转，不随武器站偏航。 | `false` |

通用弹道提前量火控示例（字段写在负责操作与锁定的根武器站上）：

```json
{
  "rvp_fire_control_mode": "rvp_ballistic_lead",
  "rvp_fire_control_off_axis_deg": 10
}
```

三态开放子集示例——只保留自动与手动两态（6 键在两态间循环）：

```json
{
  "rvp_fire_control_modes": ["auto", "manual"]
}
```

单态子集（如只允许自动）时 6 键按键无效果，模式恒为该态：

```json
{
  "rvp_fire_control_modes": ["auto"]
}
```

该模式不负责搜索目标或自动开火。它只消费本体已经建立并维持的实体锁定，使用当前RVP机炮的初速、重力、阻力和载具速度继承参数计算预瞄点，再由 `STABLE`、`SEMI_AUTO`、`OFF` 三态决定炮塔控制方式。

`rvp_rf` 下当前选中武器为RVP `missile` 时也可切换完整三态：`STABLE` 严格跟随雷达硬锁目标中心；`SEMI_AUTO` 在硬锁目标方向上叠加玩家锁存的局部俯仰/方位偏置；`OFF` 完全手动。只认本车火控雷达或外置雷达的正式硬锁，不认仅写入 `WeaponUnit.lockedEntity` 的TWS/导引头软航迹；无硬锁时不驱动自动视线。当前制导阶段为 `SACLOS` 且已有 `predict_target_pos: true` 时，`STABLE` 还会让服务端以正式硬锁目标生成临时实体意图，复用现有PIP预测拦截；切换到其它模式、丢锁、请求超时或PIP门控不满足时立即回退原SACLOS视线制导。临时意图不写弹体持久 `targetEntity`。该行为不新增JSON字段。

### 3.2 雷达部件扩展

以下字段写在雷达部件 JSON 内（由 `RadarUnitPojoMixin` 注入）：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `radar_role` | 雷达角色：`all`（默认，可搜索可锁定）/ `search`（仅搜索，不可锁定）/ `fire_control`（火控雷达，多雷达时锁定优先）。 | `all` |
| `scan_animation_mode` | 扫描模式：`phase`（走 RVP 雷达路线：全扇区 O(实体) 扫描 + 接触保活 + BVR 合并 + `scan_period_tick` 节流 + 合成扫描线动画 + 按扫描周期的搜索告警节奏）；**未配置或写其他值 = 纯本体行为，RVP 完全不干预**（2026-09-06 起删除 RVP 机械扫描支持，原"机械雷达补 RVP 弹体/接触保活"行为移除）。 | `mechanical` |
| `nctr_mode` | NCTR 非合作目标识别模式：`NONE`（默认，关闭）/ `EARLY`（早期简化识别）/ `MODERN`（现代识别，写任意非 `NONE`/`EARLY` 值均可）。 | `NONE` |
| `scan_period_tick` | 扫描周期（tick）。 | `0` |
| `scan_line_when_locked` | 锁定时是否显示扫描线。 | `false` |
| `contact_hold_tick` | 脱锁后目标保持显示的 tick。 | `0` |
| `enable_hms` | 头盔瞄准具（HMS）开关：`false` / `true` / `onlyACM`（仅格斗模式）。固定翼在仅格斗模式下使用机头方向，转动观瞄和自由视角不改变雷达捕获轴。未写时视为 `FULL`（启用）。 | 未写 |
| `scan_min_height` | 目标包围盒中心相对于地表的最小扫描高度，单位格。相控阵用实际已加载的地形和服务端雷达高度样本判定远距载具目标，包括无人载具。 | `25` |
| `scan_max_height` | 扫描最大高度（格）。 | `10000` |
| `chaff_resistance` | 雷达对箔条目标的锁定抗性（0~1）：箔条可作为雷达锁定目标，但按此值对箔条施加锁定候选评分罚分（越大优先级越低，非完全不可锁）。默认 `0.5`，具备相当的抗箔条能力。 | `0.5` |
| `scan_vehicle_only` | 仅扫描/跟踪载具：`true` 时扫描与锁定只保留载具目标，排除弹药、箔条等非载具实体（扫描与接触保活均过滤）。适合“对地补盲雷达”（如长弓桅顶雷达）。 | `false` |

> `enable_hms` 为 `JsonElement`：写布尔或字符串均可；`false`/`off`/`none` 表示关闭，`onlyACM`/`only_acm`/`acm` 表示仅空战模式启用，其余值视为完整启用。

### 3.3 本体火箭弹武器数据扩展（`ballistic_*`）

以下字段写在**本体火箭弹武器的 JSON**（`VehicleRocketWeaponData`，由 `VehicleRocketWeaponDataMixin` 注入），用于启用**火箭弹弹道预瞄**（按重力/阻力积分预测落点，供 CCIP 瞄准圈使用）。消费方为 `RVP_RocketBallistics`。

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `ballistic_enabled` | 是否启用该火箭弹的弹道预瞄。`false` 时 `RVP_RocketBallistics.resolve` 直接返回 `null`，不做落点预测。 | `false` |
| `ballistic_gravity` | 预瞄积分用的重力（格/tick²）。取负值按 `0` 处理。 | `0.03` |
| `ballistic_drag` | 预瞄积分用的阻力系数。取负值按 `0` 处理。 | `0.002` |
| `ballistic_prediction_tick` | 预瞄最长积分步数（tick）。解析时 `Math.max(1, 值)`，即写 `0` 或负数按 `1` 处理。 | `240` |

> 初速取本体 `VehicleRocketWeaponData.velocity`（下限 `0.01`），不在本组字段内配置。炮兵场景另有 `ARTILLERY_PREDICTION_TICK = 1200` 常量，非 JSON 字段。

### 3.4 通用部件扩展（全部部件可用）

以下字段写在**任意部件**的 JSON 内（`PartUnitPojo` 为全部部件 Pojo 基类，由 `PartUnitPojoMixin`/`PartUnitDataMixin` 注入，继承对所有部件类型生效）：

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `rvp_no_cockpit_view` | 无座舱视角标记（语义作用于座位）：被标记座位上玩家的视角循环不含 OPERATOR 座舱第一人称，OPERATOR 落点自动顺延为 THIRD_PERSON（V 键循环连续：THIRD↔SCOPE）。典型用于双座载具的后座/武器官位（配合光学瞄具 CRT 使用）。无光学瞄具的座位标记后循环停在 THIRD；SWITCH_SCOPE 键（SCOPE↔THIRD 直切）不受影响；下车重置 THIRD 正常；切到未标记座位立即恢复正常视角循环。 | `false` |

双座载具启用示例（写在后座/武器官位的部件对象内，与 `id`/`type` 平铺）：

```json
{
  "id": "sighting_system_rear",
  "type": "ywzj_vehicle:weapon",
  "is_seat": true,
  "rvp_no_cockpit_view": true
}
```

---

## 4 UI 预设文件（`ui_presets`）

UI 预设决定载具 HUD 布局。加载来源（`UIPresetManager`）：

1. 数据包：`data/*/ui_presets/<name>.json`（数据包同名预设**优先**）；
2. 配置目录：`config/limitless_vehicle/ui_presets/*.json`（回退）；
3. 两者都为空时自动生成默认 `default.json`。

载具 JSON 顶层通过 `"ui_preset": "<name>"` 引用预设。

### 预设文件结构

| 字段 | 说明 |
| --- | --- |
| `name` | 预设名（缺省用文件名）。 |
| `radar` | 雷达窗口位置。 |
| `external_radar` | 外部雷达（地图屏）位置。 |
| `rwr` | 雷达告警接收机位置。 |
| `vehicle_bones` | 骨骼俯视图位置。 |
| `scope_envelope` | 瞄准镜包络位置。 |
| `radars` | 多雷达独立位置：对象，key 为雷达部件 id（如 `scan_radar`），value 为位置对象。 |

### 位置对象（`UIPosition`）

| 字段 | 说明 | 默认值 |
| --- | --- | --- |
| `anchor` | 锚点：`center` / `top_left` / `left` / `right` / `right_bottom`。 | `right` |
| `offset_x` | 水平偏移（px），直接加到锚点坐标。 | `0` |
| `offset_y` | 垂直偏移（px），按 1080p 参考高度等比缩放（`offset_y × 实际高度/1080`）。 | `0` |
| `scale` | 缩放倍率。 | `1.0` |

```json
{
  "name": "default",
  "radar": { "anchor": "right", "offset_x": 128, "offset_y": -80, "scale": 1.0 },
  "external_radar": { "anchor": "top_left", "offset_x": 80, "offset_y": 300, "scale": 1.0 },
  "rwr": { "anchor": "right", "offset_x": 128, "offset_y": -180, "scale": 1.0 },
  "vehicle_bones": { "anchor": "right_bottom", "offset_x": 116, "offset_y": 80, "scale": 1.0 },
  "radars": {
    "scan_radar": { "anchor": "top_left", "offset_x": 100, "offset_y": 200, "scale": 1.0 }
  }
}
```

> 带服务端数据资源栈的重载会先扫描数据包，再用 config 补缺。客户端资源栈扫描为空且已有预设时，保留现有预设。

---

## 5 Gunner 配置文件（`gunner`）

Gunner（炮手 AI）配置文件，**v2 行为式 schema**（字段以源码 `RVP_GunnerProfileCompiler` 为准）：

```json
{
  "schema_version": 2,
  "name": "air",
  "faction": "friendly",
  "behaviors": [
    { "id": "main_target", "type": "rvp:primary_targeting", "priority": 500,
      "config": { "target_types": ["vehicle", "player"], "gps_prefer_farthest": true,
                  "search_radius": 320.0, "scan_interval_tick": 6 } }
  ]
}
```

- 顶层键：`schema_version`（2）/ `name` / `faction`（`friendly` / `enemy` / `team`）/ `behaviors[]`。不在顶层白名单里的未知键报错。
- 行为条目：`id`（实例名）/ `type`（行为类型，见下表）/ `priority`（排序）/ `config`（该行为参数，蛇形键）。
- 未配置某行为 = 该能力不启用；同类型多实例按 priority 协作。

### 5.1 行为类型与 config 键

| `type` | 用途 | `config` 键（默认值） |
| --- | --- | --- |
| `rvp:ciws_targeting` | CIWS 反导索敌 | `scan_interval_tick`(1)、`target_cooldown_tick`(100) |
| `rvp:primary_targeting` | 主目标索敌 | `target_types`(`["rvp:missile","vehicle","monster","player"]`)、`gps_prefer_farthest`(true)、`search_radius`(96.0)、`scan_interval_tick`(10)、`engagement_net_cooldown_tick`(100，同 faction 组网拦截去重窗口，`0` 关闭) |
| `weapon_engagement` | 开火（点射/提前量/制导武器节奏）；`gps_prefer_farthest`、`engagement_net_cooldown_tick`、CIWS 冷却可从其它行为继承 | `fire_window_deg`(6.0)、`lead_scale`(1.0)、`burst_fire_tick`(6)、`burst_rest_tick`(10)、`guided_weapon_cooldown_tick`(100)、`ciws_target_cooldown_tick`(继承)、`post_reload_delay_tick_min`(20)、`post_reload_delay_tick_max`(60，地面载具对地面载具装填完成后到恢复开火的随机延时范围) |
| `weapon_countermeasure` | 本体式干扰弹反制 | `range`(36.0)、`cooldown_tick`(80) |
| `rvp_countermeasure` | RVP 自动反制（导弹威胁+雷达锁定） | `scan_interval_tick`(5)、`cooldown_tick`(100)、`missile_threat_range`(256.0)、`radar_lock_threat_range`(1024.0) |
| `active_ecm` | 主动 ECM | `threat_range`(200.0) |
| `smoke_evasion` | 烟雾规避驶入 | `scan_interval_tick`(10)、`hold_tick`(260)、`look_radius`(48.0) |
| `sead_revenge` | SEAD 复仇（被雷达锁定后飞离→回旋→打雷达） | `threat_scan_interval_tick`(10)、`radar_lock_range`(1024.0)、`fly_away_tick`(100)、`reversal_tick`(160)、`lock_fire_tick`(40)、`timeout_tick`(400)、`cooldown_tick`(400) |
| `stuck_recovery` | 卡住脱困（移动控制） | `check_interval_tick`(20)、`stuck_distance`(1.0)、`recovery_tick`(20) |
| `ground_engagement_move` | 非发射架的地面接敌机动，包括接近、驻车、换弹倒车和短机动 | `stop_distance`(60.0，格)、`creature_stop_distance`(12.0，玩家和其他非载具活体的停车距离，格)、`standoff_jitter`(0.2，驻车距离抖动比例)、`reload_reverse_ratio`(1.35，换弹倒车目标距离倍率)、`reposition_chance`(0.35，短机动概率)、`reposition_cooldown_tick`(300)。加载器另接受 `hold_tick`(100)、`evade_tick_min`(140)、`evade_tick_max`(280)、`evade_yaw_deg`(55.0)，普通接敌分支不使用这四项 |
| `launcher_positioning` | 发射架定位。有弹时停车，无弹或装填时使用发射架自身的接近、停车与侧移逻辑 | `stop_distance`(12.0) |
| `ground_patrol` | 地面巡逻大转弯（移动控制） | `big_turn_interval_tick_min`(300)、`big_turn_interval_tick_max`(600)、`big_turn_angle_deg_min`(120.0)、`big_turn_angle_deg_max`(180.0)、`big_turn_duration_tick`(40) |
| `fixed_wing_combat_flight` | 固定翼战斗飞行（移动控制） | `cruise_altitude_min`(150.0)、`cruise_altitude_max`(500.0)、`combat_radius_min`(40.0)、`combat_radius_max`(550.0)、`attack_phase_tick`(200)、`disengage_phase_tick`(200)、`initial_disengage_tick_min`(300)、`initial_disengage_tick_max`(400) |
| `rotary_wing_combat_flight` | 旋翼战斗飞行（移动控制） | `cruise_altitude_min`(28.0)、`cruise_altitude_max`(60.0)、`attack_phase_tick`(200)、`disengage_phase_tick`(200)、`initial_disengage_tick_min`(300)、`initial_disengage_tick_max`(400) |
| `driver_supply` / `ownship_radar` / `external_radar` / `guided_weapon_support` | 弹药供给/本机雷达/外置雷达/制导支援等无参行为 | 无 `config` 键 |

> 历史注记（2026-10-21 改版）：本节旧版为 v1 平铺键 schema（`target_types` 等写在文件顶层，另有 `countermeasure_range`、`countermeasure_cooldown_tick`、`allow_drive`、`drive_pursuit_distance`、`drive_stop_distance`、`drive_stuck_*`、`drive_recovery_tick`、`ground_wander_enabled`、`max_turn_degree_per_tick`、`laser_range`、`lock_min_height`、`required_item`、`rotary_cruise_altitude_*`、`fixedwing_cruise_altitude_*`、`fixedwing_combat_radius_*`、`ground_big_turn_*`、`air_attack_phase_tick`、`air_disengage_phase_tick`、`air_initial_disengage_tick_*`）——全部失效，现行键随所属行为写在 `behaviors[].config` 内（上表），键名亦有多处精简（如 `ground_big_turn_*`→`big_turn_*`、`air_initial_disengage_tick_*`→`initial_disengage_tick_*`）。

---

## 6 炮火支援配置文件（`fire_support_profiles`）

炮火支援只使用 `schema_version: 3`。当前字段、默认值、投送方式、运行边界和操作步骤统一维护在[炮火支援现行指南](../配置/炮火支援.md)，机器可读约束见 [JSON Schema](../schemas/fire_support/fire_support_profile.schema.json)。

作者示例见 [default.json](../examples/fire_support_profiles/default.json)，当前发布配置以项目根 `limitless_vehicle/rvp/data/rvp/fire_support_profiles/` 为准；示例内容不能代替权威包配置清单。新增终端名称使用 `item.translation_key`。

---

## 7 Forge 配置（config 文件）

本节列出已登记的 `ywzj_rvp-server.toml`、`ywzj_rvp-common.toml`、`ywzj_rvp-client.toml` 配置项；其他专题配置按对应指南查询。

### 7.1 `ywzj_rvp-server.toml`（服务端）

| 配置项 | 说明 | 默认值 |
| --- | --- | --- |
| `explosion.craterDepthRules` | 爆炸坑深度规则：每个条目格式 `"maxRadius:maxDepth"`（maxRadius = 爆炸半径阈值格数，maxDepth = 爆炸中心 Y 以下最多破坏层数，`0` = 仅地表）。加载时按 maxRadius 自动升序排序，半径超过最后一条时沿用最后一条深度。**空列表 = 无限制（原版行为）**。 | `["5:0","15:1","35:2","65:3","100:4","9999:5"]` |
| `explosion.forceImmediateExplosionDestruction` | RVP 弹体爆炸使用即时地形破坏路径。设为 `false` 时按本体半径阈值选择破坏路径。 | `true` |
| `explosion.guidance.hitlTvBreakLockTargetSpeedKph` | HITL 电视导弹的实体目标超过该速度时脱锁，并冻结最后跟踪坐标。单位 km/h，范围 0～10000，0 关闭。 | `72.0` |
| `remoteVehicleRendering.allowBeyondViewDistance` | 多人服是否允许离地 25 格及以下的载具显示在实视距外。开启后仍受客户端显示偏好限制。 | `false` |

### 7.2 `ywzj_rvp-common.toml`（通用）

| 配置项 | 说明 | 默认值 |
| --- | --- | --- |
| `spawning.spawnVehicleWithCreativeAmmo` | 用生成物品放置载具时，是否自动往载具库存塞一组创造弹药以便立即使用；同时**在载具生成的瞬间一次性补满所有武器的所有弹药**（跳过装填时间，避免换弹时间长的载具放置后还要等待）。该补满是仅生成时刻的一次性操作，不随后续消耗弹药重复触发。 | `false` |
| `opticalSight.accelerationSeconds` | 观瞄鼠标输入加速时长，单位秒，范围 0.01～2。 | `0.1` |
| `vehicleLifecycle.wreckLifetimeSeconds` | 服务端残骸保留时间，单位秒。 | `20` |

超视距载具字段属于 `[remoteVehicleRendering]`。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `enabled` | `true` | 启用远距载具视觉同步。 |
| `removeTerrainFog` | `DH_ENABLED` | 普通空气地形雾策略。可选 `NEVER`、`DH_ENABLED`、`ALWAYS`。 |
| `scopeZoomPreferModelRendering` | `true` | 缩放观瞄中优先用普通 LOD 或高模绘制远距载具。仅影响本机。 |
| `aggressiveLodBillboard` | `true` | 无有效 LOD 模型时改用 Billboard。 |
| `forceAllVehicleBillboard` | `false` | 强制所有远距载具使用 Billboard，覆盖 `aggressiveLodBillboard`。 |
| `billboardSource` | `DYNAMIC_SNAPSHOT` | Billboard 选择动态载具快照或 `SLOT_TEXTURE` 贴图。 |
| `dynamicSnapshotWarmupMode` | `HIDE` | 动态快照准备期间可选隐藏、`SLOT_TEXTURE` 或 `MODEL`。 |
| `visibilityMode` | `VEHICLE_OCCUPANTS` | 远距视觉授权。其他值为 `OFF`、`RADAR_DETECTED`、`ALL_PLAYERS`。 |
| `maxDistance` | `4096` | 同步最大水平距离，格，范围 512～65536。 |
| `minHeightAboveGroundWithoutDH` | `25` | 无 DH 地形渲染时的远距载具离地高度下限，格。-1 关闭限制。 |
| `syncIntervalTicks` | `5` | 发送完整远距载具快照的周期，tick，范围 1～200。 |
| `maxTargetsPerPlayer` | `32` | 每玩家快照的载具上限，范围 0～1024。 |
| `chunkLoadingMode` | `VISIBLE_TARGETS` | 区块租约模式。也可选 `OFF` 或 `AI_UAV_ONLY`。 |
| `maxChunkLoadedVehiclesPerDimension` | `32` | 每维度允许维持区块租约的远距载具数，范围 0～1024。 |
| `chunkLookAheadTicks` | `5` | 按速度规划区块前探的时间，tick，范围 0～200。 |
| `visibilityByObserverVehicleType` | 各观察者均允许四类载具 | 子表键为 `aircraft`、`helicopter`、`ground_vehicles`、`ships`、`walking_players`。列表接受前四种载具类型，可填空列表。 |

### 7.3 `ywzj_rvp-client.toml`（客户端）

| 配置项 | 说明 | 默认值 |
| --- | --- | --- |
| `lod.lodZoomEnabled` | 缩放中（载具镜/RVP 武器缩放/原版望远镜）启用 LOD 增强：视场内载具少、渲染压力低，可将 LOD 距离阈值放大、更晚替换低模。 | `true` |
| `lod.lodZoomFovRatio` | “缩放中”判定阈值：当前渲染 FOV 低于基础 FOV 的该比例时视为缩放中。范围 `0.1–0.99`。 | `0.75` |
| `lod.lodZoomDistanceMultiplier` | 缩放中 LOD 距离阈值倍率（`1.0` = 不变，`>1` = 缩放中 LOD 更晚生效）。范围 `1.0–10.0`。 | `1.5` |
| `opticalSight.sensitivity` | 观瞄鼠标灵敏度倍率，范围 0.05～10。 | `1.0` |
| `mesh.acceleratedDenseMesh` | 高密度网格总开关，控制 Accelerated Rendering 路径和 SBM 共享几何。 | `true` |
| `mesh.acceleratedDenseMinVertices` | 进入高密度模型路径的最小顶点数，范围 1024～1000000。 | `8192` |
| `mesh.sharedOpaqueMesh` | 允许不透明刚性网格共用几何，未安装 AR 时也可在普通世界使用。详见[共享网格](../现状/渲染与声音/共享Mesh与热成像性能验证.md#普通世界的车体绘制)。 | `true` |
| `thermobaric.thermobaricQuality` | 温压粒子质量，可选 `LOW`、`MEDIUM`、`HIGH`，分别保留 50%、75%、100% 的配置密度。 | `HIGH` |
| `thermobaric.thermobaricSoundVolume` | 温压音量倍率，范围 0～1。 | `1.0` |
| `thermobaric.thermobaricFlashIntensity` | 温压闪光强度倍率，范围 0～1。 | `1.0` |
| `thermobaric.thermobaricShakeIntensity` | 温压专用镜头震动强度倍率，范围 0～1。 | `1.0` |
| `thermobaric.explosionShakeIntensity` | 本体与 RVP 常规爆炸镜头震动强度倍率，范围 0～1。 | `1.0` |
| `rocketTrail.newVolumeTrail` | 启用体积火箭尾烟。 | `false` |
| `countermeasure.smokeOptimized` | 热诱弹/箔条烟粒子性能模式：后段降频、缩短单颗烟寿命并按镜头距离降密（64 格内保持原密度，64～128/128～256/更远约 1/2、1/4、1/8）；关闭恢复旧密度与寿命用于 A/B 对照。 | `true` |
| `remoteVehicleRendering.allowBeyondViewDistance` | 本机是否显示超出原生视距的载具代理，还受多人服的显示许可限制。 | `true` |
| `remoteVehicleRendering.maxRenderedVehicles` | 本机绘制的远距载具数上限，范围 0～1024。 | `32` |
| `remoteVehicleRendering.maxFallbackHighModels` | 本机高模回退预算，范围 0～1024。 | `8` |
| `remoteVehicleRendering.maxExtrapolationTicks` | 两份同步状态间的位姿外推上限，单位 tick，范围 0～5。 | `5` |
| `distantHorizons.compatMode` | DH 合成策略，可选 `OFF`、`RVP_FIRST`、`AUTO`、`DEPTH_AWARE`。 | `AUTO` |
| `distantHorizons.fallbackMode` | 深度合成不可用时的回退，支持 `CURRENT_PASS`、`SILHOUETTE`、`ALWAYS_VISIBLE`、`HIDE`。 | `CURRENT_PASS` |
| `distantHorizons.occlusionBiasBlocks` | DH 地形遮挡深度偏差，单位格，范围 0～8。 | `2` |
| `distantHorizons.maxOcclusionBiasBlocks` | DH 遮挡深度偏差上限，单位格，范围 0～8。 | `8` |
| `distantHorizons.protectTrackedVehicles` | 启用 DH 合成时保护原生追踪载具。 | `true` |
| `distantHorizons.trackedOcclusionBiasBlocks` | 原生追踪载具保护的深度偏差，单位格，范围 0～2。 | `0.5` |
| `distantHorizons.maxProtectedTrackedVehicles` | 同帧受保护的原生追踪载具数上限，范围 1～256。 | `64` |
| `distantHorizons.allowExperimentalShaderPipeline` | 允许尝试实验性的 DH 着色器管线。 | `false` |
| `distantHorizons.diagnosticLayerColors` | 使用诊断颜色区分 DH 合成图层。 | `false` |

### 7.4 `ywzj_rvp-hitl-remote.toml`（远程视野）

文件按 common 类型加载，预算用于服务端 HITL 远程会话。武器仍需在 `guidance_data.hitl_remote_view` 显式启用远程视野。

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `max_sessions` | `1` | 全服并发远程视野会话上限，范围 1～16。 |
| `max_radius_chunks` | `32` | 单会话区块半径上限，范围 2～32。 |
| `max_control_distance_blocks` | `4096` | 远程控制距离上限，单位格，范围 16～16384。 |
| `new_chunk_tickets_per_tick` | `24` | 全服每 tick 新增票据中心数，范围 1～32。 |
| `chunk_packets_per_tick` | `32` | 全服每 tick 首次发送的完整区块包数，范围 1～32。 |
| `max_pending_chunks` | `64` | 尚未就绪的票据中心上限，范围 4～256。 |
| `max_entities_per_session` | `256` | 单会话额外同步实体数上限，范围 16～1024。 |

### 7.5 `ywzj_rvp-lighting-client.toml`（客户端光照）

| 字段 | 默认值 | 说明 |
| --- | --- | --- |
| `screenLight` | `false` | 屏幕空间环境受光、核心及光晕的总开关。 |
| `explosionLight`、`muzzleLight`、`engineLight` | `false` | 爆炸、炮口和发动机向周围环境投光的分项开关。 |
| `explosionCore`、`explosionHalo`、`missileHalo` | `false` | 爆炸白热核心、爆炸广域光晕及发动机外圈光晕的分项开关。 |
| `skyScatter`、`smokeLight`、`volumetric` | `false` | 天空染色、烟雾贴图受光及预设的球形空气散射。 |
| `plume` | `true` | 定向程序喷焰。关闭时回退粒子尾焰。 |
| `plumeLod` | `true` | 程序喷焰按屏幕包围尺寸分档采样步数（≥96 像素保持 20 步，48/20 像素以上降为 12/8 步，更小为 6 步）；关闭恢复完整 20 步用于 A/B 对照。 |
| `bloom` | `true` | 半分辨率光晕合成开关。 |
| `eoJammerGlow` | `true` | 夜间或暗处的光电干扰机玻片发光，骨骼通过显示配置 `eo_jammer_glow` 绑定。 |
| `maxLights` | `8` | 每帧光源上限，范围 0～8，0 关闭。 |
| `maxDistance` | `256` | 光源最远观察距离，单位格，范围 16～32768。 |
| `intensity` | `1.0` | 屏幕光强度倍率，范围 0～2。 |
| `airBurstClearance` | `100` | 创建空爆光源的离地高度门槛，单位格，范围 0～32768，0 关闭高度门。 |
| `sourceVehicleOccludesOwnLight` | `false` | 发光载具的结构盒是否遮挡自身的持续光。 |

---

## 8 载具自爆与辅助载具候选

| 所在位置 | 字段 | 默认值 / 单位 | 语义 |
| --- | --- | --- | --- |
| 武器 `fire_data` | `self_destruct_vehicle` | false | 仅 `rvp:bomb` 使用；在载具位置引爆配置战斗部并终结载具。部署辅助载具先回传真人，普通载具不保护乘员。 |
| 武器 `fire_data` | `self_destruct_on_vehicle_destroy` | false | 仅 `rvp:bomb` 使用；被击毁时可用仍有弹药的对应战斗部补爆。 |
| 母车顶层 | `deployable_uav_options` | [] | 当前候选列表。单实例部署，从多项中选择一种。旧单机平铺字段需用脚本一次性转换。 |
| 母车顶层 | `deployable_uav_radar_share_direction` | `child_to_parent` | 自动数据链开启时的雷达共享方向，无单位。只设置本对母车与子车之间的航迹来源，候选可覆盖。 |
| 候选对象 | `radar_share_direction` | 继承母车 | `child_to_parent` 表示母车看子车雷达。`parent_to_child` 表示子车看母车雷达。`bidirectional` 表示双方互看。省略或未知值不自动开启反向共享。方向随部署实例存档，旧实例保持原方向。 |
| 母车顶层 | `deployable_uav_default_option` | 首个合法项的 id | 无已保存选择时使用的候选；实体选择按母车 UUID 持久化。 |
| 候选对象 | `id` / `vehicle_id` | 必填 | 稳定选项 id 与实际载具资源 id。更改 id 会改变保存选择的寻址。 |
| 候选对象 | `name` / `role` | id / uav | 界面名称与辅助载具用途；雷达中继同样使用该目录。 |
| 候选对象 | `spawn_offset` | [0,0,0]，格 | 生成偏移，随 `spawn_yaw_mode` 指定的朝向旋转，沿用原部署坐标规则。 |
| 候选对象 | `spawn_yaw_mode` | parent | 沿用原支持的母车/操作者生成朝向规则。 |
| 候选对象 | `initial_speed` | 0，格/tick | 沿生成朝向的水平初速；1=20 格/秒；0 不施加初速。 |
| 候选对象 | `allow_control_switch` / `auto_link_datalink` / `auto_loiter_on_switch_back` | 继承母车同名 `deployable_uav_*` 字段 | 各候选可以覆盖对应控制策略。 |
| 候选对象 | `redeploy_cooldown_tick` / `signal_range` / `allowed_seat_indexes` | 继承母车同名 `deployable_uav_*` 字段 | 冷却为 tick，信号距离为格，座位列表为空仅驾驶位。 |

接收方保留自身雷达和观瞄。外置航迹来自对方开启的雷达，按来源设备的扫描条件和本局权限过滤。双向模式各自提供本车扫描结果，不转发接收到的外置航迹。接收母车航迹不会授权子车操作母车的雷达开关、锁定或武器。原有雷达车的遥控功能另按 `radar_relay` 的角色与座位条件判定。关闭 `auto_link_datalink` 时两个方向均不共享。

红旗 11 的 `ld3000` 候选设为 `parent_to_child`。陆盾 3000 接收红旗 11 的搜索信息，自己的光电与跟踪雷达仍独立工作。

选择只在没有部署实例、没有回传/终结事务且冷却结束时应用；冷却持久化，子机卸载不等于终结。已部署实例保存放飞时的有效配置，配置重载不改变其策略。

当前 schema、占用、回传、自爆与击毁补爆分别见[载具自爆与辅助载具自定义](../现状/Gunner与无人载具/载具自爆与辅助载具自定义.md)。根包当前五台启用母车及无人车／旋翼行为见[无人车与旋翼候选及悬停](../现状/Gunner与无人载具/无人车与旋翼候选及悬停.md)。

## 9 参考

- [弹体运动学](../现状/弹体与制导/弹体运动学开发与测试.md)
- [伤害倍率与爆炸](../现状/弹体与制导/伤害倍率与爆炸.md)
- [子母弹与 Mi28 边界测试](../现状/弹体与制导/子母弹系统与Mi28边界测试.md)
- [RVP 源码目录](../../src/main/java/org/ywzj/rvp/)；数据模型在 `weapon/data/`，载具扩展需按实际读取方核对，Mixin 仅承担必要的薄转发

---

> 新增或修改配置字段时，同步维护对应说明；炮火支援字段统一在独立现行指南维护，其他已登记字段继续维护本手册相应章节。

## 普通骨骼的独立贴图

载具 display 顶层可选 `rvp_bone_textures`，类型为骨名到完整 PNG 资源路径的映射。仅 `bedrock_backend` 为 `rvp` 的主体模型生效，默认空映射。骨名区分大小写。子骨继承最近祖先的配置，可单独覆盖。无匹配时使用当前主体贴图。无效资源名被忽略，文件需实际存在。每个材质的 UV 按自身尺寸归一化。

```json
{
  "bedrock_backend": "rvp",
  "rvp_bone_textures": {
    "ew": "rvp:textures/entity/j16d_ew.png"
  }
}
```

普通方块与网格沿用原动画、光照、隐藏及深度规则。动态屏幕、透明件等特殊骨仍由各自的效果处理。此字段不自动覆盖独立 LOD、挂载和 cabin_model。

## 固定翼喷口热折射

启用 `rvp_procedural_afterburner` 的明焰机型自动叠加局部热折射，无需新增字段。热浪从首个激波附近开始，随外焰点火与熄火改变强度。距离超过 48 格逐渐减弱，到 72 格结束。投影半径不超过 5 像素时跳过。两种模式共享每帧的喷口数量及像素预算。

仅需要热流、无需明焰时，使用下列配置。

在固定翼载具外观文件 `assets/<命名空间>/display/vehicle/*.json` 中设置 `rvp_exhaust_heat_haze`。布尔值，无单位，默认为 `false`。设为 `true` 时优先于 `rvp_procedural_afterburner` 和模型尾焰，沿用 `attributes.afterburner_offsets` 的喷口位置和尺寸。仅加力点火与熄火过渡时在世界视图产生透明背景折射，不改变动力。当前载具观瞄、非主绘制目标、96 格以外和投影半径小于 2 像素时跳过。每帧最多 12 个喷口，颜色复制总量不超过 768 × 768 像素。

## 快速弹架与弹膛

单发武器可在武器文件的 `fire_data.ready_rack` 中设置弹架，也可在载具文件的 `parts[].weapons[]` 对象中设置 `vehicle_ready_rack`。副武器沿用过热配置的槽位规则。载具槽位整体覆盖武器默认值，合并弹种写在第一项。未配置时使用原有装填。弹架与过热相互独立，T58 主炮只使用弹架。

| 字段 | 默认值 | 含义 |
| --- | --- | --- |
| `capacity` | 0 | 架内发数上限，0 禁用，最多 255 发，不含膛内弹 |
| `chamber_ticks` | 52 | 从弹架入膛的用时，至少 1 刻 |
| `transfer_ticks` | 150 | 从库存直接装膛或补架的单发用时，至少 1 刻 |
| `idle_ticks` | 60 | 开火后允许补架前的停火时间，最少 0 刻 |

T58 两种弹药共用一副弹架和同一库存，在合并槽第一项加入以下字段。

```json
{
  "vehicle_ready_rack": {
    "capacity": 6,
    "chamber_ticks": 52,
    "transfer_ticks": 150,
    "idle_ticks": 60
  }
}
```

主读数与列表均显示「膛内 / 架内 / 可用库存」。创造弹药显示 `∞`。快速装填每次耗用一发架弹。停火从最后一次实际开火算起，膛内有弹时第 60 刻后开始补架，首发于第 210 刻补入。空膛空架时立即从库存送膛，第 150 刻装好，持续停火到第 300 刻补入第一发架弹。补架期间可射击，中断时不扣库存。按 F 切换同槽弹种继承弹架与计时。

## 可选空载与自动近防

母车顶层的 `deployable_uav_allow_none` 默认为 `false`。开启并具有至少一个有效候选时，改装工具的辅助载具页增加「不携带辅助载具」，请为此选项保留 ID `none`。设置 `deployable_uav_default_option` 为 `none` 可默认空载。已有实体的显式选装记录优先。空载不能部署，换装沿用母车的剩余次数、活动租约和冷却。部署的子车只接受母车合法控制席切换，独立生成的同型号载具照常登车。

在 `deployable_uav_options[]` 的单个候选内配置 `auto_ciws`。若未配置，或 `enabled` 不为 `true`，该候选不启用自动近防。红旗 11 的陆盾选项采用以下设置。

```json
{
  "radar_share_direction": "parent_to_child",
  "auto_ciws": {
    "enabled": true,
    "weapon_unit_id": "turret",
    "radius": 384,
    "burst_ticks": 20,
    "cooldown_ticks": 40,
    "aim_tolerance_deg": 2
  }
}
```

| 字段 | 默认值 | 含义 |
| --- | --- | --- |
| `enabled` | false | 启用该部署候选的自动近防 |
| `weapon_unit_id` | turret | 子车机炮武器站 ID |
| `radius` | 384 | 以子车为中心的水平开火半径，单位格，大于 0，含边界，不额外限制高度 |
| `burst_ticks` | 20 | 一轮点射持续的游戏刻数，至少 1 刻 |
| `cooldown_ticks` | 40 | 两轮点射间的冷却刻数，最少 0 刻 |
| `aim_tolerance_deg` | 2 | 炮口与预瞄点的最大夹角，单位度，大于 0 且不超过 90 |

需要开启自动数据链，并设置母车向子车或双向雷达共享。母车驾驶员雷达硬锁敌方固定翼、旋翼机或可探测的敌方弹药后，空置子车使用机炮预瞄解算跟踪，进入范围且炮口对准、无遮挡时点射。目标出圈、丢锁、失联或玩家切入子车时停火。沿用机炮原有射速、俯仰限制与装填。部署时保存候选快照，旧存档中已部署的子车不会自动开启新功能。

近防可拦截 RVP 和本体的导弹、火箭弹、航空炸弹，以及雷达可锁定的 RVP 鱼雷。沿用同一个点射窗口。仅跟踪当前硬锁目标，不自行搜索或换锁。排除机枪弹、诱饵和已部署的遥控炸弹。对局按发射时的阵营判定，独立游戏检查发射者和母子车的友方关系。机炮实际命中后才处理拦截，雷达锁定本身不会销毁弹药。

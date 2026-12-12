本页统一维护 `targeting_pod_data` 及其内联支援条目的字段表，使用实际 JSON 键。通用字段见[参数字段手册](RVP包新增参数字段说明.md)，字段维护要求见[数据字段说明规范](../规范/数据字段说明规范.md)。

# RVP_TargetingPodData

目标指示吊舱数据模型，JSON键 `targeting_pod_data`，适用于 `type: "rvp:targetingpod"` 武器

目标指示吊舱是一种不发射弹体的特殊武器，按下发射键时执行一次标记扫描。标记分为实体标记和方块标记两大类，被标记的实体和方块会在 RVP 战术地图和炮兵地图上点亮显示，方块标记同时写入 GPS 目标点供 GPS 制导武器使用。

| RVP_TargetingPodData字段 | 解释 | 类型 | 默认值 |
| ------------------------ | ---- | ---- | ------ |
| `mode` | 标记模式。`"entity"`=仅实体标记，`"block"`=仅方块标记，`"both"`=同时执行实体和方块标记。大小写不敏感，`null` 按 `entity`，其他字符串跳过两种标记 | String | "entity" |
| `spot_range` | 实体标记扫描距离（格），锥形扫描的最大作用距离，读取最小为 `1` | float | 200 |
| `spot_angle` | 实体标记锥形半角（度）。炮口到目标眼点的方向与瞄准轴的三维夹角不超过此值时通过角度门，读取最小为 `1` | float | 15 |
| `mark_duration` | 标记持续时间（tick），被标记的实体/方块在此时间后自动从地图上消失。20tick=1秒，读取最小为 `1` | int | 600 |
| `target_filter` | 实体标记的目标类型过滤，字符串列表。可选值：`"vehicle"`=载具（AbstractVehicle），`"player"`=玩家，`"living"`=生物（LivingEntity）。仅列表中指定类型的实体会被标记；`null` 回退默认，空列表不选实体 | List\<String\> | ["vehicle"] |
| `block_range` | 方块标记射线最大距离（格），显式值直接用作射线长度。`null` 时使用 `laser_data.range`（缺省为 512）；若激光射程读取值等于 1，则用 8192 | Float | null |
| `write_gps_target` | 方块标记是否同时写入 GPS 目标点，使 GPS 制导武器可瞄准该坐标。MULTI 模式追加到航点列表（最多保留 8 个），其他模式写入单点 | boolean | true |
| `team_share` | 开启后局外按同维度原版队伍共享，无队伍时仅本人可见。BFMC 局内仅向同局同阵营已部署、存活且非旁观的成员共享。关闭后限本人，局内仍须具备接收资格 | boolean | true |
| `rvp_fire_support` | 内联火力支援条目数组，见下节；空列表不提供打击能力。 | `List<RVP_PodFireSupportEntryData>` | `[]` |

标记由服务端玩家触发，使用本次发射的第一个瞄准上下文。字段声明目的和实现差异见[待核对的实现偏差](../README.md#待核对的实现偏差)。

## 内联火力支援（`rvp_fire_support`）

条目写在 `targeting_pod_data.rvp_fire_support[]`。数据加载时转换为运行时隐藏 profile，ID 为 `rvp:pod/<武器>/<条目>`；它不进入终端 profile 快照。方块标记成功后按已保存的条目选择提交呼叫，复用呼叫、排程、投送、冷却和幂等处理。

| 字段 | 作用、单位与条件 | 默认值 |
| --- | --- | --- |
| `id` | 同一武器内唯一的条目 ID，无单位；必填，参与运行时 profile ID 和玩家选择存储。 | 空（无效） |
| `display_CN` | UI 显示文本；空白时回退到 `id`。 | `id` |
| `weapon` | 投送武器资源 ID，必须可解析；使用当前真实 RVP 武器。 | 空（无效） |
| `call_duration_ticks` | 呼叫引导时长（Tick），读取最小 `20`。 | `200` |
| `max_target_distance_m` | 目标点距玩家的最大水平距离（米/格），负值按 `0`。 | `2048` |
| `max_rounds` | 单次呼叫弹数保护上限，无单位，读取最小 `1`。 | `8` |
| `rounds_per_call` | 单次实际投送弹数，无单位，读取最小 `1`，仍受呼叫上限校验。 | `1` |
| `interval_ticks` | 多发时相邻投送的间隔（Tick），`null` 回退默认，读取最小 `1`。 | `40` |
| `scatter_radius_m` | 命中点散布半径（米/格），负值按 `0`。 | `8` |
| `inbound_heading_degrees` | 弹体飞向目标的入场航向（度），`null` 回退 `0`；空射投送按场景配置。 | `0`（北） |
| `delivery` | 投送定义对象，至少包含有效 `type`，投送数据结构见[炮火支援指南](../配置/炮火支援.md)。 | `null`（无效） |

实际读取与编译见 [RVP_PodFireSupportEntryData](../../src/main/java/org/ywzj/rvp/weapon/data/RVP_PodFireSupportEntryData.java)和 [RVP_PodFireSupportRegistry](../../src/main/java/org/ywzj/rvp/firesupport/server/RVP_PodFireSupportRegistry.java)。

## 标记模式说明

### 实体标记（mode含"entity"）

发射通过冷却、装填和弹药门后，从炮口沿本次瞄准方向扫描：

1. 在 `spot_range` 内筛选存活目标。先将车内乘员归到车体，每辆车只扫描一次，再按 `target_filter` 匹配载具、玩家和其余生物。射手、本车和友方从主动扫描中排除。
2. 用同一个目标眼点检查三维距离、与瞄准轴的夹角和方块遮挡。
3. 在当前维度记录通过筛选的实体，按该维度的游戏刻和 `mark_duration` 计算到期时间。带标记的步行目标上车后，活动标记合并到车体。载具优先按驾驶员归类，无驾驶员时按乘员归类。
4. `S2CTacticalRevealSnapshot.markedEntries` 向有共享权限的玩家发送标记与实时头顶坐标。HUD 和地图可用该坐标显示超出客户端实体追踪范围的目标。

### 方块标记（mode含"block"）

1. 从炮口沿瞄准方向检测碰撞方块，忽略流体。命中时取实际命中点，落空时取射线终点。
2. 按维度和共享范围记录标记。服务端通过 `S2CMarkedBlockSync` 向玩家同步最近的可见方块标记，两队的标记分别保留。
3. 若 `write_gps_target: true`，通过 `GPSTargetManager.applyCurrentMode` 写入标记者的 GPS 目标。
4. 若配置内联火力支援，当前实现也会使用这个坐标提交呼叫，随后由火力支援入口校验。

### 同时标记（mode="both"）

实体标记和方块标记在同一次发射中独立执行，互不影响。

## 与其他系统的联动

| 联动系统 | 说明 |
| -------- | ---- |
| 战场 HUD | 客户端追踪范围内的友方常显蓝色正三角。主动标记的敌方与中立目标分别绘制红色和白色倒三角 |
| 战术地图 | 点亮已追踪的标记对象。未追踪的目标按服务端同步坐标显示三角标记 |
| 炮兵地图 | 同战术地图显示被标记的实体 |
| GPS制导 | `write_gps_target=true` 时方块标记直接写入 `GPSTargetManager`，GPS 导弹/炸弹可瞄准该坐标 |
| IFF系统 | 扫描筛选、标记颜色和战场友方提示使用[统一敌我识别](../现状/载具与部件/RVP与BFMC敌我识别协作.md)。局内仅由 BFMC 解释身份，缺少归属时保持未知 |
| 激光制导 | 方块标记写入的 GPS 目标点与 LH/SALH 激光照射点独立，不互通 |

## JSON配置示例

### 反载具实体标记吊舱

```json
{
  "type": "rvp:targetingpod",
  "name": "Targeting Pod",
  "shoot_interval": 20,
  "max_capacity": 10,
  "reload": { "time": 40, "ammo": "ywzj_vehicle:ammo_creative" },
  "fire_data": { "fire_mode": "SEMI_AUTO" },
  "targeting_pod_data": {
    "mode": "entity",
    "spot_range": 250,
    "spot_angle": 12,
    "mark_duration": 600,
    "target_filter": ["vehicle", "player"]
  }
}
```

### 方块标记吊舱（GPS目标指示）

```json
{
  "type": "rvp:targetingpod",
  "name": "Ground Target Pod",
  "shoot_interval": 20,
  "max_capacity": 10,
  "reload": { "time": 40, "ammo": "ywzj_vehicle:ammo_creative" },
  "fire_data": { "fire_mode": "SEMI_AUTO" },
  "targeting_pod_data": {
    "mode": "block",
    "block_range": 512,
    "write_gps_target": true,
    "mark_duration": 1200
  }
}
```

### 双模吊舱（实体+方块）

```json
{
  "type": "rvp:targetingpod",
  "name": "Multi-Mode Pod",
  "shoot_interval": 20,
  "max_capacity": 10,
  "reload": { "time": 40, "ammo": "ywzj_vehicle:ammo_creative" },
  "fire_data": { "fire_mode": "SEMI_AUTO" },
  "targeting_pod_data": {
    "mode": "both",
    "spot_range": 300,
    "spot_angle": 15,
    "block_range": 512,
    "mark_duration": 600,
    "target_filter": ["vehicle", "player", "living"],
    "write_gps_target": true
  }
}
```

# Mi-28 S13 制导与子弹药配置示例

本目录保留 19 份武器配置：10 枚可挂载的制导测试弹、9 份基础弹或辅助弹药。制导使用当前 `guidance_type` 与可选 `terminal_guidance`，发射锁定门位于 `fire_data.require_lock`，近炸半径位于 `fuse_data.proximity_radius`。

这些示例用于配置解析与测试场景搭建，尚未完成本批次实机发射、制导和画面验收。文件名中的 `cluster`、`staged`、`decoy` 等字样不表示对应效果已经接入；10 枚测试弹当前均未配置 `submunition_data`。

## 可挂载的 10 枚测试弹

| 编号与文件 | 当前主制导 | 操作与前提 |
| --- | --- | --- |
| t01 `mi28_s13_t01_cluster.json` | `ARH` | 主动雷达制导，制导距离配置为 0～320 格。 |
| t02 `mi28_s13_t02_staged.json` | `IR` | 红外制导，发射前必须锁定有效红外目标；制导距离配置为 0～384 格。 |
| t03 `mi28_s13_t03_starburst.json` | `SARH` | 半主动雷达制导，需要平台雷达持续提供有效目标。 |
| t04 `mi28_s13_t04_impact_split.json` | `HITL_CLOS_TV` | 弹载画面鼠标驾控，发射后第 5 Tick 起制导。 |
| t05 `mi28_s13_t05_prox_bloom.json` | `ARM` | 反辐射制导，需要有效辐射源。 |
| t06 `mi28_s13_t06_salvo.json` | `HITL_CLOS_TV` | 弹载画面鼠标驾控，使用该弹的转向和距离参数。 |
| t07 `mi28_s13_t07_dual.json` | `GPS` | 使用发射前设置的 GPS 目标坐标。 |
| t08 `mi28_s13_t08_smoke_line.json` | `HITL_TV` | 在弹载画面中左键点选目标点。 |
| t09 `mi28_s13_t09_decoy.json` | `NONE` | 无制导直航，用作运动与命中对照；不提供独立 IOG 制导。 |
| t10 `mi28_s13_t10_ground_disp.json` | `GPS`，末段 `IR` | GPS 主制导；距目标 120 格内开始 IR 末段搜索，捕获前保留主制导。 |

t02 显式设置 `fire_data.require_lock: true`，其余测试弹为 `false`。允许不锁定发射的武器仍须满足表中的目标、照射或坐标前提，才能执行相应制导。

只有 t04、t06、t08 配置了人在回路控制与弹载画面。进入该画面后，`4` 切换已配置的画面模式，右键退出；t08 左键点选目标。其余示例不提供自动跟弹画面，也未开启额外远程区块加载窗口。控制距离与可见地形范围是不同限制。

## 辅助弹药与既有释放链

`mi28_s13.json` 是基础无制导火箭；`bomblet_he`、`bomblet_inc`、`dart`、`drop_he`、`smoke` 是辅助弹药。它们均显式配置 `guidance_type: NONE`。

本目录已经配置的释放链只有：

- `mi28_s13_stage2`：飞行 18 Tick 后释放 8 枚 `mi28_s13_bomblet_he`，释放完丢弃母弹。
- `mi28_s13_chain_l2`：飞行 10 Tick 后释放 1 枚 `mi28_s13_chain_l3`，并通过 `allow_submunition: true` 允许该子体继续释放。
- `mi28_s13_chain_l3`：飞行 8 Tick 后释放 4 枚 `mi28_s13_bomblet_he`，释放完丢弃母弹。

上述辅助弹药没有自动挂到 t01～t10 上。需要测试释放链时，选择已有的 `stage2` 或 `chain_l2` 作为独立测试武器，按实际载具配置挂载。速度单位为格/Tick，距离为格，20 Tick 为 1 秒。

## 使用步骤与验证边界

1. 将需要的示例从本目录复制到项目根权威包 `limitless_vehicle/rvp/data/rvp/weapons/`；使用释放链时一并复制所有被引用的子弹药。
2. `mi28_rocket_mount_snippet.json` 是武器槽位条目数组片段，须按目标载具实际的武器站声明合入相应 `weapons` 数组；它不是完整载具配置，也不包含模型或显示配置。挂点与弹药槽位须核对该载具的实际配置。
3. 按目标载具准备相应武器显示配置，搭建表中要求的目标、雷达照射或 GPS 坐标；由用户将权威包同步到游戏环境，并保持客户端与服务端同版。
4. 运行 `RVP_Mi28BoundaryExamplesTest` 可核对真实加载入口、制导类型和文件引用；发射位置、目标捕获、实际画面与子弹药效果仍需实机验证。

配置字段查询见[参数字段说明](../../RVP武器数据模型/RVP包新增参数字段说明.md#113-guidance_data-制导数据模型)，开发与验证入口见[开发总索引](../../README.md)。

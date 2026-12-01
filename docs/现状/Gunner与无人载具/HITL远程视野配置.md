# HITL 远程视野配置

核对日期：2026-12-01。当前 `HITL_TV`、`HITL_CLOS_TV` 可显式启用额外远程观察窗口；普通 TV 不会自动升级。控制距离、相机窗口和弹体实际寿程是三个不同参数。

## 1. 当前权威包清单

本轮直接解析项目根 `limitless_vehicle/rvp/data/rvp/weapons/`，共 7 种 HITL 武器。七种共同配置为：`hitl_remote_view.enabled=true`、观察半径 32 区块、每 Tick 新票据中心预算 24、完整区块首发预算 32、预取 1、无线电检查间隔 5 Tick、`require_loaded_radio_path=false`，控制／制导／锁定距离上限均 2048 格，根级 `life=2400` Tick。

| 武器文件 | 制导 | 通信源 | 原控制 Tick 字段 | 画面模式 | 右键提前引爆 |
| --- | --- | --- | ---: | --- | --- |
| `ah64_agm179_mil.json` | `HITL_TV` | 缺省 `RADIO` | 400 | `BW` | false |
| `fa18f_agm84hk.json` | `HITL_TV` | 缺省 `RADIO` | 400 | `BW` | false |
| `j16_kd88.json` | `HITL_TV` | 缺省 `RADIO` | 400 | `BW` | false |
| `mi28_kh_39.json` | `HITL_TV` | 缺省 `RADIO` | 400 | `BW` | false |
| `j16_tl17.json` | `HITL_CLOS_TV` | `FIBER` | 600 | `COLOR` | true |
| `ucav_switchblade.json` | `HITL_CLOS_TV` | `FIBER` | 600 | `BW` | true |
| `z10_cm502_mil.json` | `HITL_CLOS_TV` | `FIBER` | 600 | `BW` | true |

远程模式的会话由独立心跳、身份、距离与实体存活门维持，`tickHitlSession` 不再递减旧 `hitlLife`；静止观看不会因没有鼠标操作超时。弹体 `life` 仍限制物理寿命，2400 Tick 在正常 20 TPS 下为 120 秒。2048 格是控制上限，不能当作实际可达航程。

## 2. 武器字段与省略值

配置位置为 `guidance_data.hitl_remote_view`。

| 字段 | 代码缺省值 | 实际读取范围／含义 |
| --- | --- | --- |
| `enabled` | false | 显式开启，缺少对象也关闭 |
| `radius_chunks` | 6 | 2..32 区块，另受服务器上限限制；32 为 65×65=4225 个观察区块 |
| `load_chunks_per_tick` | 1 | 1..32，新增区块票据中心预算；不等于实际加载区块总数 |
| `send_chunks_per_tick` | 2 | 1..32，首次完整区块包预算；原版差量更新另行同步 |
| `prefetch_chunks` | 1 | 0..2，沿水平速度方向预取，不扩大实际观察窗口 |
| `link_check_interval_ticks` | 5 | 1..20 Tick，无线电无加载射线的检查间隔 |
| `require_loaded_radio_path` | false | true 时未知地形按阻断；false 只放行未知，不忽略已知实体地形遮挡 |

代码缺省值不是当前七种武器的显式值；当前包半径为 32，不能继续使用旧记录的半径 6 和低预算表。

```json
{
  "guidance_type": "HITL_TV",
  "hitl_max_control_dist": 2048,
  "hitl_remote_view": {
    "enabled": true,
    "radius_chunks": 32,
    "load_chunks_per_tick": 24,
    "send_chunks_per_tick": 32,
    "prefetch_chunks": 1,
    "link_check_interval_ticks": 5,
    "require_loaded_radio_path": false
  }
}
```

这是 `guidance_data` 内容片段，不是完整武器。远程窗口仅接受两类显式 HITL 制导，类型不符会被当前制导适配器拒绝。

三种 `HITL_CLOS_TV` 当前 JSON 的 `hitl_max_turn_deg_per_tick` 写 2.5，但 [HITL 数据模型](../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_GuidanceDataHITL.java)和活动配置使用整数；本页不把该原始值称作已生效的 2.5°/Tick。是否需要浮点转速字段属于待确认的配置／读取方偏差，不在文档整理中改代码或武器参数。

## 3. 服务端预算与会话原理

配置文件为 `config/ywzj_rvp-hitl-remote.toml`，只由服务端会话读取。

| 键 | 缺省值 | 范围 |
| --- | ---: | --- |
| `max_sessions` | 1 | 1..16 |
| `max_radius_chunks` | 32 | 2..32 |
| `max_control_distance_blocks` | 4096 | 16..16384 格 |
| `new_chunk_tickets_per_tick` | 24 | 1..32 |
| `chunk_packets_per_tick` | 32 | 1..32 |
| `max_pending_chunks` | 64 | 4..256 |
| `max_entities_per_session` | 256 | 16..1024 |

实际半径、控制范围分别取武器与服务端上限较小值；每会话加载／发送还受全服预算约束。默认仅 1 个远程观察会话，武器不能自行提高它。多个观察窗口重叠时共享票据，移出全部窗口才释放。

```mermaid
flowchart LR
    A[首个导弹 Tick 尝试建会话] --> B[验证玩家 母车 维度和距离]
    B --> C[按当前导弹区块更新观察窗口]
    C --> D[预算内保活并发送地形与实体]
    D --> E[客户端持续心跳与操作]
    E --> B
    B -->|退出 失效 或超时| F[释放窗口与会话]
```

会话只由真实玩家发射建立，首次尝试后不因退出自动重开。玩家必须仍在原发射载具，弹体及母车存活、维度匹配、所有者和当前连接匹配；心跳间隔超过 100 Tick 结束。旧会话 UUID 的迟到退出包不能关闭新会话。无线电链有地形遮挡和主动 ECM 门，FIBER 不走无线电遮挡分支。

## 4. 修改与验证步骤

1. 在根权威包修改目标武器的当前制导对象，核对控制距离、窗口、服务端总预算和弹体寿命。
2. 由用户同步客户端／服务端模组和权威包；不使用 run 沙盒及废止副本推断配置。
3. 发射后先确认远程会话成功，再测静止观看、高速飞行地形补齐、控制距离、主动退出和重发替换。
4. 无线电和光纤分别检查遮挡、未知地形、ECM、离车、断线及母车毁坏；多人测试同时观察 TPS、待加载预算和网络流量。

完整长航程、多人压力和画面验收不能由 JSON 解析或空服启动替代。本轮完成七份 JSON 的参数清点及生产链核对，未重跑 Java／Forge／实机测试。

依据：[远程字段模型](../../../src/main/java/org/ywzj/rvp/weapon/data/RVP_HitlRemoteViewData.java)、[服务端预算](../../../src/main/java/org/ywzj/rvp/config/RVP_HitlRemoteConfig.java)、[远程服务](../../../src/main/java/org/ywzj/rvp/server/hitl/RVP_HitlRemoteViewService.java)、[导弹会话与无线电逻辑](../../../src/main/java/org/ywzj/rvp/entity/projectile/RVP_MissileEntity.java)、[远程窗口测试](../../../src/test/java/org/ywzj/rvp/hitl/RVP_HitlRemoteViewTest.java)。较保守预算的片段见[HITL 示例说明](../../examples/hitl_remote_view/README.md)，示例不等于权威包配置清单。

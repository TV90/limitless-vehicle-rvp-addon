# RVP_GuidanceData

本文说明弹体武器的配置分工、主制导与末段交接，以及区间写法。完整字段名、单位、默认值和适用条件统一维护在[参数字段手册](RVP包新增参数字段说明.md#113-guidance_data-制导数据模型)；填写 JSON 使用该手册中的实际键名。

## 配置如何生效

```mermaid
flowchart LR
    A[武器 JSON] --> B[开火门与发射参数]
    B --> C[主制导 guidance_data]
    C --> D{满足已配置的末段条件}
    D -->|否| C
    D -->|是| E[末段搜索与捕获]
    E --> F[末段制导]
```

- 发射锁定门、散布和开火模式写在 `fire_data`；弹体速度、重力和转向能力写在 `projectile_data`。制导给出目标方向，实际转向仍受弹体能力限制。
- `guidance_data` 是对象，主制导参数直接写在其中。旧 `stages`、`phases` 等包装不再转换，加载时会报错。
- 可选末段参数写在 `guidance_data.terminal_guidance`。已填写的时间、三维距离和水平距离条件须同时满足，才进入末段；状态为单向交接。GPS PRESET 还要求冷发射及点火等待结束、弹道已初始化、弹体进入下降侧且末段能接管目标。
- IR（含配置为 AIR 的红外末段）、ARH、ARM 末段可在搜索时保留主制导，真实捕获后交接。是否保留由 `retain_main_guidance_until_capture` 决定，详见末段字段表。
- `max_lock_angle` 是完整视场角，运行时取一半；`max_guidance_angle` 和 `max_off_axis_lock_angle` 是单侧角度。字段适用阶段和回退关系见主手册。

制导来源、包线和交接依据分别见 [RVP_RuntimeGuidanceSourceRegistry](../../src/main/java/org/ywzj/rvp/guidance/RVP_RuntimeGuidanceSourceRegistry.java)、[RVP_GuidanceModelResolver](../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidanceModelResolver.java)和 [RVP_GuidancePhaseState](../../src/main/java/org/ywzj/rvp/guidance/RVP_GuidancePhaseState.java)。类或枚举存在不代表全部模式已完成实机验收，当前类型边界按字段手册查询。

<a id="rvp_interferencedata只对irairsarh和arh导弹生效计划中"></a>

## RVP_InterferenceData

干扰参数写在 `guidance_data.interference_data`；字段及适用范围见[制导字段手册](RVP包新增参数字段说明.md#113-guidance_data-制导数据模型)。干扰、告警和具体反制效果需按对应生产链与场景验证，不沿用未验收的克制关系表。

## RVP_GuidanceDataHITL

`HITL_TV` 为画面点选目标，`HITL_CLOS_TV` 为鼠标驾控。`TV` 是独立光学寻的，可选择开启弹头观察，观察不授予手动操控权。手控字段仅由两种显式 HITL 类型消费，字段及远程相机条件见[HITL 配置](RVP包新增参数字段说明.md#113-guidance_data-制导数据模型)。

## RVP_GuidanceDataGPS

GPS 根据装订坐标制导。单点、多点、快速投送和雷达上行的配置与传感器门禁见[GPS 字段表](RVP包新增参数字段说明.md#rvp_guidancedatagpsgps)。

## RVP_GuidanceDataARM

反辐射制导从有效辐射源取得目标，并按配置保留脉冲和目标记忆。记忆时长与已锁定辐射源加权见[ARM 字段表](RVP包新增参数字段说明.md#rvp_guidancedataarmarm)。

## RVP_GuidanceDataIR

IR 的连续跟踪驻留、追踪期宽限和锁定后保活是三个不同阶段，玩家和 AI 炮手共用。完整字段、默认值和包线约束见[IR 字段表](RVP包新增参数字段说明.md#rvp_guidancedatairir)。

## RVP_TerminalGuidanceData

末段类型、搜索包线、切入条件与主段保留开关见[末段字段表](RVP包新增参数字段说明.md#terminal_guidancervp_terminalguidancedata)。同一目标的持续跟踪距离与首次捕获搜索距离分别配置，不能互相替代。

# RVP_FireData

开火字段唯一说明见[`fire_data` 字段表](RVP包新增参数字段说明.md#14-fire_data-开火参数)。蓄力、过热、点射和多弹丸设置均在此对象内；修改配置前核对相应模式的生效条件。

# RVP_ProjectileData

弹体运动字段唯一说明见[`projectile_data` 字段表](RVP包新增参数字段说明.md#15-projectile_data-弹体运动学)。初速、推力、阻力与转向能力由运动链消费，不能用制导视场角代替弹体可转向能力。

# RVP_MiscData

HUD 名称、雷达信号和炮兵地图字段唯一说明见[`misc_data` 字段表](RVP包新增参数字段说明.md#112-misc_data-杂项)。

# 附录

## 制导方式

公开类型及有效参数见[制导类型表](RVP包新增参数字段说明.md#guidance_type-公开值)。按目标来源理解配置时，可区分操作手指令、激光照射点、装订坐标与弹载导引头；具体锁定、搜索、干扰和告警条件仍由对应模式决定。

可以从[Mi-28 制导示例](../examples/mi28_s13_boundary/README.md)搭建配置解析和测试场景；该示例已明确自动检查与实机待验范围。

## RVP_Range

`RVP_Range<T>` 表示闭区间及其并集，既可作为字段值，也可作为区间映射的键。JSON 中常用字符串表示，例如 `"[[0,200]]"`；作为对象键时必须使用字符串。

- `"[[inf,inf]]"` 表示负无穷到正无穷；左边的 `inf` 表示无下界，右边表示无上界。
- `"[[inf,100],[200,500]]"` 表示负无穷到 100，与 200 到 500 的并集。
- `"[[-10,600],[inf,500]]"` 的重叠区间会合并，结果为负无穷到 600。
- `"[[10,-10]]"` 的下界大于上界，解析会报错；空区间列表和非法数字同样不接受。

区间值也可以写成 JSON 数组，例如 `[[0,200]]`。边界写 `null` 或 `"inf"` 表示该侧无界，有限边界计入区间。

实现见 [RVP_Range](../../src/main/java/org/ywzj/rvp/weapon/data/RVP_Range.java)，验证入口见 [RVP_RangeTest](../../src/test/java/org/ywzj/rvp/weapon/data/RVP_RangeTest.java)。

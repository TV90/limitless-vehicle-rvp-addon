# 配置字段与现行 Schema

本文于 2026-12-01 对照当前注册、编译器与解析器核对。新配置只使用当前格式；本页提供现行入口，不提供旧键映射或运行时迁移承诺。

## 1. 按配置种类选择入口

| 配置 | 当前要求 | 完整说明与实际读取方 |
| --- | --- | --- |
| 武器 `data/<namespace>/weapons/` | 使用当前嵌套数据模型，`type` 对应已注册类型；初速写 `projectile_data.velocity` | [参数字段手册](../../RVP武器数据模型/RVP包新增参数字段说明.md)、[RVP_WeaponTypes](../../../src/main/java/org/ywzj/rvp/all/RVP_WeaponTypes.java) |
| Gunner `data/<namespace>/gunner/` | `schema_version: 2`，顶层和行为配置接受的键由编译器校验 | [Gunner 配置指南](../Gunner与无人载具/Gunner_JSON配置指南.md)、[编译器](../../../src/main/java/org/ywzj/rvp/entity/gunner/ai/profile/RVP_GunnerProfileCompiler.java) |
| 炮火支援 `data/<namespace>/fire_support_profiles/` | `schema_version: 3`，未知字段与非法引用使该批发布失败，保留上一份可用快照 | [现行配置指南](../../配置/炮火支援.md)、[解析器](../../../src/main/java/org/ywzj/rvp/firesupport/config/RVP_FireSupportProfileParser.java)、[Schema](../../schemas/fire_support/fire_support_profile.schema.json) |
| 载具与骨骼模块 | 顶层扩展、`parts[]` 和 `bone_modules` 各按实际加载方；模块倍率统一顶层映射 | [雷达引擎与模块](../载具与部件/雷达引擎与骨骼模块.md)、[字段手册](../../RVP武器数据模型/RVP包新增参数字段说明.md) |
| 载具观瞄热像 | `thermal_imager_type` 与 `with_thermal_imager` 同层。数组写法 `[清晰度, 颜色a, ...]`：清晰度 `low`/`medium`/`high`（低/中/高清，低清约 240 行、中清约 480 行），颜色 `white_hot`/`black_hot`/`green_low_light`/`blue_low_light`/`yellow_purple`/`red_hot`；`all` 展开该清晰度全部颜色。[清晰度, all] 默认白热，省略或非法回退 `["high","white_hot"]`；旧 `low_res_*`/`very_low_res_*` 写法已移除。颜色只在改装界面切换，未在改装界面改过时用默认色；热成像键只开关热像。 | [热像配置](../../../src/main/java/org/ywzj/rvp/config/RVP_ThermalImagerType.java) |
| 武器 display | 名称按武器 JSON 的 `name`／`name_CN`；外观、声音在对应 display 维护 | [声音说明](../渲染与声音/声音距离与播放列表.md) |

当前公开注册的 8 个武器类型为 `rvp:missile`、`rvp:rocket`、`rvp:machinegun`、`rvp:bomb`、`rvp:torpedo`、`rvp:laser`、`rvp:dispenser`、`rvp:targetingpod`。专用数据分别查询现行[火炮导弹火箭](<../../RVP武器数据模型/RVP 火炮导弹火箭武器数据模型文档.md>)、[鱼雷](<../../RVP武器数据模型/RVP 鱼雷武器数据模型文档.md>)、[激光](<../../RVP武器数据模型/RVP 激光武器数据模型文档.md>)、[目标指示吊舱](<../../RVP武器数据模型/RVP 目标指示吊舱数据模型文档.md>)文档。

### 武器站瞄准角同步

服务端 `config/ywzj_rvp-common.toml` 的 `[vehicleSync]` 下，`filterWeaponAim` 默认 `true`。关闭后，下一次增量补齐尚未发出的角度并恢复逐次变化同步。开关独立于悬挂行程过滤，不改协议、本地输入、客户端插值和服务端开火判定。

[标准武器站](../../../src/main/java/org/ywzj/rvp/vehicle/RVP_AimSync.java)按部件、按轴比较俯仰和偏航的最短角差。相对上次公共广播达到 0.05° 就发送，微差只保留最新原值和原版本。该轴不再变化的第一刻补发，连续变化最迟在上次放行后第 4 个载具刻校正。这里限定服务端等待时间，网络排队另计。

首次和重新跟踪单独发送全量，下一次公共增量补齐其他观察者。移交操作权和开火前立即检查主站及关联子站。保留驾驶员回传、导弹架独立同步及弹药等其他字段。自动武器站和自定义工厂沿用原路径。验证范围见[阶段 1D 记录](../../实施记录/2026-12-19/RVP载具网络优化实机验证与开发建议.md#阶段-1d-瞄准角过滤与末次校正)。

## 2. 核对步骤

1. 在根权威包修改对应资源；历史示例、备份和 `run/` 都不能替代当前数据。
2. 同时检查字段声明、初始化、getter、手动解析器及生产调用，明确单位、有效默认值、启用条件。
3. 机器 Schema 只覆盖静态结构；武器／载具是否存在、跨字段约束和实际功能还需运行读取方验证。
4. 保留 `docs/examples/` 与 `docs/schemas/` 的程序输入路径。炮火示例已有测试读取，普通文档迁移不移动它们。
5. 代码与已确认规则冲突时先登记[实现偏差](../../README.md#待核对的实现偏差)。当前顶层初速回退等既有观察不能被重新包装成推荐格式。

本轮核对版本常量和读取链；没有重跑所有配置测试，也没有重新认证历史草案或转换表。

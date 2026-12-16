# RVP 与 BFMC 改装界面热成像接入

适用于 Minecraft 1.20.1 Forge，RVP `0.1.3_0.6.3` 及使用 `rvpClasses` 编译的 BFMC Core。RVP 保持独立可运行；安装 BFMC 时由 BFMC 的 `RvpLoadoutScreen` 继续继承 `RVP_AuiVariantScreen` 并复用自己的价格与服务器交互。本文记录 RVP 为 BFMC 改装界面预留的公开接口；本次不修改 BFMC Core 源码。

## BFMC 现有对接方式

- `RvpLoadoutScreen` 继承 `RVP_AuiVariantScreen`，复用原生 `rvp_variants.html` 文档、相机和预览模型；载具预览使用脱离世界的 `VehicleWorkshopPreview.model()`，与部署后的实车不是同一实体实例。
- `NativeWorkshopPanelMixin` 通过 `@Shadow` 和反射读取 RVP 的 `panel`、`stations`、`visiblePaints` 等私有字段，并在 `option()` 注入中把点击改写成 `bfmc$option(index)` 返回的 `{slot, id}`，再交给 BFMC `nativeOption` 决定价格或发送 `selectMod`。
- 原 `bfmc$option` 只识别 `WEAPON`、`PAINT`、`AUXILIARY`；新增的 `THERMAL` 面板会返回空键，导致热成像选项被 BFMC 拦截。热成像颜色是客户端表现设置，不走 BFMC 的改装计价或服务端改装包。

## RVP 公开 API

| 入口 | 用途 |
| --- | --- |
| `RVP_ThermalImagerType`、`RVP_ThermalColor`、`RVP_ThermalResolution`（`org.ywzj.rvp.config`） | 热像配置模型：清晰度 `low`/`medium`/`high`，颜色 `white_hot`、`black_hot`、`green_low_light`、`blue_low_light`、`yellow_purple`、`red_hot`；`colors()` 为有效值顺序（首项默认色）。 |
| `RVP_ThermalImagerApi.config(WeaponUnit)` / `config(AbstractVehicle)`（`org.ywzj.rvp.api`） | 双端可用的配置查询；非法或缺失返回 `[high, white_hot]`。 |
| `RVP_AuiVariantScreen.currentPanel()` | 返回公开的 `RVP_AuiVariantScreen.Panel`（`PROFILE`、`WEAPON`、`PAINT`、`THERMAL`、`SMOKE`、`AUXILIARY`）。 |
| `RVP_AuiVariantScreen.workshopOption(int index)` | 返回当前面板第 `index` 个候选项的 `RVP_WorkshopOption`：`kind()`、`slot()`、`id()`、`thermalColor()` 与 `key()`（`{slot, id}`）。热成像项为 `kind=THERMAL`、`slot="thermal"`、`id=颜色 id`、`thermalColor` 为对应枚举。武器/固定装备/涂装/辅助载具沿用原 `{slot,id}` 语义。 |
| `RVP_AuiVariantScreen.thermalConfig()` / `selectedThermalColor()` | 当前界面载具的热像配置与当前选中色；无热像设备时前者的返回值为 `null`。 |
| `RVP_AuiVariantScreen.selectThermalColor(RVP_ThermalColor)` / `selectThermalColor(String colorId)` | 校验有效值后应用热像颜色、播放点击音效并刷新界面；非法值返回 `false`。与原生“热成像”面板点击走同一路径。 |
| `RVP_ThermalImagerSelection`（`org.ywzj.rvp.client.state`） | 客户端当前选择：`config(...)`、`selected(WeaponUnit/AbstractVehicle)`、`selected(ResourceLocation, RVP_ThermalImagerType)`、`selected(WeaponUnit)`、`select(WeaponUnit, RVP_ThermalColor)`、`selectVehicle(AbstractVehicle, RVP_ThermalColor)`、`selectVehicleType(ResourceLocation, RVP_ThermalColor)`、`vehicleDefault(ResourceLocation)`。 |

热像颜色只在改装界面切换（原生“热成像”面板点击，或 `selectThermalColor` / `selectVehicle`）；本体热成像键只负责开关热像，不再循环切换颜色。未在改装界面选过时使用 `thermal_imager_type` 声明的首色（默认色）。

### 脱离实体预览与实车沿用

`RVP_ThermalImagerSelection.selectVehicle(vehicle, color)` 对载具所有允许该颜色的热像武器站生效，并把该颜色记为该 **载具型号 ID**（`vehicle.getVehicleId()`）的默认色；`VehicleWorkshopPreview` 构造的脱离实体预览模型与之后部署的同型号实车共用该型号记忆。`selected` 的优先级为：武器站实例选择 → 载具型号记忆 → 配置首色；颜色不在当前配置有效值内时自动退回配置首色。需要按型号直接同步或清除时可调用 `selectVehicleType(vehicleId, colorOrNull)`。

## BFMC 适配建议（由 BFMC 侧自行修改）

1. `NativeWorkshopPanelMixin.bfmc$option(int index)` 可改为读取 `((RVP_AuiVariantScreen)(Object)this).workshopOption(index)`：`kind == THERMAL` 时返回 `{"thermal", option.id()}`，其它面板直接使用 `option.key()`；无需再反射 `panel` 字段。
2. 在 BFMC 的 `nativeOption` 中遇到 `slot.equals("thermal")` 时不发送 `selectMod`，改调 `((RVP_AuiVariantScreen)(Object)screen).selectThermalColor(id)`；或在 `bfmc$selectOption` 注入里对热成像选项直接返回原始 `nativeAction`，原生 `chooseThermal` 同样会调用该公开入口。
3. 若 BFMC 后续把热像选择放进自己的服务器快照，可在快照更新后对预览/实车调用 `RVP_ThermalImagerSelection.selectVehicleType(modelId, color)`，或在进入观瞄前调用 `selectVehicle`。
4. BFMC 的 `row` 注入目前只隐藏烟雾行；热成像行无需隐藏，沿用 RVP 原生行和嵌套矩形缩略图样式。

## 验证

- RVP 侧单元测试：`RVP_ThermalImagerTypeTest` 覆盖新写法解析与回退；`RVP_ThermalImagerSelectionTest` 覆盖配置查询、武器站/型号记忆优先级、无效颜色拒绝。
- BFMC 未在本次修改；其改装面板实际行为需在 BFMC 按上述 API 适配后由真实客户端与专用服务器验证。

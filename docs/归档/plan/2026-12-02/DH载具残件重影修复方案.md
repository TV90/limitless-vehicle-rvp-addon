# DH 载具残件重影修复方案

**已于 2026-12-02 验收归档。** 本次修复适用于 Minecraft 1.20.1 Forge，交付的 RVP 版本为 `1.0.1_preview_0.6.3`。

## 原因与改动

脱落件 `VehiclePart` 继承 `AbstractVehicle`，持有原车的显示模型。把它送进 DH 整车保护层，就会在残件的位置和朝向上画出一副车身。[DH 保护层绘制](../../../../src/main/java/org/ywzj/rvp/client/compat/distanthorizons/realvehicleprotect/RVP_DhTrackedVehicleProtectionRenderer.java)

`RVP_DhTrackedVehicleCollector.collect` 在查模型、分配绘制名额之前跳过 `VehiclePart`。击毁后仍留在世界中的载具主体按原条件参与保护，并使用现有的残骸光照。脱落件由专用渲染器绘制，包括属于该部件的挂架。[DH 候选收集](../../../../src/main/java/org/ywzj/rvp/client/compat/distanthorizons/realvehicleprotect/RVP_DhTrackedVehicleCollector.java) · [残件渲染器](../../../../src/main/java/org/ywzj/rvp/client/render/RVP_VehiclePartRender.java)

```mermaid
flowchart LR
    A["载具主体（含击毁后的车身）"] --> B["按可见性与预算进入 DH 整车保护层"]
    C["脱落的 VehiclePart"] --> D["仅由残件渲染器绘制对应部件"]
```

## 自动验证

2026-12-02 使用 JDK 17 运行 `.\gradlew.bat test --tests "org.ywzj.rvp.client.compat.distanthorizons.*"`。4 个测试类共 20 项通过，失败、错误、跳过均为 0。范围包括候选预算、兼容状态、地形射线与投影。改动位于客户端，L2 服务端 GameTest 不适用。[测试分层](../../../规范/测试分层.md)

`reobfJarJar` 生成的发布包为 `ywzj_rvp-1.20.1-1.0.1_preview_0.6.3-reobf-all.jar`，SHA-256 为 `4bf193bddd24665a8c45a5ed97effb3e394b06ed2c3dc8efeac59e8d4443133c`。发布包字节码确认 `collect` 在查询模型前跳过残件。

## 实机验收

2026-12-02，用户确认开启 DH 后击毁载具的重影已消除，实机验收通过。

### 复测步骤与判据

1. 开启 DH 和 `protectTrackedVehicles`，从车外分别观察轮式车和直升机各一次。先确认完整载具正常显示，再击毁并确认确有部件脱落。保持原视角，在母车和残件同时可见时关闭、再开启 DH。三个阶段都应只见一副车身，飞出的部件应在各自的位置正常显示。
2. 现场只保留一辆受测载具及其残件，开启 `/rvpdebug flags dh on`。在两者同时可见时，确认诊断采样命中 `state=DEPTH_AWARE_OPENGL`，并核对 `TRACKED_LIGHT` 记录里只有母车的实体编号。[DH 实体采样](../../../../src/main/java/org/ywzj/rvp/client/compat/distanthorizons/RVP_DhPixelDiagnostics.java)

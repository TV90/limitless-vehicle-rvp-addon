# 实体 PPN 与高抛对照场景

这 6 个场景只设置发射初态与目标运动，读取项目根权威武器 JSON，不覆盖武器参数。
补充 AIR / SARH 横穿、AIM-120D 高抛横穿与缓慢机动、PL-15 高抛横穿与迎头。
原有 8 个低速、惯量和横穿场景继续复用 `../projectile-inertia-simulation/`。

`RVP_ProjectileInertiaSimulationTest` 原场景 factory 枚举本目录 6 个输入与惯量目录 8 个输入，并为 4 个高抛输入增加自主捕获条件，合计 18 项；该 `@TestFactory` 与方法当前整段注释，默认 `test`／`build` 不会执行这组动态测试。

私有 `verify` 方法仍保留总机头转角、首次相对运动段评分及 `<2` 格断言，但当前没有活动测试入口调用，不能据此宣称默认构建会验收 14 个场景。辅助方法中的理想捕获事件也不是真实导引头搜索验证。

当前可手动导出生产运动回放：

```powershell
./gradlew projectileSimulation "-PprojectileScenario=src/test/resources/projectile-ppn-simulation" "-PprojectileOutput=build/projectile-ppn-current"
```

此命令不执行停用的场景断言。`RVP_EntityPPNGuidanceTest` 仍有活动 JUnit 注解，验证独立接入逻辑，不能与已停用的 18 项场景集混称为同一覆盖。

当前实现、前馈与高抛边界、历史对照条件及复现入口见 [实体寻的 PPN 与高抛衔接](../../../../docs/现状/弹体与制导/实体寻的PPN与高抛衔接.md)。

# 双轴惯量与低动压机头限幅场景

固定初态，读取项目根 `limitless_vehicle/rvp/data/rvp/weapons/` 权威配置；不覆盖武器参数。

| 场景 | 武器 | 目的 |
| --- | --- | --- |
| `mica_low_static` | `ebrc_mica_ng` | 静止平台低速发射，约 63° 大离轴，观察机头建立攻角速度 |
| `mica_low_crossing` | `ebrc_mica_ng` | 目标 35 格/秒横穿，观察低速发射后的当前制导与首次交会 |
| `mica_fast_crossing` | `ebrc_mica_ng` | 平台 80 格/秒，观察不同初速的当前制导 |
| `mica_low_head_on` | `ebrc_mica_ng` | 目标以 30 格/秒迎头，检查接近时间变化 |
| `mica_em_low_static` | `rafale_mica_em` | 更低初速的大离轴发射 |
| `mica_em_low_crossing` | `rafale_mica_em` | 更低初速的横穿制导 |
| `aim9m_low_crossing` | `f22a_aim9m` | 另一类制导武器的低速回归 |
| `aim9m_fast_crossing` | `f22a_aim9m` | 高初速及原制导门控下的回归 |

项目根使用仓库规定的 Java 17 环境：

```powershell
./gradlew projectileSimulation "-PprojectileScenario=src/test/resources/projectile-inertia-simulation" "-PprojectileOutput=build/projectile-inertia-simulation/after"
```

`RVP_ProjectileInertiaSimulationTest` 中的 `@TestFactory` 与场景枚举方法当前整段注释，因此默认 `test`／`build` 不会自动运行本目录 8 个场景，也不会执行与另外 6 个 PPN 场景合成的原 18 项动态测试。私有 `verify` 辅助方法仍保留逐刻机头动压转角、角速度推进及首次相对运动段 `<2` 格断言，但当前没有活动测试入口调用。

上面的 `projectileSimulation` 是可手动运行的回放导出入口，不会调用这些断言；导出器仍保留一格目标停止球，也不会执行引信或伤害。数学层的 `RVP_AttackAngleInertiaModelTest` 和 `RVP_PIPAttackAngleControllerTest` 保留活动测试注解，须与已停用的场景 factory 分开理解。当前运动边界、复现入口及历史对比适用条件见[双轴惯量与低动压限幅](../../../../docs/现状/弹体与制导/双轴惯量与低动压机头限幅.md)。

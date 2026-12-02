# RVP 导弹制导重构验收证据

整理日期：2026-12-02。对应创建于 2026-12-01 的[实施计划](RVP导弹制导重构实施计划.md)，第 0～4 批实现及自动验收已收口，代码提交为 `9d6f209966e46d95f5573582c13ed04743a4b6cf`。现行实现见[导弹制导运行时](../../../现状/弹体与制导/导弹制导运行时.md)，实机项目由[独立待验清单](../../../plan/2026-12-02/导弹制导实机待验清单.md)承接。

## 保存位置与完整性

长期副本位于项目根 `stage-jars/guidance-20261201-evidence/`。该目录沿用项目已有的本地构建归档忽略规则，不纳入本次 Git 提交，也不在 Gradle 的 `build/` 清理范围内；需要异机保留时应连同清单一起备份。

归档时从原 `build/` 复制 4752 个文件、24160213 字节，逐文件核对副本 SHA-256 与源文件一致，没有重打包或改写原日志、XML、HTML、JSON、失败报告及证据包。

- [全量 SHA-256 清单](../../../../stage-jars/guidance-20261201-evidence/SHA256SUMS.txt)：覆盖保存的证据及归档核对材料。
- [复制核对记录](../../../../stage-jars/guidance-20261201-evidence/archive-metadata/copy-verification.json)：记录来源、文件数量、字节数、代码版本和原暂存对象。
- [归档前完整原文](../../../../stage-jars/guidance-20261201-evidence/archive-metadata/RVP导弹制导重构实施计划.归档前原文.md)：SHA-256 为 `7FC8EADE5B88F817A33BFD70EADF50063EF933CC261DBBED9D4877B121C5DCC8`，保留归档前字节及原相对路径。
- [链接映射](../../../../stage-jars/guidance-20261201-evidence/archive-metadata/link-mapping.json)：归档页调整了 181 处原链接的相对路径或动态报告入口，原始文字、日期和逐批结果保留。
- [文档与归档检查结果](../../../../stage-jars/guidance-20261201-evidence/archive-metadata/archive-checks.json)：链接、摘要、代码注释范围及暂存保护的检查结果。

原第 4 批[证据 ZIP](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent-evidence.zip)保持原字节，SHA-256 为 `890D501E8E2E502FE331DC47137DF5D162DD78CE5FBEE16C313EE298208216D0`；ZIP 内部 1740 项清单已逐项核验。展开的报告副本供直接阅读，不能把新的复制时间当作新的测试执行时间。

## 各批报告入口

| 范围 | 已保存证据与适用结果 |
| --- | --- |
| 第 0 批 | 三个只读样本仍在 `src/test/resources/guidance/baseline/`；[原 L2 控制台日志](../../../../stage-jars/guidance-20261201-evidence/batch0-gametest-console.log#L1177)可定位原弹 UUID、世界刻 74～77 及 4/4 必测通过；原首次取样失败日志及样本生成材料也已保存 |
| 第 1～2 批 | [两批整合 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/combined-l1/html/index.html)、[整合 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-batches-1-2/combined-l2-server.log)，连同各自改前、改后、夹具与原证据包 |
| 第 3 批阶段与告警 | [整合 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/combined-l1/html/index.html)、[整合 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-round3/combined-l2.log)，连同阶段查询、告警改前/改后及原始夹具日志 |
| 第 3 批状态写入及 Gunner | [整合 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/combined/html/index.html)为 332 类、1981/1981；[整合 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261201-state/combined/l2.log)为 15/15，逐项记录保持原样 |
| 第 4 批及第 0～4 批整体验收 | [完整 L1](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/html/index.html)为 334 类、2002/2002，失败/错误/跳过均为 0；[本次 L2](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/l2.log)为 15/15，08:12:08 记录 `15 GAME TESTS COMPLETE` 与 `All 15 required tests passed :)` |

第 4 批目录保留改前、目标提取后、运动写回提取后及补强断言的报告，还有最终的 20 组状态、13 条诊断和四组入口实际输出。[目标侧收包核对](../../../../stage-jars/guidance-20261201-evidence/guidance-20261202-intent/combined/regression-verification.json)保留 7 角色、54 个窗口和当次实际实体 ID 的检查结果；射手四刻提示累计为 0、1、1、1。

## 第0批默认报告入口

原计划第 0 批记录的 `build/reports/tests/test/index.html` 和 `run/gametest/logs/latest.log` 是会被后续运行覆盖的默认路径。归档时没有找到第 0 批 134/134 那次独立保存的 JUnit XML/HTML，不能将当前报告倒填为旧报告，也没有重新生成“改前”结果。

当前默认 HTML 已是最终 2002 项报告，其[归档时副本](../../../../stage-jars/guidance-20261201-evidence/reports/tests/test/index.html)仅证明保存时的最终结果。归档计划中的原默认 HTML 链接改指本节，明确这一历史证据缺口；原默认 `latest.log` 则改指仍含原弹 UUID、原世界刻和 4/4 汇总的控制台日志。

第 0 批原有执行数量及结果仍作为当时记录保留。三个固定样本的内容与摘要、八个指定飞行刻、实体与虚拟存档下一刻行为，另有后续完整 L1 实际执行及比对证据；这些后续结果不被改称为第 0 批原报告。

## 复跑与结论边界

原取证脚本和其输出保持原样。其中部分脚本固定了当时的 HEAD、索引对象或 `build/` 布局，作为历史核对材料保留；不能在新提交或归档目录直接执行后，把路径/版本保护失败当作生产回归。重新验证程序时，使用现行[测试分层命令](../../../规范/测试分层.md)，为新结果另设证据目录。

本次收尾检查内容、路径、链接、摘要及 Java 注释差异，未重新运行 Gradle，也未取得新的实机结果。原测试失败和夹具定位记录没有改成通过；独立偏差与实机待验事项没有因归档关闭。两个 Java 文件只更正 PRESET 点火前处理及 DIRCM 资格的历史注释，执行语句保持与已验收提交一致。

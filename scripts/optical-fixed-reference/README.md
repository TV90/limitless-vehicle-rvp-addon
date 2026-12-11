# 固定参考手动观瞄的真实客户端自动化

这些文件仅是本轮本地验证工具，不进入模组，也不进 Git 暂存区。只针对 `run/client_1` 和现有 `RVP-optical-20261211` 世界；不修改 J-16D JSON、权威资产或测试实例配置，不改写客户端字节码。JDI 只用于加载已有世界、游戏命令、场景初态和只读检查。正式扫描调用 Windows 相对鼠标和 R／X 按键，不直接调用生产 `turn` 或设置相机结果，不使用 computer-use。

## 启动与准备

在项目根，Java 17 环境下执行：

```powershell
$env:JAVA_HOME='C:\Users\FishKing0721\.jdks\ms-17.0.16'
$env:JAVA_TOOL_OPTIONS='-Djdk.net.unixdomain.tmpdir=D:\WgameProject'
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py compile
./gradlew runClient --init-script build/optical-fixed-reference-evidence/automation/optical-client.init.gradle --console=plain
```

客户端启动完成后在另一个工具会话加载**已有**测试世界：

```powershell
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py load
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py probe snapshot
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py prepare
```

`load` 使用 Minecraft 现有 `WorldOpenFlows.loadLevel`，当有任何世界已经加载时拒绝替换，固定只允许上述测试世界。首次若有确认界面，可用 `capture <name>` 留图和 `click <客户区x> <客户区y>` 脚本点击。`prepare` 要求玩家已在原 J-16D 座位；不擅自替换载具。当前旧世界应保留原座位与地标，先看 snapshot 确认。

`prepare` 读取并保存 J-16D 两站范围和配置 SHA-256、Git HEAD／暂存条目摘要和初始运行状态。仅本进程把重力设为0、临时关闭失焦自动暂停并把飞行控制缓存中立；将测试飞机放回 `(0.5,40,0.5)` 水平姿态。重力随进程退出失效，自动暂停原值由 shutdown 恢复。现有八方向白柱／橙色横梁地标直接复用，不重新写入资源包。

## 执行矩阵

```powershell
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py run fixed_v1 nadir
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py run fixed_v1 horizontal
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py run fixed_v1 loops
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py run fixed_v1 focus
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py run fixed_v1 lag
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py run fixed_v1 zoom
```

可以 `run <batch> all` 依次运行全部。已经存在的段不覆盖；异常段要保留，并改用新 batch 重跑。每段独立写 `*-case.json`、起止截图和最终 JDI snapshot，并给原始诊断日志加 `fixedref:<batch>:<name>:start|end|invalid` 标记。真实注入的每次鼠标与按键写入 `automation-events.jsonl`。

范围：

- `nadir`：俯仰60°／偏航0°，只同号向下越过90°到原止挡；持续压止挡、单次小反向、上限、斜向滑边及超大输入不跨越止挡。
- `horizontal`：89°、89.9°、90°、90.1°、91°附近分别左右横移。
- `loops`：依靠真实画面三轴反馈发送鼠标，保持30°俯仰分别完成左右整圈，再做混合闭环。鼠标整数像素存在量化误差，独立报告终点中心残差及朝向残差；精确同姿态闭合由 L1 覆盖，不把近似闭环声称为完全精确返回。
- `focus`：真实 R 进入，R 内单次大输入制造追赶差后合法退出、首个鼠标；将 R 视线推到真正超限的上方后退出、等待机构到止挡、首个向内鼠标；补三组快速 R 往返。
- `lag`：手动单次大输入制造显示／机构分离，随后无输入等待机构追上，检查画面没有被机构带回。
- `zoom`：真实鼠标右键切12倍率，补近正下方横移、单向过底与R往返，随后恢复1倍率。不改任何倍率配置。

`preset` 在正式标记段外按住本体 C 自由观察键、用目标角准备机构，然后用真实 X 退镜／重开，确保新的独立手动段从就位机械角开始。不会用外部目标角去覆盖当前手动显示。正式扫描期间所有目标角准备操作均停止。

## 分析与关闭

```powershell
python build/optical-fixed-reference-evidence/automation/optical_fixed_reference.py shutdown
python build/optical-fixed-reference-evidence/automation/analyze_optical_fixed_reference.py
```

shutdown 停止诊断、恢复原自动暂停值、核对配置 SHA-256 并请求窗口正常关闭。客户端退出后再确认 `runClient` 任务正常结束。分析读取原始 `CAMERA_LOWEST`、`INPUT`／`INPUT_ROUTE`、`TICK_END`，由 Forge GameRenderer 的独立逆视图矩阵还原中心、上轴、右轴：

- 中心与已接受 `view_request` 比较，实际机构追赶误差单列，不再要求显示等于机械光轴。
- 去除中心方向的最短必要旋转后测绕轴量；独立 Rodrigues 固定下向参考检查同手动段朝向相位，R 新段另起基准。
- 本体逻辑相机另与实际机构比较，防止显示解耦悄悄改变物理瞄准。
- R 退出检查合法完整姿态继承，真正超限时只做最近边界方向投影及必要的最短朝向转动，之后无输入不回拉。

生成 `client-metrics.json` 和 `assessment.json`。分析脚本针对本轮水平根站／零安装偏角夹具；不把它的结果扩大到运动基座、额外固定炮口偏角或其他载具。高倍率只有实际运行 `zoom` 组后才能单列结果，运动机体和服务器多人同步不能由这份矩阵声明实机通过。

当前文件仅已做编译／语法检查；只有实际启动新构建、运行本轮矩阵并检查原始数据后，才能报告实机结果。

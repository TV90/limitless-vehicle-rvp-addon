# bfmccore 接入 RVP 弹药航空区域

bfmccore 维护当前对局和航空区域。RVP 在服务端检查弹体，越界时停止飞行并释放路径请求。只安装 RVP 时保留原行为。

## 注册一次

沿用敌我识别模块的 `rvpClasses` 编译依赖，更新到包含 [RVP_ProjectileAreaApi](../../../src/main/java/org/ywzj/rvp/api/RVP_ProjectileAreaApi.java) 的版本。在通用模组初始化阶段调用一次 `install()`，同时适用于专用服与单人游戏内置服。以下代码中的 `activeAreaFor` 和 `contains` 由 bfmccore 实现。

```java
import org.ywzj.rvp.api.RVP_ProjectileAreaApi;

private static final RVP_ProjectileAreaApi.Provider AREA = (level, from, to) -> {
    var area = activeAreaFor(level);
    if (area == null) return true;
    // 单个凸区域（如矩形或圆柱）只需检测两端。若限高，把 y 也纳入判定。
    return area.contains(from.x, from.y, from.z) && area.contains(to.x, to.y, to.z);
};

public static void install() {
    RVP_ProjectileAreaApi.registerProvider(AREA);
}
```

- `level` 是弹体实际所在的 `ServerLevel`，应据此查当前活动对局。局外、未设置区域的世界返回 `true`。换局只更换区域数据。重复注册会抛出异常，确需卸载时调用 `unregisterProvider(AREA)`，传入同一实例。
- `from`、`to` 是以格为单位的世界坐标。两点相同表示检查当前位置。多个分离区域或带禁飞洞的区域须检查整条线段，防止高速弹穿越。边界是否计入内部由 bfmccore 决定。
- 回调在服务端主线程执行，同一弹同一刻可多次调用，也用于最多四刻的预取试探。只查内存数据，禁止加载区块、发送消息、扣分或在回调内销毁弹体。试探越界只缩短预取。回调抛出运行时或链接异常时本次放行，告警每 30 秒最多一次。

## 销毁语义

RVP 在入世预热、真实飞行、跳弹、部署跟随、虚拟巡航与恢复等待阶段检查。当前位置越界，或当刻碰撞扫掠段被拒绝时，立即在当前弹体位置自毁。后一种情况在命中检测前处理，优先于该段内的命中。实际运动改变位置后还会复查。

如已有弹体引用，也可在服务端主线程调用 `RVP_ProjectileAreaApi.selfDestruct(entity)`。只有首次实际销毁返回 `true`，无需每刻遍历世界。只播放爆炸声光，不造成伤害、破坏地形、布撒子弹药或为特效加载区块。原有短期区块票自然到期，虚拟弹移除记录并归还恢复票。此接口不限制载具自身、其它模组或炮火任务调度器的区块票。

覆盖机枪和机炮弹、火箭、导弹、炸弹、鱼雷、投放器弹体以及 RVP 子弹药。仅服务端验证的火力支援吊舱任务和其派生弹体豁免。手持终端支援、普通挂载和同型号的其它来源均受限。激光、指示吊舱本身、原版和其它模组的实体不属于 RVP 弹体。

## 联调检查

1. 未注册以及局外发射，确认原有流程正常。局内在边界两侧发射，检查区域外出生、由内向外和贴边飞行。
2. 让远程弹进入虚拟巡航后缩小区域，检查虚拟目标消失且不再继续申请恢复区块。
3. 分别用手持终端与吊舱呼叫同一弹种，确认只有吊舱及其子弹药能飞越边界。
4. 验证已移除弹体重复调用返回 `false`，并观察区域外无新增战斗部或地形破坏。

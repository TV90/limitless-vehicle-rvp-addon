# 战术地图底图 API

[RVP_TacticalMapApi](../../../src/main/java/org/ywzj/rvp/client/map/api/RVP_TacticalMapApi.java) 允许客户端模组在初始化时调用一次 `registerProvider`。专服不注册、不加载此接口。RVP 单独运行时直接绘制原生瓦片。

[战术地图](../../../src/main/java/org/ywzj/rvp/client/screen/RVP_TacticalMapScreen.java) 首次初始化时用当前维度调用 `Provider.open`，返回空表示本次开屏不参与。提供方用 `Session.valid` 核对当前维度和自己的会话身份。失效或关闭后丢弃引用，窗口缩放保留会话。会话不拥有纹理或需要手动释放的资源。

每帧 `Session.background` 返回空时绘制原生地形，图片就绪后原位切换。提供方负责纹理加载和释放，返回当前可用的 `Background`。四个坐标按西、北、东、南表示世界外缘，X 向右，Z 向下。若配置记录格中心，左上减半格、右下加半格。整幅纹理使用同一世界投影，屏幕外部分由裁剪区截断，保留侧栏背景采样。

普通战术模式的缩小上限取 32 格/像素与容纳整幅底图所需比例中的较大值。工具、炮兵和远控保持原有上限。接口不参与实体、菜单、火控或高度解算；远处地面高度仍依赖世界和地形缓存。

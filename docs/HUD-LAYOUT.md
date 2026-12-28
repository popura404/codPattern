# 共享 HUD 占位

`com.cdp.codpattern.client.extension.HudLayout` 是可选的客户端接口。它给绘制顺序靠后的面板提供当前帧可避让的矩形。附属仍然决定是否移动以及如何绘制。主模组沿用原来的小地图下方布局，在团队死斗和前线模式发布 `codpattern:team_scores` 比分面板。原有击杀信息、装备栏和未接入的附属保持原布局，并不自动避让。

## 接入

只在客户端的 `IGuiOverlay.render` 回调里查询。需要聊天和比分占位时，将附属的覆盖层注册在原版聊天和目标比分层之后。坐标与传入回调的 GUI 宽高相同，右边和下边不计入矩形，不能再次乘窗口缩放倍数。

下面的示例把右上角波次面板移动到通知下方。空间不够时保留原位置并继续绘制。实际选择新位置时，也可以遍历 `reservations().values()` 并调用 `intersects` 检查其他已发布面板。

```java
private static final ResourceLocation WAVE =
        ResourceLocation.fromNamespaceAndPath("example", "wave");

static int waveTop(int width, int height) {
    int y = 8;
    var hud = HudLayout.current().orElse(null);
    if (hud == null) return y;
    int left = Math.max(0, width - 116);
    var preferred = new HudLayout.Bounds(left, y, width - 4, y + 24);
    var toast = hud.notifications().orElse(null);
    if (toast != null && toast.intersects(preferred) && toast.bottom() + 28 <= height) {
        y = toast.bottom() + 4;
    }
    hud.reserve(WAVE, new HudLayout.Bounds(left, y, width - 4, y + 24));
    return y;
}
```

| 调用 | 当前帧的信息 |
|---|---|
| `current()` | 玩家在房间内且 HUD 可见时返回当前绘制对象。帧外、退房、断线、切换世界和隐藏 GUI 时返回空 |
| `chat()` | Forge 聊天定位事件之后，按已折行的实际行数、滚动位置、聊天缩放与行距计算。聊天屏打开时允许查看历史，关闭后仅保留未满 200 刻的行。计入队列提示并给背景留边。此处不包含聊天输入框 |
| `notifications()` | 当前右上角原版 Toast 已分配的槽位外框。按可见条目的实际宽度与槽位高度合并，滑入和滑出时按完整宽度保留。待显示队列、第三方自绘弹窗和动作栏需要另行处理 |
| `minimap()` | 帧开始时从 `MinimapClient.visibleBounds` 取得的小地图外框，隐藏或被抑制时为空 |
| `reserve(id, bounds)` | 使用附属自己的命名空间发布已绘制的矩形，同一键再次发布会更新。超出窗口的部分被裁掉，完全在窗口外时撤销该键并返回 false |
| `reservations()` | 已登记面板的不可修改快照。聊天、通知与小地图分别查询。后绘制的面板不能改变已经画出的内容 |

每帧重新获取并发布。缩放、尺寸变化、房间会话失效或绘制完成后，旧对象返回空数据并拒绝发布。外部已取得的矩形和快照是当时的值，不能跨帧作布局依据。接口不收集聊天文本、玩家名称或通知内容。

兼容旧主包时，在客户端入口检查 `HudLayout` 及所需方法是否存在，再加载使用此类型的独立桥接类。共享入口、专服和旧版回退路径不要在字段或方法签名上引用该类。缺少接口时可继续使用旧布局及 `MinimapClient.visibleBounds`。同版本的本地构建也可能缺少此扩展，请以实际能力为准。

## 验证

`com.cdp.codpattern.client.extension.HudLayoutTest` 覆盖 1920×1080 的 GUI 2 和 3、320×180 小窗口、边缘裁剪、聊天缩放、通知槽、快照、失效和再次进入同名房间。该组验证坐标与生命周期逻辑。实机还应检查聊天屏开关、消息渐隐、Toast 进出、小地图开关、隐藏 HUD、断线重连及退房，确认后绘制的面板能读取前面的占位。

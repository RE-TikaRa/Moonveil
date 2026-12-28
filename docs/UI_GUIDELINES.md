# Moonveil UI 规范

## 设计系统

Moonveil 的视觉基准是 Google Material 3 和 Material 3 Expressive。界面实现使用 AndroidX Jetpack Compose Material 3、Material 3 Adaptive 和 Android 官方组件。

官方设计系统管理下列视觉与交互属性。

- Color Scheme 和 Dynamic Color
- Typography
- Shapes
- Elevation 和 Surface 层级
- Component 状态
- MotionScheme
- NavigationSuiteScaffold
- 手机、平板、折叠屏的自适应布局
- 无障碍语义和触摸目标

### 官方参考

- [Material Design 3](https://m3.material.io/)
- [Material 3 Compose](https://developer.android.com/develop/ui/compose/designsystems/material3)
- [Material 3 Expressive API](https://developer.android.com/reference/kotlin/androidx/compose/material3/package-summary)
- [Adaptive layouts](https://developer.android.com/develop/ui/compose/layouts/adaptive)
- [NavigationSuiteScaffold](https://developer.android.com/develop/ui/compose/layouts/adaptive/build-adaptive-navigation)

## 组件规则

- 优先使用官方 Material 3 组件和官方 Android 组件。
- 页面只编排已有组件，不重写 Button、Card、Navigation、Dialog、BottomSheet、TextField、List 等基础组件。
- 需要无样式交互原语时，可以使用 Compose Unstyled。最终视觉必须由 Material 3 Token 提供。
- Miuix、Komposto 和其他第三方视觉主题不进入 Moonveil 的 UI 依赖。
- 官方组件无法满足需求时，保留需求和限制，先进行设计讨论。

## 绘制和图标

界面组件和装饰效果禁用下列实现。

- Canvas
- Path
- DrawScope
- 自定义 Shape
- 手工 Vector Drawable
- 内联 SVG
- 手工绘制图标
- 通过绘制代码模拟 Material 组件

图标使用 Material Icons 或 Android 官方图标资源。品牌图标使用项目提供的 Moonveil 资源。

## 动效

动效使用 Material 3 组件内置行为和 `MotionScheme`。界面代码不添加自定义物理动画、位移动画、缩放动画、渐变动画、模糊动画或实时绘制动画。

状态变化通过官方组件的选中、禁用、展开、收起和加载状态呈现。页面编排可以响应状态，视觉效果由组件和主题系统处理。

## 自适应布局

- [主界面](../app/src/main/java/com/tikara/moonveil/MainActivity.kt)统一使用 `NavigationSuiteScaffold`。由官方套件根据窗口宽度和折叠姿态选择导航栏或导航轨。套件选择导航轨且宽度达到 Large 断点时，使用常驻导航抽屉。
- 「配置 → 全部配置」采用官方自适应列表详情布局。原文、JSON 和关联文件文本编辑器独占窗口，关闭后返回来源页面。
- 节点页用 `LazyVerticalGrid` 展示用户选择的一至三列。连接页用 `LazyColumn` 展示记录，在对话框中查看详情。窗口变化和大字号下均需保留操作入口。
- 相机取景使用 CameraX `PreviewView`，全屏按 `FIT_CENTER` 保持画面比例，允许留白。分享二维码使用编码器生成的位图。取景和二维码属于内容展示，周围的操作使用 Material 3 组件。
- 启动故障页只依赖系统退出记录、核心文件信息与本机日志。缺少核心或配置库尚未加载时，继续使用官方主题和可滚动布局。

## 主题和可访问性

[主题入口](../app/src/main/java/com/tikara/moonveil/ui/theme/Theme.kt)使用 `MaterialExpressiveTheme`。动态配色默认开启，可在应用设置中关闭。关闭后，浅色使用 Expressive 默认颜色，深色使用 `darkColorScheme()`。组件共用主题的颜色、排版、形状和动效。

可点击图标需要本地化的操作说明。装饰图标避免重复朗读。错误、运行状态和测速结果须提供文字信息。键盘、遥控器和读屏操作的验收见[测试策略](design/testing-strategy.md)。

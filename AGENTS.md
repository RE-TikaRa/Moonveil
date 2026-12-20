# Moonveil 项目规则

## UI 设计

- 严格遵照 Google Material 3 和 Material 3 Expressive 官方设计规范。
- 优先使用 AndroidX Jetpack Compose Material 3、Material 3 Adaptive 和官方 Android 组件。
- 颜色、排版、形状、间距、状态、动效和自适应布局都从官方组件与 Material Token 取得。
- 不自行绘制组件，不使用 Canvas、Path、DrawScope、自定义 Vector、内联 SVG 或手工图标。
- 不自行编写动态效果，不使用自定义 Animatable、Tween、Spring、graphicsLayer 或手工物理动画实现界面效果。
- 使用 Material 3 组件已经提供的状态变化、Ripple、MotionScheme、过渡和交互反馈。
- 图标使用 Material Icons 或 Android 官方图标资源。
- 手机、平板、折叠屏分别使用官方 NavigationBar、NavigationRail、NavigationDrawer 和 NavigationSuiteScaffold。
- 不引入 Miuix、Komposto 或其他第三方视觉主题替代 Material 3。
- Compose Unstyled 只能承担没有视觉样式的交互原语，最终外观必须使用 Material 3 Token。
- 官方组件无法表达需求时，先停在设计讨论中，不自行绘制替代组件或动画。

完整说明位于 [docs/UI_GUIDELINES.md](docs/UI_GUIDELINES.md)。

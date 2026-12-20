# Moonveil UI 规范

## 设计系统

Moonveil 的视觉基准是 Google Material 3 和 Material 3 Expressive。界面实现使用 AndroidX Jetpack Compose Material 3、Material 3 Adaptive 和 Android 官方组件。

官方设计系统负责以下内容：

- Color Scheme 和 Dynamic Color
- Typography
- Shapes
- Elevation 和 Surface 层级
- Component 状态
- MotionScheme
- NavigationSuiteScaffold
- 手机、平板、折叠屏的自适应布局
- 无障碍语义和触摸目标

参考资料放在这些官方页面中：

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

以下实现方式禁止用于界面组件或装饰效果：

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

- 手机使用 NavigationBar
- 中等宽度使用 NavigationRail
- 大屏使用 NavigationDrawer 或 NavigationSuiteScaffold
- 代理组和连接列表使用官方自适应布局组件组织
- 不通过固定宽度、手工屏幕判断或自定义动画模拟大屏布局

## 主题

主题修改集中在 `ui/theme`，使用官方 `ColorScheme`、`Typography`、`Shapes` 和 `MotionScheme`。页面代码不得散落品牌色、任意圆角、任意阴影和任意动画参数。

Android 12+ 使用 Dynamic Color。Moonveil 的品牌色只作为官方主题系统的种子或角色值使用。

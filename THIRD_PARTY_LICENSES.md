# Moonveil 第三方组件许可

Moonveil 原创代码和项目素材（另有说明的内容除外）使用 Apache License 2.0，完整文本位于 [LICENSE](LICENSE)，版权声明位于 [NOTICE](NOTICE)。

以下组件按其各自许可证使用：

| 组件 | 许可证 | 来源 |
| --- | --- | --- |
| AndroidX、Jetpack Compose、Material 3、Navigation、DataStore、AndroidX Test | Apache-2.0 | [AndroidX](https://github.com/androidx/androidx) |
| Kotlin | Apache-2.0 | [Kotlin](https://github.com/JetBrains/kotlin) |
| Kotlin Coroutines | Apache-2.0 | [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines) |
| Gradle Wrapper | Apache-2.0 | [Gradle](https://github.com/gradle/gradle) |
| JUnit 4 | EPL-1.0 | [JUnit 4](https://github.com/junit-team/junit4) |
| Mihomo Android core | GPL-3.0 | [MetaCubeX/mihomo](https://github.com/MetaCubeX/mihomo) |
| GeoIP、GeoSite、ASN、BundleMRS | 生成工具 GPL-3.0，数据遵循各上游许可 | [MetaCubeX/meta-rules-dat](https://github.com/MetaCubeX/meta-rules-dat) · [MaxMind GeoLite2](https://www.maxmind.com/) |
| Xray-core | MPL-2.0 | [XTLS/Xray-core](https://github.com/XTLS/Xray-core) |
| sing-box / libbox | GPL-3.0 | [SagerNet/sing-box](https://github.com/SagerNet/sing-box) · [libbox-android](https://github.com/singbox-libbox/libbox-android) |
| QuickJS-NG | MIT | [quickjs-ng/quickjs](https://github.com/quickjs-ng/quickjs) |
| SnakeYAML | Apache-2.0 | [SnakeYAML](https://bitbucket.org/snakeyaml/snakeyaml) |
| ZXing | Apache-2.0 | [ZXing](https://github.com/zxing/zxing) |
| age | BSD-3-Clause | [FiloSottile/age](https://github.com/FiloSottile/age) |

发行包需要附带各组件适用的许可证、版权声明和 NOTICE。核心源码版本见 [core-versions.properties](gradle/core-versions.properties)，原生接口和构建脚本分别位于 [native](native) 和 [scripts](scripts)。

当前 Mihomo 核心构建和 Android 运行边界记录在 [docs/MIHOMO_CORE.md](docs/MIHOMO_CORE.md)。

第三方组件的许可证、版权声明和 NOTICE 要求不因 Moonveil 的 Apache License 2.0 发生变化。

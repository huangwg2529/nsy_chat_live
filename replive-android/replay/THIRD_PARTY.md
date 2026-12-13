# 第三方代码

## AndroidX PathParser

`src/androidx/core/graphics/PathParser.java` 来自 AndroidX 官方源码：

- 仓库：https://github.com/androidx/androidx
- 提交：`5c86afb33905d66b89a29ce66362859bc48651e5`
- 原路径：`core/core/src/main/java/androidx/core/graphics/PathParser.java`
- 许可证：Apache License 2.0，完整文本随 APK 打包在 `res/raw/androidx_pathparser_license.txt`。
- 本地调整：去除仅编译期使用的 AndroidX/JSPECIFY 注解及其 import；保留解析实现和原版权声明。

离线版用它解析原心形 XML 的 pathData，在目标尺寸的 ALPHA_8 缓存中绘制。没有通过此依赖引入网络访问或外部运行时。

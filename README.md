# Poke Desktop Android 移植源码

这是 Android 移植层的源码，不是 Poke Desktop 原始工程，不是官方发行版。对应移植版本 `0.11.0-android.8`。包括原生 Android 宿主、构建脚本、原始资源适配补丁、移动端布局、下载工具、静态网页 APK 打包器和测试。

## 构建

1. 准备 ARM64 构建机、Python 3、JDK、Android 平台 JAR / framework 资源、R8（D8）、aapt、zipalign、apksigner。以下命令不提供或下载官方 Poke Desktop 原始源码，不读取本机账号状态。
2. 在 `web-apk-builder/` 运行 `prepare.sh`，通过 `ANDROID_JAR`、`R8_JAR`、`FRAMEWORK_APK`、`BUN` 指定工具。该步骤由源码生成网页 APK 模板。
3. 另行准备有权使用的 Windows Poke Desktop `0.11.0+268adf177` 恢复资源归档（含 `BUN-INDEX.json` 与所列 bundle 文件）、Android ARM64 Bun 1.4.3 的 npm 包、ws 和 bun-pty 的上游 npm 包。本仓库不附这些文件。移动端 Git 是可选输入。原版恢复文件不是对应原始源码。
4. 使用 `prepare_assets.py` 生成暂存目录，然后通过 `android/build.sh` 签名构建。示例中的变量指向你自己的工具和文件，不要把密钥提交到 Git。

```bash
ANDROID_JAR="$ANDROID_PLATFORM_JAR" FRAMEWORK_APK="$ANDROID_RESOURCE_FRAMEWORK" bash web-apk-builder/prepare.sh
python3 prepare_assets.py "$RECOVERED_ZIP" "$BUN_ANDROID_TGZ" "$WS_TGZ" "$BUN_PTY_TGZ" "$STAGE" --android-npm
# 可选：在上一行加入 --git-bin=/path/to/libgit.so 与 --git-source=/path/to/git-corresponding-source.zip
# 如需自定义图标，将自己有权使用的图片放入对应 drawable，并在清单添加 android:icon。
bash android/build.sh
```

`android/build.sh` 读取 `STAGE`、`R8_JAR`、`ANDROID_PLATFORM_JAR`、`ANDROID_RESOURCE_FRAMEWORK`、`SIGNING_KEYSTORE`、`SIGNING_STOREPASS` 等环境变量。容器回归：`python3 smoke.py "$STAGE" --check-apk-download`。测试账号夹具仅在隔离测试目录启用，不进入应用包。

## 发布边界

此包不包含 APK、恢复后的原版 bundle、品牌图标、签名材料、账号数据、会话、日志或设备报告。附带的原版许可证文本见 `UPSTREAM-LICENSE.txt`，它并不自动覆盖所有第三方组件、图标和商标。请在上传前为你有权授权的移植文件确定开源许可证；如果要另外分发完整 APK，请先核实对应源码与依赖的分发义务，并按各自条款提供源码与通知。

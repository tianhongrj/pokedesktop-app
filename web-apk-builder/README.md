# 离线静态网页 APK 打包（最小范围）

一次性用 JDK、Android 框架资源、aapt 与 D8 构建 WebView 模板。此后仅需 Bun 和本目录的 `build.mjs`、`identity.mjs`、`manifest.mjs`、`template/`，不需要 Gradle、Android SDK、Node 包、签名 CLI 或联网。默认应用 ID `example.offlineweb`、应用名 Offline Web，可按次指定应用 ID 和显示名；当前版本固定为 1，minSdk 24、targetSdk 35；产物使用 APK Signature Scheme v2，不支持 Android 6 及以前。

```sh
# 一次性构建模板（模板文件已生成时不必做）
ANDROID_JAR=/path/to/android-api-24-or-later.jar R8_JAR=/path/to/r8.jar \
  FRAMEWORK_APK=/path/to/framework-res.apk bash prepare.sh
# Bun 自行生成并复用演示签名身份（不向用户分发私钥）
bun -e 'import {ensureSigningIdentity,buildWebApk} from "./build.mjs"; const identity=await ensureSigningIdentity(".demo-keys"); console.log(await buildWebApk({site:"sample",out:"out/sample.apk",...identity,applicationId:"com.poke.offlinesample",label:"离线示例 APK"}));'
# 或使用现有 PEM：bun build.mjs SITE_DIR OUTPUT.apk CERT.pem PRIVATE_KEY.pem [APPLICATION_ID [LABEL]]
apksigner verify --verbose --print-certs out/sample.apk
zipalign -c 4 out/sample.apk
unzip -tq out/sample.apk
```

从目录根的 `index.html` 启动；可放常用的相对路径 HTML/CSS/JS、图片、字体等静态文件。目录与文件仅接受有限 ASCII 名，不接收符号链接或归档输入。512 个文件系统条目、单文件 8 MiB、输入总量 32 MiB、16 级目录。输入须来自可信且构建期间不变的目录，输出必须在输入目录以外。有限内存设备应把上限调低或改成流式 ZIP/签名。样例应用没有 `INTERNET` 权限，不启动 HTTP 服务；用 `https://offline.invalid/` 作为 WebView 本地源，不启用文件访问、本地 Android bridge 或任意跨来源导航。网页仍需遵守本地 CSP；不承诺 SW、SPA 路由回退、外链、第三方 CDN、摄像头或所有 Web 特性。

调用方应给不互信的站点不同应用 ID 及隔离的签名私有目录。使用相同 ID 更新应用必须保留签名身份；当前 versionCode 固定为 1，不提供版本管理。应用 ID 和 UTF-16 显示名用模板字符串池重建，实际 Activity 类保持全限定名 `example.offlineweb.MainActivity`。仅支持本工程生成的模板格式，不接受用户提供的 Manifest。

## Android 宿主集成草案

1. 随宿主打包三个 `.mjs` 和两个模板文件，提取至宿主私有文件目录；从现有 Android Bun 后端直接调用 `buildWebApk()`，或由 `ProcessBuilder` 启动已安装的 Android Bun，无需下载工具链。
2. 通过 SAF 导入站点到本地私有暂存目录，以路径、体积、文件数限制验证；只传独立 `ProcessBuilder` 参数，不用 shell 拼接。把输出设在私有构建目录。APK JSON 返回摘要，不返回密钥内容。
3. 这版用私有 PEM 路径而不是密钥值；不要把 PEM 或证书选取目录共享给 agent 网页。生产版优先用 Android Keystore，需拆分 `signedData` 和组装阶段，使 Java 通过 `Signature.getInstance("SHA256withRSA")` 对 bytes 签名；不可导出密钥不能直接喂给现在的 JS。
4. 通过 `ACTION_CREATE_DOCUMENT` 导出 APK，由用户选择安装；不要默认请求安装权限，也不使用宿主 APK 的签名私钥。现阶段只验证 APK 构建、校验工具，不声称已做真机安装或渲染测试。

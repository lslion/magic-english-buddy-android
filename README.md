# Magic English Buddy · 离线 Android App

把 [xckevin/magic-english-buddy](https://github.com/xckevin/magic-english-buddy) 这个离线优先的 PWA，打包成一个**完全离线可用**的 Android App。

## 实现方式

WebView 壳工程 + 内置全部资源：

- `android-app/app/src/main/assets/magic-english-buddy/` 存放上游 `npm run build` 产出的 `dist/`（含 1721 个 MP3，共约 24MB 音频）
- 通过 `WebViewAssetLoader` 把资源挂载到 `https://appassets.androidplatform.net/magic-english-buddy/`，属于 https 安全上下文，Service Worker / IndexedDB / Cache Storage 均可正常工作
- 运行时不访问任何网络，全部音频、词典、课程数据来自本地 assets

## 功能

分级课程、阅读跟读（逐词高亮）、离线词典查词、练习题、录音跟读与回放、学习进度记录、证书导出与打印、数据备份导入导出。

## 关键适配点（`MainActivity.java`）

| 问题 | 处理 |
| --- | --- |
| Web 资源路径映射 | 自定义 `PathHandler`，为路径补 `magic-english-buddy/` 前缀，目录请求回落到 `index.html` |
| 旧版 WebView 闪退 | `WebViewCompat.addDocumentStartJavaScript` 需 WebView ≥ 122，先用 `WebViewFeature.isFeatureSupported` 探测，不支持时降级到 `onPageFinished` 里 `evaluateJavascript` 注入（脚本幂等） |
| 录音 | Manifest 同时声明 `RECORD_AUDIO` 与 `MODIFY_AUDIO_SETTINGS`，`WebChromeClient.onPermissionRequest` 动态申请 |
| 导出（备份 JSON / 证书 PNG / 二维码） | 注入脚本在捕获阶段拦截 `a[download]` 的 `blob:` 链接，转 base64 data URL 交给 `AndroidBridge.saveFile` 写入 Downloads |
| 导入备份 | `onShowFileChooser` + `startActivityForResult` |
| 打印证书 | `window.print` 重定向到 `PrintManager` |

## 构建

```bash
cd android-app
gradle assembleRelease
```

需要 Android SDK（compileSdk 36）、JDK 17+。`local.properties` 中的 `sdk.dir` 需按本机路径自行配置。

产物：`app/build/outputs/apk/release/app-release.apk`

## 许可证

上游项目为 **CC BY-NC-SA 4.0**（署名 - 非商业性使用 - 相同方式共享），本工程作为其衍生作品沿用同一许可证，详见 [LICENSE](LICENSE)。

# 当前开发进度（feat/v4-msc）

日期：2026-11-19

## 已完成修改

1. **禁止无列表单视频自动连播下一首**
   - 关闭独立视频播完后自动跳转下一推荐视频的行为，仅在存在队列时按循环/队列模式推进，并在高级设置中保留/对齐开关状态。
   - 涉及文件：`PlayerViewModel.kt`、`PreferenceKeys.kt`、`Extension.kt`、`AdvancedScreen.kt`、`PlayerViewModelTest.kt`

2. **Chrome Custom Tabs 登录态 / Cookie 同步修复**
   - 引入 Chrome Custom Tabs 登录流，解决独立 WebView 无法复用 Chrome Cookie 导致跳转浏览器报错/无法自动登录的问题。
   - 涉及文件：`SignInActivity.kt`、`SignInService.kt`、`AndroidManifest.xml`、`app/build.gradle.kts`、`gradle/libs.versions.toml`、`SignInServiceTest.kt`、`.gitignore`

3. **视频标题保持原始语言不自动翻译（已真机验证）**
   - 修复搜索/播放页视频标题被强制翻译为英文的问题，改为默认保留原标题，并补充老版本升级一次性迁移 `migrateOriginalTitleDefault()`（保留用户后续手动关闭的权利）。
   - 涉及文件：`PreferenceKeys.kt`、`ExtensionManager.kt`、`OEmbedTitleFetcher.kt`、`DeArrowDisplay.kt`、`PlaybackEngine.kt`、`ExtensionManagerTest.kt`、`OEmbedTitleFetcherTest.kt`
   - 真机验证（`49121FDAP006XU` / `takeru94.litetube.debug`）：搜索 `YOASOBI` 及进入 `WatchActivity` 均可正常显示日文原标题。

4. **字幕字号同步（参考 v3）与 CC 交互保持**
   - 对齐 `feat/v3-pipepipe` 字幕缩放与样式配置；保持「单击 CC 开关字幕、长按 CC 选择字幕语言」交互不变。
   - 涉及文件：`SubtitleOverlay.kt`、`PlayerControls.kt`、`PlayerSurface.kt`、`PlayerViewModel.kt`、`Resolve.kt`、`PlayerControlSizingAndroidTest.kt`

5. **字幕按需 `SUBS` poToken 注入（已接入并补充单测）**
   - 新增 `SubtitleRequestEnricher`，在真正打开 `/api/timedtext` 请求时按需捕获 `YoutubeWebSession`、签发 `PoTokenMinter.Purpose.SUBS`（`StreamClient.WEB` / `Binding.VIDEO`），附加 `potc=1`、`pot`、`c=WEB`、`cver`、`cplayer=UNIPLAYER`（尊重 `sparams`）与 Web 请求头/Cookie。
   - 涉及文件：`SubtitleRequestEnricher.kt`、`PlayerDataSource.kt`、`MediaSourceResolver.kt`、`AppModule.kt`、`PlaybackEngine.kt`、`SubtitleRequestEnricherTest.kt`

---

## 测试与验证状态

- 单元测试：`./gradlew :app:testDebugUnitTest` — **1802 passed, 2 skipped, 0 failed**
- 仪器测试（`49121FDAP006XU`）：`LazySubtitleAndroidTest` + `MediaResponseRecoveryAndroidTest` — **12 passed, 0 failed**
- 真机验证：
  - 日文/中文原标题正常显示（已通过）
  - CC 字幕开关仍无法加载（见下方阻塞问题）

---

## 未解决阻塞：CC 按了没反应（待明天继续）

### 已确认日志现象
真机 `WatchActivity` logcat 捕获到实际链路已经执行到字幕请求阶段，但被 YouTube 拒绝：
- 调用链：`SubtitleEnrichingDataSource.open` (`SubtitleRequestEnricher.kt:196`) -> `YoutubeHttpDataSource.open` (`YoutubeHttpDataSource.kt:145`)
- 报错：`HttpDataSource$InvalidResponseCodeException: Response code: 429`
- 结果：`/api/timedtext` 返回 **HTTP 429** 后，`ExoPlayer` 触发 `onLoadError`，`PlaybackEngine` 捕获后执行 `subtitle_disabled`（`reason = caption_load_failed`），直接将 `subtitleEnabled` 重置为 `false` 并清空 `subtitleKey` 且未弹 Toast 提示，因此界面表现为「按了 CC 没反应」。

### 可能原因（明天优先排查）
1. **字幕 URL 来源客户端与 `WEB` poToken 不匹配**：播放器元数据来自 `PlayerClient.VISIONOS`，`/api/timedtext` URL 本身由 `VISIONOS` `/player` 签发（可能含 `sparams` 约束或客户端绑定），强行在旧 URL 上拼接 `WEB` 的 `pot` / `c=WEB` 仍可能被 YouTube 判定无效并限流返回 429。
2. **缺少失败提示**：`PlaybackEngine` 在 `subtitle_disabled` 时静默关闭字幕，UI 层看不到具体失败提示。

### 明天排查与修复步骤
1. 在 `SubtitleRequestEnricher` / `YoutubeHttpDataSource` 中打临时日志，核对最终发出的 `/api/timedtext` 查询参数（`c`、`cver`、`pot`、`potc`、`sparams`）、请求头与 429 响应体。
2. 若确认是 `VISIONOS` 签发的 `timedtext` URL 与 `WEB` `SUBS` poToken 不兼容，改为在打开字幕时按需通过 `PlayerClient.WEB`（或 `WEB_SAFARI`）补充拉取 Web 侧 `/player` 的字幕轨道 URL 后再请求。
3. 为 `caption_load_failed` 增加明确的界面提示（Toast/Hint），避免无声静默失败。

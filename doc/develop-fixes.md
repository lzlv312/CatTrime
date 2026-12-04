# 上游 develop 移植状态

本文件只记录「哪些上游修复已移植、哪些没有」，不重复项目约定与构建规则（见 `AGENTS.md`）。

基线 `a5f6f74e` 是官方 2026-08-31 快照剔除 SAF 相关提交后的版本。上游 develop 在 2026-08-31 之后改写过历史，两边 SHA 不能直接对应；按下表的上游提交，以标题和 diff 内容比对。审查时点为 `develop` = `09c21617`（2026-12-03），范围可用 `git log --oneline a5f6f74e..develop` 重新列出。

本地已移植项使用与下表一致的中文提交标题，实现与细节见 `git log` / `git show`。

## 已移植：P1（9 项）

| 上游提交 | 内容 |
|---|---|
| `03009e71` | 空 `colorSchemes` 拒绝加载，回退 `trime` |
| `ae919e32` | 键盘未指定宽度时回退主题键宽（`width > 0` 才生效） |
| `57feda70` `c7abdfa9` | 弹出键盘保留完整网格槽位（`ceil` 列数 + `Space` 占位）与动作标签 |
| `a45f6d65` `ad5a14be` | Return 键帽标签与实际派发一致；带修饰键时走 key chord |
| `7c2a9c35` `a047f747` | `ascii_punch` → `ascii_punct`；同文风符号键去掉 `{Return}` |
| `7fedca06` `b60c3299` | manifest 声明语音输入与 TTS 的包可见性；按键反馈资源按需初始化（TTS/SoundPool 懒创建、TTS 请求主线程化、会话切换作废旧请求） |
| `e1e0ece9` | 工具栏被候选栏替换后忽略旧触摸 |
| `f0f4140d` | Setup 页内容避开底部按钮 |
| `4be287d3` | 分词与窗口挂载失败不再拖垮输入法 |

实机回归重点：

- 主题：日/夜、动态配色、非法颜色、无配色方案主题、键背景回退。
- 键盘：内置主题、自定义无宽度键盘、长按弹窗 ≥13 个动作、动作标签/图标。
- Return：Search/Go/Send/Done/Next、多行编辑器、`actionLabel`、Shift/Ctrl+Enter、切换键盘后的标签。
- 符号：同文风 `@`/`*`/`&` 单独输入；`ascii_punct` 相关的候选与符号序列。
- 语音/TTS；候选出现瞬间点工具栏位置；Setup 小屏/横屏；分段窗口长文本与反复开关。

## 已移植：P2（5 项）

| 上游提交 | 内容 |
|---|---|
| `49667058` | 未识别的 preset `send` 记录一次错误日志 |
| `7609c8ba` | 许可元数据校正为实际的 librime 1.18.0 / OpenCC 1.4.2 |
| `09c21617` | Gradle 连接/读取超时，防止依赖拉取挂起 |
| `8cb8f5a0` | CI 结束前停止 Gradle daemon |
| `102b9cd2` | tag push 不触发 Commit CI |

## 未移植：P2（价值有限）

| 上游提交 | 内容 |
|---|---|
| `bddfa480` | 去掉多余安全调用（零行为变化） |
| `9cc6c77f` | `FileUtils.delete` 显式 `Result<Unit>` |
| `a75f69b9` | `showSoftInput(..., 0)` 取代弃用的 `SHOW_IMPLICIT` |
| `6ec37139` | setup-android 安装 `platform-tools`（仅在 SDK 步骤失败时有用） |
| `b488c599` | lint 任务改 `mustRunAfter`（CI 不跑完整 lint，暂不需要） |

## 待定：P3

- `210275a1` 主题颜色解析失败返回 null：主题侧存在依赖「解析失败=透明」的写法（`transparent`、`fallback_colors` 写透明色），移植后透明键会回退到基础背景，不采纳，保留解析失败返回透明画刷。
- `57edd25e` AutoScaleTextView 与框架文本同步：视觉回归面大，出现无障碍朗读不一致或 `setText` 后布局错乱再立项。
- `87447bd7` Setup 页 ScrollView：本仓库 `fragment_setup.xml` 布局不同，不能直接套。
- `af23c4a6` 切回中文时释放 Shift：与本仓库修饰键状态机可能冲突，需按本仓库约定实现并实机验证。
- `13e7ebc1` OpenCC/CMake 硬化：本仓库 host 构建可用，仅在工具链切换出问题时局部 adopt。

## 明确不适用

- 配色切换原地刷新：本仓库 `ColorManager` 变化会整棵重建 InputView（`replaceInputViews`）。
- direct boot / WorkManager 显式初始化：本仓库 manifest 无 `directBootAware`，也没有 `WorkManager.initialize`。
- 剪贴板编辑器：本仓库是对话框式实现，与上游页面式不同。
- NDK / glog：本仓库 pin NDK 28，上游问题来自 NDK 30 与 spdlog 迁移。
- locale 工厂：本仓库是改动前的可用版本，不要单独移植修它回归的提交。
- 上游主题管线 / SAF / ThemeScope / 新字体缓存 / 新 KeyAction 缓存：与本仓库存储模型冲突，不要为单个修复引入。
- 上游浮动键盘：本仓库是自定义双指拖拽 + 捏合卡片，无拖拽条，互不适用。
- 已覆盖：键盘缓存 LRU、按键零分配、主题图采样、segments 防抖、JNI 引用修复、per-key 颜色回退、OpenCC host 构建、内置方案 `pinyin_simp`。
- 纯样式、文案、版本号类提交：不影响功能，跳过。

## develop 后续大改（不要顺手移植）

- 每个应用一个 Rime session：本仓库是单会话 + 维护互斥。
- board windows → pages、路由式页面宿主：本仓库是 `BoardWindowManager` + 各自窗口实现。
- 候选展开网格的 action 列与起始项：与现有分页/倒序实现需要重新设计。
- 2026-11 之后的 SAF / UserDataManager / direct boot 系列：存储模型不同。

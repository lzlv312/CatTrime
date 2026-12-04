# AGENTS.md — 个人 mod 改动地图

> 2026-08-31 与上游分道之后，本仓库的全部 mod 内容与涉及文件，按功能域整理。
> 给未来的自己（以及 AI 助手）：改代码前先在这里定位功能域，再看对应文件。
>
> **维护约定**：任何功能/构建/CI 改动落地后，立即把对应的文件清单与要点同步到本文档，不要积压到最后。

## 分水岭与统计

- 上游谱系：Trime（osfans/trime 系）→ WhiredPlanck/trime-new（`WPlanck/develop-official`）。
- **分水岭**：commit `a5f6f74e`（分支 `20260831`，2026-08-31 快照）。此后不再同步上游，之后的一切都是 mod。
- `git diff a5f6f74e..HEAD` 即全部 mod 内容：**218 个文件，+12092 / −1119**。
- 当前整合终点：`fd9d713e`（2026-10-23 的整合树 + 2026-12 上游性能补丁以 amend 折叠进来，未新增 commit）。
- ⚠️ **日期陷阱**：功能分支（`my-mod-*`）长期并行、反复 rebase 合并，提交 author date 多为 3–4 月，实际落地都在 10-23 的系列合并里。**按功能域检索，不要按提交日期理解先后。**
- 另有备份分支 `backup/build_temp_new-20261202`（= amend 前的 `4e32ccfb`），需要整体回溯时用。
- 2026-12 起新增：性能补丁（§13）、CI 工作流调整（§15）与本文档本身。

### 参与整合的提交

| 提交 | 分支 | 内容 | 见 |
|---|---|---|---|
| `16d6a00b` | my-mod-ClipboardWindow | 剪贴板提取/钉住/收藏 | §1 |
| `a12da4e3` | my-mod-keyboardWindow | 导航栏/内边距/键盘记忆 | §2 |
| `6184dc1d` | my-mod-SymbolTextView | 富文本按键符号 | §3 |
| `275ee605` | my-mod-SwitchOptionWindow | 方案开关隐藏按钮 | §4 |
| `435be556` | my-mod-CommandApply | command apply 恢复 RESTART_RIME | §5 |
| `2ac8d33f` | my-mod-LoadSavedOptions | loadSavedOptions 绕过 reset | §6 |
| `a39ccef7` | my-mod-LiquidKeyboard | 液态键盘 VAR_LENGTH/导航栏 | §7 |
| `0b3e1569` | my-mod-BackupRestore | 备份与还原 | §8 |
| `de895b0d` | my-branch-beta | Beta 标记/Logo/CI | §9 |
| `34a005fe` `8d140809` `9c61500b` `6909d5ed` | 主干 | 悬浮键盘/Material 设置/候选窗设置 | §10 |
| `cc23dbbc` | 主干 | 动态配色/overlay 修复/卡顿修复 | §11 |
| `fd9d713e` | my-mod-tryToFix（整合快照合并） | 跨域收尾（菜单键盘、预编辑、内置方案替换等） | §12、§13 |

取完整文件清单：
```bash
git show --name-status 34a005fe        # 单提交
git diff --name-status <merge>^1 <merge>   # 某次合并带来的净改动
git diff --name-status a5f6f74e HEAD   # 全量
```

## 构建与验证约束

- **不要本地跑 Gradle/Android 编译**（本机环境限制）。验证走 CI（`.github/workflows/release-ci.yml`）+ 实机。
- 原生补丁在 `patches/`，用 `make patch-apply` 应用；**补丁文件必须计入 `build-logic/.../NativeCacheHashPlugin.kt` 的哈希**，否则 CI 的 prebuilt 原生缓存会跳过补丁。
- OpenCC 词典由宿主机 CMake 生成（见 §17），需要 cmake/ninja/python3；产物在 `app/src/main/assets/shared/opencc`（已 gitignore）。
- CI 读取 `CHANGELOG.md` 最新版本号作为 `fromTag`；release 仅编译 arm64-v8a；Beta 版与正式版共存（applicationId/后缀见 `app/build.gradle.kts`）。

## 路径速记

下文用两个别名（均为仓库相对路径）：
- `J/` = `app/src/main/java/com/osfans/trime/`
- `R/` = `app/src/main/res/`

---

## §1 剪贴板增强（my-mod-ClipboardWindow）

提取规则（逐行并集、Tab 模板 `$n`、三行结果 UI）、Tabs 钉住、收藏夹手动添加、置顶、删除全部入口调整。

- `J/ime/clipboard/ClipboardWindow.kt`、`ClipboardAdapter.kt`、`ClipboardTitleUi.kt`
- `J/ime/clipboard/ClipboardExtractor.kt`（新）
- `J/ime/clipboard/ClipboardFabExtension.kt`（新）
- `J/ui/main/CollectionAddActivity.kt`（新，收藏手动添加）
- `J/util/Regex.kt`、`J/data/prefs/AppPrefs.kt`、`J/ime/bar/ui/ToolButton.kt`
- `app/src/main/AndroidManifest.xml`、`R/drawable/ic_baseline_visibility_24.xml`、`R/values{,-zh-rCN,-zh-rTW}/strings.xml`

## §2 键盘窗口 / 键盘记忆（my-mod-keyboardWindow）

工具键盘顶部导航栏（键盘配置 `navbar: true`）、`keyboard_padding_left/right`、持久化最后键盘 ID、按"方案/主题"记忆键盘。

- `J/ime/keyboard/KeyboardWindow.kt`（记忆逻辑核心：`rememberedKeyboardId`、`lastSchemaId`、`pendingMatch`）
- `J/ime/keyboard/Keyboard.kt`、`Key.kt`、`CommonKeyboardActionListener.kt`
- `J/ime/bar/ui/KeyboardNavBar.kt`（新）、`J/ime/bar/InputBarDelegate.kt`
- `J/data/theme/model/TextKeyboard.kt`、`J/data/prefs/AppPrefs.kt`、`J/ime/core/InputView.kt`
- `app/src/main/assets/shared/tongwenfeng.trime.yaml`、`R/values{,-zh-rCN,-zh-rTW}/strings.xml`

**要点**：方案不变就不重建键盘；部署结束不得触发 `.default` 匹配或重新 attach；只有主题/方案真变才重新匹配。

## §3 富文本按键符号（my-mod-SymbolTextView）

按键 label 的富文本参数：分段行、字号/对齐组（`l/r` 组内缩放/裁切）、无标签时保持旧版宽度。

- `J/ime/keyboard/KeyView.kt`（本分支合并只动此文件；符号行/度量缓存也在此）

## §4 方案开关窗口（my-mod-SwitchOptionWindow + 后续迭代）

隐藏"快捷设置"按钮（`visibility_off` 图标）；`menu_keyboard` 菜单键盘（开关项/工具页 Tabs）在 §12 接入。

- `J/ime/switches/SwitchOptionWindow.kt`、`SwitchOptionEntry.kt`、`SwitchOptionEntryUi.kt`
- `J/data/theme/model/MenuKeyboard.kt`（菜单键盘模型，§12 列表新增）
- `J/data/theme/Theme.kt`（`menu_keyboard` 解析）、`J/data/prefs/AppPrefs.kt`
- `R/drawable/ic_baseline_visibility_off_24.xml`、`R/values{,-zh-rCN,-zh-rTW}/strings.xml`

**要点**：菜单键盘图标只允许日/夜背景图；图标槽文字来自 preset key；底部标签永不截断。

## §5 Command Apply（my-mod-CommandApply）

`command` 的 `apply` 指令恢复 `RESTART_RIME` 用法（热重载配置而不整进程重启）。

- `J/daemon/RimeDaemon.kt`、`J/ime/keyboard/CommonKeyboardActionListener.kt`
- `app/src/main/assets/shared/trime.yaml`（内置主题示例）

## §6 loadSavedOptions 与原生补丁（my-mod-LoadSavedOptions）

自定义 `loadSavedOptions` 避开 `reset` 对已保存选项的清除；部署触发判定改在 librime `detect_modifications`。

- `J/core/RimeConfig.kt`、`J/daemon/RimeDaemon.kt`
- `app/src/main/jni/librime_jni/config.cc`（JNI 入口）
- `patches/restore-saved-options.patch`、`patches/detect-modifications.patch`（新）
- `Makefile`（`patch-apply`）、`build-logic/convention/src/main/kotlin/NativeCacheHashPlugin.kt`

## §7 液态键盘（my-mod-LiquidKeyboard）

`VAR_LENGTH` 布局类型（L0 自动落第一个分类）、顶部导航栏（固定键可放入）、Tabs 置底、操作按钮样式。

- `J/ime/symbol/LiquidWindow.kt`、`LiquidLayout.kt`、`LiquidAdapter.kt`、`LiquidItemUi.kt`、`LiquidData.kt`
- `J/ime/bar/ui/LiquidKeyboardNavBar.kt`（新）
- `J/data/theme/model/LiquidKeyboard.kt`

**要点**：行高靠 chip 内 4dp（禁 `margin_x`、禁组名 matchParent）；高亮底画在内层 pill；`SINGLE ↔ VAR_LENGTH` 切换必须换掉 LayoutManager（Flexbox 按位置缓存清不掉）。

**横向滑动切 tab（2026-12）**：内容区 RecyclerView 上挂 `GestureDetector`（`attachTabSwipe`），只旁听不拦截（`SimpleOnItemTouchListener` 恒返回 false），滑动距离/甩动速度横向占优才触发；主层 ±1 走 `setDataByIndex`，分类层 ±1 走 `openGroup`，边界钳制。分类符号异步取回带 `groupRequestId`，晚到的旧结果不再覆盖当前屏。

**fixed 键 `ic@` 图标（2026-12）**：`LiquidItemUi.setLabel()` 识别 `ic@` 前缀，用 `IconicsDrawable`（`keyTextSize`、`key_text_color` 滤镜）替换文本；navbar 模式沿用 `ToolButton`（本就支持 `ic@`）。图标名只写图标后缀，如 `label: ic@arrow-left`。

## §8 备份与还原（my-mod-BackupRestore）

应用数据（用户目录/剪贴板等）打包备份与还原，设置页入口。

- `J/data/backup/BackupData.kt`、`BackupManager.kt`、`BackupRestoreDialog.kt`（均为新）
- `J/data/db/ClipboardHelper.kt`、`J/data/prefs/AppPrefs.kt`、`PreferenceDelegateProvider.kt`
- `J/ui/main/settings/ProfileSettingsFragment.kt`、`R/values{,-zh-rCN,-zh-rTW}/strings.xml`

## §9 Beta / Logo / CI（my-branch-beta）

- `.github/workflows/release-ci.yml`（CHANGELOG 取版本、仅 arm64-v8a）
- `app/build.gradle.kts`、`J/TrimeApplication.kt`（Beta 标记、与正式版共存）
- `R/mipmap-*/ic_app_icon*.png`（全部 mipmap）、`R/drawable/ic_app_icon_foreground.xml`
- `app/src/main/assets/shared/trime.yaml`、`tongwenfeng.trime.yaml`、`R/values*/strings.xml`

## §10 悬浮键盘 / Material 设置 / 候选窗设置（主干）

### 10a. 悬浮键盘 + Material 设置（`34a005fe`）

无拖拽条：双指拖拽 + 捏合缩放；工具栏随档位缩放；pan 用屏幕坐标；尺寸/位置持久化；Material3 设置页改版；`RimeMaintenanceMutex` 防并发维护。

- 悬浮核心：`J/ime/core/InputView.kt`、`J/ime/core/TrimeInputMethodService.kt`、`J/ime/keyboard/KeyboardWindow.kt`、`Keyboard.kt`、`Key.kt`、`KeyView.kt`、`KeyAction.kt`、`J/ime/window/BoardWindowManager.kt`、`J/ime/composition/PreeditDelegate.kt`
- 键盘配置解析：`J/ime/keyboard/KeyboardConfigResolver.kt`、`KeyboardResolve.kt`（新）
- 引擎维护：`J/core/Rime.kt`、`RimeMaintenanceMutex.kt`（新）、`J/daemon/RimeDaemon.kt`、`RimeSession.kt`
- 输入栏：`J/ime/bar/InputBarDelegate.kt`、`J/ime/bar/ui/AlwaysUi.kt`
- Material 设置：`J/ui/common/MaterialDialogs.kt`、`MaterialSwitchPreference.kt`（新）、`J/ui/main/*`（MainActivity/MainFragment/各设置页）、`R/layout/preference_*`、`fragment_main.xml`、`item_settings_destination.xml`、`R/values*/themes.xml`、`R/values*/colors.xml`
- 其他：`J/data/prefs/AppPrefs.kt`、`PreferenceDelegate.kt`、`PreferenceDelegateUi.kt`、`J/data/SymbolHistory.kt`、`J/ime/keyboard/CommonKeyboardActionListener.kt`、`app/build.gradle.kts`、`gradle.properties`、`gradle/libs.versions.toml`、`settings.gradle.kts`、`build-logic/.../OpenCCDataPlugin.kt`、`app/src/main/jni/CMakeLists.txt`
- 测试：`KeyboardConfigResolverTest.kt`、`InputBarVisibilityTest.kt`、`InputViewLayerOrderTest.kt`、`SymbolHistoryTest.kt`（均新）
- 测试输入面板：`J/ui/main/TestInputPanel.kt`——清空按钮以 40dp ImageButton 叠在 EditText 右侧（`gravityEndCenter`），输入框右侧 padding 预留 48dp（按钮 40 + 边距 4 + 间隙 4），否则长文本末行压到按钮下；左侧字段图标走 compound drawable 不占布局，勿再改成负 margin 之类。

完整清单：`git show --name-status 34a005fe`。

### 10b. 候选窗设置（`8d140809`）

候选窗尺寸/位置设置项、`KeyPalette`（按键配色）、分页候选修整、批量删除作用域（后被 §10d 移除）。

- `J/ime/candidates/popup/PagedCandidatesUi.kt`、`PaginationUi.kt`、`LabeledCandidateItemUi.kt`
- `J/ime/composition/CandidatesView.kt`、`J/ime/keyboard/KeyPalette.kt`（新，保留至今）
- `J/ime/composition/CandidateSlots.kt`（新，后被 §12 删除）
- `J/data/db/BulkDeleteScope.kt`（新，后被 §10d 删除）
- `J/data/prefs/AppPrefs.kt`、`J/data/theme/ColorManager.kt`、`DynamicColorScheme.kt`、`J/ime/core/InputView.kt`、`TrimeInputMethodService.kt`、`KeyboardWindow.kt`、`SwitchOptionWindow.kt`、`J/util/Regex.kt`、`J/ime/clipboard/ClipboardWindow.kt`、`J/data/db/{ClipboardHelper,CollectionHelper}.kt`
- 测试（多数保留）：`CandidateItemBackColorTest`、`CandidateItemScaleTest`、`CandidateRowSpacingTest`、`CandidatesWindowPositionTest`、`ActionHandleAnchorTest`、`FloatingKeyboardWidthTest`、`KeyPaletteTest`、`CompileRegexSetTest`、`DynamicColorSchemeTest`；`CandidateSlotsTest`、`CandidateWindowTest` 后被删除

### 10c. 悬浮键盘不出屏（`9c61500b`）

- `J/ime/core/InputView.kt`、`app/src/test/.../FloatingKeyboardWidthTest.kt`

### 10d. 悬浮窗式重构 + 工具栏移除（`6909d5ed`）

悬浮键盘改卡片式窗口、移除旧工具栏、设置页单选列表、剪贴板/收藏 UI 数据修正。

- `J/ime/core/InputView.kt`、`J/ime/keyboard/KeyboardWindow.kt`、`Keyboard.kt`、`KeyboardPrefs.kt`
- `J/ime/bar/InputBarDelegate.kt`、`J/ime/bar/ui/ButtonsBarUi.kt`、`AlwaysUi.kt`
- `J/ime/clipboard/ClipboardWindow.kt`、`J/data/db/{ClipboardHelper,CollectionHelper}.kt`、`J/ui/main/ClipEditActivity.kt`
- `J/ui/common/RadioListAdapter.kt`（新）、`MaterialDialogs.kt`、`PaddingPreferenceFragment.kt`
- 删除：`J/data/db/BulkDeleteScope.kt`、`R/layout/activity_clip_edit.xml`
- `R/color*/preference_item_*.xml`（6 个）、`R/drawable/static_radio_{checked,unchecked}.xml`

完整清单：`git show --name-status 6909d5ed`。

## §11 动态配色与卡顿修复（`cc23dbbc`）

Android 12+ 动态取色（跟随系统深浅色）、IME overlay 弹出菜单抢焦点导致的高频闪烁修复、打字卡顿修复。

- `J/data/theme/DynamicColorScheme.kt`（新，核心）、`ColorManager.kt`（含 `candidate_window_background` / `candidate_panel_background` 回退词表）、`KeyActionManager.kt`
- `J/ime/core/InputView.kt`、`BaseInputView.kt`、`TouchEventReceiverWindow.kt`、`TrimeInputMethodService.kt`
- `J/util/ImePopupMenu.kt`（新）、`J/ime/bar/InputBarDelegate.kt`、`J/ime/clipboard/ClipboardAdapter.kt`、`J/ime/keyboard/CommonKeyboardActionListener.kt`
- `J/ime/switches/SwitchOptionEntry.kt`、`SwitchOptionWindow.kt`、`J/ui/main/settings/ColorPickerDialog.kt`
- 测试：`SwitchOptionEntryTest.kt`（新）

**要点**：动态方案以主题自身配色为 base（主题私有键不丢）；判定动态配色是否接线要对照本提交，配色表里有名字 ≠ 已接线。

## §12 整合快照（my-mod-tryToFix → `fd9d713e`）

这次合并的树是"全量落地"（对上一主干 `de895b0d` 差异约 150 文件），除 §13 性能补丁外，主要内容：

### 12a. 菜单键盘接入
`menu_keyboard` YAML → `SwitchOptionWindow` 的"开关项/工具页"Tabs。
- `J/data/theme/model/MenuKeyboard.kt`、`J/data/theme/Theme.kt`（`menu_keyboard` 解析）、`J/ime/switches/SwitchOptionWindow.kt`、`SwitchOptionEntry.kt`

### 12b. 预编辑与候选布局
预编辑可置顶/置底（`PreeditPosition`）；纵横倒序共用列表上下镜像；候选窗配色/间距迭代。
- `J/ime/composition/PreeditPosition.kt`（新）
- `J/ime/composition/CandidatesView.kt`；删除 `J/ime/composition/CandidateSlots.kt`
- `J/ime/candidates/popup/PagedCandidatesUi.kt`、`PaginationUi.kt`、`PopupCandidatesLayout.kt`
- `J/ime/candidates/unrolled/UnrolledCandidateLayout.kt`
- `J/ime/core/AutoScaleTextView.kt`、`J/ime/core/VisualCenterTextView.kt`（新）

### 12c. 主题完善
- `J/data/theme/ColorManager.kt`、`DynamicColorScheme.kt`、`FontManager.kt`、`Theme.kt`、`ThemeManager.kt`

### 12d. 引擎生命周期与部署
- `J/core/Rime.kt`、`RimeApi.kt`、`RimeLifecycle.kt`、`J/daemon/RimeDaemon.kt`、`RimeSession.kt`
- `J/ime/dependency/InputDependencyManager.kt`、`J/provider/RimeDataProvider.kt`、`J/worker/BackgroundSyncWork.kt`、`J/util/Intent.kt`

### 12e. 原生集成 / 构建
- `app/src/main/jni/CMakeLists.txt`、`cmake/Boost.cmake`、`librime_jni/rime_jni.cc`
- 子模块指针更新：`app/src/main/jni/{OpenCC,librime,librime-lua,librime-lua-deps,snappy}`
- `.gitmodules`、`Makefile`、`build-logic/.../{NativeCacheHashPlugin,OpenCCDataPlugin}.kt`、`doc/trime-schema.json`、`gradle/libs.versions.toml`、`settings.gradle.kts`

### 12f. 内置方案替换
内置数据由 `luna_pinyin` 系 + `stroke` 换成 `pinyin_simp`。
- 新增：`app/data/rime/pinyin-simp/`、`app/data/rime/pinyin_simp.custom.yaml`、`app/src/main/assets/shared/pinyin_simp.{dict,schema,custom}.yaml`
- 删除：`app/data/rime/{essay,luna-pinyin,stroke}`、`app/src/main/assets/shared/{luna_*.yaml,pinyin.yaml,stroke.*,essay.txt}`

### 12g. 其余 UI/资源迭代
- `J/ime/segments/{SegmentUi,SegmentsAdapter,SegmentsWindow}.kt`、`J/ime/switches/{SwitchOptionEntry,SwitchOptionEntryUi,SwitchOptionWindow}.kt`
- `J/ime/symbol/{LiquidAdapter,LiquidData,LiquidItemUi,LiquidTabsUi,LiquidWindow}.kt`、`J/ime/clipboard/{ClipboardBeanUi,ClipboardExtractor,ClipboardFabExtension,ClipboardTitleUi}.kt`
- `J/data/backup/*`、`J/data/db/ClipboardHelper.kt`、`J/data/prefs/{AppPrefs,PreferenceDelegateProvider}.kt`、`J/data/base/DataManager.kt`、`J/ui/main/settings/{DialogSeekBarPreference,ProfileSettingsFragment}.kt`
- `R/layout/ime_extract_result_item.xml`（新）、`R/values{,-zh-rCN,-zh-rTW}/strings.xml`、`app/src/main/assets/shared/{trime,tongwenfeng.trime}.yaml`
- 测试：新增 `FloatingContentScaleTest`、`RegexTest`；删除 `CandidateSlotsTest`、`CandidateWindowTest`；修改 `DynamicColorSchemeTest`、`SwitchOptionEntryTest`

## §13 性能修复（2026-12，上游移植，amend 折叠进 `fd9d713e`）

对应上游 commit：`945d6745`、`fe4a5664`、`bd246799`、`ebe76116`、`b1c2412e`。本分支无 SAF/ThemeScope 改造，均为手动适配。

| 内容 | 文件 |
|---|---|
| 键盘缓存有界（LRU≤3、淘汰排除当前、ASCII 状态跨淘汰保留）+ onTrimMemory 修剪 | `J/ime/keyboard/KeyboardWindow.kt`、`J/ime/core/InputView.kt`、`J/ime/core/TrimeInputMethodService.kt` |
| 按键绘制零分配（FontMetrics/颜色滤镜按需缓存、图标名原始比较、删每键日志） | `J/ime/keyboard/KeyView.kt` |
| 按键背景按本键尺寸解码 | `J/ime/keyboard/Key.kt`、`J/data/theme/ColorManager.kt` |
| 主题图按绘制尺寸采样（`.9.png` 豁免；缓存 /16 且下限 8MB；键盘背景按实际尺寸并在尺寸变化时重采样） | `J/data/theme/BitmapSampling.kt`（新）、`ColorManager.kt`、`J/ime/core/InputView.kt`、`app/src/test/.../BitmapSamplingTest.kt`（新） |
| segments 预览防抖（150ms、去重、detach 取消）+ 分词移出主线程 + `updateComposingText` 返回 Boolean | `J/ime/segments/SegmentsWindow.kt`、`SegmentsAdapter.kt`、`J/ime/core/TrimeInputMethodService.kt` |

**适配要点**：`refreshKeyboards` 已为无参（原 `isAll` 恒为 true）；淘汰/重建后 ASCII 状态由 `lastAsciiModes` 恢复；悬浮捏合期间尺寸走 `scaleX/scaleY` 变换，布局尺寸只在落档重烘焙后变化（背景不会逐帧重解码）。

## §14 测试现状（`app/src/test`）

17 个测试文件，与功能对应：
`data/SymbolHistoryTest`、`data/theme/{BitmapSamplingTest, DynamicColorSchemeTest, GeneralStyleTest}`、`ime/bar/InputBarVisibilityTest`、`ime/candidates/popup/{CandidateItemBackColorTest, CandidateItemScaleTest}`、`ime/composition/CandidatesWindowPositionTest`、`ime/core/{ActionHandleAnchorTest, FloatingKeyboardWidthTest, InputViewLayerOrderTest}`、`ime/keyboard/{FloatingContentScaleTest, KeyPaletteTest, KeyboardConfigResolverTest}`、`ime/switches/SwitchOptionEntryTest`、`util/{RegexTest, WeakHashSetTest}`

## §15 CI 工作流现状（2026-12 调整）

| 工作流 | 触发 | 构建平台 | 说明 |
|---|---|---|---|
| `release-ci.yml` | tag `v*` / 手动 | ubuntu-24.04 | 仅 arm64-v8a；CHANGELOG 取版本，见 §9 |
| `commit-ci.yml` | push | ubuntu-24.04 + windows-2025 | macOS 两项已注释 |
| `pull-request-ci.yml` | PR | ubuntu-24.04 + windows-2025 | 与 commit-ci 同步调整 |
| `nightly-ci.yml` | 仅手动（`schedule` 已注释） | ubuntu-24.04 | 定时触发已禁止 |

- **Nightly 此前每天失败的原因**：上游守卫 `if: github.repository == 'osfans/trime' && github.ref == 'refs/heads/develop'` 在本 fork 永远为假，定时触发只会产生一条 skipped 记录。已移除该守卫并注释掉 `schedule`，需要时在 Actions 页手动 Run workflow。
- **macOS 去掉的原因**：托管 runner 排队久、按 10 倍计费，本 fork 只需 Linux + Windows 验证。恢复时取消矩阵里的两行注释即可。
- 注意：历史 Actions 记录不会自动消失，只能逐条手动删除；定时任务只认默认分支上的工作流配置。

## §16 稳定性与热路径微修复（2026-12）

| 内容 | 文件 |
|---|---|
| 消息处理器列表改 `CopyOnWriteArrayList`；每键 "Handling" 日志仅 debug | `J/core/Rime.kt` |
| dispatcher 停止哨兵现建，修正静态单例沿用类加载时刻造成的虚假等待告警 | `J/core/RimeDispatcher.kt` |
| 配色解析日志仅 debug | `J/data/theme/ColorManager.kt` |
| JNI 通知回调补 `ExceptionCheck/Describe/Clear`，Java 异常不再残留毒化已 attach 的通知线程 | `app/src/main/jni/librime_jni/rime_jni.cc` |
| 空预编辑快速返回，省去 begin/endBatchEdit 两次 InputConnection 往返 | `J/ime/core/TrimeInputMethodService.kt`（`updateComposingText`） |
| 修复多修饰键清除短路：先执行 `setModifier` 再合并结果，shift/alt/ctrl 组合按下字母后不再残留高亮 | `J/ime/keyboard/Keyboard.kt`（`refreshModifier`） |

**要点**：`refreshModifier` 的旧写法让第一个修饰键清掉后短路跳过其余修饰键，现象是组合键打字后某个修饰键仍高亮、要到下一次按键才释放；触摸高亮状态来自 `Keyboard.modifier` 位，与目标应用是否接受该组合键无关。

## §17 OpenCC 依赖迁移（2026-12）

OpenCC 不再作为顶层子模块，改用 librime 自带的 `app/src/main/jni/librime/deps/opencc`（ver.1.4.2），词典改由**宿主机 CMake 构建**生成后再进 assets。

- 删除：`app/src/main/jni/OpenCC` 子模块与 `.gitmodules` 条目
- `app/src/main/jni/CMakeLists.txt`：`add_subdirectory(librime/deps/opencc)`，并把 `data`、`src/tools` 目录设为 `EXCLUDE_FROM_ALL`（Android 交叉编译不能跑 `opencc_dict`/`opencc`）
- `app/src/main/jni/cmake/OpenccWorkarounds.cmake`：头文件源路径改为 `librime/deps/opencc/src/*.hpp`
- `build-logic/convention/src/main/kotlin/OpenCCDataPlugin.kt`：重写为 host 构建（configure → `opencc_dict`/`Dictionaries` → `data/cmake_install.cmake` 安装到私有前缀 → Sync 进 `assets/shared/opencc`），并校验 config 引用的词典齐全；扩展 `openccData`（`HOST_CMAKE`/`HOST_NINJA`/`HOST_PYTHON`/`OPENCC_DICT_FORMAT`）
- `ProjectExtensions.kt`：新增 `androidSdkDirectory`，`runCmd` 忽略非零退出码
- `NativeAppConventionPlugin.kt`：`OPENCC_VERSION` 取自 `librime/deps/opencc`
- `NativeCacheHashPlugin.kt`：保留 `patches/` 哈希（未照搬 develop 的删除），并把嵌套的 `librime/deps/opencc` 指针计入原生缓存键
- `J/data/opencc/OpenCCDictManager.kt`：`buildOpenCCDict` 仅在目标 `.ocd2` 缺失或比 `.txt` 旧时转换，避免旧版残留 `.txt` 覆盖新部署
- JNI 修复：`jni-utils.h` 的 `JEnv` 记录 attach 所有权并在析构时 detach；`objconv.h` 用 `JRef<jstring>` 释放 `GetObjectArrayElement` 局部引用

**要点**：`deps/opencc` 是 librime 的嵌套子模块，clone 后需 `git submodule update --init --recursive`；host 构建需要 cmake（SDK 自带的亦可）、ninja、python3，CI 四个工作流均满足。

## 设计约束速记（改之前先看）

- **键盘记忆**：方案不变不重建键盘；部署结束不触发 `.default` 匹配/重 attach；只有主题/方案真变才匹配。
- **ASCII 状态**：option 通知是唯一重绘/同步源，禁止省写；冷启动 `schemaId` 为空时禁判等；缓存键盘被淘汰后靠 `lastAsciiModes` 恢复。
- **候选窗**：纵横倒序共用列表上下镜像（`scaleY -1`；`WRAP_REVERSE` 会崩）；翻页控件只在预编辑行；`candidate_window_background` / `candidate_panel_background` 是表面背景键（见 `ColorManager.kt` 回退表）。
- **液态键盘**：L0=VAR_LENGTH 自动落第一个分类；`SINGLE↔VAR_LENGTH` 换 LayoutManager。
- **悬浮键盘**：无拖拽条；双指拖拽 + 捏合；工具栏随档位缩放；pan 用屏幕坐标。
- **主题键语义**：list 型字段（字体、图标）只接受列表；颜色成对使用；`commit: "\n"` 在单行编辑器会坏，真 Enter 用 `send: Return` 且需显式 label。
- **剪贴板提取**：逐行并集；Tab 模板 `$n`。
- **原生补丁**：必须在 `NativeCacheHashPlugin` 哈希内，否则 CI 缓存跳过。
- **部署触发**：librime `detect_modifications` 判定；目录 mtime 检查已移除（rename/delete 盲区未闭合）。
- **修饰键清除**：`refreshModifier` 必须先执行 `setModifier` 再合并结果，禁止写回短路形式；高亮源自 `Keyboard.modifier` 位，不依赖目标应用。
- **restartRime 阻塞**：主线程 `runBlocking` 到 READY 是刻意设计，改异步/IO 会在重建窗口内崩溃；末尾 1s `delay` 只为通知可见，不是功能需要，勿"优化"掉。

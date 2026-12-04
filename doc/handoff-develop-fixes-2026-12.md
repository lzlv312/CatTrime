# develop 修复移植交接（2026-12）

> 状态：分析完成，本文所列修复**尚未开始代码移植**（工作区里只有上一轮已完成的
> OpenCC host build / JNI / 液态键盘滑动 / `ic@` 图标改动，见 §0.4）。
> 用途：换工具、换会话后照单执行，不必重新分析 develop。

## 0. 事实基线

### 0.1 分析对象

| 项 | 值 |
|---|---|
| 本仓库分支 | `build_temp_new`，HEAD `4a20f0b8`（2026-10-23 整合树） |
| 本仓库分水岭 | `a5f6f74e`（2026-08-31 快照） |
| 上游参照 | 本地 `develop` ref，HEAD `09c21617`（2026-12-03，"build: prevent build hang on with stalled connection"） |
| 审查范围 | `git log --since=2026-08-31 develop` 共 176 个提交，其中 `fix`/`perf` 62 个；逐个 `git show` 并对照本仓库代码 |

**历史改写提醒**：上游在 2026-08-31 之后改写过 develop 历史，同一内容提交在本仓库是
`a5f6f74e`，在 develop 里是 `4ca20217`（`fix(key): unify per-key color fallback for
functional keys`）。所以 `git merge-base HEAD develop` 停在 `f144408a`（08-24）是正常的，
不要用 SHA 直接对应两边；按提交标题和 diff 内容比对。

### 0.2 版本事实（更正上一轮的错误说法）

- **develop 实际 pin**：`app/src/main/jni/librime` gitlink = `1c0a468e`，即 **librime 1.18.0**
  （develop 提交 `baa15cc4 chore: upgrade librime to 1.18.0`）；嵌套子模块
  `librime/deps/opencc` = **ver.1.4.2**。
- develop 的 `app/licenses/libraries/librime.json` 仍写 `1.17.0`，这是**上游自己漏更**，
  不是实际版本；`opencc.json` 写 `1.4.2`。
- 本仓库 librime 子模块同样是 `1c0a468e`（1.18.0），嵌套 OpenCC `ver.1.4.2`；
  但 `app/licenses/libraries/` 里仍是旧的 `1.16.1` / `1.2.0`（见 §3.5）。
- 结论：如果要移植许可元数据修复，应写 **1.18.0 / 1.4.2**，不要照抄 develop 的
  `7609c8ba` diff（它的 1.17.0 已经过期）。

### 0.3 "只基于 develop 说的吗？"

是。全部条目来自本地 `develop` ref 的上述提交，且每条都用本仓库当前代码复核过。
本文引用的是 **当前工作区** 的 `file:line`，不是上游行号。

### 0.4 工作区已有的未提交改动（不要重复做）

```
.gitmodules
AGENTS.md
app/src/main/java/com/osfans/trime/data/opencc/OpenCCDictManager.kt
app/src/main/java/com/osfans/trime/ime/symbol/LiquidItemUi.kt
app/src/main/java/com/osfans/trime/ime/symbol/LiquidLayout.kt
app/src/main/java/com/osfans/trime/ime/symbol/LiquidWindow.kt
app/src/main/jni/CMakeLists.txt
app/src/main/jni/OpenCC（删除）
app/src/main/jni/cmake/OpenccWorkarounds.cmake
app/src/main/jni/librime_jni/jni-utils.h
app/src/main/jni/librime_jni/objconv.h
build-logic/convention/src/main/kotlin/NativeAppConventionPlugin.kt
build-logic/convention/src/main/kotlin/NativeCacheHashPlugin.kt
build-logic/convention/src/main/kotlin/OpenCCDataPlugin.kt
build-logic/convention/src/main/kotlin/ProjectExtensions.kt
```

对应 AGENTS.md §17（OpenCC 依赖迁移）与液态键盘/`ic@` 改动。先 `git status` 确认，
不要把这些再"移植"一遍。

## 1. 移植原则

1. **本机不跑 Gradle/Android 编译**。验证走 CI（`.github/workflows/*`）+ 实机。
2. 每个批次单独提交，便于回滚；不要和上一轮未提交的 OpenCC/JNI 改动混在一起。
3. 不改主题 YAML 语义、不改 Rime API、不引入新的引擎标志。
4. 原生补丁必须计入 `NativeCacheHashPlugin` 的哈希；本轮条目不涉及原生补丁。
5. 不照搬上游的新主题管线 / SAF / 直接启动 / 浮动键盘实现（见 §5、§6）。
6. 完成后按 AGENTS.md 维护约定同步对应功能域的文件清单。
7. 标注含义：
   - `[推荐]`：本仓库确实存在该缺陷，按单执行。
   - `[可选]`：无功能冲突，但有成本/收益权衡，或需要实机确认。
   - `[询问]`：会改变现有行为或布局，需要用户先确认。
   - `[N/A]`：本仓库架构不同或已覆盖，不要移植。

### 总表

| # | 上游提交 | 内容 | 结论 |
|---|---|---|---|
| A1 | `210275a1` | 无效颜色值回退 | `[推荐]` |
| A2 | `03009e71` | 拒绝无配色方案的主题 | `[推荐]` |
| B1 | `ae919e32` | 键宽回退到主题 `key_width` | `[推荐]` |
| B2 | `57feda70` | 弹出键盘完整网格槽位 | `[推荐]` |
| B3 | `c7abdfa9` | 弹出键盘完整动作标签 | `[推荐]` |
| C1 | `a45f6d65` | Return 标签与派发统一 | `[推荐]` |
| C2 | `ad5a14be` | 带修饰键的 Return 作为组合键转发 | `[推荐]` |
| D1 | `7c2a9c35` | `ascii_punct` 拼写 | `[推荐]` |
| D2 | `a047f747` | 同文风符号键不再附带 Return | `[推荐]` |
| E1 | `7fedca06`（+`b60c3299` 的 manifest 部分） | 包可见性声明 | `[推荐]` |
| F1 | `e1e0ece9` | 候选出现后忽略工具栏旧触摸 | `[推荐]` |
| G1 | `f0f4140d` | Setup 页避开底部按钮 | `[推荐]` |
| H1 | `4be287d3` | 分词失败不杀 IME / attach 失败回退 | `[推荐]` |
| I1 | `bddfa480` | KeyView 多余安全调用 | `[可选]`（零行为变化） |
| I2 | `9cc6c77f` | `FileUtils.delete` 显式返回类型 | `[可选]`（零行为变化） |
| I3 | `a75f69b9` | `SHOW_IMPLICIT` 弃用 | `[可选]`（零行为变化） |
| I4 | `49667058` | 无法解析的 `send` 打日志 | `[可选]`（诊断用） |
| J1 | `7609c8ba` | 许可元数据版本 | `[可选]`（写 1.18.0/1.4.2） |
| J2 | `09c21617` | Gradle 网络超时 | `[可选]`（防挂起） |
| J3 | `8cb8f5a0` | Windows CI 停 Gradle daemon | `[可选]`（缓存保存） |
| J4 | `6ec37139` | setup-android `platform-tools` | `[可选]`（workaround） |
| J5 | `b488c599` | lint 任务改 `mustRunAfter` | `[可选]`（仅 lint 时相关） |
| J6 | `102b9cd2` | Commit CI 不在 tag 上触发 | `[可选]`（CI 卫生） |
| K1 | `57edd25e` | AutoScaleTextView 与框架文本同步 | `[询问]`（视觉回归风险） |
| K2 | `b60c3299` | 输入反馈资源按需初始化 | `[询问]`（大改动） |
| K3 | `87447bd7` | Setup 页 ScrollView | `[询问]`（本仓库布局不同） |
| K4 | `af23c4a6` | 切回中文时释放 Shift | `[询问]`（行为变化） |
| K5 | `13e7ebc1` 等 | OpenCC/CMake 构建硬化 | `[可选]`（现有 host build 出问题时） |

---

## 2. P1：推荐移植（按批次提交）

### A. 主题/配色健壮性

#### A1. 无效颜色值不再变成透明画刷

- 上游：`210275a1 fix(theme): fall back from unresolved key backgrounds`
- 本仓库：`app/src/main/java/com/osfans/trime/data/theme/ColorManager.kt:359-367`

当前代码在颜色解析失败时返回 `Color.TRANSPARENT`：

```kotlin
} else {
    val color =
        try {
            ColorUtils.parseColor(value)
        } catch (_: Exception) {
            Color.TRANSPARENT
        }
    return GradientDrawable().apply { setColor(color) }
}
```

改为返回 `null`，让调用方的回退链生效：

```kotlin
} else {
    val color =
        try {
            ColorUtils.parseColor(value)
        } catch (_: Exception) {
            return null
        }
    return GradientDrawable().apply { setColor(color) }
}
```

同时删除 `import android.graphics.Color`（当前文件只有这一处用到 `Color.`）。
`ColorManager.getDrawable` / `Key.getDrawable` 的 `?: fallback` 链（`Key.kt:119-134`）
以及 `ToolButton.kt:192`、`InputView.kt:920`、`InputView.kt:969`、`getDecorDrawable`
都已按可空处理。修复前，一个写错颜色的主题键会得到透明画刷，回退键永远不会被尝试。

验证：在用户目录主题里把某个键背景写成非法颜色（如 `foo`），键背景应回退到
`key_back_color`，而不是变透明。

#### A2. 拒绝没有配色方案的主题

- 上游：`03009e71 fix(theme): refuse a theme that defines no color scheme`
- 本仓库：`app/src/main/java/com/osfans/trime/data/theme/ThemeManager.kt:70-92`

`Theme.decode(mapping)` 成功后加检查（当前只有这一处 `Theme.decode` 调用，已确认）：

```kotlin
return try {
    val node = Yaml.parseToYamlNode(file.readText())
    val mapping = node.mapping
    if (mapping == null) {
        Timber.w("Failed to load theme '$id': YAML root is not a mapping")
        null
    } else {
        Theme.decode(mapping).takeIf { theme ->
            theme.colorSchemes.isNotEmpty()
        } ?: run {
            Timber.w("Theme '$id' defines no color scheme")
            null
        }
    }
} catch (e: Exception) {
    Timber.w(e, "Failed to load theme '$id'")
    null
}
```

原因：`ColorManager.kt:195`、`:258`、`:265` 都会在找不到 `default` 配色时执行
`theme.colorSchemes.first()`；一个只写 `style:` 的主题会通过 decode，然后在渲染时
抛 `NoSuchElementException: List is empty`。拒绝后走 `getThemeById` 现有的回退链
（`trime` → 其他可用主题），不崩。

验证：在用户目录放一个只含 `style:` 的主题并在设置里选中，应回退到 `trime`，
不崩溃；设置页的选择项表现与其它不可用主题一致。

### B. 键盘尺寸与弹出键盘

#### B1. 键宽回退到主题 `key_width`

- 上游：`ae919e32 fix(keyboard): inherit default key width from theme style`
- 本仓库：`app/src/main/java/com/osfans/trime/ime/keyboard/Keyboard.kt:202`

```diff
-            val keyboardKeyWidth = selfConfig.width
+            val keyboardKeyWidth = selfConfig.width.takeIf { it > 0f } ?: theme.generalStyle.keyWidth
```

说明：本仓库字段名是 `theme.generalStyle.keyWidth`（`GeneralStyle.kt:150`，默认 `0f`），
不是上游的 `theme.style.keyWidth`。内置主题 `trime.yaml:38` 与
`tongwenfeng.trime.yaml:48` 都设置了 `style.key_width: 10.0`，所以内置主题无可见变化；
修复的是"键盘自身 `width: 0`、键也未写宽度"的自定义键盘——旧代码会让这些键宽度为 0。

#### B2. 弹出键盘保留完整网格槽位

- 上游：`57feda70 fix(keyboard): preserve popup keyboard grid slots`
- 本仓库：`app/src/main/java/com/osfans/trime/ime/popup/PopupKeyboardUi.kt:134`、`:224-233`

```diff
-        columnCount = (keyCount / rowCount).roundToInt()
+        columnCount = ceil(keyCount / rowCount).toInt()
```

```diff
-                        val keyUi = keyUis.getOrNull(order[j])
-                        if (keyUi == null) {
-                            // align columns to right (end) when first column is empty, eg.
-                            // |   | 6 | 5 | 4 |(no free space)
-                            // | 3 | 2 | 1 | 0 |(no free space)
-                            gravity = if (j == 0) gravityEnd else gravityStart
-                        } else {
-                            add(keyUi.root, lParams(keyWidth, keyHeight))
-                        }
+                        val keyUi = keyUis.getOrNull(order[j])
+                        add(keyUi?.root ?: Space(ctx), lParams(keyWidth, keyHeight))
```

导入 `android.widget.Space`；删除只在这里用到的 `gravityEnd`、`gravityStart` 导入
（`gravityCenter` 仍在 `PopupKeyUi` 里使用，保留）。`roundToInt` 仍被 `:260` 使用，保留。

原因：例如 13 个动作时旧代码算出 4 列 × 3 行 = 12 槽，最后一个动作没有槽位；
旧写法把 `gravity` 设在行容器上，也解决不了空槽对齐。修复后每行都有与列数相同的
固定尺寸槽位，显示与横向焦点选择一致。

#### B3. 弹出键盘显示完整动作标签

- 上游：`c7abdfa9 fix(popup): preserve complete action labels`
- 本仓库：`app/src/main/java/com/osfans/trime/ime/popup/PopupKeyboardUi.kt:193-205`

```diff
         val displayLabel =
             if (label.length == 1 && label[0].code < 128) {
                 label
             } else {
-                KeyActionManager.getAction(label).getLabel(KeyboardSwitcher.currentKeyboard).let {
-                    when {
-                        it.isIconFont -> it
-                        it.isNotEmpty() -> String(Character.toChars(it.codePointAt(0)))
-                        else -> ""
-                    }
-                }
+                KeyActionManager.getAction(label).getLabel(KeyboardSwitcher.currentKeyboard)
             }
```

注意本仓库用的是 `KeyActionManager.getAction`（不是上游的 `theme.resolveAction`），
不要照抄上游文件。`PopupKeyUi`（同文件 `:70`，`:97`）已能识别 `isIconFont`，所以
去掉 `isIconFont` 分支不会把图标名当文本显示；`AutoScaleTextView` 会缩放长标签。

原因：旧代码把非 ASCII 标签截成第一个 code point，`BackSpace` 之类动作只显示
`B`，`Search` 只显示 `S`。

### C. Return 标签与派发

这一组是两个提交，必须一起做：

- `a45f6d65 fix: keep Return labels consistent with editor actions`
- `ad5a14be fix(ime): forward modified Return as a key chord`

#### C1. 新增 `EditorEnterAction`

新建 `app/src/main/java/com/osfans/trime/ime/core/EditorEnterAction.kt`：

```kotlin
/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.ime.core

import android.text.InputType
import android.view.inputmethod.EditorInfo

/** The action shown on Return and the action sent to the editor share this decision. */
internal object EditorEnterAction {
    /** Null means a key event, including a multiline editor's NO_ENTER_ACTION request. */
    fun resolve(inputType: Int, imeOptions: Int, actionId: Int, actionLabel: CharSequence?): Int? {
        if (inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL ||
            imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        ) {
            return null
        }
        if (!actionLabel.isNullOrEmpty() && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) return actionId
        return (imeOptions and EditorInfo.IME_MASK_ACTION).takeUnless {
            it == EditorInfo.IME_ACTION_NONE || it == EditorInfo.IME_ACTION_UNSPECIFIED
        }
    }

    /** [mode] retains the theme's enter_label_mode values 0 through 3. */
    fun label(
        actionId: Int?,
        actionLabel: CharSequence?,
        mode: Int,
        defaultLabel: String,
        standardLabel: (Int) -> String?,
    ): String {
        if (actionId == null) return defaultLabel
        val appLabel = actionLabel?.toString()?.takeIf { it.isNotEmpty() }
        return when (mode) {
            // Only app labels: a missing label must not be rendered as the literal "null".
            1 -> appLabel ?: defaultLabel

            // App first, then the theme's label for the action that will actually be sent.
            2 -> appLabel ?: standardLabel(actionId) ?: defaultLabel

            // Theme first, with an app label for actions outside the standard action set.
            3 -> standardLabel(actionId) ?: appLabel ?: defaultLabel

            // Never use app labels, including an invalid theme mode's existing fallback.
            else -> standardLabel(actionId) ?: defaultLabel
        }
    }
}
```

#### C2. 改写 `EnterKeyDisplayDelegate`

本仓库的 delegate 没有 DI 构造参数（用 `InputDependencyManager` 单例），主题字段是
`theme.generalStyle.enterLabel`（不是上游的 `theme.style.enterLabels`），不要直接复制
上游文件。整文件替换为：

```kotlin
/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.broadcast

import android.view.inputmethod.EditorInfo
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.EditorEnterAction
import com.osfans.trime.ime.dependency.InputDependencyManager
import org.kodein.di.instance

class EnterKeyDisplayDelegate {
    private val broadcaster: InputBroadcaster by InputDependencyManager.getInstance().di.instance()
    private val theme: Theme by InputDependencyManager.getInstance().di.instance()

    companion object {
        const val DEFAULT_LABEL = "Enter"
    }

    enum class Mode {
        ACTION_LABEL_NEVER,
        ACTION_LABEL_ONLY,
        ACTION_LABEL_PREFERRED,
        CUSTOM_PREFERRED,
    }

    val mode: Mode = runCatching { Mode.entries[theme.generalStyle.enterLabelMode] }.getOrDefault(Mode.ACTION_LABEL_NEVER)

    var keyLabel: String = DEFAULT_LABEL
        private set

    fun updateLabelOnEditorInfo(info: EditorInfo) {
        updateLabel(info.inputType, info.imeOptions, info.actionId, info.actionLabel)
    }

    internal fun updateLabel(inputType: Int, imeOptions: Int, actionId: Int, actionLabel: CharSequence?) {
        val action = EditorEnterAction.resolve(inputType, imeOptions, actionId, actionLabel)
        val label = EditorEnterAction.label(action, actionLabel, mode.ordinal, theme.generalStyle.enterLabel.default) { themeAction ->
            with(theme.generalStyle.enterLabel) {
                when (themeAction) {
                    EditorInfo.IME_ACTION_DONE -> done
                    EditorInfo.IME_ACTION_GO -> go
                    EditorInfo.IME_ACTION_NEXT -> next
                    EditorInfo.IME_ACTION_PREVIOUS -> pre
                    EditorInfo.IME_ACTION_SEARCH -> search
                    EditorInfo.IME_ACTION_SEND -> send
                    else -> null
                }
            }
        }
        if (keyLabel == label) return
        keyLabel = label
        broadcaster.onEnterKeyLabelUpdate(keyLabel)
    }
}
```

删除原文件的 `private var actionLabel`、`labelFromEditorInfo` 和
`import splitties.bitflags.hasFlag`。

行为变化（有意为之）：

- `ACTION_LABEL_ONLY` 且应用没提供 `actionLabel` 时，旧代码显示字符串 `"null"`，
  现在显示主题默认标签。
- 有 `actionLabel` 但 `actionId == IME_ACTION_UNSPECIFIED` 时，不再优先使用自定义
  actionId（没有可派发的动作）。
- `NO_ENTER_ACTION` / `TYPE_NULL` 时标签回到主题默认，而不是应用标签。

#### C3. 改 `handleReturnKey` 与虚拟 Return 派发

本仓库：`app/src/main/java/com/osfans/trime/ime/core/TrimeInputMethodService.kt:479`

```diff
     private fun handleReturnKey() {
-        currentInputEditorInfo.run {
-            if (inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL ||
-                imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_ENTER_ACTION)
-            ) {
-                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
-                return
-            }
-            if (!actionLabel.isNullOrEmpty() && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
-                currentInputConnection.performEditorAction(actionId)
-                return
-            }
-            when (val action = imeOptions and EditorInfo.IME_MASK_ACTION) {
-                EditorInfo.IME_ACTION_UNSPECIFIED,
-                EditorInfo.IME_ACTION_NONE,
-                -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
-
-                else -> currentInputConnection.performEditorAction(action)
-            }
+        val info = currentInputEditorInfo
+        val action = EditorEnterAction.resolve(info.inputType, info.imeOptions, info.actionId, info.actionLabel)
+        if (action == null) {
+            sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
+        } else {
+            currentInputConnection.performEditorAction(action)
         }
     }
```

删除只在这里使用的 `import splitties.bitflags.hasFlag`（本文件仅 `:482` 用它）。

虚拟 Return 派发（`:312-314`）：

```diff
-                            RimeKeyMapping.RimeKey_Return -> handleReturnKey()
+                            RimeKeyMapping.RimeKey_Return ->
+                                if (it.modifiers.isReturnChord()) {
+                                    sendDownUpKeyEvent(
+                                        it.value.keyCode,
+                                        it.modifiers.metaState or meta(
+                                            alt = it.modifiers.alt,
+                                            shift = it.modifiers.shift,
+                                            ctrl = it.modifiers.ctrl,
+                                            meta = it.modifiers.meta,
+                                        ),
+                                    )
+                                } else {
+                                    handleReturnKey()
+                                }
```

文件末尾（类外）加：

```kotlin
/**
 * A virtual Return carrying shift, control, alt, or meta is a key chord and is
 * forwarded with the modifier keys. Caps Lock or Num Lock alone is not.
 */
internal fun KeyModifiers.isReturnChord(): Boolean = shift || ctrl || alt || meta
```

`KeyModifiers` 已在 `:39` 导入；`metaState` 与 `meta(...)` 都在本文件可用
（`KeyModifier.kt` 与 `TrimeInputMethodService.kt:832`）。

原因：修复前 Shift/Ctrl/Alt/Meta+Return 一律走 `performEditorAction` 或纯 Enter，
目标应用收不到修饰键；同时编辑器 action 与 Enter 键标签使用同一套判定，不再出现
"标签显示 Search、实际却发 Enter"之类的错位。

#### C4. 刷新所有缓存键盘的 Return 标签

本仓库：`app/src/main/java/com/osfans/trime/ime/keyboard/KeyboardWindow.kt:133`

`KeyboardWindow` 已实现 `InputBroadcastReceiver`（`:50-53`），补：

```kotlin
override fun onEnterKeyLabelUpdate(label: String) {
    cachedKeyboards.values.forEach { (_, view) -> view.invalidateAllKeys() }
}
```

原因：键盘缓存最多 3 个，只刷新当前视图时，切回旧键盘会显示过期的 Return 标签。

#### C 组验证

- 带 `IME_ACTION_SEARCH/GO/SEND/DONE/NEXT` 的应用：Enter 键标签与实际动作一致。
- 多行编辑器（`NO_ENTER_ACTION`）：Enter 换行。
- 应用提供 `actionLabel` + 自定义 `actionId`：标签与派发都用该 action。
- 聊天应用 Shift+Enter：发送 Shift+Enter 键事件，而不是普通换行/发送。
- 切换键盘后 Return 标签仍然正确（缓存刷新）。

### D. 选项名与内置主题符号键

#### D1. `ascii_punch` → `ascii_punct`

- 上游：`7c2a9c35 fix(symbol): correct ascii_punct option name`
- 本仓库：`app/src/main/java/com/osfans/trime/core/Rime.kt:321`、`:333`、`:339`、
  `:366`、`:371`、`:377`

6 处全部由 `"ascii_punch"` 改为 `"ascii_punct"`。Rime 的选项名是 `ascii_punct`，
旧拼写永远读不到/写不到该选项，导致 `peekCandidatesBySequence` 与
`insertSymbolSequence` 无法按预期临时关闭标点转换。

#### D2. 同文风符号键只发符号

- 上游：`a047f747 fix(theme): send only the symbol for tongwenfeng symbol keys`
- 本仓库：`app/src/main/assets/shared/tongwenfeng.trime.yaml:3546-3548`

```diff
-    - {click: '@{Return}'}
-    - {click: '*{Return}'}
-    - {click: '&{Return}'}
+    - {click: '@'}
+    - {click: '*'}
+    - {click: '&'}
```

原因：这 3 个键会先输入符号再附加 Return，用户无法只输入 `@`/`*`/`&`。

### E. 包可见性（语音输入 / TTS）

- 上游：`7fedca06 fix(ime): declare package visibility for voice input methods`，
  以及 `b60c3299` 的 manifest 部分（TTS）
- 本仓库：`app/src/main/AndroidManifest.xml:16`（权限之后、`<application>` 之前）

```xml
<queries>
    <intent>
        <action android:name="android.intent.action.TTS_SERVICE" />
    </intent>
    <intent>
        <action android:name="android.view.InputMethod" />
    </intent>
</queries>
```

原因（Android 11+ 包可见性）：

- `InputMethodUtils.voiceInputMethods()` 用 `enabledInputMethodList` 找带 voice
  subtype 的输入法；没有 `android.view.InputMethod` 查询时列表会被过滤，语音输入
  入口可能为空。
- `InputFeedbackManager` 用 `TextToSpeech` 连接引擎；没有 `TTS_SERVICE` 查询时
  引擎发现可能失败。

验证：语音输入列表里能看到带语音模式的输入法；开启"朗读提交文本"后 TTS 可用。

### F. 工具栏触摸竞态

- 上游：`e1e0ece9 fix(ime): ignore toolbar actions after candidates replace it`
- 本仓库：`app/src/main/java/com/osfans/trime/ime/bar/InputBarDelegate.kt:143-149`

```diff
     private val alwaysUi: AlwaysUi by lazy {
         AlwaysUi(context, theme) { action ->
+            // A touch that started on the toolbar can finish after candidates replace it.
+            // ViewAnimator keeps that touch target even when its child becomes GONE.
+            if (barStateMachine.currentState != QuickBarStateMachine.State.Always) return@AlwaysUi
             if (action.isNotEmpty()) {
                 commonKeyboardActionListener.listener.onAction(KeyActionManager.getAction(action))
             } else {
                 windowManager.attachWindow(SwitchOptionWindow())
             }
         }
```

`barStateMachine` 在 `:203`，`currentState` 已在 `:277` 使用，类型匹配。原因：候选栏
替换工具栏后 `ViewAnimator` 仍保留旧的触摸目标，手指抬起会误触工具栏按钮。

验证：候选出现瞬间点在工具栏位置，不应触发工具栏动作。

### G. Setup 页避开底部按钮

- 上游：`f0f4140d fix: keep setup pages above visible navigation buttons`
- 本仓库：`app/src/main/res/layout/activity_setup.xml:15-23`

```diff
     <androidx.viewpager2.widget.ViewPager2
         android:id="@+id/viewpager"
         android:layout_width="match_parent"
-        android:layout_height="match_parent"
-        app:layout_constraintBottom_toBottomOf="parent"
+        android:layout_height="0dp"
+        app:layout_constraintBottom_toTopOf="@id/navigation_top_barrier"
         app:layout_constraintEnd_toEndOf="parent"
         app:layout_constraintStart_toStartOf="parent"
         app:layout_constraintTop_toTopOf="parent"
         android:orientation="horizontal" />
 
+    <androidx.constraintlayout.widget.Barrier
+        android:id="@+id/navigation_top_barrier"
+        android:layout_width="wrap_content"
+        android:layout_height="wrap_content"
+        app:barrierDirection="top"
+        app:barrierAllowsGoneWidgets="false"
+        app:constraint_referenced_ids="next_button,prev_button,skip_button" />
```

本仓库按钮 ID 就是 `next_button`、`prev_button`、`skip_button`（`:26`、`:34`、`:42`），
可直接用。验证：小屏/横屏向导页，内容不被 Next/Prev/Skip 遮住；按钮隐藏时
（`barrierAllowsGoneWidgets=false`）底边正确跟随可见按钮。

### H. 分词失败与窗口 attach 失败的兜底

- 上游：`4be287d3 fix(segments): keep the keyboard alive when word segmentation fails`
- 本仓库：`app/src/main/java/com/osfans/trime/util/NativeTokenizer.kt`、
  `app/src/main/java/com/osfans/trime/ime/window/BoardWindowManager.kt`

这是本轮**唯一涉及窗口切换路径**的改动，单独提交、实机回归。原因：分段窗口在
`SegmentsWindow.onAttached` 的协程里直接调用 `NativeTokenizer.tokenize`，没有捕获；
部分厂商 ICU 在特定文本上抛异常（甚至是 `Error`），协程异常会终止 IME 进程，且
Android 不会自动重启输入法。`BoardWindowManager.attachWindow` 也没有捕获
`onCreateView` / `onAttached` 的异常，失败后会留下空白 IME。

#### H1. `NativeTokenizer`（保留本仓库 API 21 分支）

```kotlin
object NativeTokenizer {
    fun tokenize(text: String, filterBlank: Boolean = true): List<String> {
        if (text.isEmpty()) return emptyList()
        return try {
            tokenizeWithIcu(text, filterBlank)
        } catch (e: Throwable) {
            if (e is VirtualMachineError) throw e
            Timber.e(e, "Failed to tokenize ${text.length} characters, splitting on whitespace")
            splitOnWhitespace(text, filterBlank)
        }
    }

    private fun tokenizeWithIcu(text: String, filterBlank: Boolean): List<String> {
        val words = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            val iterator = android.icu.text.BreakIterator.getWordInstance().apply { setText(text) }
            var start = iterator.first()
            var end = iterator.next()
            while (end != android.icu.text.BreakIterator.DONE) {
                // A boundary outside the text throws in substring, one that does not advance spins forever.
                if (end <= start || end > text.length) {
                    error("Invalid word boundary $start..$end for ${text.length} characters")
                }
                val word = text.substring(start, end)
                if (!filterBlank || word.isNotBlank()) words.add(word)
                start = end
                end = iterator.next()
            }
        } else {
            val iterator = java.text.BreakIterator.getWordInstance().apply { setText(text) }
            var start = iterator.first()
            var end = iterator.next()
            while (end != java.text.BreakIterator.DONE) {
                if (end <= start || end > text.length) {
                    error("Invalid word boundary $start..$end for ${text.length} characters")
                }
                val word = text.substring(start, end)
                if (!filterBlank || word.isNotBlank()) words.add(word)
                start = end
                end = iterator.next()
            }
        }
        return words
    }

    private fun splitOnWhitespace(text: String, filterBlank: Boolean): List<String> {
        val words = mutableListOf<String>()
        var index = 0
        while (index < text.length) {
            val blank = text[index].isWhitespace()
            var end = index + 1
            while (end < text.length && text[end].isWhitespace() == blank) end++
            if (!blank || !filterBlank) words.add(text.substring(index, end))
            index = end
        }
        return words
    }
}
```

导入 `android.os.Build`（已有）、`timber.log.Timber`。注意 `VirtualMachineError`
（OOM 等）继续抛出，不吞。

#### H2. `BoardWindowManager`

把创建视图抽出来并包住 attach：

```kotlin
fun attachWindow(window: BoardWindow) {
    if (window === currentWindow) {
        Timber.d("Skip attaching $window")
        return
    }
    val newView =
        try {
            createWindowView(window)
        } catch (e: Exception) {
            if (window !is ResidentWindow) broadcaster.removeReceiver(window)
            Timber.e(e, "Failed to create the view of $window, staying on $currentWindow")
            return
        }
    // ...原有 detach 旧窗口 / prepareAnimation 代码不变...
    view.apply { add(newView, lParams(matchParent, matchParent)) }
    currentView = newView
    currentWindow = window
    Timber.d("Attach $window")
    try {
        window.onAttached()
    } catch (e: Exception) {
        Timber.e(e, "Failed to attach $window")
        recoverFromAttachFailure(window, newView)
        return
    }
    broadcaster.onWindowAttached(window)
}

private fun createWindowView(window: BoardWindow): View = if (window is ResidentWindow) {
    cachedResidentWindows[window.key]?.second ?: window
        .onCreateView()
        .also { cachedResidentWindows[window.key] = window to it }
} else {
    broadcaster.addReceiver(window)
    window.onCreateView()
}

/** A window that failed right after being added leaves no view on screen, so put the keyboard back. */
private fun recoverFromAttachFailure(failedWindow: BoardWindow, failedView: View) {
    view.removeView(failedView)
    currentView = null
    currentWindow = null
    if (failedWindow !is ResidentWindow) {
        broadcaster.removeReceiver(failedWindow)
    }
    if (failedWindow !is KeyboardWindow) {
        attachWindow(KeyboardWindow)
    }
}
```

需要 `import com.osfans.trime.ime.keyboard.KeyboardWindow`。注意本仓库原代码是在
`onAttached()` 之后才 `currentWindow = window`；上面按上游把赋值提前到 attach 之前，
`isAttached()` 在 `onAttached` 期间即为 true。若不想改变这个顺序，也可以保持原顺序，
只加 try/catch 与 recovery（recovery 里会同时清空两个字段）。

验证：分段预览、工具栏各窗口、剪贴板、收藏、方案开关、液态键盘反复切换；
`SegmentsWindow` 长文本预览不崩；正常路径行为不变。

---

## 3. P2：低成本清理

### 3.1 `bddfa480` 去掉多余安全调用

`app/src/main/java/com/osfans/trime/ime/keyboard/KeyView.kt:151-152`：

```diff
-                    delta > 0 -> keyboardActionListener?.onAction(KeyAction("Right"))
-                    delta < 0 -> keyboardActionListener?.onAction(KeyAction("Left"))
+                    delta > 0 -> keyboardActionListener.onAction(KeyAction("Right"))
+                    delta < 0 -> keyboardActionListener.onAction(KeyAction("Left"))
```

`keyboardActionListener` 是非空构造参数，零行为变化。

### 3.2 `9cc6c77f` 显式返回类型

`app/src/main/java/com/osfans/trime/util/FileUtils.kt:30`：

```diff
-    fun delete(file: File) = runCatching {
+    fun delete(file: File): Result<Unit> = runCatching {
```

零行为变化。

### 3.3 `a75f69b9` `SHOW_IMPLICIT`

本仓库有两处（上游只有一处）：

- `app/src/main/java/com/osfans/trime/ui/main/ClipEditActivity.kt:74`
- `app/src/main/java/com/osfans/trime/ui/main/CollectionAddActivity.kt:56`

```diff
-        inputMethodManager.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
+        inputMethodManager.showSoftInput(editText, 0)
```

`SHOW_IMPLICIT` 在 API 37 弃用且 Android B 起无效；传 0 行为等价。

### 3.4 `49667058` 无法解析的 preset `send` 打日志

`app/src/main/java/com/osfans/trime/ime/keyboard/KeyAction.kt:211-217`：

```diff
                     val (keycode, modifiers) = KeyCode.parse(preset.send)
                     if (keycode != 0 || modifiers != 0) {
                         code = keycode
                         modifier = modifiers
                     } else if (preset.command.isNotEmpty()) {
                         code = KeyEvent.KEYCODE_FUNCTION
+                    } else if (preset.send.isNotEmpty()) {
+                        // A send value that resolved to nothing leaves the key
+                        // inert; report it once per token (actions are cached).
+                        Timber.e("preset '%s' has an unrecognized send '%s'", token.token, preset.send)
                     }
```

需要 `import timber.log.Timber`。行为不变，只是把"按键无反应"变成可诊断日志；
动作缓存保证每个 token 只打一次。

### 3.5 `7609c8ba` 许可元数据

`app/licenses/libraries/librime.json:3` → `"1.18.0"`；
`app/licenses/libraries/opencc.json:3` → `"1.4.2"`。

**不要照抄 develop 的 1.17.0**：它自己的 license 文件没跟上 `baa15cc4` 的 librime 升级。
本仓库子模块实际就是 1.18.0 / OpenCC 1.4.2（见 §0.2）。

### 3.6 `09c21617` Gradle 网络超时

`gradle.properties:11` 之后加：

```properties
systemProp.sun.net.client.defaultConnectTimeout=10000
systemProp.sun.net.client.defaultReadTimeout=20000
```

同本仓库 14.0.1 的 aboutlibraries 会去 spdx.org 拉许可文本；无超时时网络卡住会让
`:app:prepareLibraryDefinitionsRelease` 无限挂起。

### 3.7 `8cb8f5a0` Windows CI 保存缓存前停 daemon

`.github/workflows/commit-ci.yml` 末尾、`.github/workflows/pull-request-ci.yml` 末尾：

```yaml
      - name: Stop Gradle daemon
        if: always()
        run: ./gradlew --stop
```

Windows runner 上 Gradle daemon 持有 `.gradle/caches` 锁文件，setup-java 的缓存保存
会报 `Device or resource busy`，缓存实际保存失败。

### 3.8 `6ec37139` setup-android 安装 `platform-tools`

本仓库四个 workflow 的 `android-actions/setup-android@v4` 都没有 `with.packages`。
这是上游对 setup-android issue #537 的 workaround；**只在 CI 的 SDK 步骤失败时再加**：

```yaml
        with:
          packages: 'platform-tools'
```

### 3.9 `b488c599` lint 任务依赖

本仓库 `build-logic/convention/src/main/kotlin/AndroidAppConventionPlugin.kt:49-53`
目前只给 `lintVitalAnalyzeRelease`、`generateReleaseLintVitalReportModel` 加了
`dependsOn(dataChecksums)`。上游最终做法是 `merge*Assets` 保留 `dependsOn`，
lint 分析/报告模型改 `mustRunAfter`。本仓库 CI 不跑完整 lint，**可选**；若未来
CI 增加 lint 步骤再改。

### 3.10 `102b9cd2` Commit CI 不在 tag 上触发

`.github/workflows/commit-ci.yml`：

```diff
-on: [push]
+on:
+  push:
+    branches:
+      - '**'
```

避免打 `v*` tag 时 Commit CI 与 Release CI 同时跑。纯 CI 卫生。

---

## 4. 可选 / 需确认（P3）

### K1 `[询问]` `57edd25e` AutoScaleTextView 与框架文本同步

上游把 AutoScaleTextView 从"自存 `text` 字段、不调用 `super.setText`、跳过
`super.onMeasure`"改成"先调用框架 setText/onMeasure，再自定义测量与绘制"。
本仓库 `app/src/main/java/com/osfans/trime/ime/core/AutoScaleTextView.kt:50`、
`:63`、`:79`、`:81` 仍是旧结构，并且额外有 `centerVisualBounds`（§12 的竖直视觉
居中）需要保留。

这不是崩溃修复，而是无障碍/框架 Layout 同步修复；本视图被候选、工具栏、弹窗、
液态键盘、方案开关等多处使用，**视觉回归风险高**。决定：本轮不移植；除非出现
候选文字与无障碍朗读不一致、或 `setText` 后布局错乱，再单独立项，并按以下步骤合并：

1. `setText` 先 `super.setText(charSequence, bufferType)`，再置脏标志；
2. 删除自定义 `text` 字段与 `getText()` override，统一读 `getText()`；
3. `onMeasure` 先 `super.onMeasure(...)`，保留现有自定义测量；
4. 保留 `centerVisualBounds` 的测量/绘制逻辑；
5. 逐项对比候选、工具栏、弹窗、液态键盘文字大小/位置。

### K2 `[询问]` `b60c3299` 输入反馈资源按需初始化

本仓库 `InputFeedbackManager` 在服务创建时（`TrimeInputMethodService.kt:291`）就
`TextToSpeech(context, null)` 并建 `SoundPool`（`InputFeedbackManager.kt:33`、`:44`），
即使声音/朗读都关闭。上游把 TTS/SoundPool 改成按需创建，并把语音请求收敛到主线程、
在输入生命周期边界作废队列，另加 `FeedbackRequestDispatcher` / `FeedbackResource`。

收益是启动/按键路径更轻；但这是大改动（新类、线程模型、资源所有权），且本仓库
反馈逻辑是旧结构。决定：本轮不做；manifest 的 TTS 查询仍按 E 组加。若实机确认
首次弹出键盘有明显 TTS 初始化卡顿，再单独移植。

### K3 `[询问]` `87447bd7` Setup 页 ScrollView

上游把 `fragment_setup.xml` 的 ConstraintLayout 包进 fillViewport ScrollView。
本仓库的 `fragment_setup.xml` 没有 ScrollView，也没有上游的 `RadioGroup`（存储模式
选项），布局已经不同；不能直接套 diff。若用户反馈小屏向导内容被裁剪，再按本仓库
布局单独设计。

### K4 `[询问]` `af23c4a6` 切回中文时释放 Shift

上游新增 `Keyboard.resetShift()`，在 `ascii_mode` 变为 false 时释放 Shift 锁。
本仓库的修饰键/ASCII 状态有自己的约定（AGENTS §16：`refreshModifier` 必须先
`setModifier` 再合并结果；option 通知是唯一同步源），直接加这个分支可能和现有
Shift 锁语义冲突。决定：本轮不移植；若用户明确要"切回中文自动取消 Shift 锁"，
再在 `KeyboardWindow` 的 option 监听里按本仓库状态机实现，并实机验证组合键。

### K5 `[可选]` OpenCC / CMake 构建硬化（`13e7ebc1`、`1d804d2c`、`abcabd28`、`657b9fd1`）

上游在 11–12 月对 host OpenCC 构建做了硬化：优先用 Android SDK 自带 Ninja、
Windows 多配置生成器处理、工具链变化时重建 build 树、静默 configure 输出、
`src/tools` 与 `data` 一起 `EXCLUDE_FROM_ALL`、只编译用户词典。本仓库的
`OpenCCDataPlugin.kt` 是我们自己重写的（AGENTS §17），CI 目前可用；**只在 host
build 出现 Windows 生成器/工具链切换问题时**再对照上游 adopt，不要整体替换。

---

## 5. 明确不适用（避免重复劳动）

### 5.1 配色切换时的视图原地刷新（`15487288`、`d9a1f424`、`52047441`）

本仓库 `ColorManager.activeColorScheme` 变化会触发 `fireChange`，服务在
`TrimeInputMethodService.kt:218-223` 走 `replaceInputViews`，整棵 InputView / DI /
PopupDelegate 重建，不存在上游"原地 restyle"的窗口对象。**N/A**。

### 5.2 直接启动 / WorkManager（`e9b21960`、`f3ca316f`、`cab86dcc`、`a6307961`、
`3f0eb520`、`134030cd`）

本仓库 manifest 没有 `directBootAware`，也没有显式 `WorkManager.initialize`
（`grep` 无结果），上游这些修复针对的是它自己的 direct-boot 启动链与显式初始化。
**N/A**。

### 5.3 剪贴板编辑器布局（`02f0efa8`）

本仓库 `ClipEditActivity` 是对话框式实现，`activity_clip_edit.xml` 已删除（§10d）。
**N/A**。

### 5.4 NDK / glog（`c0df6d07`、`fd21b634`、`76a9e763`）

本仓库 pin 的是 NDK `28.0.13004108`（`Versions.kt:7`），glog unwind 问题只在
上游后来升到 NDK 30 时出现；日志迁移 spdlog 是上游大改，本仓库仍走 glog + 补丁。
**N/A**。

### 5.5 locale 工厂（`41b1f890` + `2e2b4d53`）

上游先改成非弃用 locale 工厂，随后 `2e2b4d53` 修它引入的回归。本仓库
`DateTime.kt` 是改动前的可用版本；**不要单独移植 `2e2b4d53`**（它修的是 41b1f890
的回归）。若将来要清理弃用 API，直接把两提交的最终形态一起拿来。

### 5.6 上游主题管线 / SAF / ThemeScope（大批 refactor）

`d9001b0f`、`577e2504`、`ad329f5c`、`384d5abd`、`08de744f`、`d95662e2`、`9b1a8d6e`、
`26e1a89d`、`88b661a7`、`1122239c`、`f2a1873e`、`190f9e8b`、`bbf03117`、`a8e6e5d0`、
`b693a0ed`、`29a0a782`、`6cef61bb`、`1d2173c9`、`01409a6d`、`7069e2b2`、
`b64309cd`、`0e1b0bb3`、`411ed716`、`c6866f9f`、`581afd0e`、`5712620a` 等：
上游的 kotlinx.serialization 主题解析、ThemeScope、新字体缓存、新 KeyAction 缓存、
SAF/UserDataManager（`03a7380a`、`1ba0780c`、`fbf93e4c`、`eb8b72b2`、`5edc1d65`、
`78613789`、`1e4b9939`、`3c7b7eef`、`c7f32b6c`、`567ada29`、`675d7803`、`7907f1c4`
等）。本仓库有自己的一套（`ThemeManager`/`Theme.decode`、`DataManager`、存储模型），
**不要为了拿某一个小修复而引入这些管线**。

### 5.7 上游浮动键盘实现（`5d3e0796`…`b1c2c222`、`25bf8295`）

本仓库是自定义浮动键盘（§10a/§10c/§10d：无拖拽条、双指拖拽+捏合、卡片式窗口）。
上游 `25bf8295` 之类的修复针对它自己的浮动键盘 lambda/reference，与本仓库无关。
**N/A**。

### 5.8 已覆盖项（不要重复）

- 键盘缓存 LRU / 按键绘制零分配 / 按尺寸解码 / 主题图采样 / segments 防抖与后台分词：
  `945d6745`、`fe4a5664`、`bd246799`、`ebe76116`、`b1c2412e` —— AGENTS §13 已落地。
- JNI detach 所有权 / 局部引用释放：`8ec95f2d`、`144f6111` —— AGENTS §17 已落地。
- `4ca20217` per-key 颜色回退 —— 本仓库已有（`Key.kt:119-140`）。
- OpenCC 用 librime 自带、host 构建、t2s 打包：`f5008260`、`f1f19234`、`8ef9ff82`、
  `693216ab`、`e0e49c7c` —— §17 已落地；`assets/shared/opencc` 里已有 `t2s.json`
  与 `ST*`/`TS*` 词典。
- 内置方案换 `pinyin_simp`：`cdfd0958` —— §12f 已落地。
- `9093457f` `runCmd` 忽略非零退出码 —— `ProjectExtensions.kt:21` 已落地。
- `74664dc5` lint 报告模型依赖 —— 本仓库已有 lintVital 两项依赖；`b488c599` 见 §3.9。

### 5.9 纯样式 / 文案 / 版本号

`aacf35d3`、`e50d610c`、`2e0def24`、`50add5cc`、`a2fe7e79`、`ed54b8d9`、`aa59454e`、
`64406df8`、`0ff31d56`、`fc7b9659`、`5d18b732`、`c0b6697d`、`6a56fa21`、
`c612f548`、`b5cad1a4`、`e4934abf`、`f619e82f`、`5cfc1fbf`、`c8b3a50c`、
`71952066`、`f5fc1c37`、`0f7bc782`、`dd139de8`、`adc2808f`、`12ffd16f`、
`25b39fde`、`75844aef`、`7c55dd17`、`1b96d07c`、`39bd2dcc`、`d002e750`、
`a2450f9a`、`daffad68`、`fda120f7`、`216fdea9`、`a50eaee8`、`1de35997`、
`19b04849`、`90d3844d`、`f27ea93b`、`102b9cd2`（CI 卫生见 §3.10）等 —— 不影响
本仓库功能或本仓库已有等价实现，跳过。

---

## 6. develop 后续大改（不要顺手移植）

以下不是"修复"，而是 2026-11 之后上游的新架构/新功能，与本仓库 mod 冲突面大，
需要单独立项评估：

- `fa4e513e feat(ime): keep a rime session per app`：每个应用一个 Rime session。
  本仓库 `RimeDaemon`/`RimeSession` 是单会话 + 维护互斥（§10a/§12d），不能直接换。
- `425c7b45` / `c7c41fbf`：board windows → pages、路由式页面宿主；本仓库窗口管理
  是 `BoardWindowManager` + 各自 mod。
- `5f152936` / `78f2debc`：候选展开网格的 action 列与起始项；属于候选窗新功能，
  和本仓库候选窗/分页/倒序实现（§10b/§12b）需要重新设计。
- `8ef9ff82` 之外的 OpenCC/CMake 后续（`13e7ebc1`、`abcabd28`、`657b9fd1`）：
  只在 host build 出问题时按 §4 K5 局部 adopt。
- `e9b21960` 起的 SAF / UserDataManager / direct boot 系列：本仓库存储模型不同。

---

## 7. 执行顺序与验证

建议提交顺序（每项一个 commit，独立回滚）：

1. **A** 主题健壮性 → 2. **B** 键盘/弹窗 → 3. **C** Return → 4. **D** 符号/选项
   → 5. **E/F/G** manifest/工具栏/Setup → 6. **H** 分词/窗口兜底 → 7. **P2** 清理
   → 8. P3 中用户确认过的项。

每批至少跑一次 CI（`commit-ci.yml`，Linux + Windows）并装 arm64 实机包。

### 实机回归清单

- **主题**：日/夜切换、动态配色、非法颜色主题、无 `preset_color_schemes` 主题、
  键背景回退、`candidate_window_background` / `candidate_panel_background`。
- **键盘**：内置主题 `trime`/`tongwenfeng`、自定义无宽度键盘、长按弹窗 ≥13 个动作、
  动作标签 `BackSpace`/`Search`/图标标签。
- **Return**：Search/Go/Send/Done/Next 应用、多行编辑器、带 `actionLabel` 的应用、
  聊天应用 Shift+Enter、Ctrl+Enter、切换键盘后的标签。
- **符号**：同文风符号键盘 `@`/`*`/`&` 单独输入；`ascii_punct` 相关候选/符号序列。
- **语音/TTS**：语音输入列表、朗读提交文本。
- **输入栏**：候选出现瞬间点工具栏位置不误触；工具栏各按钮。
- **Setup**：小屏/横屏向导，底部 Next/Prev/Skip 可见/隐藏。
- **分段窗口**：长文本选择预览、反复开关、切换其它窗口。
- **既有功能**：浮动键盘（双指拖拽/捏合/记忆）、液态键盘（滑动切 tab、`ic@`）、
  剪贴板/收藏/备份还原、方案开关菜单键盘、键盘记忆、ASCII 状态。
- **原生**：`make patch-apply` 后 CI 原生缓存哈希仍包含 `patches/`；本批不新增补丁。

### 完成后

- 按 AGENTS.md §维护约定，把每个功能域涉及的文件补进对应章节。
- 若某项在实机上表现与预期不符，优先回滚该单项，不要连带回滚整批。

---

## 8. 附录

### 8.1 复核用命令

```bash
# 上游提交清单（本地 develop ref）
git log --oneline --since=2026-08-31 develop

# 单条修复
git show <commit>

# 本仓库对应位置
grep -n "..." <file>

# 版本事实
git ls-tree develop app/src/main/jni/librime
git -C app/src/main/jni/librime describe --tags
git -C app/src/main/jni/librime/deps/opencc describe --tags
git show develop:app/licenses/libraries/librime.json
```

### 8.2 本轮推荐条目与上游提交对照

| 本仓库位置 | 上游提交 | 关键点 |
|---|---|---|
| `ColorManager.kt:359-367` | `210275a1` | 颜色解析失败返回 null |
| `ThemeManager.kt:70-92` | `03009e71` | 空 `colorSchemes` 拒绝加载 |
| `Keyboard.kt:202` | `ae919e32` | 键宽回退 `generalStyle.keyWidth` |
| `PopupKeyboardUi.kt:134,224-233` | `57feda70` | `ceil` 列数 + `Space` 占位 |
| `PopupKeyboardUi.kt:193-205` | `c7abdfa9` | 不截断动作标签 |
| `EnterKeyDisplayDelegate.kt`、`TrimeInputMethodService.kt:314,479`、`KeyboardWindow.kt:133` | `a45f6d65` | 统一 action 判定、缓存失效 |
| `TrimeInputMethodService.kt:314` | `ad5a14be` | 修饰键 Return 走 key chord |
| `Rime.kt:321,333,339,366,371,377` | `7c2a9c35` | `ascii_punct` |
| `tongwenfeng.trime.yaml:3546-3548` | `a047f747` | 符号键去掉 `{Return}` |
| `AndroidManifest.xml:16` | `7fedca06`/`b60c3299` | TTS + InputMethod queries |
| `InputBarDelegate.kt:143-149` | `e1e0ece9` | Always 状态守卫 |
| `activity_setup.xml:15-23` | `f0f4140d` | 底部 Barrier |
| `NativeTokenizer.kt`、`BoardWindowManager.kt` | `4be287d3` | 分词/attach 兜底 |
| `KeyView.kt:151-152` | `bddfa480` | 去多余 `?.` |
| `FileUtils.kt:30` | `9cc6c77f` | 显式 `Result<Unit>` |
| `ClipEditActivity.kt:74`、`CollectionAddActivity.kt:56` | `a75f69b9` | `showSoftInput(..., 0)` |
| `KeyAction.kt:211-217` | `49667058` | 无法解析 send 的日志 |
| `app/licenses/libraries/*.json` | `7609c8ba` | 1.18.0 / 1.4.2（非 1.17.0） |
| `gradle.properties:11` | `09c21617` | URL 超时 |
| `.github/workflows/commit-ci.yml`、`pull-request-ci.yml` | `8cb8f5a0` | `gradlew --stop` |
| 四个 workflow | `6ec37139` | `platform-tools`（条件） |
| `AndroidAppConventionPlugin.kt:49-53` | `b488c599` | lint `mustRunAfter`（条件） |
| `.github/workflows/commit-ci.yml` | `102b9cd2` | tag 不触发 |

# AGENTS.md

本仓库是 `osfans/trime`（唯一官方上游）的个人 mod 分支：以官方 2026-08-31 快照剔除 SAF 相关提交后的 `a5f6f74e` 为基线，之后全部改动按功能域组织成线性提交，只保留最终形态。

**改动本身以提交历史为准**，本文只写提交里没有的信息：

```bash
git log --oneline a5f6f74e..HEAD     # 按功能域浏览
git show --name-status <commit>       # 单个功能域的文件
git diff a5f6f74e..HEAD --stat        # 全量范围
```

- 提交标题用中文，以「功能: / 修复: / 重构: / 构建: / 测试: / 文档:」开头；补充说明另起一行写正文。
- 一个功能域一个提交；设计过程中的增删不单独立项，文档也不记录「曾经怎样、后来改掉」。
- 提交按功能域归类，共享代码与主题资源尽量拆到对应提交；但同一文件被多个功能共同修改时，不保证每个提交的每个 hunk 都严格属于该提交，也不保证中间提交可独立编译。审查以最终树为准：`a5f6f74e..HEAD` 的合并结果完整、可构建，提交之间的文件边界只是分类，不代表可独立 cherry-pick。
- 本文档是工作区规则，会被自动加载。`doc/develop-fixes.md` 不会被自动加载，只在上游 develop 移植时按需阅读；两者内容不重复——本文是项目约定与构建规则，那份是上游修复的筛选与落地状态。

## 构建与验证

- 常规验证走 CI；本地 Gradle 构建可以跑，只是耗时。
- 原生补丁在 `patches/`，构建前用 `make patch-apply` 打进子模块工作区（不改子模块指针）。新增或修改补丁后必须同步更新 `build-logic/convention/src/main/kotlin/NativeCacheHashPlugin.kt` 的哈希输入，否则 CI 命中原生缓存时会跳过补丁。
- OpenCC 取自 librime 的嵌套子模块 `deps/opencc`（1.4.2），词典由宿主机 CMake 生成到 `app/src/main/assets/shared/opencc`（已 gitignore）；需要 cmake、ninja、python3，克隆时用 `--recursive`。
- `release-ci.yml` 由 tag `v*` 触发，版本号取 `CHANGELOG.md` 最新条目，只编 arm64-v8a。
- 定时任务只读取默认分支（`develop`）上的工作流。本分支的 `nightly-ci.yml` 只有手动触发，不影响 `develop` 上仍在运行的定时任务；要让 nightly 真正停用，需把该文件应用到 `develop`。

## 改之前需要知道（代码里没有的约定）

- **引擎行为优先落在 librime 补丁**：已保存选项由 `patches/restore-saved-options.patch` 在 `InitializeOptions()` 末尾恢复（用户选择优先于方案重置值）；部署检测由 `patches/detect-modifications.patch` 完成。
- **部署触发**只认数据目录内 `.yaml` 文件的变化：忽略 `user.yaml`、目录 mtime 与未来时间戳。新增部署条件要改补丁，不要在外层加目录 mtime 检查。
- **主题 YAML 语义**：list 型字段（字体、图标）只接受列表；颜色成对使用；`commit: "\n"` 在单行编辑器会坏，真 Enter 用 `send: Return` 并显式写 label。
- **键盘几何在 `Keyboard` 构造时按档位算死**：运行期改变高度或宽度必须重建 `Keyboard`，只改容器尺寸不会让键位重排。
- **悬浮键盘的「有效」判定统一走 `KeyboardPrefs.isFloatingEffective()`**：新增悬浮专属逻辑（高度基准、padding、横屏例外）都必须挂在这个判定上，否则横屏回落普通键盘时会出现半悬浮状态。

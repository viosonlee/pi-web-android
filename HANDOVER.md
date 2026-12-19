> **历史记录**　以下内容早于第 16 轮复核。当前普通测试包、签名和私有工作区更新流程见 [TESTING.md](TESTING.md)。仓库状态、构建结果与功能范围以当前分支代码及实测为准。

# 交接：pi-web Android 版

## 总的目标（机主原定）
- 为 pi-web（jmfederico/pi-web，MIT，用户在用版本 1.202612.4）开发 Android 原生版，**方案 B 原生重写、全量移植、接受分阶段**，代码放机主 GitHub 私有仓 `viosonlee/pi-web-android`。
- 功能范围：多服务器连接（Cookie 门入口链接）、聊天（snapshot+WS 流式对账、发送/停止、工具/thinking 折叠、模型/思考等级、斜杠命令、ask 问答、扩展 dialog、附件）、文件（浏览/编辑/新建/删除/重命名、图片/PDF 真实字节预览）、终端（paired-plugin 协议、ANSI 颜色）、管理（状态/远程机器/项目/插件/包/配置/供应商认证/通知）、自动更新（GitHub Releases）。
- 规划与审查裁决归平板 Pi 里的 GPT（anyrouter/gpt-6.1-sol high）；**审查不通过不发 APK**；界面中文；代码注释/文档/提交信息日语。
- 已知取舍（不算缺陷）：发送无幂等键（需服务端协议）、终端非完整仿真（无备用屏幕/光标寻址）、后台完成通知未做、插件专属 UI 未做、历史分页快照 100 条。

## 当前状态（2026-12-19 15:18 JST）
- 本地仓 `~/workspace/pi-web-android/app-repo`，main 分支，最新提交见 git log；包名 org.viosonlee.piweb，minSdk 26，target/compileSdk 35，versionCode 8 / versionName 0.3.1（未升版）。
- 构建在平板 7140 `~/pi-web-android-build/`（JDK17+SDK35+Gradle 8.14.3，自包含，约 933MB）；本机 VM Gradle 不可用。传代码 tar+scp 经 micro-1 跳板；写操作前查平板 `~/bin/ops-lock`。
- 最近构建 assembleDebug 通过；assembleRelease 亦通过过。
- GPT 整体复审已进行 15 轮（另有早期逐项审查 23 轮），**仍未通过**：第十五轮无 P1、3 项 P2；其后已修登录启动世代守卫，第十六轮复审已派、结果未回（平板 /tmp/gpt-review-overall16.txt）。
- 真机验收未做（机主一加 Ace 3 装的是旧 0.2.2）；Waydroid 在 7140 搭好可截图实测，数据里留有令牌副本，清理时须删。
- GitHub 仓现状：私有仓已建，但内容停在 2026-12-18 分批上传的 v0.2.2 不完整版（缺 MainActivity.kt、app/build.gradle.kts、.gitignore），Actions 已禁用（防失败邮件刷屏）。最新代码未推送——Muse GitHub App 未勾选该仓时连接器 403。
- CI 固定签名：密钥在平板 `~/pi-web-android-build/piweb.keystore`（600）+ `keystore.pass`（600），workflow 已配 Secrets 解码、标签缺密钥阻断、标签构建 Release；**GitHub Secrets 未填**（KEYSTORE_BASE64/KEYSTORE_PASSWORD/KEY_PASSWORD），待机主定经浏览器填或自填。本地 APK 为 Debug 签名。
- 自动更新查私有仓 Releases 匿名查不到，发布源待机主定（转公开/自托管/其他）。

## 现在还存在的问题
1. GPT 整体复审未通过（第十五轮 3 项 P2：认证旧请求隔离缺口已部分修、其余见平板 /tmp/gpt-review-overall15.txt 与本地 gpt-review-overall*.txt）；每轮整体复审都会挖出新 P2，P2 数在 3–11 间波动，未收敛到零。
2. 代码未推送 GitHub、Actions 未重新启用、Secrets 未填、自动更新发布源未定。
3. 真机验收未做；新版 APK 未发机主（审查未通过）。
4. 单元测试 NO-SOURCE，无运行回归测试；lintDebug 曾报 1 error（MediaPreview.kt:179，审查员判定不能据此断言状态不更新）。
5. 平板构建目录与 /tmp 审查文件待收尾清理（签名密钥先确认去留）。

## 接手步骤
1. 取第十六轮复审结果，继续修 P1/P2 → 平板构建 → Waydroid 实测 → 下一轮整体复审，直到通过。
2. 机主勾选 Muse GitHub App 该仓后，一次推送全部代码（禁止分批上传），确保 workflow 一次成功再启用 Actions。
3. 填 Secrets、定发布源、升 versionCode/versionName、审查通过后发 APK 并做真机验收。

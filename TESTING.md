# PI WEB 普通测试更新

应用 ID 固定为 `org.viosonlee.piweb`。一个测试渠道只用一张长期保管的测试签名证书。私有工作区使用上游 v1.202612.4 的工作区文件下载接口，后端无需增加新路由。手机需要能通过 HTTPS 访问选定网关。

## 在固定构建机上准备首包

1. 在本人控制且可持久化的构建机上使用固定测试密钥。已有测试密钥可直接使用。需要新建时，在仓库和工作区之外运行下列命令一次，按提示在本机设置密码，妥善保管。不要上传密钥或把密码放入命令行、聊天和 Git。
2. 让构建机在本地提供 `KEYSTORE_PATH`（绝对路径）、`KEY_ALIAS`、`KEYSTORE_PASSWORD`、`KEY_PASSWORD`。可通过系统密钥管理器注入环境变量。默认别名为 `piweb`。没有配置路径的临时环境会自动使用本机调试密钥，产物仅供验证。
3. 用 `keytool -list -v -keystore "$KEYSTORE_PATH" -alias "$KEY_ALIAS"` 查看证书 SHA-256，首次核对后将这串公开指纹固定为构建机上的 `PIWEB_TEST_CERT_SHA256`。后续构建沿用这个值，不要每次从待验证的 APK 重新提取。

可选的首次建钥命令

```sh
keytool -genkeypair -keystore "$HOME/piweb-test.jks" -storetype JKS \
  -alias piweb -keyalg RSA -keysize 3072 -validity 10000
```

## 每次构建和放置更新

每次在 `app/build.gradle.kts` 递增 `versionCode`、设置三段数字的 `versionName`。使用 JDK 17、SDK 35、Build Tools 35.0.0 和 Python 3。将 `PIWEB_WORKSPACE` 指向同一台机器上现有的私有 pi-web 工作区根目录，确保服务进程有读取权限。只在受信任的代码上使用签名环境。

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug &&
python3 tools/stage-update.py app/build/outputs/apk/debug/app-debug.apk \
  "${PIWEB_WORKSPACE:?}" --cert-sha256 "${PIWEB_TEST_CERT_SHA256:?}" \
  --notes "本次测试的变更说明"
```

脚本调用 `apksigner verify` 和 `aapt`，拒绝签名或包名错误、重复版本码和降级。它先在工作区放置 `pi-web-updates/pi-web-android-<版本码>.apk`，再原子替换同目录下的 `latest.json`，无需 GitHub Release。构建机与服务分离时保留本地渠道目录，只将 APK 和清单按此顺序同步至私有工作区。不要把签名材料放进工作区。不要将含调试能力的 APK 放在公开目录。

## 手机操作

1. 首次手动安装上面校验通过的普通包。登录后打开对应机器的项目工作区，在会话列表顶部点「⋮」→「应用更新」→「使用此工作区的 pi-web-updates 目录」→「保存并检查更新」。同版本应显示「已是最新版本」。
2. 放入更高版本后重新启动应用，或点「设置」→「应用更新」→「保存并检查更新」。确认版本和说明后点「立即更新」。若系统要求允许安装此来源的应用，按系统提示操作后返回再点一次。Android 最终决定能否安装。
3. 安装后复查版本、保存的服务器和更新源。点「关闭自动更新」可清除更新源。切换网关后，原私有更新源只会在连接原网关时使用。下载限制为 256 MiB。失败时检查服务访问权限、清单、APK 文件名、摘要和签名，不要通过删除应用处理签名错误。

如已有受控的 HTTPS 静态目录，可给脚本追加 `--https-base https://updates.example.org/pi-web-updates/`，并在「应用更新」填写对应的完整 `latest.json` 地址。该模式不发送登录 Cookie。地址不能包含用户名、密码、查询参数或片段。默认可用 Gradle 属性 `piwebUpdateFeedUrl` 预置静态地址，未配置时首次启动不联网检查。

## 0.3.3 手机操作复核

以下画面使用 Robolectric API 35 在 320 × 640 dp 下渲染，数据由模拟服务提供。截图只展示应用内容，不含系统栏和软键盘。长标题截取的是滚动中的一帧。

| 会话列表 | pi-vcc 模拟提示 | 多行输入 | 终端切换与关闭 |
| --- | --- | --- | --- |
| ![会话列表](docs/mobile/sessions.png) | ![会话通知](docs/mobile/chat.png) | ![输入框](docs/mobile/input.png) | ![终端](docs/mobile/terminal.png) |

- 在窄屏、深浅色和大字号下打开长标题的项目、会话和终端。标题应保持单行，过长时横向滚动。打开软键盘，输入五行文字，检查附件和发送按钮仍可用。
- 在测试会话修改 pi-vcc 设置。与同一会话的 Web 版对照，检查上方「会话通知」的内容与数量，折叠再展开，断网重连后再次核对。只在测试会话试单条关闭和清空，两者会同步服务端通知箱。命令输出仅保存在当前界面。
- 用可丢弃的会话测试长按和行尾「⋮」。归档后刷新，从「已归档」恢复。再次归档，先取消「永久删除」，再仅对这条测试会话确认，检查 Web 端记录和其他会话。
- 打开终端，用「＋」新建，点当前终端旁的「关闭终端」。先取消，再核对名称并确认关闭，检查原终端仍可用。返回只断开界面，关闭会终止所选终端中的命令。
- 在项目页进入设置，开启「任务完成通知」。Android 13 及以上需要同意通知权限。发送任务后切到其他应用，确认有排队消息、弹窗或等待人工处理时没有完成提醒。任务结束后点系统通知，核对所在机器和会话。再测试手动停止、关闭开关、拒绝权限和断网恢复。

通知默认关闭。应用只跟踪本机提交或观察到运行的会话，后台用 WorkManager 向当前网关复查状态。提醒表示任务已经结束，结果需在会话内查看。省电限制、网络中断、切换服务器、凭据失效和强制停止都可能导致延迟或收不到提醒。没有接入服务器推送服务。

## 与 Web 版并排复核

- 登录两个网关，切换本地与远程机器，核对工作区、会话和文件归属。重启后检查登录凭据。
- 发送并停止一条消息，流式输出中断网重连，检查增量只出现一次，待回答问题与弹窗能恢复。
- 打开图片和多页 PDF，加载时返回、切目录、重新打开。核对文件内容与 Web 版一致。
- 在两台机器间切换终端，粘贴中文与多行内容，断线重连并检查旧终端的输出与退出事件不会覆盖新连接。

JVM 和 Robolectric 回归覆盖协议、部分界面与错误路径。实际网关权限、Android Keystore、系统安装器、设备渲染和真实网络切换仍需真机验收。

### Terminal parity gates

Reference: the pinned PI WEB browser release `v1.202612.4`
([TerminalPanel](https://github.com/jmfederico/pi-web/blob/v1.202612.4/pi-web-plugins/terminal/TerminalPanel.ts)).
Use synthetic output and a disposable adapter, never a real project or shell for automatic tests.

| Gate | Fixture and expected result |
|---|---|
| Reattach to the same terminal | Break the socket after one outgoing input frame. Reattach to the same terminal id; the new replay replaces the old display once. A pending local draft is preserved but does not go out until the user sends it. A clean close checks the catalog and does not reconnect an exited terminal. |
| Resize and switching | Shrink only the measured height; the next frame keeps the same column count and sends fewer rows. A late callback from the previous terminal must not change the new viewport, and a disposed screen must not schedule a retry. |
| VT buffers (T02) | With the same input bytes on both sides, exercise cursor overwrite and erase, split escape and UTF-8 bytes, then `CSI ? 1049 h/l`. Exit from the alternate screen must restore the normal buffer and its cursor without adding alternate lines to its scrollback. |
| Replay boundary (T02) | Use replay-marked output containing a terminal query. Restore output, but do not send a generated reply to the server until the renderer has handled the last replay frame. Keep generation checks on late frames. |
| Copy and keys (T02/T01) | Match upstream wrapped-row, interior-space, wide-character and combining-symbol copy fixtures, plus Ctrl/Meta and normal/application cursor key byte fixtures. Use Android emulator instrumentation for rotation, paste and IME when available before marking them phone-only. |

Rows describing future behavior are not passing assertions until their Android implementation has a matching automated test.

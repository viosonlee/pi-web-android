# PI WEB 自建 HTTPS 更新（2026-12-22 落实）

> 当前代码正在准备 UI 重构版 0.3.6（versionCode 13）；只有 R19 原签名验证通过后才会投放。

- 更新源：https://updates.vioson.dpdns.org/pi-web-updates/latest.json
- 托管：micro-1 `~/updates-site/pi-web-updates/`，webdav-caddy 只读静态站
  `updates.vioson.dpdns.org`（根路径 404，无目录列表，latest.json no-store）。
- 基线：v0.3.4-11，APK SHA-256
  `9063738669ac31d749e34106a44eb3115dde32149a2d0b14d38b5f63d06270e7`，
  与 GitHub Release 资产 digest 一致；公网回下载校验通过。
- 固定签名证书 SHA-256：
  `9a38ebb9b6e78511f901552c615dd5d13ed4781a4399961c1dc9c42965e5fbe6`
  （0.3.4 基线签名者 CN=PI WEB Test Update Channel R19）。
- 发布：`python3 tools/publish-update.py <已签名APK> --notes "..."`
  脚本不签名、不读签名密钥；校验签名/包名/版本后先上传 APK，
  HTTPS 回下载核 SHA-256，再原子替换 latest.json 并回读清单。
  上传走平板专用受限密钥 `~/.ssh/piweb_publish`（micro-1 侧 forced
  command + 仅 tailnet 来源），接收端拒绝降级与同名不同摘要的 APK。
- 重要：7140 上没有 R19 原签名密钥（现有 piweb.keystore 证书与基线
  不一致，debug 密钥亦不一致）。新版 APK 必须先在持有 R19 密钥的
  通道签名，再用上面的脚本发布；不要用新签名顶替。
- 手机端：在 App「应用更新」填入上面的 latest.json 地址后，
  0.3.4 应显示已是最新版本。新版发布后，先核对版本与说明，再确认安装。

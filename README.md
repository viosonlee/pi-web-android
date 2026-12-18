# pi-web-android

[PI WEB](https://github.com/jmfederico/pi-web)（MIT）の Android ネイティブクライアント。
Kotlin + Jetpack Compose で、既存の pi-web / pi-web-sessiond サーバーに接続する。
全量移植を目標とし、段階的に機能を追加する。

基準バージョン: pi-web `1.202612.4`。プロトコル契約は上流
`src/client/src/api/{clients,urls,sockets}.ts` と `src/shared/apiTypes.ts` から抽出する。

## 現在の版（v0.1）

- サーバー設定（HTTPS 入口 + Cookie ゲート認証）
- プロジェクト / ワークスペース一覧
- セッション一覧・新規セッション
- チャット: transcript snapshot + WebSocket ストリーミング、送信、停止
- ツール呼び出し・結果、thinking の表示

## 移植ロードマップ

- [x] Phase 1: 接続・プロジェクト・セッション・チャット基盤
- [ ] Phase 2: Markdown レンダリング、モデル/思考レベル切替、スラッシュコマンド、ask/dialog 応答
- [ ] Phase 3: ファイルツリー・プレビュー・編集、アップロード/ダウンロード、添付
- [ ] Phase 4: ターミナル、Git 操作（worktree・diff）
- [ ] Phase 5: プラグイン UI、パッケージ管理、モデルプロバイダ認証、設定画面
- [ ] Phase 6: 通知、バックグラウンド監視、複数サーバー切替の完成

## ビルド

JDK 17 が必要。

```bash
./gradlew assembleDebug
```

APK は `app/build/outputs/apk/debug/` に出力される。CI（GitHub Actions）でもビルドする。

## ライセンス

MIT。上流 PI WEB のライセンス表記は各ファイルの帰属に従う。

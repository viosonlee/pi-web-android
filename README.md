# pi-web-android

[PI WEB](https://github.com/jmfederico/pi-web)（MIT）の Android ネイティブクライアント。
Kotlin + Jetpack Compose で、既存の pi-web / pi-web-sessiond サーバーに接続する。
全量移植を目標とし、段階的に機能を追加する。

基準バージョン: pi-web `1.202612.4`。プロトコル契約は上流
`src/client/src/api/{clients,urls,sockets}.ts` と `src/shared/apiTypes.ts` から抽出する。

## 現在の版（v0.2）

- サーバー設定（HTTPS 入口 + Cookie ゲート認証）
- プロジェクト / ワークスペース一覧
- セッション一覧・新規セッション
- チャット: transcript snapshot + WebSocket ストリーミング、送信、停止
- ツール呼び出し・結果、thinking の表示

## 移植ロードマップ

- [x] 接続・複数サーバー切替、プロジェクト・セッション・チャット基盤
- [x] Markdown レンダリング、モデル/思考レベル切替、スラッシュコマンド、ask/dialog 応答
- [x] ファイルツリー・プレビュー・編集・作成・削除・移動
- [x] ターミナル（paired plugin backend プロトコル）
- [x] 管理: サーバー状態、遠隔マシン、プロジェクト、プラグイン、パッケージ、設定、プロバイダ認証、通知
- [ ] 残: 画像/PDF プレビュー、添付アップロード、ANSI カラー描画、プラグイン専用 UI、バックグラウンド通知

## ビルド

JDK 17 が必要。

```bash
./gradlew assembleDebug
```

APK は `app/build/outputs/apk/debug/` に出力される。CI（GitHub Actions）でもビルドする。

## ライセンス

MIT。上流 PI WEB のライセンス表記は各ファイルの帰属に従う。

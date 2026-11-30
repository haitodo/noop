<p align="center">
  <img src="docs/assets/logo-v3.png" alt="NOOP" width="72">
</p>

<h1 align="center">NOOP for Android</h1>

<p align="center"><b>クラウド不要・アカウント不要・完全オフラインで使える WHOOP 向け Android コンパニオンアプリ</b></p>

NOOP は、WHOOP 4.0 および WHOOP 5.0 / MG ストラップ向けのオフライン完結型 Android アプリです。
Bluetooth 経由でストラップから計測データを直接読み取り、リカバリー（チャージ）、ストレイン（エフォート）、HRV（心拍変動）、睡眠（レスト）をスマートフォン端末内で計算します。
すべてのデータは端末内のローカル SQLite に保存され、WHOOP アカウントや NOOP 専用サーバーなしで動作します。アプリ内の表示言語も日本語に対応しています。

<p align="center">
  <img src="docs/assets/shot-android-today.png" alt="Android 版の「今日」画面" width="218">
  &nbsp;&nbsp;
  <img src="docs/assets/shot-android-trend.png" alt="Android 版の指標トレンド画面" width="218">
</p>

## インストール

NOOP の動作には **Android 8.0 以降** が必要です。

- **APK をダウンロードしてインストール**：このリポジトリの [Releases](https://github.com/haitodo/noop/releases) に Android APK が公開されている場合は、ダウンロードしてインストールしてください。
- **GitHub Actions やソースから入手**：公開リリースがない場合や最新のビルドを試したい場合は、[GitHub Actions（Android CI）](docs/BUILD.md#github-actions) の成果物（`noop-full-debug`）から APK を取得するか、[ビルドガイド（英語）](docs/BUILD.md) に沿ってソースコードからビルドできます。

APK を開く際、ブラウザやファイルマネージャーからの「不明なアプリのインストール」許可を求められる場合があります。

### Full 版と Demo 版の違い

- **Full 版**：実際のストラップとの接続やデータインポートに対応した通常版です。
- **Demo 版**：サンプルデータが組み込まれており、ストラップをペアリングせずに画面や機能を試せます。

> [!IMPORTANT]
> アプリをアンインストールする場合や、署名キーが異なるビルドへ切り替える場合は、事前にアプリ内から[ローカルバックアップ（`.noopbak`）](docs/DATA_MODEL.md#backup-and-restore)を作成してください。

## 対応デバイス

| デバイス | 対応状況 |
|---|---|
| **WHOOP 4.0** | ライブ心拍数、履歴データの同期に対応。十分なデータがある場合、リカバリー（チャージ）、ストレイン（エフォート）、睡眠（レスト）を算出できます。 |
| **WHOOP 5.0 / MG** | 対応データレイアウトでのライブ心拍数および履歴データの記録に対応。夜間のカバー率はファームウェアや利用可能な R-R 間隔・モーション・光学データによって異なります。 |
| **Oura Ring** | 実験的な Bluetooth 対応。検証済みファームウェアで夜間データを取得できます。算出指標はリングが返すデータに依存します。 |

### WHOOP 5.0 / MG 接続時の注意

- ストラップを Bluetooth ペアリングモードにし、アプリ内のデバイス設定ウィザードから該当モデルを選択してください。
- 先に他のアプリや端末との接続を解除しておいてください。
- 履歴同期やコマンド送信に使う暗号化接続が確立される前に、ライブ心拍数のみ先行して利用可能になる場合があります。
- セットアップ手順やトラブル時の診断については、[Android 実装ガイド（英語）](docs/ANDROID.md) および [プロトコル資料（英語）](docs/PROTOCOL.md) を参照してください。

## 主な機能とプライバシー

- **計測・分析**：ライブ心拍数とトレーニングゾーン、ストラップの履歴データ同期、睡眠解析、ストレイン（エフォート）およびリカバリー（チャージ）の算出
- **アプリ内機能**：端末内完結のダッシュボード、各指標のトレンド、ワークアウト記録・分析、ジャーナル、対応ハードウェアでのストラップ振動アラーム
- **インポートと連携**：WHOOP 公式エクスポート CSV および Apple Health ファイルのインポート、権限ベースの Android Health Connect 連携
- **バックアップと出力**：Android のファイル選択・共有ダイアログを通じたローカルバックアップ、診断ログ、データエクスポート
- **日本語表示に対応**：端末の言語設定に追従するほか、アプリ内の設定画面（「言語」）から「日本語」を直接選択できます

### 通信とプライバシー設計

NOOP はデフォルトでオフライン動作し、ユーザー追跡（テレメトリ）やアカウント登録はありません。外部通信を行う機能は以下のオプトインまたは最小限の経路に限られます。

- **自動リリース確認**：GitHub の公開リリースメタデータのみを参照します（設定画面から無効化できます）。
- **AI コーチ**：ご自身で API プロバイダー等を設定した場合にのみ動作します。
- **セルフホストプッシュ（実験的機能）**：初期設定はオフで、ご自身で所有・設定したエンドポイントに対してのみ別途有効化できます。

詳細は[プライバシーとネットワーク通信一覧（英語）](docs/PRIVACY_SECURITY.md#11-network-paths-canonical-inventory)をご覧ください。

## ドキュメント（英語）

- [ビルド・署名ガイド](docs/BUILD.md)
- [Android 実装ガイド](docs/ANDROID.md) / [システム構成](docs/ARCHITECTURE.md)
- [機能ガイド](docs/FEATURES.md) / [ローカルデータモデル](docs/DATA_MODEL.md)
- [BLE プロトコルリファレンス](docs/PROTOCOL.md) / [生データキャプチャ](docs/RAW_DATA_CAPTURE.md)
- [コントリビューションガイド](CONTRIBUTING.md) / [プロジェクトのスコープ](docs/SCOPE.md) / [サポート](SUPPORT.md)

## クレジット・免責事項・ライセンス

この Android フォークは、上流の [NOOP プロジェクト（ryanbr/noop）](https://github.com/ryanbr/noop) およびコミュニティによる相互運用研究（WHOOP 4.0 向けの `johnmiddleton12/my-whoop`、WHOOP 5.0 / MG 向けの `b-nnett/goose` など）を基盤としています。詳細は [ATTRIBUTION.md](ATTRIBUTION.md) および [NOTICE](NOTICE) をご確認ください。

NOOP は WHOOP, Inc. とは一切関係のない独立した非公式プロジェクトです。本アプリが算出・表示する数値やスコアは個人向けの参考情報であり、医療機器ではなく、医療上の診断・助言を目的としたものではありません。ご自身が所有するデバイスおよびデータに対して、自己責任にてご利用ください。詳細は [DISCLAIMER.md](DISCLAIMER.md) および [PolyForm Noncommercial License 1.0.0](LICENSE)（非商用ライセンス）をご覧ください。

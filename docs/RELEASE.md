# 发版与签名说明

## 自动发版（GitHub Actions）

`.github/workflows/release.yml` 在推送 `v*` 标签（或手动 workflow_dispatch）时：

1. 运行 `:core:test`（75 个用例）；
2. 构建 `assembleArm64Release` 与 `assembleX64Release`；
3. 生成：
   - `KotHarness-<tag>-arm64.apk`
   - `KotHarness-<tag>-x64.apk`
   - `SHA256SUMS.txt`
4. 自动创建 GitHub Release 并上传以上文件。

发版命令：

```bash
git tag -a v1.0.0 -m "KotHarness v1.0.0"
git push origin main
git push origin v1.0.0
```

版本号由 workflow 从 tag 推导（`VERSION_NAME=1.0.0`、`VERSION_CODE=run_number`）。本地构建也可以用环境变量覆盖：

```bash
VERSION_NAME=1.0.0 VERSION_CODE=1 ./gradlew :android:assembleArm64Release
```

## 签名

默认情况下 Release 构建使用 Android debug keystore 签名（`android/build.gradle.kts` 里自动回退到 `debug` signingConfig），这样任何人 clone 后都能构建出可直接安装的 APK。

正式发布建议配置自己的 release keystore：

```bash
export KOTHARNESS_KEYSTORE=/path/to/kotharness-release.jks
export KOTHARNESS_KEYSTORE_PASSWORD=****
export KOTHARNESS_KEY_ALIAS=kotharness
export KOTHARNESS_KEY_PASSWORD=****
./gradlew :android:assembleArm64Release :android:assembleX64Release
```

GitHub Actions 里也可以配置以下 Repository Secrets，workflow 会自动解码 keystore 并用于签名（未配置时回退 debug 签名）：

| Secret | 说明 |
| --- | --- |
| `KOTHARNESS_KEYSTORE_BASE64` | release keystore 文件的 Base64（`base64 -w0 kotharness-release.jks`） |
| `KOTHARNESS_KEYSTORE_PASSWORD` | keystore 密码 |
| `KOTHARNESS_KEY_ALIAS` | 密钥别名 |
| `KOTHARNESS_KEY_PASSWORD` | 密钥密码 |

注意：keystore 与密码切勿提交进仓库。

## 本地手动发版

如果不在 Actions 中发版，可以本地构建并上传：

```bash
./gradlew :core:test :android:assembleArm64Release :android:assembleX64Release
mkdir -p dist
cp android/build/outputs/apk/arm64/release/android-arm64-release.apk dist/KotHarness-v1.0.0-arm64.apk
cp android/build/outputs/apk/x64/release/android-x64-release.apk dist/KotHarness-v1.0.0-x64.apk
(cd dist && sha256sum *.apk > SHA256SUMS.txt)
gh release create v1.0.0 dist/KotHarness-v1.0.0-arm64.apk dist/KotHarness-v1.0.0-x64.apk dist/SHA256SUMS.txt \
  --title "KotHarness v1.0.0" --notes-file CHANGELOG.md
```

## 发布检查清单

- [ ] `:core:test` 全部通过
- [ ] `CHANGELOG.md` 更新
- [ ] arm64 / x64 Release APK 安装启动验证
- [ ] `SHA256SUMS.txt` 与 release assets 一致
- [ ] README 下载链接/版本号无需硬编码（指向 latest release）
- [ ] 不提交 `local.properties`、keystore、API Key、`dist/`

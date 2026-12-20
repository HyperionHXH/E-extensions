# E-extensions

Personal Mihon/Suwayomi extension repository. It maintains E-Hentai/ExHentai, Komiic, and the recovered Super Hentais source.

## Mihon, Komikku, and ShinKu repository

Use one URL for all Hyperion-maintained extensions: E-Hentai/ExHentai, Komiic, and Super Hentais. All three use the same Hyperion release certificate. Third-party APKs from the separate aggregate repository retain their original signatures.

Current Mihon and Komikku versions use:

```text
https://raw.githubusercontent.com/HyperionHXH/E-extensions/repo/index.json
```

ShinKu uses the same `index.json` URL: it looks up the adjacent `repo.json` and `index.pb`. Older Mihon/Suwayomi builds can use the legacy index:

```text
https://raw.githubusercontent.com/HyperionHXH/E-extensions/repo/index.min.json
```

The `main` branch contains the reviewed source modules and build infrastructure. The `repo` branch contains published metadata and artifacts. APKs keep the same signing key between releases so Mihon can update an installed extension. The included GitHub Actions workflow separates the signing build from the repository-writing publish job.

Every push and pull request runs a tracked-file credential scan. Signing material is supplied only through GitHub Actions secrets and is never committed to either branch.

Super Hentais 1.6.2 changes from the historical certificate to the Hyperion release certificate. Android cannot install it over 1.6.1. Back up your library before migrating; the package name and manga source ID stay the same. E-Hentai and Hyperion Komiic do not change signatures.

## Full Hyperion catalog

```text
https://raw.githubusercontent.com/HyperionHXH/E-extensions/hyperion-full/index.json
```

This separate endpoint combines Hyperion-maintained releases with packages rebuilt from [Keiyoushi source](https://github.com/keiyoushi/extensions-source) and signed by Hyperion. Use the same URL in ShinKu, Mihon, and Komikku. This catalog has no legacy `index.min.json` endpoint. A weekly workflow checks for source updates and publishes after all build shards and signatures pass verification. It does not modify the [mixed-signature aggregate](https://github.com/HyperionHXH/Mihon-Extensions) or Keiyoushi releases.

Already-installed Keiyoushi packages cannot be overwritten with Hyperion builds because the signing certificates differ. Keep the original repository for those packages, or back up before migrating. The maintained-only and full Hyperion stores share a certificate; if ShinKu asks which store to keep, choose the full store to use both catalogs from one URL. Triomi on iOS follows the catalog link to its separate JavaScript rules; it does not install APKs.

## E-Hentai features

- Normal search and account favorites.
- **My watched tags** uses the selected mirror's authoritative `/watched` feed, the same endpoint used by JHenTai. The server applies the account's watched/hidden-tag rules and ordering; if the site returns an empty watched feed despite enabled tags in `/mytags`, the extension automatically falls back to batched watched-tag searches, applies hidden tags, and keeps newest galleries first.
- **JHenTai-style browsing controls** are available in the Mihon filter panel: site search, watched-feed keyword/date constraints, favorite saved/publication ordering, and four ranklist choices directly in **Browse source** (yesterday/month/year/all-time), plus category/rating/language switches and server-side filter bypasses. The date field uses `YYYY-MM-DD` and is sent as the site's `seek` cursor. The site search query is also applied when a non-search browse source is selected, so it can narrow favorites, watched results, and ranklists.
- Mihon now exposes the E-Hentai front page as **Latest** and the site's `/popular` feed as **Popular**; both retain the server's pagination cursor instead of sorting gallery IDs locally.
- Category, rating, language, page-count, expunged, and torrent filters.
- Gallery/page retries, request pacing, and optional image URL pre-resolution.

Mihon/Suwayomi/Komikku provide the reader UI, read history, progress, and download queue. An extension can provide gallery metadata, chapters, pages, filters, and image requests, but cannot replace those host-level screens or read their local history.

The extension API exposes only the host's fixed Popular, Latest, and Search entry points. Extra JHenTai pages such as Watched, Favorites, and Toplists are therefore exposed through the **Browse source** search filter; a source cannot add new top-level toolbar buttons or tabs.

The account favorites list is read from ExHentai so it remains available when E-Hentai's favorites endpoint returns a login redirect; gallery details/pages still use the selected mirror. If a mirror returns a temporary rate-limit page, the extension reports it instead of silently showing an empty result.

For Suwayomi with Clash, the browser session and the extension must use the same network exit. If the watched feed returns a login page while the same cookies work in the browser, set **Proxy URL** in the source settings to Clash's HTTP endpoint (usually `http://127.0.0.1:7890`) and restart Suwayomi. Leave it empty to inherit the application's proxy; HTTP(S) and SOCKS proxy URLs are supported.

## Login

Enter `ipb_member_id`, `ipb_pass_hash`, and `igneous` separately in the source settings. All values must come from the same browser session and network exit. ExHentai also requires account permission for that site.

No cookie value is stored in this repository or included in an APK.

## Komiic 登录

Komiic 的插件设置提供“登录状态”“图片额度 / 下载状态”和“验证登录状态”。邮箱和密码完整填写后自动验证，也可手动重新验证；只有官网 `account { id }` 查询确认账号会话后才显示“登录成功（官网已确认）”，旧 Cookie 或 HTTP 200 本身不会被当成登录成功。状态栏显示检查时间、图片已用额度以及登录过期、额度耗尽、网站拒绝、限流或网络失败等原因。凭据只保存在 Mihon/Suwayomi/Komikku 的本机私有设置中，不要提交到 GitHub；账号额度和权限仍由 Komiic 网站决定。

本机 Suwayomi 已验证游客状态、图片额度查询和章节下载；真实账号登录和手机 Komikku 界面尚未验证。

当前主分支版本：E-Hentai `1.6.37`、Komiic `1.6.13`、Super Hentais `1.6.1`。正式 APK/JAR 和校验清单只由 Actions 签名并发布到 `repo` 分支与 GitHub Releases。

## Build

```powershell
C:\Temp\gradle-9.7.0\bin\gradle.bat :src:en:ehentai:assembleRelease :src:en:ehentai:assembleDebug :src:en:ehentai:lintRelease --no-daemon
```

For Komiic local checks:

```powershell
$env:ANDROID_HOME = "C:\Android\sdk"
./gradlew.bat :src:zh:komiic:assembleDebug :src:zh:komiic:lintRelease --no-daemon
```

Artifacts are written under the corresponding source's `build/outputs` directories.

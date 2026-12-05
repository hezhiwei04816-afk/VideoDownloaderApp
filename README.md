# 轻下视频 (VideoDownloaderApp)

极简安卓视频下载器源码（支持 B站 / 抖音，支持解析并选择画质、自动合并 MP4、导入 Cookie）。

## 纯手机云端打包 APK 步骤（无需电脑）

1. 在手机浏览器打开 [GitHub](https://github.com)，登录并新建一个仓库（例如 `VideoDownloaderApp`）。
2. 将本压缩包内的所有文件上传到该仓库（保留 `.github/workflows/build-apk.yml` 目录结构；如果手机端用 Termux，解压后直接 `git push` 更方便）。
3. 打开仓库顶部的 **Actions** 标签页，点击 **Build Android APK** -> **Run workflow**（或推送后自动触发）。
4. 等待约 3~5 分钟编译完成，在最底部的 **Artifacts** 中下载 `VideoDownloader-APK`，解压后安装 `app-debug.apk` 即可。

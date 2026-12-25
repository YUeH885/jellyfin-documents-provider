# <img src="art/icon.png" width="28" height="28" alt=""> Jellyfin Documents Provider

在 Android 上通过系统文件选择器访问 [Jellyfin](https://jellyfin.org) 音乐库。支持存储访问框架（SAF）的播放器和文件管理器可以浏览服务器目录，按需读取原始音频文件。

## 连接播放器

在 Android 17 及以上版本上使用局域网 Jellyfin 服务器时，首次安装或升级后请先打开本应用，在系统弹窗中允许访问「附近的设备」。如果之前拒绝了授权，可在 **Home** 点权限提示，进入系统应用设置重新授权。仅连接公网服务器时无需此权限。

1. 在 **Home** 点 **+**，输入服务器地址。使用账号和密码时，点 **Test Server** 登录，再点 **Next**。也可以点 **Quick Connect**，在已登录的 Jellyfin 客户端中授权。
2. 勾选音乐库并点 **Save**。首次选库后，应用立即为该服务器建立索引。返回 **Home** 可查看曲目数。
3. 在椒盐音乐等播放器中添加文件夹。通过系统文件选择器打开以服务器名称显示的根目录，选择音乐目录并授权，再由播放器扫描。

**刷新索引和播放器扫描是两个独立操作。** 刷新只获取目录和歌曲信息。播放器扫描时会读取文件中的标签和内嵌封面，流量取决于它请求的字节范围。音乐库有变动时，先刷新索引，再在播放器中重新扫描。

## 文件路径

单台服务器直接使用 Jellyfin 返回的文件路径作为文档 ID，例如 `/Music/Artist/01. Song.flac`。同一服务器的多个音乐库共享目录树。缺少文件路径时，应用使用歌曲标题和音频格式生成文件名。

配置多台服务器时，文档 ID 会加上服务器编号，例如 `//2/Music/Artist/01. Song.flac`。从单台切换到多台或反向切换后，需要在播放器中重新选择目录并授权。

## 刷新与缓存

| 设置 | 可选值 | 默认值 |
| --- | --- | --- |
| Automatic refresh | 关闭、1 天、3 天、7 天 | 3 天 |
| Size limit | 1、2、5、10 GB | 2 GB |
| Expire after last access | 7、14、30、90 天 | 14 天 |

在 **Settings** 中调整这些选项。Android 在联网时安排定期刷新，省电策略可能推迟执行。关闭定期刷新后，首次选库仍会同步，也可以点 **Home** 顶部的刷新按钮。首次同步失败时最多重试两次。未完整获取的音乐库会保留原有索引。

应用通过 Jellyfin 的 `/Audio/{itemId}/stream?static=true` 接口按字节范围读取原始音频，保留文件内的标签和封面。

播放器连续读取 256 KiB 后，应用以单次连续范围请求最多向前预读 16 MiB，剩余缓冲不足 8 MiB 时补充。从连续读取开始计时，满 6 秒后收到顺序读取请求时，应用会按连续未缓存区间一次性缓存到文件末尾，跳过已缓存片段并减少服务端磁盘寻道次数。

跳转后重新计时并立即取消旧的预读请求。关闭播放文件会停止该次预读，保留已缓存的数据。播放器单独打开文件读取标签时，不会打断播放预读。再次打开已完整缓存的曲目时，播放器直接读取本地文件。

网络超时或响应中断时，从缺失的位置继续请求，每段最多重试两次。单次读取耗时达到 100 毫秒时，**Logs** 会记录读取位置和当时可用的缓冲量。

**Cache** 分别显示流式音频和内嵌元数据与封面的实际磁盘占用。应用每天检查过期音频缓存，超出上限时优先回收最久未使用的音频正文，但保留文件头尾的标签与内嵌封面以便重扫曲库和加载列表封面，不会自动清理；若服务端修改了音频文件，再次打开时会自动刷新缓存。**Clear audio cache** 仅清理音频正文并保留标签与封面，**Clear all cache** 会清空全部缓存（跳过使用中的文件并保留音乐库索引）。

锁屏后播放中断时，可在 **Settings → Background playback** 打开应用电池设置。在小米澎湃 OS 上，可将「省电策略」设为「无限制」。在 **Logs** 中可按级别筛选当前进程的日志。

## 本地构建

应用支持 Android 9 及以上版本。构建需要 JDK 17 及以上版本和 Android SDK Platform 37.1。用 `ANDROID_HOME` 或 `local.properties` 中的 `sdk.dir` 指定 SDK 路径。

```sh
./gradlew testDebugUnitTest assembleDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。构建签名发布包时，设置 `KEYSTORE_PATH`、`KEY_STORE_PASSWORD`、`KEY_ALIAS` 和 `KEY_PASSWORD`，再运行 `./gradlew assembleRelease`。产物位于 `app/build/outputs/apk/release/app-release.apk`。

修改 ObjectBox 实体后，先运行 `./gradlew :app:compileDebugKotlin`，再将生成的 [default.json](app/objectbox-models/default.json) 与实体改动一并提交。该文件记录实体和字段的唯一标识，重新生成标识可能导致已有数据库无法打开。

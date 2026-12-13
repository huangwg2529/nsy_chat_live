# 离线 Web 归档

- Windows 构建入口为 `scripts/build-offline-web.ps1`，将 Web 资源嵌入 `dist/replive-offline-web.exe`。
- EXE 在回环地址提供 Web 页面与聊天 API。默认从程序所在目录读取 `sqlite.db`，并读取同目录 `config.yaml` 的 `media_path_win` 作为媒体目录；缺少配置或媒体路径为空时回退到 `media/`。支持通过 `-db`、`-media` 和 `-port` 指定位置及端口，命令行参数优先。
- SQLite 以只读方式打开，启动时检查聊天表是否存在。图片、视频和头像使用本地 HTTP 地址，本地文件缺失时显示占位。视频支持分段读取。
- 在线程序在香港时间 2026-12-17 00:00 起停用普通聊天室、普通消息、关注资料和直播轮询。已运行的进程在下一轮执行前检查截止时间。Prime Chat 的定期同步和单次归档命令继续可用。

## 构建和运行

在仓库根目录运行以下命令。构建需要 Go、Bun 或 npm，以及 `replive-web/` 的源码。

```powershell
powershell -NoProfile -File scripts/build-offline-web.ps1
```

将生成的 EXE 放在 `sqlite.db` 和 `media/` 旁边，双击运行。服务启动后自动打开 [本地聊天页面](http://127.0.0.1:5174/)。也可以指定现有归档的位置，或传入 `-no-open` 仅启动服务。

```powershell
.\dist\replive-offline-web.exe -db .\sqlite.db -media .\media
```

离线 Web 提供普通聊天的房间切换、消息历史、日期定位、搜索及本地媒体查看。Prime Chat 使用在线程序归档。

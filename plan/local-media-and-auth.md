# 本地媒体与认证可用性

## 目标与范围

- 聊天图片和视频通过本地 Hertz 接口读取 SQLite 中保存的文件路径；浏览器不直接读取磁盘路径。
- 保留原始媒体 URL 作归档，展示不回退到上游。缺失文件返回 404 并在页面提示。
- 房间头像通过本地资料归档提供；匹配原始文件名或带日期前缀的归档文件，缺失时显示名字首字。
- 普通网络错误、500/502、空响应、协议解析失败不触发重新登录或进程退出。
- 认证失效不退出，保留本地查询与媒体服务。终端立即并每分钟提示本地重新认证入口。
- 首次启动没有 refresh token 时，自动发起配置的 Google/Twitter 登录。用户也可以从本地入口重试登录。

## 实现与验收

1. 聊天 DTO 增加本地媒体 URL，前端映射到本地接口。接口按消息 ID 查询文件，不接受任意磁盘路径；支持 Range、HEAD 和缓存协商。
2. 只有结构化的 HTTP 401 视为认证错误。业务接口 401 使 access token 失效；刷新接口连续 30 次 401 才标记需要重新认证，普通错误中断连续计数。无 refresh token 时直接标记待认证。
3. 认证失效保留 refresh token 和本地服务。后台轮询等待认证恢复，用户手动登录成功后替换内存 token 并恢复轮询。
4. 本地 HTTP 服务不等待上游同步。首次配置完成后，没有 refresh token 时自动发起登录，后台轮询等待 token 写入并装载。
5. 测试覆盖本地图片、视频 Range、缺文件、非法路径、401 阈值、普通错误不改变 token，以及认证恢复；运行无 CGO 后端测试、前端 lint/build 和全局构建。

## 使用方式

- 配置的 `media_path_win` / `media_path_linux` 应包含数据库引用的媒体文件；相对路径以程序工作目录为基准。
- 认证提醒入口为 `http://127.0.0.1:8888/api/auth/login`，手动点击按钮后，在后端所在电脑完成新打开的 Google/Twitter 登录。
- 登录失败可从入口重试。登录成功后后台同步无需重启即可恢复。
- 上游代理在 `config.yaml` 的 `proxy` 下配置 `host`、`port`。省略 `scheme` 时，第一次请求依次探测 SOCKS5、HTTPS 和 HTTP，并在进程内缓存成功识别的协议。也可通过 `scheme` 显式指定 `http`、`https`、`socks5` 或 `socks5h`。
- 未配置代理时，OAuth 和 Replive API 使用当前进程的 HTTP/HTTPS 代理环境变量。Windows 桌面代理可在 `config.yaml` 显式填写。
- Replive 上游 HTTP 单请求上限为 30 分钟，包含读取响应体。Prime Chat 的手动与定时同步共用 30 分钟的整轮上限。OAuth 登录使用独立的超时设置。

## 关键文件

`handler/chat_handler.go`、`handler/media_handler.go`、`rep_api/http.go`、`main.go`、`auth.go`、`service/worker.go`、前端 `fetch-data.ts`、`types/chat.ts`、`MessageBubble.tsx`。

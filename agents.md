# Agents 指南

本仓库包含两个相关应用：

- 仓库根目录是 Go/Hertz 后端：负责登录 Replive、同步 chat room/chat message/media 元数据到 SQLite，自动监听直播并录制视频，并提供本地 HTTP API。
- `replive-web/` 是 React/Vite 前端：负责渲染类似 Replive 的聊天页面。

所有 AI agent 在实现功能前必须先阅读 `plan/README.md`。除非用户明确变更范围，否则以 `plan/` 里的计划作为执行约束。

## 原始 app
本仓库基于原始 app 的解包 `C:\Users\hwg2529\soft\src\replive_app_unpack` 而做。

## 工作规则

- 修改前先看 `git status --short`，不要覆盖用户已有改动。
- 搜索文件和文本优先用 `rg` / `rg --files`。
- 手工改文件必须用 `apply_patch`。
- 不要执行破坏性命令，例如 `git reset --hard`、`git checkout --`、`rm`，除非用户明确要求。
- 后端默认保持无 CGO 构建，使用 `CGO_ENABLED=0`。
- 前端展示 chat 图片/视频时，不要新增本地媒体服务器路径。应直接使用 SQLite 里保存的原始 `image_url` / `video_url`，除非用户明确改变这个决定。
- 调用 replive 的 http 接口的工作方式是：基于解包明确proto协议、生成proto代码，参考已有的http请求复用 rep_api 的流程和使用proto生成的结构体进行调用。
- agent 工作时优先使用中文。

## 全局编译验证
```powershell
build_all.bat
```

## 后端结构

- SQLite schema 和 DB 访问在 `dal/`。
- HTTP handler 在 `handler/`。
- Replive API client 在 `rep_api/`。
- 同步 chat/live/media 的业务逻辑在 `service/`。
- `main.go` 负责启动流程、登录准备、DB 初始化、worker 启动和路由注册。
- 现有 chat handler 可复用：
  - `HandleGetChatRooms`
  - `HandleGetChatMessages`
  - 历史本地媒体 handler 仍存在，但一般不要使用它。

## 前端结构

- `replive-web/` 使用 React 19、Vite、Zustand、Tailwind/shadcn 风格组件、Biome 和 Bun。
- 主要聊天 UI 文件：
  - `replive-web/src/components/chat/ChatPage.tsx`
  - `replive-web/src/components/chat/ChatList.tsx`
  - `replive-web/src/components/chat/MessageBubble.tsx`
  - `replive-web/src/stores/chat-store.ts`
  - `replive-web/src/utils/fetch-data.ts`
  - `replive-web/src/types/chat.ts`
- 除非计划明确要求重设计，否则保持现有视觉风格。

## 验证命令

后端：

```bash
env GOCACHE=/private/tmp/replive-go-build CGO_ENABLED=0 /Users/bytedance/go/bin/go1.24.10 test ./...
env GOCACHE=/private/tmp/replive-go-build CGO_ENABLED=0 /Users/bytedance/go/bin/go1.24.10 build -o /private/tmp/replive-build-check .
```

前端：

```bash
cd replive-web
bun run lint
bun run build
```

如果因为本地工具缺失、沙箱限制或网络限制导致命令不能运行，需要在最终回复里明确说明。

## iOS 登录用户：设备连接电脑与 HTTPS 抓包

> 本节仅适用于需要使用 iOS Replive 登录并分析 iOS 登录请求的用户。其他登录方式（例如 Google、Twitter）或不需要抓包的用户不在此列，无需连接 iPad、安装证书或设置代理。

以下流程只用于用户本人设备和本地测试环境。不要把 Apple 登录 token、Replive token、Cookie、私钥或抓包文件上传到仓库或发送给他人。

### 1. 让 iPad 和电脑互通

1. 电脑和 iPad 接入同一个无线局域网。
2. 在 Windows 上查看电脑的局域网 IPv4 地址：

   ```powershell
   ipconfig
   ```

3. 启动 mitmproxy（默认端口为 `8080`）：

   ```powershell
   mitmdump --listen-host 0.0.0.0 --listen-port 8080 -w .\captures\ios-login.flow
   ```

4. 如果 Windows 防火墙弹窗，允许专用网络访问；不要把代理端口暴露到公网。
5. 在 iPad 的“设置 → Wi-Fi → 当前网络 → 配置代理 → 手动”中填写：
   - 服务器：电脑的局域网 IPv4 地址
   - 端口：`8080`

### 2. 安装并信任 mitmproxy CA

1. 保持 iPad 使用上述代理，在 Safari 打开 `http://mitm.it`。
2. 下载 iOS/iPadOS 证书配置描述文件。
3. 到“设置 → 通用 → VPN 与设备管理”中安装该描述文件。
4. 安装后还要到“设置 → 通用 → 关于本机 → 证书信任设置”，在“启用完全信任的根证书”中打开 mitmproxy 证书。
5. 如果“证书信任设置”里没有 mitmproxy，说明描述文件没有正确安装；重新打开 `http://mitm.it` 下载当前代理生成的证书，不要继续使用旧证书。

### 3. 验证代理是否可用

先用 Safari 打开 `https://example.com`，确认 mitmproxy 能看到 HTTPS 请求。再打开 Replive 测试普通接口。

- Safari 和普通 Replive 请求都失败：优先检查 Wi-Fi、电脑 IP、端口、防火墙和证书安装。
- Safari 能访问但 Replive 某个域名失败：可能是应用证书固定或 Apple 系统服务的特殊 TLS 校验。
- 此时不要反复切换 `--emudhra`；它不能替代 iOS 的完全信任设置，且可能让设备对证书链执行额外校验。

### 4. Apple 登录相关流量的处理

Apple 登录组件可能拒绝被代理解密。为了只观察 Replive API、让 Apple 服务直连，可以启动：

```powershell
mitmdump --listen-host 0.0.0.0 --listen-port 8080 `
  --ssl-insecure `
  --ignore-hosts '(^|\.)apple\.com(:443)?$|(^|\.)icloud\.com(:443)?$|(^|\.)facebook\.com(:443)?$' `
  -w .\captures\ios-login.flow
```

这样 Apple/iCloud/Facebook 域名不解密，`api.replive.com` 仍可记录。抓包日志中只应记录接口路径、方法和状态；展示或保存日志前必须脱敏。

### 5. 恢复设备网络

测试结束后，在 iPad 的 Wi-Fi 设置中将“配置代理”改回“关闭”，否则电脑关机或 mitmproxy 停止后，iPad 会表现为无法联网。

### 6. 证书固定的边界

如果系统服务或应用启用了证书固定，普通 CA 信任和 `--ssl-insecure` 都不能让它接受代理证书。此时只记录可直连的域名；不要为了绕过第三方应用保护而修改或分发应用。对于本项目，优先使用应用已经发出的 Replive API 请求来分析协议。

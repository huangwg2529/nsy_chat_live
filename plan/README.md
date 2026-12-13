# 计划索引

这个目录用于维护 AI agent 在本仓库里的执行计划。

## 当前活跃计划

- `prime-chat.md`：Prime Chat 的协议归档、独立 SQLite 表和 Android 离线阅读。
- `local-media-and-auth.md`：聊天本地媒体访问与认证失效后继续提供本地服务，认证提醒每分钟输出并提供手动登录入口。

- `../replive-android/README.md`：独立 Android 离线聊天重放，读取使用者提供的 SQLite 和媒体目录。

- `chat-ui-multi-room-cursor-translation.md`：Web 聊天的房间切换、游标分页和本地媒体接口。
- `offline-web.md`：只读归档浏览器、单 EXE 构建和在线同步的停用时间。

## 历史上下文

- `legacy-maintenance-login-plan.md`：从旧的根目录 `plan.md` 中整理出来的历史上下文，包括后端稳定性修复、登录行为、token 刷新失败处理、纯 Go SQLite、panic 日志等。
- 原始未跟踪的根目录 `plan.md` 仍保留在原位。除非用户要求，不要删除或覆盖。

## 执行策略

- 先读 `agents.md`。
- 再读当前活跃计划。
- 在用户确认本次计划前，不要开始实现 chat UI 相关代码。
- 如果需求范围变化，先更新对应计划文件，再继续实现。
- 实现过程中新增注释时优先使用中文。

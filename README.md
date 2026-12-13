# ScreenCapCoze-Android

安卓设备截屏采集 App —— 一键截图，自动上传到 foubow 素材库。

## 功能

- 📸 **快捷截图**：下拉控制中心一键截图，无需打开 App
- 🚀 **自动上传**：截图通过 foubow veFaaS 开放接口上传，方舟 AI 自动分析并回填标题/标签/摘要
- 📝 **备注写回**：上传后可填写备注，按素材 id 写回同一条记录（账号按 API Key 隔离）
- 🖼️ **本地相册**：截图同时保存到本机相册，附大图查看器与备注卡片
- 🔧 **简单配置**：只需填写一个 foubow API Key（fob_ 开头）

## 架构

| 组件 | 作用 |
|------|------|
| `ScreenCapTileService` | Quick Settings Tile（下拉控制中心按钮） |
| `ScreenCaptureService` | 前台服务，使用 MediaProjection 截图 |
| `FoubowUploader` | OkHttp 调用 veFaaS 开放接口（截图上传 + 备注写入） |
| `NoteCoordinator` | 协调「备注填写」与「上传返回素材 id」两个异步事件 |
| `MainActivity` | 首次授权 + 状态展示 |
| `SettingsActivity` | foubow API Key 配置 |

## 后端接口（veFaaS · 上海节点）

| 用途 | 接口 |
|------|------|
| 截图上传 | `POST /api/open/screenshot` |
| 备注写入 | `POST /api/open/material-note` |

- 网关：`https://sm42ps27mabdnv01fac5a.apigateway-cn-shanghai.volceapi.com`
- 鉴权：`Authorization: Bearer fob_<你的API Key>`
- 响应：同步 JSON `{ code, msg, data }`，`code=1` 为成功
- v1.14 起**已移除对 Coze 工作流 API 的全部依赖**；v1.13 及以前走 Coze `stream_run`

## 配置说明

1. 登录 foubow 网页 → 我的账户 → 获取 API Key（`fob_` 开头）
2. 打开 App → 「打开设置」→ 粘贴 API Key → 保存
3. 备注名选填，仅作本地标识（账号归属由 API Key 决定，无需填写邮箱）

## 构建与安装

### 前置条件
- Android Studio（推荐最新版）
- Android SDK 35（compileSdk）
- JDK 17
- ADB（Android Studio 自带）

### Android Studio
`File → Open → 选择项目目录` → Gradle sync → `Build → Build APK(s)`

### 命令行
```bash
./debug.sh run       # 构建 + 安装 + 启动
./debug.sh build     # 仅构建
./debug.sh devices   # 查看连接设备
./debug.sh log       # 查看日志
```

## 使用流程

1. 配置 foubow API Key
2. 授权截图权限（每次截图会弹系统确认框，Android 安全机制无法绕过）
3. 下拉控制中心，把「截图上传」Tile 加入快捷面板
4. 点击 Tile → 自动截图 → 上传 → 可填备注

## 注意事项

- **MediaProjection 授权**：每次截图前需用户确认，系统安全机制
- **前台服务通知**：截图过程显示通知栏提示
- **AI 分析降级**：方舟 AI 不可用时会保留默认填充，截图仍会成功保存，不丢失素材
- **仅个人使用**：未上架 Play Store，未做隐私政策等合规处理

## 依赖

- OkHttp 4.12.0（HTTP 请求）
- Kotlin Coroutines（异步处理）
- AndroidX（UI 组件）
- org.json（Android 内置）

## License

个人使用项目，无特殊 License 要求。

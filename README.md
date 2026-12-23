# ZWRT 管理（ZwrtManager）

针对 **ZWRT（ImmortalWrt / 中兴 ZXHN G7615AV5 等）光猫·路由器** 的 Android 手机端管理外壳：
把 LuCI 静态前端缓存在 APK 内秒开、一键登录拿到 `sysauth_http` Cookie 直接进后台，
并把远程访问做成 **公网 IPv6 直连 → Tailscale Funnel → Tailscale VPN** 的多级自动回退。

> 非官方项目，与 OpenWrt / ImmortalWrt / 中兴 / Tailscale 均无隶属关系；上游与致谢见 [CREDITS.md](CREDITS.md)。

## 下载安装

- **直接下载 APK**：[最新 Release](https://github.com/a14250/ZwrtManager/releases/latest) → `ZwrtManager-v1.3.4.apk`（约 2.5 MB，Android 7.0+，debug 签名，内置 LuCI 静态前端缓存）
- 仓库不提交二进制（`.gitignore` 排除 `*.apk`），每个版本的安装包都以 **Release 附件**形式发布。
- 安装后打开 App → 点「+ 添加设备」（或直接用预置模板）填写管理地址与账号密码；首次通过局域网或 Tailscale 登录后会自动从路由器导入 Funnel 地址与公网 IPv6。

## 特性

- **多设备档案**：名称 / 局域网地址 / Tailscale 地址 / 公网 IPv6 / 账号密码，全部只存本机（SharedPreferences）。
- **一键登录**：原生 `POST /cgi-bin/luci/`（`luci_username` / `luci_password`）→ 取 `sysauth_http` Cookie →
  写入 WebView 的 CookieManager → 直接打开 `/cgi-bin/luci/admin/status`；页面若仍出现登录表单会自动填表兜底。
- **本地静态缓存**：APK 内置（或运行时导出到 `assets/www/`）整套 LuCI 静态前端（CSS / JS / 图标 / 字体），
  `shouldInterceptRequest` 直接返回本地资产；只有 `/cgi-bin/luci/...` 动态页面与 RPC 走网络，提速省流。
- **多级远程通道（按顺序自动尝试，失败即回退）**
  1. **Wi-Fi 局域网**：`http://192.168.x.x`（仅连接 Wi-Fi 时探测，500ms 超时）
  2. **公网 IPv6 点对点直连**：运营商直达光猫本身，免中转、延迟最低；地址不通时经 Funnel 读取
     `/zwrt-node.txt` 自动刷新（宽带重拨换前缀后自愈）
  3. **Tailscale Funnel 公网 HTTPS**：免 VPN、免 Tailscale App；Funnel 地址不必写死，登录任一通道后
     自动从路由器发布的 `/zwrt-node.txt` 导入并存进本机档案（也支持长按卡片手动「自动导入远程配置」）
  4. **Tailscale VPN**：通过 Tailscale 官方 `AutomationActivity` Intent 在 App 内一键开/关 VPN，
     250ms 细粒度轮询隧道就绪；隧道僵死自动「断开重连」
- **快捷入口**：状态总览 / 无线 / 网络 / PON / FTTR / Mesh / 防火墙 / 系统 / 日志 / 终端 / 重启
  （路径在 ZWRT 25.12 的 G7615AV5 上逐条验证 200，其它机型可在 `MainActivity.CHIPS` 自行调整）。
- **Apple 风格深色 UI**：深色渐变背景 + 半透明描边卡片（类比液态玻璃）、触下 0.97 缩放、Ripple、触感反馈。
- 自签名 HTTPS 放行（局域网设备自签证书场景）。

## 连接流程（`MainActivity.openRouter`）

```
点击设备卡
  ├─ ① Wi-Fi 局域网可达？ ── 是 → POST login → 进入 LuCI（标题「局域网」）
  │
  ├─ ② 公网 IPv6 可达？（700ms） ── 是 → POST login → 进入 LuCI（标题「IPv6 直连」）
  │      不通 → 经 Funnel 拉 /zwrt-node.txt 取最新 IPv6 / Funnel 地址再试一次，成功则写回档案
  │
  ├─ ③ Tailscale Funnel 可达？（1.5s） ── 是 → POST login → 进入 LuCI（标题「远程」）
  │
  └─ ④ Tailscale VPN（装了 Tailscale 且档案有 100.x 地址）
         └ 自动发 CONNECT_VPN → 轮询隧道 → 可达后 POST login

登录成功（任意通道）→ 后台拉取 /zwrt-node.txt → 自动导入 Funnel 地址与最新 IPv6 并保存到本机档案
```

## 构建

要求：JDK 17、Gradle 8.13+、Android SDK（compileSdk 35 / build-tools 35.x）。无 AndroidX 依赖，纯 Java 程序化构建 UI。

```powershell
$env:JAVA_HOME   = "C:\path\to\jdk-17"
$env:ANDROID_HOME = "C:\path\to\android-sdk"
gradle --no-daemon assembleDebug
# 产物：app\build\outputs\apk\debug\app-debug.apk（minSdk 24 / Android 7.0+）
```

### 可选：开启本地静态缓存（assets/www）

仓库不包含第三方 LuCI 主题文件（见 `.gitignore` 与 `CREDITS.md`）。不带该目录也能正常构建与使用，只是静态资源走网络。
想要秒开，可从你自己的设备导出：

```powershell
.\tools\pull-www.ps1 -RouterHost 192.168.2.1 -User root
# 将设备 /www 下的 luci-static 等文件拉到 app\src\main\assets\www\
```

### 个性化默认值（可选）

首次安装的预置档案默认是空密码的模板，远程地址也都留空——**推荐不写死**：
只要路由器部署了 `docs/ROUTER_SETUP.md` 里的发布脚本，App 首次通过局域网或 Tailscale 登录后会自动把
`/zwrt-node.txt` 里的 Funnel 地址与公网 IPv6 导入档案，之后打开 App 就能自动走 IPv6 / Funnel。

也可以手动改 `MainActivity` 顶部三个常量作为兜底预置值：

```java
private static final String DEFAULT_REMOTE = "";   // 你的 Tailscale 100.x 地址
private static final String FUNNEL_BASE  = "";     // 你的 Funnel 地址 https://xxx.tailxxxx.ts.net
private static final String DEFAULT_IPV6  = "";    // 你光猫的公网 IPv6（会经 /zwrt-v6.txt 自动刷新）
```

设备端（装插件、Tailscale Funnel、防火墙放行 IPv6 80、发布 `/www/zwrt-v6.txt`）的完整步骤见
[docs/ROUTER_SETUP.md](docs/ROUTER_SETUP.md)，其中包含：
- ZWRT 25.12 的 `apk` 装插件方法（在线 / 离线 / 源切换 / 装完启用服务）
- Tailscale 安装、登录、`tailscale funnel --bg --yes 80` 授权与验证、常见报错
- 公网 IPv6 直连放行与地址自动刷新脚本

## 目录

```
app/src/main/java/com/hut/zwrt/
  MainActivity.java    # 首页（液态玻璃卡片 / VPN 胶囊 / 探测）+ WebView 外壳 + 多路径连接逻辑
  RouterStore.java     # 设备档案（SharedPreferences + JSON）
  LuciClient.java      # LuCI 登录 / Cookie 解析 / TCP 探测 / IPv6 规范化 / 小文本拉取
  LocalWebCache.java   # WebView 静态资源本地拦截（/luci-static/...）
app/src/main/assets/www/    # 可选：从设备导出的 LuCI 前端（不入库）
tools/pull-www.ps1          # 从路由器导出 /www 到 assets/www
docs/ROUTER_SETUP.md        # 路由器端：apk/opkg 装插件、Tailscale 登录、Funnel 配置、IPv6 直连
```

## 安全与免责

- 账号密码只保存在应用私有目录（本机明文，其它应用不可读），请自行做好手机锁屏与备份策略。
- **不要把真实密码 / Tailscale 地址 / IPv6 地址提交进 Git**；仓库里全部是占位空值。
- 走公网 IPv6 直连时为 HTTP 明文（局域网同样如此），仅建议用于自有设备；强烈建议给路由器管理账号设置强密码，
  或只在可信网络下开启 80 入站规则（详见 `docs/ROUTER_SETUP.md` 的收紧建议）。
- 仅用于本人拥有或已获授权的设备；因滥用、配置不当造成的风险由使用者自行承担。

## 许可

- App 自身源码与文档：**MIT**（见 [LICENSE](LICENSE)）。
- 上游组件、商标与第三方主题 / 固件：归各自作者所有，见 [CREDITS.md](CREDITS.md)。
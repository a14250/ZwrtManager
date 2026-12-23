# ZWRT 管理（ZwrtManager）

针对 **ZWRT（ImmortalWrt / 中兴 ZXHN G7615AV5 等）光猫·路由器** 的 Android 手机端管理外壳：
把 LuCI 静态前端缓存在 APK 内秒开、一键登录拿到 `sysauth_http` Cookie 直接进后台，
并把远程访问做成 **公网 IPv6 直连 → Tailscale Funnel → Tailscale VPN** 的多级自动回退。

> 非官方项目，与 OpenWrt / ImmortalWrt / 中兴 / Tailscale 均无隶属关系；上游与致谢见 [CREDITS.md](CREDITS.md)。

## 下载安装

- **ZWRT 管理 App**：`ZwrtManager-v1.3.4.apk`（约 2.5 MB，Android 7.0+，debug 签名，内置 LuCI 静态前端缓存）
  → [Release v1.3.4](https://github.com/a14250/ZwrtManager/releases/download/v1.3.4/ZwrtManager-v1.3.4.apk)
- **Tailscale Android 客户端**（可选，只有走第 ④ 级 Tailscale VPN 或需要登录授权 Funnel 时才需要）：
  `Tailscale-Android-1.106.7.apk`（约 103 MB，上游官方构建的原样转发，BSD-3-Clause，见 [CREDITS.md](CREDITS.md)）
  → [Release v1.3.4 附件](https://github.com/a14250/ZwrtManager/releases/download/v1.3.4/Tailscale-Android-1.106.7.apk)
  （也可从官方 [tailscale-android Releases](https://github.com/tailscale/tailscale-android/releases) 获取最新版）
- 仓库不提交二进制（`.gitignore` 排除 `*.apk`），安装包以 **Release 附件**形式发布，统一入口：[最新 Release](https://github.com/a14250/ZwrtManager/releases/latest)。

## 完整操作流程（从零到可用）

> 只在家里 Wi-Fi 用：装好 App → 添加设备填 `192.168.x.x` 和账号密码即可，下面第 1~4 步全部不需要。
> 需要 **出门在外也能连回光猫** 时按顺序做；详细命令、参数和排错表在 [docs/ROUTER_SETUP.md](docs/ROUTER_SETUP.md)。

### 0. 准备

- 手机安装 `ZwrtManager-v1.3.4.apk`（本仓库 Release）。
- 需要 Tailscale VPN 路径时，再安装 `Tailscale-Android-1.106.7.apk`（或官方最新版）并登录 Tailscale 账号。
- 路由器 SSH 登录（或 App 局域网登录后进「系统 → 终端」）：
  ```sh
  ssh root@192.168.2.1          # 改成你的光猫 LAN 地址
  cat /etc/openwrt_release      # 确认是 25.12（apk）还是旧版（opkg）
  df -h / /overlay              # overlay 建议剩余 > 40MB
  ```

### 1. 给光猫装插件（以 Tailscale 为例）

```sh
apk update
apk add tailscale               # 旧版固件：opkg update && opkg install tailscale
/etc/init.d/tailscale enable
/etc/init.d/tailscale start
```

- 软件源在 `/etc/apk/repositories.d/distfeeds.list`；源慢或报错可 `cp /etc/apk/repositories.d/distfeeds.list.bak /etc/apk/repositories.d/distfeeds.list && apk update`。
- 离线安装：下载架构匹配（G7615AV5 为 `aarch64_cortex-a53`）的包上传到 `/tmp/`，`apk add --allow-untrusted /tmp/xxx.apk`。
- 装完 LuCI 插件看不到菜单：`rm -rf /tmp/luci-indexcache* /tmp/luci-modulecache/ && /etc/init.d/uhttpd restart`。
- 完整说明（常用插件表、opkg 对照、卸载）见 [docs/ROUTER_SETUP.md 第一节](docs/ROUTER_SETUP.md)。

### 2. 登录 Tailscale（第 ④ 级 VPN 路径）

```sh
tailscale up
# 浏览器打开输出里的 https://login.tailscale.com/a/... 授权
tailscale status                # Connected 后记下 100.x.y.z（给 App 的「Tailscale 地址」用）
```

给光猫放行 UDP 41641 有助于打洞直连：

```sh
uci add firewall rule
uci set firewall.@rule[-1].name='Allow-Tailscale-41641'
uci set firewall.@rule[-1].src='wan'; uci set firewall.@rule[-1].proto='udp'
uci set firewall.@rule[-1].dest_port='41641'; uci set firewall.@rule[-1].target='ACCEPT'
uci commit firewall && /etc/init.d/firewall reload
```

### 3. 开启 Tailscale Funnel（第 ③ 级免 VPN 路径）

前置：已安装官方 Tailscale App 并登录**同一账号**。

1. 浏览器打开 <https://login.tailscale.com/admin/dns>，确认 **MagicDNS** 与 **HTTPS Certificates** 已开启。
2. 路由器上执行：
   ```sh
   tailscale funnel --yes --bg 80        # 把本机 LuCI 的 80 端口反代到公网 HTTPS
   tailscale funnel status               # 应看到 Funnel on 且 |-- / proxy http://127.0.0.1:80
   ```
   第一次会要求授权，按提示打开 `https://login.tailscale.com/f/funnel?node=...` 确认后再执行一次。
3. 手机切 4G/5G 验证：`curl -m 10 https://<主机名>.<tailnet>.ts.net/cgi-bin/luci/` 返回 `403` 即生效。
4. 关闭：`tailscale funnel reset`。常见报错见 [docs/ROUTER_SETUP.md 第三节](docs/ROUTER_SETUP.md)。

### 4. 公网 IPv6 直连 + 自动发布接入信息（第 ② 级最快路径，可选）

前提：路由器 WAN 口拿到了运营商公网 IPv6，`uhttpd` 监听 `[::]:80`（`uci show uhttpd | grep listen_http`）。

```sh
# 放行 WAN 侧 IPv6 TCP 80 入站
uci set firewall.allow_luci_v6=rule
uci set firewall.allow_luci_v6.name='Allow-LuCI-IPv6'
uci set firewall.allow_luci_v6.src='wan'; uci set firewall.allow_luci_v6.family='ipv6'
uci set firewall.allow_luci_v6.proto='tcp'; uci set firewall.allow_luci_v6.dest_port='80'
uci set firewall.allow_luci_v6.target='ACCEPT'
uci commit firewall && /etc/init.d/firewall reload
```

部署自动发布脚本（每分钟把 Funnel 域名与当前 IPv6 写进 `/www/zwrt-node.txt`，宽带重拨换前缀后自动自愈）：

```sh
# 完整脚本见 docs/ROUTER_SETUP.md 第四节，核心逻辑：
#   IFACE="phy1-sta0"   # 改成 ip -6 route 默认路由的实际 dev
#   ip -6 addr show dev $IFACE scope global  →  写 ipv6=...
#   tailscale funnel status | grep -oE 'https://...ts.net'  →  写 funnel=...
# 保存为 /usr/bin/zwrt-v6.sh 后：
chmod +x /usr/bin/zwrt-v6.sh && /usr/bin/zwrt-v6.sh
grep -q zwrt-v6.sh /etc/crontabs/root || echo '* * * * * /usr/bin/zwrt-v6.sh' >> /etc/crontabs/root
/etc/init.d/cron restart
# 检查：curl -s http://192.168.2.1/zwrt-node.txt
```

### 5. App 添加设备并自动导入

1. 手机连家里 Wi-Fi，打开 **ZWRT 管理** → 点「+ 添加设备」，填写：名称、局域网地址（如 `http://192.168.2.1`）、管理账号、密码；Tailscale 地址（`100.x.y.z`）与 Funnel 地址可先留空。
2. 点设备卡，走局域网登录成功；App 会在后台自动拉取路由器的 `/zwrt-node.txt`，把 **Funnel 地址与最新公网 IPv6** 存进档案（标题下方/状态区提示已导入）。
3. 也可以手动触发：**长按设备卡 →「自动导入远程配置（Funnel / IPv6）」**，App 会依次尝试本地地址、Tailscale 地址、IPv6、Funnel 任一可达入口读取。
4. 以后要改信息：长按设备卡 →「编辑档案」，可看到并修改 Funnel 地址、IPv6 等字段（均只存本机）。

### 6. 日常使用

打开 App 会自动探测设备状态，点卡片后按 **Wi-Fi 局域网 → 公网 IPv6 直连 → Tailscale Funnel → Tailscale VPN** 顺序自动选择最快可用通道，
登录成功提示会显示实际通道（如「IPv6 直连已连接 · 0.2s」），页面静态资源全部走 APK 内置本地缓存。
若宽带重拨换了 IPv6 前缀：App 会经 Funnel / 局域网重新拉取 `/zwrt-node.txt` 自动刷新地址，无需手动改档案。

### 7. 安全提醒

- 给光猫 / LuCI 管理账号设强密码，不要使用默认密码；不要把真实密码、Tailscale 地址、IPv6、域名写进 Git。
- 公网 IPv6 直连是 HTTP 明文；不需要远程时执行 `uci delete firewall.allow_luci_v6 && uci commit firewall && /etc/init.d/firewall reload` 与 `tailscale funnel reset` 即可关闭入口。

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
private static final String DEFAULT_FUNNEL = "";   // 你的 Funnel 地址 https://xxx.tailxxxx.ts.net
private static final String DEFAULT_IPV6   = "";   // 你光猫的公网 IPv6（会经 /zwrt-node.txt 自动刷新）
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
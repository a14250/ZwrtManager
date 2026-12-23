# 路由器端配置指南（ZWRT / ImmortalWrt 25.12）

> 适用对象：`ZWRT 25.12-SNAPSHOT`（实测机型 ZXHN G7615AV5，target `zte/zx279133`，架构 `aarch64_cortex-a53`）。
> 旧的 24.x / 23.x ImmortalWrt / OpenWrt 使用 `opkg`，下文对应处会单独标注。
> **只用局域网访问不需要做本文任何一步**，直接在 App 里填 `192.168.x.x` 和账号密码即可。

登录方式（任选其一）：

```sh
ssh root@192.168.2.1          # 光猫 LAN 侧（或你实际的管理地址）
# 或 App 一键登录后：系统 → 终端（ttyd）直接在网页里敲命令
```

先确认自己的系统信息：

```sh
cat /etc/openwrt_release     # 看 DISTRIB_RELEASE 和 DISTRIB_ARCH
which apk opkg               # 25.12+ 是 apk；旧版是 opkg
df -h / /overlay             # 装插件前看剩余空间（Tailscale 解包后约 27MB，建议 overlay 留 >40MB）
```

---

## 一、给 ZWRT 装插件的方法

ZWRT / ImmortalWrt 的「插件」就是标准 OpenWrt 软件包（`.apk` 或 `.ipk`）：

- **LuCI 页面插件**（主题、厂商状态页、应用）：包名一般 `luci-app-xxx` / `luci-theme-xxx`，装完刷新 LuCI 即可看到；
- **后台服务插件**（如 `tailscale`、`ddns-scripts`、`ttyd`）：装完还要启用并启动对应 init 服务。

### 1. 在线安装（推荐，apk 系统）

```sh
apk update                              # 刷新软件源索引
apk search luci-theme-argon             # 搜包（也可直接猜包名）
apk add luci-theme-argon                # 安装（会自动带上依赖）
apk add tailscale                       # 例：安装 Tailscale（依赖 ca-bundle、kmod-tun）
apk info | grep tailscale               # 确认已装
```

- 软件源在 `/etc/apk/repositories.d/distfeeds.list`（`base / luci / packages / routing / telephony / third` 六个 feed），
  原厂默认指向 ImmortalWrt snapshot 的国内镜像（如 `mirrors.vsean.net`），原始源备份在 `distfeeds.list.bak`。
  如果 `apk update` 报错或太慢，换成备份里的官方源：

  ```sh
  cp /etc/apk/repositories.d/distfeeds.list.bak /etc/apk/repositories.d/distfeeds.list
  apk update
  ```

- 想加第三方源：写进 `/etc/apk/repositories.d/customfeeds.list`（每行一个 `packages.adb` 地址），再 `apk update`。
- 旧版固件（opkg）把上面命令换成：

  ```sh
  opkg update && opkg install luci-theme-argon
  ```

### 2. 离线安装（没网 / 源里没有该包时）

去 [ImmortalWrt 下载站](https://downloads.immortalwrt.org/releases/) 或 [OpenWrt 包仓库](https://downloads.openwrt.org/)
下载**架构匹配**的包（G7615AV5 是 `aarch64_cortex-a53`，版本要对应 25.12-SNAPSHOT；不要拿错架构或不同大版本，依赖会打架）：

```sh
# 电脑上传：scp xxx.apk root@192.168.2.1:/tmp/
apk add --allow-untrusted /tmp/xxx.apk          # apk 系统
opkg install /tmp/xxx.ipk                       # opkg 系统
```

### 3. 装完生效

```sh
/etc/init.d/<服务名> enable      # 开机自启（后台服务类插件，如 tailscale、ttyd）
/etc/init.d/<服务名> start       # 立即启动
rm -rf /tmp/luci-indexcache* /tmp/luci-modulecache/ && /etc/init.d/uhttpd restart   # 刷新 LuCI 菜单/主题缓存
```

LuCI 页面没出现新菜单时，Ctrl+F5 强刷或把 LuCI 主题切回默认再切回来。

### 4. 常用插件示例

| 需求 | 包名 | 说明 |
| --- | --- | --- |
| 远程组网 / Funnel（本 App 用） | `tailscale` | 需 `ca-bundle`、`kmod-tun`，见第二节 |
| 网页终端（App 快捷入口「终端」） | `ttyd` | LuCI 已有 `admin/system/ttyd` 入口的固件一般已装 |
| Web 管理界面主题 | `luci-theme-argon` 等 | 已内置在多数 ZWRT 固件里 |
| 网页管理后台本体 | `luci` / `uhttpd` | 本 App 依赖的 LuCI 登录协议 |

卸载：`apk del <包名>`（或 `opkg remove <包名>`）。

---

## 二、安装并登录 Tailscale（④ VPN 路径）

```sh
apk update
apk add tailscale
/etc/init.d/tailscale enable
/etc/init.d/tailscale start
tailscale up
```

1. `tailscale up` 会输出一条授权链接（`https://login.tailscale.com/a/...`），在浏览器打开并登录你的 Tailscale 账号确认。
2. 完成后 `tailscale status` 能看到本机节点及 `100.x.y.z` 地址，`tailscale ip -4` 输出的就是 App 里「远程地址」要填的值。
3. 可选：向手机下发 Lan 网段路由（App 用不到，但能直接用 100.x 访问内网）：

   ```sh
   tailscale up --advertise-routes=192.168.2.0/24 --accept-dns=false
   # 然后去 Tailscale 管理后台 Machines → 该节点 → Edit route settings 勾选子网
   ```

4. 路由器在上游 NAT 后面时，放行 UDP 41641 有助于打洞直连（走中继也能用，只是慢）：

   ```sh
   uci add firewall rule
   uci set firewall.@rule[-1].name='Allow-Tailscale-41641'
   uci set firewall.@rule[-1].src='wan'
   uci set firewall.@rule[-1].proto='udp'
   uci set firewall.@rule[-1].dest_port='41641'
   uci set firewall.@rule[-1].target='ACCEPT'
   uci commit firewall && /etc/init.d/firewall reload
   ```

手机端只需安装**官方 Tailscale App** 并登录同一账号。本 App 通过官方 `AutomationActivity`
（`com.tailscale.ipn.CONNECT_VPN` / `DISCONNECT_VPN`）在应用内一键开/关 VPN，不需要重编译合并客户端。

---

## 三、配置 Tailscale Funnel（③ 免 VPN 的 HTTPS 路径）

Funnel = Tailscale 把本机某个端口**反向代理到公网 HTTPS**，手机不用装 VPN、不用连 Tailscale 也能打开 LuCI。
它是 App 里「IPv6 不通时的兜底通道」，请求会经 Tailscale 出口节点中转，动态页约 2–4 秒、大请求可能到 10 秒级。

### 前置条件

1. Tailscale ≥ 1.38（本文 1.106.4 满足），且 `tailscale status` 已 Connected。
2. **Tailscale 管理后台已启用 HTTPS 证书**：登录 <https://login.tailscale.com/admin/dns>，DNS 页面确认
   「HTTPS Certificates」是开启的（新 tailnet 默认开；没开就点 Enable）。
3. 有可用的 MagicDNS 域名（同上页面「MagicDNS」开启），节点域名为 `<主机名>.<tailnet>.ts.net`。

### 首次开启（需要浏览器授权一次）

```sh
tailscale funnel --yes --bg 80
```

- 第一次运行 Funnel 时，路由器会提示需要授权并给出类似 `https://login.tailscale.com/f/funnel?node=XXXXXXXX` 的链接；
  **复制链接到电脑/手机浏览器打开并确认**（给这个 tailnet 开通 Funnel 能力），然后再执行一次上面的命令。
- `--bg` 表示后台常驻并把配置写进 tailscaled 状态，路由器重启后仍然生效；`--yes` 跳过确认提示。
- `80` 是光猫 LuCI（uhttpd）本地监听的端口，Funnel 默认代理到 `http://127.0.0.1:80`。

> 提示：在 SSH 交互终端里直接敲命令，别用管道/脚本阻塞读取输出；如果终端卡住没输出，Ctrl+C 后改用
> `tailscale funnel status` 查看结果。

### 验证

```sh
tailscale funnel status
# 期望看到类似：
#   # Funnel on:
#   #     - https://<主机名>.<tailnet>.ts.net
#   https://<主机名>.<tailnet>.ts.net (Funnel on)
#   |-- / proxy http://127.0.0.1:80
```

外部网络（手机 4G/5G）执行：

```sh
curl -sS -m 10 -o /dev/null -w "%{http_code} %{time_total}s\n" https://<主机名>.<tailnet>.ts.net/cgi-bin/luci/
# 返回 403（未登录的 LuCI 响应）即生效
```

然后**不需要改代码**：App 在首次通过任意通道（局域网 / Tailscale）登录后会自动从 `/zwrt-node.txt` 读取并保存这个 Funnel 域名
（也可长按设备卡 →「自动导入远程配置（Funnel / IPv6）」，或在「编辑档案」里手动填「Funnel 地址」字段）。
之后 App 打开时探测到该域名可达会显示「远程在线（Funnel 直连 · 免 VPN）」，连接时标题显示「远程」。

### 管理 / 关闭

```sh
tailscale funnel status     # 查看当前转发配置
tailscale funnel reset      # 清空所有 Funnel / Serve 配置（关闭公网入口）
```

### 常见报错

| 现象 | 原因与处理 |
| --- | --- |
| `Funnel not available; HTTPS is not enabled in your tailnet` | 后台未开启 HTTPS Certificates：去 admin/dns 打开，等 1–2 分钟重试 |
| `Funnel not available; enable Funnel in the admin panel` / 要求打开 `login.tailscale.com/f/funnel` | 需要先用浏览器完成 Funnel 授权（见上） |
| `403` 之外返回 `502` / 空响应 | 本机 80 没在监听：`netstat -ltn \| grep :80`，检查 `/etc/init.d/uhttpd status` |
| 打开的是 LuCI 但样式/JS 走很久 | Funnel 带宽低（~50KB/s），正常；App 已把静态资源打进本地缓存，只动态页走网络 |
| 重拨 / 重启后 Funnel 掉了 | `tailscale funnel status` 确认；必要时重新 `tailscale funnel --bg --yes 80`（`--bg` 一般会持久保留） |

---

## 四、公网 IPv6 点对点直连（② 最快路径，可选）

前提：光猫（或上游路由）给路由器 WAN 口分配了公网 IPv6（`ip -6 addr` 能看到运营商分配的全局单播地址（非 `fe80::` 链路本地、非 `fc`/`fd` ULA），
默认路由 dev 为 WAN 口，如 `phy1-sta0`），且 `uhttpd` 监听 `[::]:80`（`uci show uhttpd | grep listen_http`，
OpenWrt 默认 `0.0.0.0:80 '[::]:80'`）。

放行 WAN 侧 IPv6 TCP 80 入站（其它入站保持默认拒绝）：

```sh
uci set firewall.allow_luci_v6=rule
uci set firewall.allow_luci_v6.name='Allow-LuCI-IPv6'
uci set firewall.allow_luci_v6.src='wan'
uci set firewall.allow_luci_v6.family='ipv6'
uci set firewall.allow_luci_v6.proto='tcp'
uci set firewall.allow_luci_v6.dest_port='80'
uci set firewall.allow_luci_v6.target='ACCEPT'
uci commit firewall && /etc/init.d/firewall reload
```

> HTTPS 说明：uhttpd 自带 TLS 在部分固件上与客户端握手不稳定（实测约 3/8 成功），因此推荐直接 HTTP 80；
> 若坚持 HTTPS，可另用 `nginx` 或 `tailscale serve` 终止 TLS。

### 接入信息自动发布与 App 自动导入：`/www/zwrt-node.txt`

App 不需要把 Funnel 域名 / IPv6 地址写死在代码里：路由器每分钟把当前**接入信息**写进 Web 根目录的 `/www/zwrt-node.txt`：

```
funnel=https://<主机名>.<tailnet>.ts.net
ipv6=<WAN 口全局 IPv6 1>
ipv6=<WAN 口全局 IPv6 2>
```

App 在以下时机会读取它并写回本机档案（之后打开 App 直接走对应通道）：
- 通过**任意通道**（局域网 / Tailscale / IPv6 / Funnel）登录成功后，后台静默拉取一次；
- 首页探测到在线（局域网 / IPv6 / Funnel）时自动同步（60 秒节流）；
- 长按设备卡 →「自动导入远程配置（Funnel / IPv6）」手动触发一次。

部署脚本 + 每分钟 cron（家里的宽带重拨换 IPv6 前缀、或重新开了 Funnel 后都会自动同步）：

```sh
cat > /usr/bin/zwrt-v6.sh <<'EOF'
#!/bin/sh
# 发布本机远程接入信息：/www/zwrt-node.txt（funnel= / ipv6=，供 App 自动导入）与 /www/zwrt-v6.txt（兼容旧版）
IFACE="phy1-sta0"
V6=$(ip -6 addr show dev "$IFACE" scope global 2>/dev/null | awk '/inet6/ && !/fe80/ {sub(/\/.*/,"",$2); print $2}')
FUNNEL=$(tailscale funnel status 2>/dev/null | grep -oE 'https://[A-Za-z0-9._-]+\.ts\.net' | head -n 1)
T=/www/zwrt-node.txt.tmp
{
  echo "funnel=$FUNNEL"
  for a in $V6; do echo "ipv6=$a"; done
} > "$T"
mv "$T" /www/zwrt-node.txt
T2=/www/zwrt-v6.txt.tmp
if [ -n "$V6" ]; then echo "$V6" > "$T2"; mv "$T2" /www/zwrt-v6.txt; else rm -f "$T2"; fi
EOF
chmod +x /usr/bin/zwrt-v6.sh && /usr/bin/zwrt-v6.sh
grep -q zwrt-v6.sh /etc/crontabs/root || echo '* * * * * /usr/bin/zwrt-v6.sh' >> /etc/crontabs/root
/etc/init.d/cron restart
```

- 把 `IFACE` 换成你路由器实际拿到公网 IPv6 的 WAN 接口名（`ip -6 route` 默认路由的 `dev`）。
- 只开局域网 / 只走 Tailscale VPN 也能用（首次登录后会自动导入 Funnel 地址与 IPv6，下次打开 App 就会优先尝试直连/Funnel）。
- 只要 IP 直连、不想要 Funnel 也可以，脚本里 `funnel=` 为空即可，App 会跳过 Funnel 直接走 IPv6。
- 该自动导入依赖上述脚本已部署；公网不可用时 App 仍会自动回退到 Funnel 或 Tailscale VPN。

### 验证

```sh
# 手机开 4G/5G（关 Wi-Fi），浏览器打开 http://[你的IPv6]/cgi-bin/luci/
# 或任意有 IPv6 的公网主机：
curl -6 -m 5 -o /dev/null -w "%{http_code} %{time_connect}\n" "http://[你的IPv6]/cgi-bin/luci/"
```

返回 403 / 302 即打通。App 里点设备卡成功时 toast 会显示「IPv6 直连已连接 · 0.2s」。

---

## 五、安全收紧建议

- 给 root / LuCI 管理账号设置**强密码**，并在 App 档案里同步更新。
- 不需要远程时删掉规则即可：

  ```sh
  uci delete firewall.allow_luci_v6 && uci commit firewall && /etc/init.d/firewall reload
  tailscale funnel reset
  ```

- 出口 IPv6 前缀固定时，可给 `allow_luci_v6` 再加 `src_ip` 限定来源；或者干脆不开放公网 80，只用 Tailscale（④）。
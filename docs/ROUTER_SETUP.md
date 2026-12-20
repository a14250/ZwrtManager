# 路由器端配置（可选，配合 App 的多级直连）

以下步骤在 ZWRT / ImmortalWrt（实测 ZXHN G7615AV5，ZWRT 25.12-SNAPSHOT）上用 root SSH 完成。
**只有需要远程（外网）访问时才需要做**，只用局域网请直接跳过。

## 1. Tailscale（④ VPN 路径）

```sh
opkg update && opkg install tailscale   # 或对应 apk 源
tailscale up --advertise-routes=192.168.2.0/24 --accept-dns=false
# 浏览器打开输出里的授权链接完成登录，节点会获得 100.x.y.z 地址
```

- App 通过官方 `AutomationActivity`（action `com.tailscale.ipn.CONNECT_VPN` / `DISCONNECT_VPN`）开/关手机端 VPN，
  因此手机上装官方 Tailscale App 即可，无需合并重编译。
- 若路由器位于上游 NAT 后且入站 UDP 被拦，Tailscale 会走 DERP 中继（较慢），但可用；放行 UDP 41641 有助于打洞：

```sh
uci add firewall rule
uci set firewall.@rule[-1].name='Allow-Tailscale-41641'
uci set firewall.@rule[-1].src='wan'
uci set firewall.@rule[-1].proto='udp'
uci set firewall.@rule[-1].dest_port='41641'
uci set firewall.@rule[-1].target='ACCEPT'
uci commit firewall && /etc/init.d/firewall reload
```

## 2. Tailscale Funnel（③ 免 VPN 的 HTTPS 路径）

```sh
tailscale funnel --bg --yes 80
tailscale funnel status       # 应看到 https://<节点>.<tailnet>.ts.net/  -> proxy http://127.0.0.1:80
```

把它填进 App 的 `FUNNEL_BASE` 常量（`MainActivity.java`）。
Funnel 请求会经 Tailscale 的出口节点中转，动态页大约 2–4 秒、大请求可到 10 秒级，属于兜底通道。

## 3. 公网 IPv6 点对点直连（② 最快路径）

前提：光猫（或上游路由）能给路由器的 WAN 口分配到公网 IPv6（`ip -6 addr` 里能看到 `240e:` / `2408:` 等全局地址），
且 `uhttpd` 监听在 `[::]:80`（OpenWrt 默认 `0.0.0.0:80 [::]:80`，可用 `uci show uhttpd | grep listen_http` 确认）。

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
> 若坚持 HTTPS 可换用 `nginx`/`tailscaled serve` 终止 TLS。

### 公网 IPv6 变动自愈：`/www/zwrt-v6.txt`

家用宽带重拨后 IPv6 前缀会变。部署下面脚本 + 每分钟 cron，把当前 WAN 口全局 IPv6 写进 Web 根目录：

```sh
cat > /usr/bin/zwrt-v6.sh <<'EOF'
#!/bin/sh
T=/www/zwrt-v6.txt.tmp
ip -6 addr show dev phy1-sta0 scope global 2>/dev/null | awk '/inet6/ && !/fe80/ {sub(/\/.*/,"",$2); print $2}' > "$T"
if [ -s "$T" ]; then mv "$T" /www/zwrt-v6.txt; else rm -f "$T"; fi
EOF
chmod +x /usr/bin/zwrt-v6.sh && /usr/bin/zwrt-v6.sh
grep -q zwrt-v6.sh /etc/crontabs/root || echo '* * * * * /usr/bin/zwrt-v6.sh' >> /etc/crontabs/root
/etc/init.d/cron restart
```

- `phy1-sta0` 换成你路由器实际拿到公网 IPv6 的 WAN 接口名（`ip -6 route` 默认路由的 dev）。
- App 在 IPv6 直连失败时会通过 Funnel 访问 `<FUNNEL_BASE>/zwrt-v6.txt` 拿最新地址重试，成功后写回本机档案。

### 验证（任选其一）

```sh
# 1) 手机开 4G/5G（关 Wi-Fi），浏览器打开 http://[你的IPv6]/cgi-bin/luci/
# 2) 任意有 IPv6 的公网主机：
curl -6 -m 5 -o /dev/null -w "%{http_code} %{time_connect}\n" "http://[你的IPv6]/cgi-bin/luci/"
```

能返回 403 / 302（LuCI 未登录响应）即表示入站打通。

## 4. 安全收紧建议

- 给 root / LuCI 管理账号设置**强密码**（App 里改完档案即可）。
- 不需要远程时，直接删除上面规则即可：`uci delete firewall.allow_luci_v6 && uci commit firewall && /etc/init.d/firewall reload`。
- 若你的出口 IPv6 前缀固定，可把 `family='ipv6'` 的规则再加 `src_ip` 限定来源；或改用 Tailscale 访问（④）而不开放公网端口。
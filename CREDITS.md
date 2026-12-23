# 上游与致谢 / Upstream & Credits

ZWRT 管理（ZWRT Manager）是独立编写的 Android 客户端，不是任何项目的官方客户端。
它依赖 / 兼容 / 引用了以下上游项目与组件，特此标明出处与版权归属：

| 上游 / 组件 | 作者 / 组织 | 关系 | 许可 |
| --- | --- | --- | --- |
| [OpenWrt · LuCI](https://github.com/openwrt/luci) | OpenWrt Project | 被管理的 Web 后台（页面路径、`/cgi-bin/luci` 登录协议、`/luci-static` 前端） | Apache-2.0 |
| [luci-theme-argon](https://github.com/jerrykuku/luci-theme-argon) | jerrykuku | LuCI 主题（运行时从设备 `/www` 抓到本机缓存，**不随本仓库分发**） | Apache-2.0 |
| [Tailscale](https://github.com/tailscale/tailscale) / [tailscale-android](https://github.com/tailscale/tailscale-android) | Tailscale Inc. | 远程组网 / Funnel 公网入口；本 App 只通过其公开的 `AutomationActivity` Intent 开/关 VPN，**不内嵌、不修改**其代码。Release 中另附一份未修改的官方 Android 安装包（`Tailscale-Android-1.106.7.apk`，版权归 Tailscale Inc. 所有，BSD-3-Clause）方便获取，非本项目产物 | BSD-3-Clause |
| [ImmortalWrt](https://github.com/immortalwrt/immortalwrt) / ZWRT 固件 | ImmortalWrt / 中兴 ZTE（ZXHN G7615AV5） | 目标设备系统与厂商插件（PON / FTTR / Mesh 页面） | 各自许可 |
| [Android Open Source Project](https://source.android.com/) | Google / AOSP | 运行平台（WebView、VpnService、ConnectivityManager 等） | Apache-2.0 |

## 与上游的边界

- 本仓库 **不包含** 任何 LuCI / Argon 主题的静态文件。`app/src/main/assets/www/` 被 `.gitignore` 排除；
  需要本地缓存功能时，用 `tools/pull-www.ps1` 从你自己的设备导出到该目录（仅限已获授权的设备）。
- 本仓库 **不包含** Tailscale 客户端源码或任何 AAR / 二进制（仅 Release 附件提供未修改的官方 `tailscale-android` 安装包）。App 只负责发 Intent 调起官方 Tailscale App。
- 本仓库 **不包含** 任何设备固件、厂商闭源插件。

## 设备端（路由器）侧用到的开源命令

- `tailscale` CLI（Tailscale Inc.，BSD-3-Clause）——`tailscale funnel` / `tailscale up`
- `uci` / `fw4` / `uhttpd` / `crond`（OpenWrt，GPL-2.0 等）——防火墙放行、定时发布 IPv6 地址等，见 `docs/ROUTER_SETUP.md`
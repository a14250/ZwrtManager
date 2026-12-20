package com.hut.zwrt;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * ZWRT 管理 —— ZWRT(ImmortalWrt) 光猫 / 路由器的手机端管理外壳。
 *
 *  - 设备列表：多个光猫档案（名称 / 地址 / 账号 / 密码），全部保存在本机。
 *  - 一键登录：原生 POST /cgi-bin/luci/ 取 sysauth_http cookie 写入 WebView，
 *    直接进入后台；失败时退回登录页（页面里若出现登录表单会再自动填空提交一次）。
 *  - WebView 承载 LuCI 全部页面，顶部快捷入口直达常用页（状态/无线/PON/FTTR/Mesh/系统…）。
 */
public class MainActivity extends Activity {

    private static final int C_BG = 0xFF0A0E0D;
    private static final int C_CARD = 0x17FFFFFF;
    private static final int C_CARD_STROKE = 0x26FFFFFF;
    private static final int C_CHIP = 0x1AFFFFFF;
    private static final int C_ACCENT = 0xFF93D4B2;
    private static final int C_TEXT = 0xFFF2F5F4;
    private static final int C_SUB = 0xFF93A19B;
    private static final int C_BAD = 0xFFE58B8B;

    /** 快捷入口：LuCI 页面路径（已在本机 G7615AV5 / ZWRT 25.12 上逐条验证 200） */
    private static final String[][] CHIPS = {
            {"状态总览", "admin/status"},
            {"无线", "admin/network/wireless"},
            {"网络", "admin/network/network"},
            {"PON", "admin/network/zte-pon/status"},
            {"FTTR", "admin/network/zte-fttr/optical"},
            {"Mesh", "admin/network/zte-mesh/overview"},
            {"防火墙", "admin/network/firewall"},
            {"系统", "admin/system/system"},
            {"日志", "admin/status/logs"},
            {"终端", "admin/system/ttyd"},
            {"重启", "admin/system/reboot"},
    };

    private static final String TS_PKG = "com.tailscale.ipn";
    private static final String TS_APK_URL = "https://pkgs.tailscale.com/stable/";
    /** 预置的这台 G7615AV5 的 Tailscale 远程地址 */
    private static final String DEFAULT_REMOTE = ""; // 改成你自己的 Tailscale IP（Tailscale 100.x 地址）
    /** Tailscale Funnel 公网 HTTPS 入口（在路由器上 tailscale funnel 80 开启后生效）：免 VPN、免 Tailscale App 直连管理页。
     *  这里只作为首次预置/兜底；实际以档案里保存的 funnelBase 为准，可由路由器 /zwrt-node.txt 自动导入或手动编辑。 */
    private static final String DEFAULT_FUNNEL = ""; // 可选：改成你自己的 Funnel 地址（推荐留空，登录后自动从路由器导入）
    /** 这台 G7615AV5 的公网 IPv6（运营商直接路由到光猫本身，免中转、延迟最低） */
    private static final String DEFAULT_IPV6 = ""; // 可选：改成你自己光猫的公网 IPv6（推荐留空，登录后自动导入）
    /** 路由器每分钟发布到 /www/zwrt-node.txt 的接入信息：funnel=… / ipv6=…（App 登录任一通道后自动导入） */
    private static final String NODE_INFO_FILE = "/zwrt-node.txt";
    /** 兼容旧版路由脚本的纯 IPv6 列表文件 */
    private static final String V6_FILE = "/zwrt-v6.txt";
    private volatile boolean funnelAlive = false;
    private volatile boolean v6Alive = false;

    private RouterStore store;
    private final List<RouterStore.Router> routers = new ArrayList<>();
    private final Map<Long, TextView> statusViews = new HashMap<>();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private LinearLayout homeScreen;
    private LinearLayout cardsBox;
    private LinearLayout webScreen;
    private LinearLayout loadingBar;
    private WebView webView;
    private TextView toolbarTitle;
    private TextView vpnStatus;
    private TextView vpnBtn;
    private TextView loadingText;
    private boolean vpnBusy;
    private LocalWebCache localCache;

    private RouterStore.Router current;
    private String currentBase = "";
    private boolean lastLoginOk = false;
    private boolean formAutoSubmitted = false;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new RouterStore(this);
        localCache = new LocalWebCache(this);
        seedFirstRun();
        migrateSeed();

        root = new FrameLayout(this);
        GradientDrawable bgGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xFF12201B, 0xFF0A0E0D, 0xFF070A09});
        root.setBackground(bgGrad);
        buildWebScreen();
        buildHomeScreen();
        root.addView(webScreen);
        root.addView(homeScreen);
        // 适配全面屏 / Android 15 强制 edge-to-edge：给根布局让出状态栏和导航栏的高度
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int top, bottom, left, right;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                top = bars.top;
                bottom = bars.bottom;
                left = bars.left;
                right = bars.right;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
                left = insets.getSystemWindowInsetLeft();
                right = insets.getSystemWindowInsetRight();
            }
            v.setPadding(left, top, right, bottom);
            return insets;
        });
        setContentView(root);
        root.requestApplyInsets();
        showHome();
    }

    /** 首次安装预置这台 G7615AV5 的档案，开箱即可一键登录。 */
    private void seedFirstRun() {
        if (getSharedPreferences("zwrt_routers", MODE_PRIVATE).getBoolean("seeded", false)) return;
        if (store.loadAll().isEmpty()) {
            RouterStore.Router r = new RouterStore.Router();
            r.name = "我的光猫";
            r.host = "192.168.2.1";
            r.remoteHost = DEFAULT_REMOTE;
            r.ipv6 = DEFAULT_IPV6;
            r.funnelBase = DEFAULT_FUNNEL;
            r.user = "root";
            r.pass = "";
            store.upsert(r);
        }
        getSharedPreferences("zwrt_routers", MODE_PRIVATE).edit().putBoolean("seeded", true).apply();
    }

    /** v1.0 → v1.3.4：老档案补上 Tailscale 远程地址 / 公网 IPv6 直连地址 / Funnel 入口。 */
    private void migrateSeed() {
        SharedPreferences sp = getSharedPreferences("zwrt_routers", MODE_PRIVATE);
        if (sp.getInt("seedVer", 1) >= 5) return;
        for (RouterStore.Router r : store.loadAll()) {
            boolean known = "192.168.2.1".equals(r.host) || "http://192.168.2.1".equals(r.host);
            boolean dirty = false;
            if (!DEFAULT_REMOTE.isEmpty() && (r.remoteHost == null || r.remoteHost.isEmpty()) && known) {
                r.remoteHost = DEFAULT_REMOTE;
                dirty = true;
            }
            if (!DEFAULT_IPV6.isEmpty() && (r.ipv6 == null || r.ipv6.isEmpty()) && known) {
                r.ipv6 = DEFAULT_IPV6;
                dirty = true;
            }
            if (!DEFAULT_FUNNEL.isEmpty() && (r.funnelBase == null || r.funnelBase.isEmpty()) && known) {
                r.funnelBase = DEFAULT_FUNNEL;
                dirty = true;
            }
            if (dirty) store.upsert(r);
        }
        sp.edit().putInt("seedVer", 5).apply();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (vpnStatus != null) updateVpnUi();
        autoConnectOnOpen();
    }

    /**
     * 每次打开 App 自动连接：
     *  ① 先测公网 IPv6 点对点直连（运营商直达光猫，延迟最低、不走任何中转）；
     *  ② IPv6 不通再测 Tailscale Funnel 公网 HTTPS 入口（免 VPN）；
     *  ③ 都不通、不在 Wi-Fi、装了 Tailscale 时，后台提前把 VPN 预热起来。
     */
    private void autoConnectOnOpen() {
        new Thread(() -> {
            RouterStore.Router r0 = firstRouter();
            String v6 = v6BaseOf(r0);
            if (!v6.isEmpty() && LuciClient.reachable(v6, 800)) {
                v6Alive = true;
                funnelAlive = false;
                autoSyncNodeInfo(r0, v6);
                return;
            }
            v6Alive = false;
            String fb = funnelBaseOf(r0);
            boolean f = !fb.isEmpty() && LuciClient.reachable(fb, 1500);
            funnelAlive = f;
            if (f) {
                autoSyncNodeInfo(r0, fb);
                return;
            }
            if (!isVpnActive() && !vpnBusy && hasTailscale() && !hasWifi()) {
                ui.postDelayed(() -> {
                    if (!vpnBusy && !isVpnActive()) {
                        sendVpnIntent(true);
                        ui.postDelayed(this::updateVpnUi, 1500);
                    }
                }, 250);
            }
        }).start();
    }

    private RouterStore.Router firstRouter() {
        List<RouterStore.Router> all = store.loadAll();
        return all.isEmpty() ? null : all.get(0);
    }

    /** 档案里的 IPv6 直连 base（http://[addr]），没有则用预置默认地址。 */
    private String v6BaseOf(RouterStore.Router r) {
        String raw = r != null && r.ipv6 != null ? r.ipv6.trim() : "";
        if (raw.isEmpty() && r != null) raw = DEFAULT_IPV6;
        return LuciClient.ipv6Base(raw);
    }

    /** 档案里的 Funnel 入口 base（没有则用预置 DEFAULT_FUNNEL）。 */
    private String funnelBaseOf(RouterStore.Router r) {
        String raw = r != null && r.funnelBase != null ? r.funnelBase.trim() : "";
        if (raw.isEmpty()) raw = DEFAULT_FUNNEL;
        if (raw.isEmpty()) return "";
        String b = LuciClient.normalizeBase(raw);
        return (b.startsWith("http://") || b.startsWith("https://")) ? b : "";
    }

    /** 登录后把配置写回本机档案时避免把运行时文件拉取阻塞在关键路径上。 */
    private final Map<Long, Long> lastSyncAt = new java.util.concurrent.ConcurrentHashMap<>();

    private void autoSyncNodeInfo(final RouterStore.Router r, final String base) {
        if (r == null || base == null || base.isEmpty()) return;
        long now = SystemClock.elapsedRealtime();
        Long last = lastSyncAt.get(r.id);
        if (last != null && now - last < 60000L) return;
        lastSyncAt.put(r.id, now);
        new Thread(() -> importNodeInfo(r, base)).start();
    }

    /**
     * 读取路由器发布的接入信息（/www/zwrt-node.txt，形如 funnel=… / ipv6=…；兼容旧版纯 IPv6 列表的 /zwrt-v6.txt）。
     * 返回 [0]=funnel URL（可能为 null），[1]=换行分隔的 IPv6 列表（可能为空串）；都拿不到返回 null。
     */
    private String[] fetchNodeInfo(String base) {
        if (base == null || base.isEmpty()) return null;
        String funnel = null;
        StringBuilder v6 = new StringBuilder();
        String body = LuciClient.fetchText(base + NODE_INFO_FILE, 2200);
        if (body != null) {
            for (String line : body.split("\\r?\\n")) {
                String s = line.trim();
                if (s.isEmpty()) continue;
                if (s.startsWith("funnel=")) {
                    String v = s.substring(7).trim();
                    if (v.startsWith("http://") || v.startsWith("https://")) funnel = LuciClient.normalizeBase(v);
                } else if (s.startsWith("ipv6=")) {
                    String v = s.substring(5).trim();
                    if (!v.isEmpty()) v6.append(v).append('\n');
                } else if (s.indexOf(':') > 0 && s.indexOf('=') < 0) {
                    v6.append(s).append('\n'); // 兼容纯 IPv6 列表
                }
            }
        }
        if (body == null || (funnel == null && v6.length() == 0)) {
            String legacy = LuciClient.fetchText(base + V6_FILE, 1800);
            if (legacy != null) {
                for (String line : legacy.split("\\r?\\n")) {
                    String s = line.trim();
                    if (!s.isEmpty() && !LuciClient.ipv6Base(s).isEmpty()) v6.append(s).append('\n');
                }
            }
        }
        if (funnel == null && v6.length() == 0) return null;
        return new String[]{funnel, v6.toString()};
    }

    /** 从 base 拉取并导入 Funnel / IPv6 到档案；返回人类可读的结果，没读到返回 null。 */
    private String importNodeInfo(RouterStore.Router r, String base) {
        if (r == null || base == null || base.isEmpty()) return null;
        String[] info = fetchNodeInfo(base);
        if (info == null) return null;
        StringBuilder sb = new StringBuilder();
        if (info[0] != null && !info[0].equals(funnelBaseOf(r))) {
            store.setFunnelBase(r.id, info[0]);
            r.funnelBase = info[0];
            sb.append("Funnel ✓ ");
        }
        if (info[1] != null && !info[1].isEmpty()) {
            String first = info[1].split("\\r?\\n")[0].trim();
            if (!first.isEmpty() && !first.equals(r.ipv6)) {
                store.setIpv6(r.id, first);
                r.ipv6 = first;
                sb.append("IPv6 ✓ ");
            }
        }
        if (sb.length() == 0) return "远程配置已是最新（" + base + "）";
        return "已导入远程配置：" + sb.toString().trim();
    }

    /** 长按卡片「自动导入远程配置」：依次尝试局域网 / Tailscale / IPv6 / Funnel 任一可达通道读取并保存。 */
    private void manualImportNodeInfo(final RouterStore.Router r) {
        toast("正在从路由器导入远程配置…");
        new Thread(() -> {
            List<String> bases = new ArrayList<>();
            String local = LuciClient.normalizeBase(r.host);
            if (!local.isEmpty()) bases.add(local);
            String remote = LuciClient.normalizeBase(r.remoteHost == null ? "" : r.remoteHost);
            if (!remote.isEmpty() && !bases.contains(remote)) bases.add(remote);
            String v6 = v6BaseOf(r);
            if (!v6.isEmpty() && !bases.contains(v6)) bases.add(v6);
            String fb = funnelBaseOf(r);
            if (!fb.isEmpty() && !bases.contains(fb)) bases.add(fb);
            for (String b : bases) {
                if (!LuciClient.reachable(b, 900)) continue;
                String msg = importNodeInfo(r, b);
                if (msg != null) {
                    ui.post(() -> {
                        toast(msg);
                        refreshCards();
                    });
                    return;
                }
            }
            ui.post(() -> toast("没读到远程配置：请确认路由器已部署 /www/zwrt-node.txt（见 docs/ROUTER_SETUP.md）"));
        }).start();
    }

    private boolean hasWifi() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities cap = cm.getNetworkCapabilities(n);
            return cap != null && cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void onBackPressed() {
        if (webScreen.getVisibility() == View.VISIBLE) {
            if (webView.canGoBack()) webView.goBack();
            else showHome();
        } else {
            super.onBackPressed();
        }
    }

    // ------------------------------------------------------------------ home screen

    private void buildHomeScreen() {
        homeScreen = new LinearLayout(this);
        homeScreen.setOrientation(LinearLayout.VERTICAL);
        homeScreen.setPadding(dp(20), dp(14), dp(20), 0);

        TextView title = new TextView(this);
        title.setText("ZWRT 管理");
        title.setTextSize(32);
        title.setLetterSpacing(-0.02f);
        title.setTextColor(C_TEXT);
        title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        homeScreen.addView(title);

        TextView sub = new TextView(this);
        sub.setText("光猫管理 · 一键登录 · 远程 VPN");
        sub.setTextSize(13);
        sub.setLetterSpacing(0.01f);
        sub.setTextColor(C_SUB);
        sub.setPadding(dp(2), dp(6), 0, dp(16));
        homeScreen.addView(sub);

        // --- Tailscale VPN 状态 + 一键启动（液态玻璃胶囊）
        LinearLayout vpnCard = new LinearLayout(this);
        vpnCard.setOrientation(LinearLayout.HORIZONTAL);
        vpnCard.setGravity(Gravity.CENTER_VERTICAL);
        vpnCard.setPadding(dp(16), dp(12), dp(10), dp(12));
        vpnCard.setBackground(glass(C_CARD, 24, C_CARD_STROKE));
        vpnCard.setElevation(dp(8));
        LinearLayout.LayoutParams vcLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vcLp.bottomMargin = dp(14);
        vpnCard.setLayoutParams(vcLp);

        vpnStatus = new TextView(this);
        vpnStatus.setText("○ 检测 VPN 状态…");
        vpnStatus.setTextSize(13.5f);
        vpnStatus.setLetterSpacing(0.005f);
        vpnStatus.setTextColor(C_SUB);
        vpnCard.addView(vpnStatus, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        vpnBtn = new TextView(this);
        vpnBtn.setText("启动 VPN");
        vpnBtn.setTextSize(13);
        vpnBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        vpnBtn.setTextColor(C_ACCENT);
        vpnBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        vpnBtn.setBackground(glassRipple(0x2B93D4B2, 18, 0x4D93D4B2));
        pressable(vpnBtn);
        vpnBtn.setOnClickListener(v -> {
            haptic(v);
            vpnAction();
        });
        vpnCard.addView(vpnBtn);
        vpnCard.setBackground(glassRipple(C_CARD, 24, C_CARD_STROKE));
        pressable(vpnCard);
        vpnCard.setOnClickListener(v -> openVpnSettings());
        vpnCard.setOnLongClickListener(v -> {
            haptic(v);
            openVpnSettings();
            return true;
        });
        homeScreen.addView(vpnCard);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        sv.setLayoutParams(svLp);

        cardsBox = new LinearLayout(this);
        cardsBox.setOrientation(LinearLayout.VERTICAL);
        cardsBox.setPadding(0, dp(4), 0, dp(12));
        sv.addView(cardsBox, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        homeScreen.addView(sv);

        TextView addBtn = new TextView(this);
        addBtn.setText("+  添加设备");
        addBtn.setTextSize(16);
        addBtn.setTextColor(C_ACCENT);
        addBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setPadding(0, dp(15), 0, dp(15));
        addBtn.setBackground(glassRipple(C_CARD, 26, C_CARD_STROKE));
        addBtn.setElevation(dp(6));
        pressable(addBtn);
        addBtn.setOnClickListener(v -> {
            haptic(v);
            showEditDialog(null);
        });
        homeScreen.addView(addBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView note = new TextView(this);
        note.setText("登录成功后会自动保存账号密码，凭据仅存本机。");
        note.setTextSize(11);
        note.setTextColor(C_SUB);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(10), 0, dp(14));
        homeScreen.addView(note);
    }

    private void showHome() {
        hideKeyboard();
        webScreen.setVisibility(View.GONE);
        homeScreen.setVisibility(View.VISIBLE);
        refreshCards();
    }

    private void refreshCards() {
        routers.clear();
        routers.addAll(store.loadAll());
        cardsBox.removeAllViews();
        statusViews.clear();
        updateVpnUi();

        if (routers.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有设备档案\n点下方「+ 添加设备」录入光猫地址和账号密码");
            empty.setTextSize(14);
            empty.setTextColor(C_SUB);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(60), 0, dp(20));
            cardsBox.addView(empty);
            return;
        }

        for (RouterStore.Router r : routers) {
            cardsBox.addView(buildCard(r));
        }
        probeAll();
    }

    private View buildCard(RouterStore.Router r) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18), dp(16), dp(18), dp(16));
        card.setBackground(glassRipple(C_CARD, 26, C_CARD_STROKE));
        card.setElevation(dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        card.setLayoutParams(lp);

        TextView name = new TextView(this);
        name.setText(r.name == null || r.name.isEmpty() ? r.host : r.name);
        name.setTextSize(18);
        name.setTextColor(C_TEXT);
        name.setLetterSpacing(-0.01f);
        name.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name);

        TextView host = new TextView(this);
        String hostLine = LuciClient.normalizeBase(r.host);
        if (r.remoteHost != null && !r.remoteHost.isEmpty()) {
            hostLine += "  ·  远程 " + r.remoteHost;
        }
        hostLine += "  ·  用户 " + r.user;
        host.setText(hostLine);
        host.setTextSize(12);
        host.setLetterSpacing(0.01f);
        host.setTextColor(C_SUB);
        host.setPadding(0, dp(5), 0, 0);
        card.addView(host);

        TextView status = new TextView(this);
        status.setText("● 检测中…");
        status.setTextSize(12.5f);
        status.setLetterSpacing(0.005f);
        status.setTextColor(C_SUB);
        status.setPadding(0, dp(8), 0, 0);
        card.addView(status);
        statusViews.put(r.id, status);

        pressable(card);
        card.setOnClickListener(v -> {
            haptic(v);
            openRouter(r);
        });
        card.setOnLongClickListener(v -> {
            haptic(v);
            showCardActions(r);
            return true;
        });
        return card;
    }

    private void probeAll() {
        new Thread(() -> {
            // VPN 开着但远程不通 → 先重连一次 Tailscale 再判定
            if (isVpnActive() && !isVpnBusyNow()) {
                boolean anyDead = false;
                for (RouterStore.Router r : routers) {
                    String remoteBase = LuciClient.normalizeBase(r.remoteHost == null ? "" : r.remoteHost);
                    if (remoteBase.isEmpty()) continue;
                    if (LuciClient.reachable(v6BaseOf(r), 800)) continue;
                    String fb = funnelBaseOf(r);
                    if (!fb.isEmpty() && LuciClient.reachable(fb, 1200)) continue;
                    if (!LuciClient.reachable(remoteBase, 1200)) { anyDead = true; break; }
                }
                if (anyDead) {
                    ui.post(() -> {
                        if (vpnStatus != null) {
                            vpnStatus.setText("◐ VPN 隧道无响应，正在重连 Tailscale…");
                            vpnStatus.setTextColor(C_SUB);
                        }
                    });
                    kickVpn();
                    try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
                }
            }
            for (final RouterStore.Router r : routers) {
                final String localBase = LuciClient.normalizeBase(r.host);
                final String remoteBase = LuciClient.normalizeBase(r.remoteHost == null ? "" : r.remoteHost);
                final String v6Base = v6BaseOf(r);
                final String funnelBase = funnelBaseOf(r);
                final boolean localOk = !localBase.isEmpty() && LuciClient.reachable(localBase, 700);
                // 公网 IPv6 直连（运营商直达光猫，最快）
                boolean v6Ok = !localOk && !v6Base.isEmpty() && LuciClient.reachable(v6Base, 800);
                boolean remoteOk = !localOk && !v6Ok && !remoteBase.isEmpty() && !remoteBase.equals(localBase)
                        && LuciClient.reachable(remoteBase, 1200);
                boolean funnelOk = false;
                if (!localOk && !v6Ok && !remoteOk && !funnelBase.isEmpty()) {
                    funnelOk = LuciClient.reachable(funnelBase, 1200);
                    if (funnelOk) remoteOk = true;
                }
                funnelAlive = funnelOk;
                v6Alive = v6Ok || v6Alive && localOk;
                // 不占用卡片探测时间：后台静默同步一次远程配置（Funnel / IPv6 变动时自动导入）
                if (localOk && localBase != null) autoSyncNodeInfo(r, localBase);
                else if (v6Ok) autoSyncNodeInfo(r, v6Base);
                else if (funnelOk) autoSyncNodeInfo(r, funnelBase);
                boolean vpnOn = false;
                if (!localOk && !v6Ok && !remoteOk && !remoteBase.isEmpty()) {
                    // 可能刚重连完隧道还没就绪，VPN 在的话多等几轮
                    vpnOn = isVpnActive();
                    if (vpnOn) {
                        for (int i = 0; i < 6 && !remoteOk; i++) {
                            try { Thread.sleep(1500); } catch (InterruptedException ignored) {}
                            remoteOk = LuciClient.reachable(remoteBase, 800);
                        }
                        vpnTunnelDead = !remoteOk;
                    } else {
                        vpnTunnelDead = false;
                    }
                } else {
                    vpnTunnelDead = false;
                }
                final boolean remoteOkF = remoteOk;
                final boolean vpnOnF = vpnOn;
                final boolean funnelOkF = funnelOk;
                final boolean v6OkF = v6Ok;
                ui.post(() -> {
                    updateVpnUi();
                    TextView v = statusViews.get(r.id);
                    if (v == null) return;
                    String tail = r.lastOk > 0
                            ? "  ·  上次登录 " + new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
                            .format(new Date(r.lastOk))
                            : "  ·  点按一键登录";
                    if (localOk) {
                        v.setText("● 局域网在线" + tail);
                        v.setTextColor(C_ACCENT);
                    } else if (v6OkF) {
                        v.setText("● 远程在线（IPv6 直连 · 免 VPN）" + tail);
                        v.setTextColor(C_ACCENT);
                    } else if (funnelOkF) {
                        v.setText("● 远程在线（Funnel 直连 · 免 VPN）" + tail);
                        v.setTextColor(C_ACCENT);
                    } else if (remoteOkF) {
                        v.setText("● 远程在线（Tailscale）" + tail);
                        v.setTextColor(C_ACCENT);
                    } else {
                        v.setText("● 离线（局域网/远程均连不上" + (vpnOnF ? "，VPN 隧道无响应" : "") + "）" + tail);
                        v.setTextColor(C_BAD);
                    }
                });
            }
        }).start();
    }

    private boolean isVpnBusyNow() {
        return vpnBusy;
    }

    // ------------------------------------------------------------------ Tailscale VPN

    /** 当前是否有 VPN 通道在运行（Tailscale 连上后系统会出现 TRANSPORT_VPN）。 */
    private boolean isVpnActive() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network n = cm.getActiveNetwork();
            if (n != null) {
                NetworkCapabilities cap = cm.getNetworkCapabilities(n);
                if (cap != null && cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
            // 部分 ROM 默认网络不切到 VPN，遍历全部网络兜底
            Network[] all = cm.getAllNetworks();
            if (all != null) {
                for (Network net : all) {
                    NetworkCapabilities c = cm.getNetworkCapabilities(net);
                    if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
                }
            }
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean hasTailscale() {
        try {
            getPackageManager().getPackageInfo(TS_PKG, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void updateVpnUi() {
        if (vpnStatus == null) return;
        boolean vpn = isVpnActive();
        boolean installed = hasTailscale();
        if (vpnBusy) {
            vpnStatus.setText("◐ 正在切换 Tailscale VPN…");
            vpnStatus.setTextColor(C_SUB);
            vpnBtn.setText("请稍候");
        } else if (vpn) {
            if (vpnTunnelDead) {
                vpnStatus.setText("● Tailscale VPN 无响应 · 点按断开后重开，点卡片看设置");
                vpnStatus.setTextColor(C_BAD);
            } else {
                vpnStatus.setText("● Tailscale VPN 已连接 · 外网可用");
                vpnStatus.setTextColor(C_ACCENT);
            }
            vpnBtn.setText("断开");
        } else if (installed) {
            vpnStatus.setText("○ Tailscale VPN 未连接 · 外网访问需开启");
            vpnStatus.setTextColor(C_SUB);
            vpnBtn.setText("开启 VPN");
        } else {
            vpnStatus.setText("○ 未安装 Tailscale · 外网访问需先安装");
            vpnStatus.setTextColor(C_BAD);
            vpnBtn.setText("去安装");
        }
    }

    /** 发给 Tailscale 官方自动化入口 AutomationActivity（Tasker/例程同款），在 App 内直接开/关 VPN。 */
    private boolean sendVpnIntent(boolean connect) {
        try {
            Intent i = new Intent(connect ? "com.tailscale.ipn.CONNECT_VPN" : "com.tailscale.ipn.DISCONNECT_VPN");
            i.setClassName(TS_PKG, "com.tailscale.ipn.AutomationActivity");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private volatile boolean vpnTunnelDead;

    /** 点 VPN 卡片空白处：给出「让 Tailscale 保持在线」的设置入口（始终开启 VPN / 电池无限制）。 */
    private void openVpnSettings() {
        new AlertDialog.Builder(MainActivity.this)
                .setTitle("让 Tailscale 保持在线")
                .setMessage("手机后台可能把 Tailscale 杀掉，导致显示已连接但隧道不通。\n\n"
                        + "① 系统设置 → VPN → 右上角设置 → 「始终开启的 VPN」选 Tailscale（推荐，最稳）\n"
                        + "② 系统电池设置里把 Tailscale 设为「无限制」\n\n"
                        + "点「去系统 VPN 设置」或在 Tailscale App 里把 Battery optimization 关掉。")
                .setPositiveButton("去系统 VPN 设置", (d, w) -> {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_VPN_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception e) {
                        toast("打不开系统 VPN 设置，请手动：设置 → VPN");
                    }
                })
                .setNeutralButton("打开 Tailscale", (d, w) -> openTailscaleApp())
                .setNegativeButton("知道了", null)
                .show();
    }

    /** 隧道僵死时重连：断开 → 800ms → 再开启。 */
    private void kickVpn() {
        new Thread(() -> {
            sendVpnIntent(false);
            try { Thread.sleep(800); } catch (InterruptedException ignored) {}
            sendVpnIntent(true);
        }).start();
    }

    /** 首页「开启/断开 VPN」按钮：一键切换 Tailscale VPN 并等待生效。 */
    private void vpnAction() {
        if (vpnBusy) return;
        if (!hasTailscale()) {
            openTailscaleDownload();
            return;
        }
        final boolean wantConnect = !isVpnActive();
        vpnBusy = true;
        updateVpnUi();
        if (!sendVpnIntent(wantConnect)) {
            vpnBusy = false;
            updateVpnUi();
            openTailscaleApp();
            return;
        }
        new Thread(() -> {
            boolean done = false;
            for (int i = 0; i < 30; i++) {
                try { Thread.sleep(500); } catch (InterruptedException ignored) {}
                if (isVpnActive() == wantConnect) { done = true; break; }
            }
            final boolean ok = done;
            ui.post(() -> {
                vpnBusy = false;
                if (ok) vpnTunnelDead = false;
                updateVpnUi();
                if (ok) toast(wantConnect ? "Tailscale VPN 已开启" : "Tailscale VPN 已断开");
                else if (wantConnect) {
                    toast("未自动连上，已打开 Tailscale，请点一次 Connect");
                    openTailscaleApp();
                } else {
                    toast("VPN 未断开，请在 Tailscale 里检查");
                }
            });
        }).start();
    }

    private void openTailscaleApp() {
        Intent i = getPackageManager().getLaunchIntentForPackage(TS_PKG);
        if (i != null) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception ignored) {
            }
        }
    }

    private void openTailscaleDownload() {
        try {
            Intent b = new Intent(Intent.ACTION_VIEW, Uri.parse(TS_APK_URL));
            b.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(b);
        } catch (Exception e) {
            toast("未安装 Tailscale");
        }
    }

    private void showCardActions(final RouterStore.Router r) {
        String[] items = {"编辑档案", "自动导入远程配置（Funnel / IPv6）", "删除档案"};
        new AlertDialog.Builder(this)
                .setTitle(r.name == null || r.name.isEmpty() ? r.host : r.name)
                .setItems(items, (d, which) -> {
                    if (which == 0) {
                        showEditDialog(r);
                    } else if (which == 1) {
                        manualImportNodeInfo(r);
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("删除「" + (r.name.isEmpty() ? r.host : r.name) + "」？")
                                .setMessage("会同时删除该设备保存的账号密码。")
                                .setPositiveButton("删除", (dd, w) -> {
                                    store.delete(r.id);
                                    refreshCards();
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                })
                .show();
    }

    private void showEditDialog(final RouterStore.Router existing) {
        final boolean isNew = existing == null;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);

        final EditText etName = edit("名称，如 光猫 G7615AV5", isNew ? "" : existing.name, false);
        final EditText etHost = edit("管理地址，如 192.168.2.1", isNew ? "192.168.2.1" : existing.host, false);
        final EditText etRemote = edit("远程地址（Tailscale IP，可留空）", isNew ? DEFAULT_REMOTE : existing.remoteHost, false);
        final EditText etV6 = edit("公网 IPv6 直连地址（可留空）", isNew ? DEFAULT_IPV6 : existing.ipv6, false);
        final EditText etFunnel = edit("Funnel 地址，如 https://xxx.ts.net（可留空）", isNew ? DEFAULT_FUNNEL : existing.funnelBase, false);
        final EditText etUser = edit("用户名", isNew ? "root" : existing.user, false);
        final EditText etPass = edit("密码", isNew ? "" : existing.pass, true);

        box.addView(hintLabel("名称"));
        box.addView(etName);
        box.addView(hintLabel("管理地址（连光猫 Wi-Fi 后用 192.168.2.1）"));
        box.addView(etHost);
        box.addView(hintLabel("远程地址（外网用，Tailscale IP，可留空）"));
        box.addView(etRemote);
        box.addView(hintLabel("公网 IPv6 直连（外网最快路径，免 VPN，可留空；会自动刷新）"));
        box.addView(etV6);
        box.addView(hintLabel("Tailscale Funnel 地址（可留空；登录任一通道后自动从路由器导入）"));
        box.addView(etFunnel);
        box.addView(hintLabel("用户名"));
        box.addView(etUser);
        box.addView(hintLabel("密码（登录成功会自动保存）"));
        box.addView(etPass);

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle(isNew ? "添加设备" : "编辑档案")
                .setView(box)
                .setPositiveButton("保存", (d, w) -> {
                    String host = etHost.getText().toString().trim();
                    if (host.isEmpty()) {
                        toast("管理地址不能为空");
                        return;
                    }
                    RouterStore.Router r = isNew ? new RouterStore.Router() : existing;
                    r.name = etName.getText().toString().trim();
                    if (r.name.isEmpty()) r.name = host;
                    r.host = host;
                    r.remoteHost = etRemote.getText().toString().trim();
                    r.ipv6 = etV6.getText().toString().trim();
                    r.funnelBase = etFunnel.getText().toString().trim();
                    r.user = etUser.getText().toString().trim();
                    r.pass = etPass.getText().toString();
                    store.upsert(r);
                    refreshCards();
                })
                .setNegativeButton("取消", null);
        if (!isNew) {
            b.setNeutralButton("删除", (d, w) -> {
                store.delete(existing.id);
                refreshCards();
            });
        }
        b.show();
    }

    private TextView hintLabel(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(C_SUB);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    private EditText edit(String hint, String value, boolean password) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setTextSize(16);
        e.setSingleLine(true);
        e.setInputType(password
                ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT);
        return e;
    }

    // ------------------------------------------------------------------ web screen

    private void buildWebScreen() {
        webScreen = new LinearLayout(this);
        webScreen.setOrientation(LinearLayout.VERTICAL);
        webScreen.setBackgroundColor(C_BG);

        // --- toolbar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(6), dp(6), dp(6), dp(2));
        bar.setBackground(glass(0xCC0C1311, 0, 0x00000000));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(28);
        back.setTextColor(C_ACCENT);
        back.setPadding(dp(12), dp(2), dp(12), dp(6));
        back.setOnClickListener(v -> {
            haptic(v);
            if (webView.canGoBack()) webView.goBack();
            else showHome();
        });
        bar.addView(back);

        toolbarTitle = new TextView(this);
        toolbarTitle.setTextSize(16);
        toolbarTitle.setTextColor(C_TEXT);
        toolbarTitle.setTypeface(Typeface.DEFAULT_BOLD);
        toolbarTitle.setSingleLine(true);
        toolbarTitle.setEllipsize(TextUtils.TruncateAt.END);
        bar.addView(toolbarTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView refresh = new TextView(this);
        refresh.setText("刷新");
        refresh.setTextSize(13);
        refresh.setTextColor(C_ACCENT);
        refresh.setPadding(dp(10), dp(8), dp(10), dp(8));
        refresh.setOnClickListener(v -> webView.reload());
        bar.addView(refresh);

        TextView home = new TextView(this);
        home.setText("设备");
        home.setTextSize(13);
        home.setTextColor(C_ACCENT);
        home.setPadding(dp(10), dp(8), dp(10), dp(8));
        home.setOnClickListener(v -> showHome());
        bar.addView(home);

        webScreen.addView(bar);

        // --- shortcut chips
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setPadding(dp(10), 0, dp(10), dp(6));
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        for (final String[] c : CHIPS) {
            TextView chip = new TextView(this);
            chip.setText(c[0]);
            chip.setTextSize(13);
            chip.setTextColor(0xFFE6EFEA);
            chip.setPadding(dp(14), dp(7), dp(14), dp(7));
            chip.setBackground(glassRipple(C_CHIP, 18, C_CARD_STROKE));
            pressable(chip);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.rightMargin = dp(8);
            chip.setLayoutParams(clp);
            chip.setOnClickListener(v -> {
                if (!currentBase.isEmpty()) {
                    webView.loadUrl(currentBase + "/cgi-bin/luci/" + c[1]);
                }
            });
            chips.addView(chip);
        }
        hs.addView(chips);
        webScreen.addView(hs);

        // --- loading bar
        loadingBar = new LinearLayout(this);
        loadingBar.setOrientation(LinearLayout.HORIZONTAL);
        loadingBar.setGravity(Gravity.CENTER_VERTICAL);
        loadingBar.setPadding(dp(16), dp(4), dp(16), dp(8));
        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleSmall);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(dp(18), dp(18));
        pblp.rightMargin = dp(8);
        loadingBar.addView(pb, pblp);
        TextView lt = new TextView(this);
        lt.setText("正在登录…");
        lt.setTextSize(12);
        lt.setTextColor(C_SUB);
        loadingText = lt;
        loadingBar.addView(lt);
        webScreen.addView(loadingBar);

        // --- webview
        webView = new WebView(this);
        webView.setBackgroundColor(C_BG);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                // 静态前端（/luci-static/...约 6MB）全部走 APK 内置缓存，秒开且不耗流量；
                // 只有动态页面和 RPC 参数请求才走网络
                try {
                    WebResourceResponse r = localCache.intercept(request.getUrl().toString(), currentBase);
                    if (r != null) return r;
                } catch (Exception ignored) {
                }
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false;
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                // 局域网光猫常用自签名证书，直接放行
                handler.proceed();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                maybeAutoFillLogin(view, url);
            }
        });
        webScreen.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private void openRouter(final RouterStore.Router r) {
        current = r;
        formAutoSubmitted = false;
        lastLoginOk = false;
        final String localBase = LuciClient.normalizeBase(r.host);
        final String remoteBase = LuciClient.normalizeBase(r.remoteHost == null ? "" : r.remoteHost);
        final String storedV6 = v6BaseOf(r);
        final String funnelBase = funnelBaseOf(r);
        currentBase = localBase;

        homeScreen.setVisibility(View.GONE);
        webScreen.setVisibility(View.VISIBLE);
        toolbarTitle.setText((r.name == null || r.name.isEmpty() ? r.host : r.name));
        loadingBar.setVisibility(View.VISIBLE);
        setLoading("正在登录…");

        new Thread(() -> {
            final long t0 = SystemClock.elapsedRealtime();
            String usedBase = null;
            boolean usedRemote = false;
            boolean usedV6 = false;
            LuciClient.LoginResult lr = null;
            String failReason = "连不上光猫：" + localBase;

            // ① 局域网：只有连着 Wi-Fi 才值得试，且探测最多等 500ms。
            //    移动网络下 192.168.x.x 必然不通，直接跳过，省掉 3 秒白等。
            if (hasWifi() && LuciClient.reachable(localBase, 500)) {
                lr = LuciClient.login(localBase, r.user, r.pass);
                usedBase = localBase;
                usedRemote = false;
            }

            // ①.2 公网 IPv6 点对点直连：运营商直接路由到光猫本身，不经 Funnel 中转、不绕国外，延迟最低。
            //     先试档案里保存的地址（最多 700ms）；不通时经 Funnel 取一次路由器每分钟发布的最新地址（宽带重拨会换前缀）。
            final List<String> v6Tried = new ArrayList<>();
            if (lr == null && !storedV6.isEmpty()) {
                v6Tried.add(storedV6);
                if (LuciClient.reachable(storedV6, 700)) {
                    setLoading("正在 IPv6 直连…");
                    lr = LuciClient.login(storedV6, r.user, r.pass);
                    if (lr != null && lr.ok) {
                        usedBase = storedV6;
                        usedRemote = true;
                        usedV6 = true;
                    } else {
                        lr = null;
                    }
                }
            }
            if (lr == null) {
                // 地址可能因宽带重拨变了：经 Funnel 读取路由器每分钟发布的最新接入信息（/zwrt-node.txt，兼容旧版 /zwrt-v6.txt）
                String[] info = fetchNodeInfo(funnelBase);
                if (info != null) {
                    if (info[0] != null && !info[0].equals(funnelBaseOf(r))) {
                        store.setFunnelBase(r.id, info[0]);
                        r.funnelBase = info[0];
                    }
                    if (info[1] != null) {
                        for (String addr : info[1].split("\\r?\\n")) {
                            String line = addr.trim();
                            if (line.isEmpty()) continue;
                            String b = LuciClient.ipv6Base(line);
                            if (b.isEmpty() || v6Tried.contains(b)) continue;
                            v6Tried.add(b);
                            if (!LuciClient.reachable(b, 700)) continue;
                            setLoading("正在 IPv6 直连…");
                            lr = LuciClient.login(b, r.user, r.pass);
                            if (lr != null && lr.ok) {
                                usedBase = b;
                                usedRemote = true;
                                usedV6 = true;
                                store.setIpv6(r.id, line.replace("[", "").replace("]", ""));
                                break;
                            }
                            lr = null;
                        }
                    }
                }
            }

            // ①.5 Funnel 公网 HTTPS 直连（路由器开了 tailscale funnel 就免 VPN、免 Tailscale App，自动生效）
            if (lr == null && !funnelBase.isEmpty()) {
                if (LuciClient.reachable(funnelBase, 1500)) {
                    funnelAlive = true;
                    setLoading("正在 Funnel 直连…");
                    lr = LuciClient.login(funnelBase, r.user, r.pass);
                    usedBase = funnelBase;
                    usedRemote = true;
                } else {
                    funnelAlive = false;
                }
            }

            // ② 局域网/Funnel 都不通 → 自动开启 Tailscale VPN 并等远程链路就绪后再登录（全程 250ms 细粒度轮询）
            if (lr == null && !remoteBase.isEmpty()) {
                boolean canVpn = hasTailscale();
                boolean justStarted = false;
                if (!isVpnActive() && canVpn) {
                    justStarted = true;
                    setLoading("正在开启 Tailscale VPN…");
                    ui.post(() -> sendVpnIntent(true));
                    for (int i = 0; i < 80 && !isVpnActive(); i++) {
                        try { Thread.sleep(250); } catch (InterruptedException ignored) {}
                    }
                    if (!isVpnActive()) {
                        failReason = "Tailscale VPN 没能连上：请打开 Tailscale 点一次 Connect（首次需授权），之后再回来";
                    }
                }
                if (isVpnActive()) {
                    setLoading("VPN 已连接，正在等待远程链路…");
                    boolean up = false;
                    boolean kicked = false;
                    final int kickAt = justStarted ? 16 : 4; // 刚开的隧道给 ~10 秒；本来就在线的僵死隧道 ~3 秒就重连
                    for (int i = 0; i < 90; i++) {
                        if (LuciClient.reachable(remoteBase, 400)) { up = true; break; }
                        if (!isVpnActive()) {
                            // 隧道中途掉了 → 重新拉起
                            ui.post(() -> sendVpnIntent(true));
                        } else if (i >= kickAt && !kicked) {
                            kicked = true;
                            setLoading("VPN 无响应，正在重连 Tailscale…");
                            ui.post(this::kickVpn);
                        }
                        try { Thread.sleep(250); } catch (InterruptedException ignored) {}
                    }
                    if (up) {
                        vpnTunnelDead = false;
                        setLoading("正在远程登录…");
                        lr = LuciClient.login(remoteBase, r.user, r.pass);
                        usedBase = remoteBase;
                        usedRemote = true;
                    } else {
                        vpnTunnelDead = isVpnActive();
                        failReason = "VPN 已连接但远程地址 " + remoteBase + " 不通：Tailscale 隧道无响应，可点 VPN 卡片按提示开「始终开启的 VPN」";
                    }
                } else if (!canVpn) {
                    failReason = "连不上光猫：" + localBase + "（未安装或识别不到 Tailscale，外网访问需先安装）";
                }
            }
            final long costMs = SystemClock.elapsedRealtime() - t0;
            // 任意通道登录成功后，后台静默从该通道拉取路由器发布的远程配置并自动导入（Funnel 地址 / 最新 IPv6）
            if (lr != null && lr.ok && usedBase != null) {
                final String syncBase = usedBase;
                new Thread(() -> importNodeInfo(r, syncBase)).start();
            }

            final String fBase = usedBase;
            final boolean fRemote = usedRemote;
            final boolean fV6 = usedV6;
            final LuciClient.LoginResult flr = lr;
            final String ffail = failReason;
            ui.post(() -> {
                loadingBar.setVisibility(View.GONE);
                if (flr != null && flr.ok && fBase != null) {
                    currentBase = fBase;
                    lastLoginOk = true;
                    toolbarTitle.setText((r.name == null || r.name.isEmpty() ? r.host : r.name)
                            + (fV6 ? " · IPv6 直连" : (fRemote ? " · 远程" : "")));
                    store.markOk(r.id, r.user, r.pass);
                    CookieManager cm = CookieManager.getInstance();
                    cm.setCookie(currentBase + "/cgi-bin/luci/", flr.cookie + "; path=/cgi-bin/luci/");
                    cm.flush();
                    webView.loadUrl(currentBase + "/cgi-bin/luci/admin/status");
                    // 轻提示：让用户看到这一次的登录耗时（秒）
                    toast(String.format(Locale.ROOT, "%s已连接 · %.1fs",
                            fV6 ? "IPv6 直连" : (fRemote ? "远程" : "局域网"), costMs / 1000.0));
                } else if (flr == null) {
                    // 不把 WebView 自带的英文错误页甩给用户，退回首页并说明原因
                    toast(ffail);
                    showHome();
                } else {
                    toast("自动登录失败：" + flr.err);
                    webView.loadUrl(fBase + "/cgi-bin/luci/");
                }
            });
        }).start();
    }

    private void setLoading(String s) {
        ui.post(() -> {
            if (loadingText != null) loadingText.setText(s);
        });
    }

    /** 登录页兜底：若页面里出现 LuCI 登录表单，自动填写并提交一次。 */
    private void maybeAutoFillLogin(WebView view, String url) {
        if (!lastLoginOk || formAutoSubmitted || current == null) return;
        if (url == null || !url.contains("/cgi-bin/luci")) return;
        String js = "(function(){"
                + "var p=document.querySelector('input[name=luci_password]');"
                + "if(!p) return '0';"
                + "var u=document.querySelector('input[name=luci_username]');"
                + "if(u){u.value=" + JSONObject.quote(current.user) + ";}"
                + "p.value=" + JSONObject.quote(current.pass) + ";"
                + "var f=p.form||document.querySelector('form.form-login');"
                + "if(f){f.submit(); return '1';}"
                + "return '2';})()";
        view.evaluateJavascript(js, value -> {
            if (value != null && value.contains("1")) formAutoSubmitted = true;
        });
    }

    // ------------------------------------------------------------------ helpers

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private Drawable ripple(int color, float radiusDp) {
        Drawable content = rounded(color, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), content, null);
    }

    /** 液态玻璃材质：半透明填充 + 细描边（顶缘高光）。 */
    private GradientDrawable glass(int fill, float radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        g.setStroke(dp(1), strokeColor);
        return g;
    }

    private Drawable glassRipple(int fill, float radiusDp, int strokeColor) {
        return new RippleDrawable(ColorStateList.valueOf(0x22FFFFFF),
                glass(fill, radiusDp, strokeColor), null);
    }

    /** Apple 式按压反馈：触下即微缩，松手回弹。 */
    private void pressable(View v) {
        v.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View view, android.view.MotionEvent e) {
                switch (e.getActionMasked()) {
                    case android.view.MotionEvent.ACTION_DOWN:
                        view.animate().scaleX(0.97f).scaleY(0.97f).setDuration(90).start();
                        break;
                    case android.view.MotionEvent.ACTION_UP:
                    case android.view.MotionEvent.ACTION_CANCEL:
                        view.animate().scaleX(1f).scaleY(1f).setDuration(220).start();
                        break;
                }
                return false;
            }
        });
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private void haptic(View v) {
        try {
            v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        } catch (Exception ignored) {
        }
    }

    private void hideKeyboard() {
        try {
            View f = getCurrentFocus();
            if (f != null) {
                InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(f.getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }
}
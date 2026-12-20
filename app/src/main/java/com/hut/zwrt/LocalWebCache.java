package com.hut.zwrt;

import android.content.Context;
import android.content.res.AssetManager;
import android.webkit.WebResourceResponse;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 本地网页资源缓存：APK 内置了光猫 /www 下的整套 LuCI 静态前端（主题 CSS、JS、图标、字体，约 6MB / 420 个文件）。
 * WebView 请求这些静态资源时直接由本机资产返回，不走网络；
 * 只有动态页面（/cgi-bin/luci/...）和 RPC 参数请求才真正发往光猫，提速省流、离线也能秒开界面骨架。
 */
public class LocalWebCache {

    private final AssetManager am;

    public LocalWebCache(Context ctx) {
        this.am = ctx.getAssets();
    }

    /** 命中返回本地资源响应；未命中返回 null，交给 WebView 正常走网络。 */
    public WebResourceResponse intercept(String url, String base) {
        if (url == null || base == null || base.isEmpty()) return null;
        if (!url.startsWith(base)) return null;
        String path = url.substring(base.length());
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int h = path.indexOf('#');
        if (h >= 0) path = path.substring(0, h);
        // 只接管静态资源；/cgi-bin/luci 下的动态页面与 RPC 参数照常走网络
        if (!path.startsWith("/luci-static/")) return null;

        String rel = path.substring(1); // luci-static/argon/css/cascade.css
        InputStream in = open(rel);
        if (in == null && (rel.startsWith("luci-static/bootstrap-dark/")
                || rel.startsWith("luci-static/bootstrap-light/"))) {
            // 光猫上这两个是 bootstrap 的符号链接（深/浅色主题）
            rel = rel.replaceFirst("^luci-static/bootstrap-(dark|light)/", "luci-static/bootstrap/");
            in = open(rel);
        }
        if (in == null) {
            // 资源目录条目（光猫上的空目录/运行时目录）→ 返回一个空的 404 语义会打断加载，干脆交回网络
            return null;
        }
        String mime = mimeOf(rel);
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "public, max-age=31536000, immutable");
        headers.put("Access-Control-Allow-Origin", "*");
        return new WebResourceResponse(mime, isText(mime) ? "utf-8" : null, 200, "OK", headers, in);
    }

    private InputStream open(String rel) {
        try {
            return am.open("www/" + rel);
        } catch (Exception ignored) {
        }
        try {
            return am.open("www/" + android.net.Uri.decode(rel));
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isText(String mime) {
        return mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")
                || mime.contains("xml") || mime.contains("svg");
    }

    private static String mimeOf(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".js") || p.endsWith(".mjs")) return "application/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".json") || p.endsWith(".map")) return "application/json";
        if (p.endsWith(".html") || p.endsWith(".htm")) return "text/html";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        if (p.endsWith(".gif")) return "image/gif";
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".ico")) return "image/x-icon";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".woff")) return "font/woff";
        if (p.endsWith(".ttf")) return "font/ttf";
        if (p.endsWith(".eot")) return "application/vnd.ms-fontobject";
        if (p.endsWith(".txt") || p.endsWith(".md")) return "text/plain";
        if (p.endsWith(".xml")) return "application/xml";
        if (p.endsWith(".wasm")) return "application/wasm";
        return "application/octet-stream";
    }
}
package com.hut.zwrt;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Map;

import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * 与路由器 LuCI 通信的最小客户端：
 *  - 表单 POST /cgi-bin/luci/ (luci_username / luci_password) 换 sysauth_http cookie
 *  - 自签名 HTTPS 直接放行（仅用于局域网设备）
 *  - TCP 探测设备是否在线
 */
public class LuciClient {

    public static class LoginResult {
        public boolean ok;
        public String cookie;   // 形如 sysauth_http=xxxxxxxx
        public String err;
        public int httpCode;
    }

    static {
        try {
            TrustManager[] tm = new TrustManager[]{
                    new X509TrustManager() {
                        public void checkClientTrusted(X509Certificate[] chain, String authType) {
                        }

                        public void checkServerTrusted(X509Certificate[] chain, String authType) {
                        }

                        public X509Certificate[] getAcceptedIssuers() {
                            return new X509Certificate[0];
                        }
                    }
            };
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, tm, new SecureRandom());
            SSLSocketFactory f = sc.getSocketFactory();
            HttpsURLConnection.setDefaultSSLSocketFactory(f);
            HttpsURLConnection.setDefaultHostnameVerifier(new HostnameVerifier() {
                public boolean verify(String hostname, SSLSession session) {
                    return true;
                }
            });
        } catch (Exception ignored) {
        }
    }

    /** 把用户输入（"192.168.2.1" / "192.168.2.1:80" / "http://192.168.2.1" 等）规范成 base URL。 */
    public static String normalizeBase(String host) {
        if (host == null) return "";
        String h = host.trim();
        if (h.isEmpty()) return "";
        if (!h.startsWith("http://") && !h.startsWith("https://")) h = "http://" + h;
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    /**
     * 把纯 IPv6 地址（"2001:db8::1" / "[2001:db8::1]:80" / 完整 URL）规范成可用的 base URL：
     * IPv6 字面量在 URL 里必须带方括号，即 http://[2001:db8::1]/。
     */
    public static String ipv6Base(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        if (s.isEmpty()) return "";
        if (s.startsWith("http://") || s.startsWith("https://")) return normalizeBase(s);
        if (s.startsWith("[")) return normalizeBase("http://" + s);
        if (s.indexOf(':') >= 0) return "http://[" + s + "]";
        return "";
    }

    /** 极简 GET：读取小文本文件（如路由器发布的当前 IPv6 列表），失败返回 null。 */
    public static String fetchText(String url, int timeoutMs) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Cache-Control", "no-cache");
            if (conn.getResponseCode() / 100 != 2) return null;
            java.io.InputStream in = conn.getInputStream();
            byte[] buf = new byte[4096];
            int n, total = 0;
            while (total < buf.length && (n = in.read(buf, total, buf.length - total)) > 0) total += n;
            in.close();
            return new String(buf, 0, total, "UTF-8");
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** LuCI 一键登录：成功返回 sysauth_http cookie。 */
    public static LoginResult login(String base, String user, String pass) {
        LoginResult r = new LoginResult();
        HttpURLConnection conn = null;
        try {
            URL u = new URL(base + "/cgi-bin/luci/");
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(3000);
            conn.setReadTimeout(10000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,*/*");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android " + android.os.Build.VERSION.RELEASE + ") ZWRTManager/1.0");
            String body = "luci_username=" + urlEnc(user == null ? "" : user)
                    + "&luci_password=" + urlEnc(pass == null ? "" : pass);
            OutputStream os = conn.getOutputStream();
            os.write(body.getBytes("UTF-8"));
            os.flush();
            os.close();

            int code = conn.getResponseCode();
            r.httpCode = code;
            String ck = null;
            Map<String, List<String>> hdr = conn.getHeaderFields();
            for (Map.Entry<String, List<String>> e : hdr.entrySet()) {
                if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie") && e.getValue() != null) {
                    for (String v : e.getValue()) {
                        if (v != null && v.startsWith("sysauth_http=")) ck = v;
                    }
                }
            }
            if (ck != null) {
                int semi = ck.indexOf(';');
                r.cookie = semi > 0 ? ck.substring(0, semi) : ck;
                r.ok = true;
            } else {
                r.err = "未获取到登录凭证（HTTP " + code + "，用户名或密码错误？）";
            }
        } catch (Exception ex) {
            r.err = ex.getClass().getSimpleName() + (ex.getMessage() != null ? ": " + ex.getMessage() : "");
        } finally {
            if (conn != null) conn.disconnect();
        }
        return r;
    }

    /** TCP 探测 host:port 是否可达（默认 3 秒超时）。 */
    public static boolean reachable(String base) {
        return reachable(base, 3000);
    }

    /** 带自定义超时的 TCP 探测：轮询等待隧道就绪时用短超时，避免每次白等好几秒。 */
    public static boolean reachable(String base, int timeoutMs) {
        Socket s = new Socket();
        try {
            URL u = new URL(base);
            int port = u.getPort() > 0 ? u.getPort() : ("https".equals(u.getProtocol()) ? 443 : 80);
            String host = u.getHost();
            // URL.getHost() 对 IPv6 字面量会带方括号（"[2001:db8::1]"），InetSocketAddress 不认方括号
            if (host != null && host.startsWith("[") && host.endsWith("]")) {
                host = host.substring(1, host.length() - 1);
            }
            s.connect(new InetSocketAddress(host, port), timeoutMs);
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static String urlEnc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
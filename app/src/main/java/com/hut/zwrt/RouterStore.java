package com.hut.zwrt;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 光猫档案仓库：每条档案保存 名称 / 管理地址 / 账号 / 密码 / 上次成功登录时间。
 * 永久保存在应用私有 SharedPreferences（只有本应用可读）。
 */
public class RouterStore {

    public static class Router {
        public long id;
        public String name = "";
        public String host = "";
        /** 远程地址（Tailscale IP，可选）：局域网连不上时自动走这里。 */
        public String remoteHost = "";
        /** 公网 IPv6 直连地址（可选，纯地址不带方括号）：走运营商 IPv6 点对点直连光猫，免 Funnel / 免 VPN。 */
        public String ipv6 = "";
        /** Tailscale Funnel 公网 HTTPS 入口（如 https://xxx.ts.net，可留空）：由 App 自动从路由器 /zwrt-node.txt 导入或手动填写。 */
        public String funnelBase = "";
        public String user = "";
        public String pass = "";
        public long lastOk;
    }

    private static final String PREF = "zwrt_routers";
    private static final String KEY = "list";

    private final SharedPreferences sp;

    public RouterStore(Context ctx) {
        sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public List<Router> loadAll() {
        List<Router> out = new ArrayList<>();
        String raw = sp.getString(KEY, null);
        if (raw == null || raw.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Router r = new Router();
                r.id = o.optLong("id", 0);
                r.name = o.optString("name", "");
                r.host = o.optString("host", "");
                r.remoteHost = o.optString("remoteHost", "");
                r.ipv6 = o.optString("ipv6", "");
                r.funnelBase = o.optString("funnelBase", "");
                r.user = o.optString("user", "");
                r.pass = o.optString("pass", "");
                r.lastOk = o.optLong("lastOk", 0);
                out.add(r);
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void saveAll(List<Router> list) {
        JSONArray arr = new JSONArray();
        try {
            for (Router r : list) {
                JSONObject o = new JSONObject();
                o.put("id", r.id);
                o.put("name", r.name);
                o.put("host", r.host);
                o.put("remoteHost", r.remoteHost);
                o.put("ipv6", r.ipv6);
                o.put("funnelBase", r.funnelBase);
                o.put("user", r.user);
                o.put("pass", r.pass);
                o.put("lastOk", r.lastOk);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        sp.edit().putString(KEY, arr.toString()).apply();
    }

    /** 新增或更新一条档案，返回带 id 的档案。 */
    public Router upsert(Router r) {
        List<Router> list = loadAll();
        if (r.id == 0) {
            r.id = System.currentTimeMillis();
            list.add(r);
        } else {
            boolean found = false;
            for (int i = 0; i < list.size(); i++) {
                if (list.get(i).id == r.id) {
                    list.set(i, r);
                    found = true;
                    break;
                }
            }
            if (!found) list.add(r);
        }
        saveAll(list);
        return r;
    }

    public void delete(long id) {
        List<Router> list = loadAll();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id == id) list.remove(i);
        }
        saveAll(list);
    }

    /** 记录自动刷新到的最新公网 IPv6（宽带重拨后地址会变）。 */
    public void setIpv6(long id, String ipv6) {
        if (ipv6 == null || ipv6.isEmpty()) return;
        List<Router> list = loadAll();
        boolean changed = false;
        for (Router r : list) {
            if (r.id == id && !ipv6.equals(r.ipv6)) {
                r.ipv6 = ipv6;
                changed = true;
            }
        }
        if (changed) saveAll(list);
    }

    /** 记录自动导入的最新 Funnel 入口地址。 */
    public void setFunnelBase(long id, String funnelBase) {
        if (funnelBase == null || funnelBase.isEmpty()) return;
        List<Router> list = loadAll();
        boolean changed = false;
        for (Router r : list) {
            if (r.id == id && !funnelBase.equals(r.funnelBase)) {
                r.funnelBase = funnelBase;
                changed = true;
            }
        }
        if (changed) saveAll(list);
    }

    /** 登录成功后记录时间（并更新账号密码）。 */
    public void markOk(long id, String user, String pass) {
        List<Router> list = loadAll();
        for (Router r : list) {
            if (r.id == id) {
                r.lastOk = System.currentTimeMillis();
                if (user != null && !user.isEmpty()) r.user = user;
                if (pass != null) r.pass = pass;
            }
        }
        saveAll(list);
    }
}
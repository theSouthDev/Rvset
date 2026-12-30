package com.rvset.hook;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * In-process log ring shown by the module UI (and readable over RPC "logs").
 */
final class LogBuffer {

    static final int MAX = 400;

    static final class Entry {
        long id;
        long time;
        String level;
        String tag;
        String msg;
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();
    private static long nextId = 1;

    private LogBuffer() {
    }

    static synchronized long add(String level, String tag, String msg) {
        Entry e = new Entry();
        e.id = nextId++;
        e.time = System.currentTimeMillis();
        e.level = level;
        e.tag = tag;
        if (msg == null) msg = "null";
        if (msg.length() > 1500) msg = msg.substring(0, 1500) + "…";
        e.msg = msg;
        ENTRIES.add(e);
        while (ENTRIES.size() > MAX) ENTRIES.remove(0);
        return e.id;
    }

    static void d(String tag, String msg) {
        add("D", tag, msg);
    }

    static void i(String tag, String msg) {
        add("I", tag, msg);
    }

    static void w(String tag, String msg) {
        add("W", tag, msg);
    }

    static void e(String tag, String msg) {
        add("E", tag, msg);
    }

    static synchronized JSONObject query(JSONObject p) throws Exception {
        long since = p.optLong("since", 0L);
        int limit = p.optInt("limit", 200);
        if (limit <= 0) limit = 200;
        if (limit > 1000) limit = 1000;

        JSONArray arr = new JSONArray();
        long last = since;
        for (Entry e : ENTRIES) {
            if (e.id <= since) continue;
            if (arr.length() >= limit) break;
            JSONObject o = new JSONObject();
            o.put("id", e.id);
            o.put("time", e.time);
            o.put("level", e.level);
            o.put("tag", e.tag);
            o.put("msg", e.msg);
            arr.put(o);
            last = e.id;
        }
        JSONObject r = new JSONObject();
        r.put("logs", arr);
        r.put("since", since);
        r.put("last", last);
        r.put("buffered", ENTRIES.size());
        r.put("lastLogId", ENTRIES.isEmpty() ? 0L : ENTRIES.get(ENTRIES.size() - 1).id);
        return r;
    }

    static synchronized JSONObject clear() throws Exception {
        int n = ENTRIES.size();
        ENTRIES.clear();
        JSONObject r = new JSONObject();
        r.put("cleared", n);
        r.put("lastLogId", nextId - 1);
        return r;
    }

    static synchronized int size() {
        return ENTRIES.size();
    }

    static synchronized String snapshot(int limit) {
        if (limit <= 0) limit = 100;
        int start = Math.max(0, ENTRIES.size() - limit);
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < ENTRIES.size(); i++) {
            Entry e = ENTRIES.get(i);
            sb.append(e.time).append(' ').append(e.level).append('/').append(e.tag)
                    .append(' ').append(e.msg).append('\n');
        }
        return sb.toString();
    }
}

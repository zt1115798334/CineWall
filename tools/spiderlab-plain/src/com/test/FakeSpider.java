package com.test;

import com.github.catvod.crawler.Spider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;

/**
 * 明文验证用 spider：不加密、不带 .so，只证明 App 内运行桥这条链路是通的
 * （下载 → DexClassLoader → Spider.homeContent → JSON 解析 → 影视墙）。
 */
public class FakeSpider extends Spider {

    private static final String BASE = "http://10.0.2.2:8899";

    @Override
    public String homeContent(boolean filter) {
        try {
            JSONObject root = new JSONObject();
            JSONArray classes = new JSONArray();
            classes.put(new JSONObject().put("type_id", "1").put("type_name", "本地测试"));
            root.put("class", classes);
            root.put("list", videos(1));
            return root.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    @Override
    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend) {
        try {
            JSONObject root = new JSONObject();
            root.put("page", 1);
            root.put("pagecount", 1);
            root.put("limit", 8);
            root.put("total", 8);
            root.put("list", videos(100));
            return root.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    @Override
    public String detailContent(List<String> ids) {
        try {
            JSONObject root = new JSONObject();
            JSONArray list = new JSONArray();
            JSONObject vod = new JSONObject();
            String id = ids.isEmpty() ? "v1" : ids.get(0);
            vod.put("vod_id", id);
            vod.put("vod_name", "本地测试影片 " + id.replace("v", ""));
            vod.put("vod_pic", BASE + "/p1.png");
            vod.put("type_name", "测试");
            vod.put("vod_year", "2026");
            vod.put("vod_area", "本地");
            vod.put("vod_remarks", "明文 jar 验证");
            vod.put("vod_actor", "运行桥");
            vod.put("vod_director", "CineWall");
            vod.put("vod_content", "这条数据来自 App 内运行的明文 spider，用来验证 type 3 站点能出墙、能进详情。");
            vod.put("vod_play_from", "本地线路");
            vod.put("vod_play_url", "第1集$" + BASE + "/demo.mp4");
            list.put(vod);
            root.put("list", list);
            return root.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    @Override
    public String searchContent(String key, boolean quick) {
        return categoryContent("1", "1", false, new HashMap<>());
    }

    private JSONArray videos(int offset) {
        JSONArray list = new JSONArray();
        for (int i = 1; i <= 8; i++) {
            try {
                JSONObject v = new JSONObject();
                v.put("vod_id", "v" + i);
                v.put("vod_name", "本地测试影片 " + (offset + i));
                v.put("vod_pic", BASE + "/p" + i + ".png");
                v.put("vod_remarks", "明文 spider");
                list.put(v);
            } catch (Exception ignored) {
            }
        }
        return list;
    }
}

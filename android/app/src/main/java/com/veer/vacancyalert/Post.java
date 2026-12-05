package com.veer.vacancyalert;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One vacancy notice, as written by the checker in data/vacancies.json. */
final class Post {
    String id;
    String title;
    String source;
    String url;
    String type;        // "permanent" or "contractual"
    String lastDate;    // yyyy-MM-dd, or null when the checker couldn't read it
    String firstSeen;   // yyyy-MM-dd
    boolean multi;      // notice covers several subjects, English included
    boolean unconfirmed; // notice couldn't be read (e.g. scanned PDF)
    boolean fromPhone;   // found by the phone itself (sites that block GitHub)
    String english;      // "yes" (in title), "likely" (in the notice), "unknown"
    String qualification; // e.g. "Master's (55%) + NET/SET, or PhD", or null
    String selection;     // e.g. "Written exam + interview", or null

    boolean englishKnown() {
        return !"unknown".equals(english);
    }

    boolean contractual() {
        return "contractual".equals(type);
    }

    static Post from(JSONObject o) {
        Post p = new Post();
        p.id = o.optString("id");
        p.title = o.optString("title");
        p.source = o.optString("source");
        p.url = o.optString("url");
        p.type = o.optString("type", "permanent");
        p.lastDate = o.isNull("last_date") ? null : o.optString("last_date", null);
        if (p.lastDate != null && p.lastDate.isEmpty()) p.lastDate = null;
        p.firstSeen = o.optString("first_seen", "");
        p.multi = o.optBoolean("multi_subject", false);
        p.unconfirmed = o.optBoolean("subject_unconfirmed", false);
        p.fromPhone = o.optBoolean("from_phone", false);
        p.english = o.optString("english", p.unconfirmed ? "unknown" : (p.multi ? "likely" : "yes"));
        p.qualification = o.isNull("qualification") ? null : o.optString("qualification", null);
        p.selection = o.isNull("selection") ? null : o.optString("selection", null);
        if (p.qualification != null && p.qualification.isEmpty()) p.qualification = null;
        if (p.selection != null && p.selection.isEmpty()) p.selection = null;
        return p;
    }

    JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("title", title);
            o.put("source", source);
            o.put("url", url);
            o.put("type", type);
            o.put("last_date", lastDate == null ? JSONObject.NULL : lastDate);
            o.put("first_seen", firstSeen);
            o.put("multi_subject", multi);
            o.put("subject_unconfirmed", unconfirmed);
            o.put("from_phone", fromPhone);
            o.put("english", english);
            o.put("qualification", qualification == null ? JSONObject.NULL : qualification);
            o.put("selection", selection == null ? JSONObject.NULL : selection);
        } catch (JSONException ignored) {
        }
        return o;
    }

    static JSONArray allSourcesOf(String json) {
        try {
            return new JSONObject(json).optJSONArray("all_sources");
        } catch (Exception e) {
            return null;
        }
    }

    static JSONArray phoneSourcesOf(String json) {
        try {
            return new JSONObject(json).optJSONArray("phone_sources");
        } catch (JSONException e) {
            return null;
        }
    }

    static List<Post> parseAll(String json) throws JSONException {
        List<Post> out = new ArrayList<>();
        JSONArray arr = new JSONObject(json).optJSONArray("posts");
        if (arr == null) return out;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null) out.add(from(o));
        }
        return out;
    }

    static String updatedOf(String json) {
        try {
            JSONObject o = new JSONObject(json);
            return o.isNull("updated") ? null : o.optString("updated", null);
        } catch (JSONException e) {
            return null;
        }
    }
}

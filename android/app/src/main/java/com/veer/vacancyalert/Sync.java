package com.veer.vacancyalert;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Gets vacancies (from GitHub and from the phone's own checks) and notifies. */
final class Sync {
    static final long PHONE_EVERY_MS = 4L * 60 * 60 * 1000;   // phone checks at most every 4 h
    static final int KEEP_DAYS = 90;

    static String download() throws IOException {
        if (BuildConfig.DATA_URL == null || BuildConfig.DATA_URL.isEmpty()) {
            throw new IOException("No data address built into this app");
        }
        URL u = new URL(BuildConfig.DATA_URL + "?t=" + System.currentTimeMillis());
        HttpURLConnection con = (HttpURLConnection) u.openConnection();
        con.setConnectTimeout(20000);
        con.setReadTimeout(30000);
        con.setUseCaches(false);
        try {
            int code = con.getResponseCode();
            if (code != 200) throw new IOException("Server answered " + code);
            try (InputStream in = con.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            con.disconnect();
        }
    }

    /** Server list + phone-found posts, newest first, no duplicates. */
    static List<Post> merged(Context ctx) {
        Store st = new Store(ctx);
        Map<String, Post> all = new LinkedHashMap<>();
        try {
            if (st.cache() != null) for (Post p : Post.parseAll(st.cache())) all.put(p.id, p);
        } catch (Exception ignored) {
        }
        try {
            for (Post p : Post.parseAll(st.phonePosts())) {
                if (!all.containsKey(p.id)) all.put(p.id, p);
            }
        } catch (Exception ignored) {
        }
        List<Post> list = new ArrayList<>(all.values());
        list.sort((a, b) -> b.firstSeen.compareTo(a.firstSeen));
        return list;
    }

    /** Downloads GitHub's list. */
    static synchronized List<Post> run(Context ctx, boolean notify) throws Exception {
        String json = download();
        Post.parseAll(json);              // throws if the file is broken
        new Store(ctx).setCache(json);
        List<Post> posts = merged(ctx);
        finish(ctx, notify, posts);
        return posts;
    }

    static boolean phoneDue(Context ctx) {
        return System.currentTimeMillis() - new Store(ctx).lastPhoneCheck() > PHONE_EVERY_MS;
    }

    /** Visits the sites that block GitHub, straight from the phone. */
    static synchronized List<Post> phoneCheck(Context ctx, boolean notify) {
        Store st = new Store(ctx);
        JSONArray sources = st.cache() == null ? null : Post.phoneSourcesOf(st.cache());
        PhoneChecker.Result res = PhoneChecker.run(sources);

        Map<String, Post> keep = new LinkedHashMap<>();
        LocalDate cutoff = LocalDate.now().minusDays(KEEP_DAYS);
        try {
            for (Post p : Post.parseAll(st.phonePosts())) {
                boolean recent = !LocalDate.parse(p.firstSeen).isBefore(cutoff);
                boolean open = p.lastDate != null && !LocalDate.parse(p.lastDate).isBefore(LocalDate.now());
                if (recent || open) keep.put(p.id, p);
            }
        } catch (Exception ignored) {
        }
        for (Post p : res.posts) {
            if (!keep.containsKey(p.id)) keep.put(p.id, p);   // keep the original "found" date
        }
        JSONArray arr = new JSONArray();
        for (Post p : keep.values()) arr.put(p.toJson());
        try {
            st.setPhonePosts(new JSONObject().put("posts", arr).toString());
        } catch (Exception ignored) {
        }
        st.setPhoneCheck(System.currentTimeMillis(),
                "Phone reached " + res.reached + " of " + res.total + " government sites");

        List<Post> posts = merged(ctx);
        finish(ctx, notify, posts);
        return posts;
    }

    /** New-post notifications and last-date reminders. */
    private static void finish(Context ctx, boolean notify, List<Post> posts) {
        Store st = new Store(ctx);
        Set<String> seen = st.set("seen");
        List<Post> fresh = new ArrayList<>();
        for (Post p : posts) {
            // Only posts known to be for English trigger alerts.
            if (!seen.contains(p.id) && p.englishKnown()) fresh.add(p);
        }
        // On the very first download, everything is "new": don't flood the user.
        if (notify && st.initialized() && !fresh.isEmpty()) {
            Notifier.newPosts(ctx, fresh);
        }
        Set<String> updated = new HashSet<>(seen);
        for (Post p : posts) updated.add(p.id);
        st.putSet("seen", updated);
        st.setInitialized();
        Notifier.reminders(ctx, posts, st);
    }
}

package com.veer.vacancyalert;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Downloads the vacancy list from GitHub and handles notifications. */
final class Sync {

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

    /**
     * Fetches the latest list, stores it, notifies about new posts (if notify
     * is true) and sends any due last-date reminders. Returns the posts.
     */
    static synchronized List<Post> run(Context ctx, boolean notify) throws Exception {
        String json = download();
        List<Post> posts = Post.parseAll(json);   // throws if the file is broken
        Store st = new Store(ctx);
        st.setCache(json);

        Set<String> seen = st.set("seen");
        List<Post> fresh = new ArrayList<>();
        for (Post p : posts) {
            if (!seen.contains(p.id)) fresh.add(p);
        }
        // On the very first download, everything is "new": don't flood the user.
        if (notify && st.initialized() && !fresh.isEmpty()) {
            Notifier.newPosts(ctx, fresh);
        }
        for (Post p : posts) seen.add(p.id);
        st.putSet("seen", seen);
        st.setInitialized();

        Notifier.reminders(ctx, posts, st);
        return posts;
    }
}

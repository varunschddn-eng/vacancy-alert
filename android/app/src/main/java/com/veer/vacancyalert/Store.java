package com.veer.vacancyalert;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Everything the app remembers on the phone. */
final class Store {
    private final SharedPreferences sp;

    Store(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("vacancy", Context.MODE_PRIVATE);
    }

    String cache() {
        return sp.getString("cache", null);
    }

    void setCache(String json) {
        sp.edit().putString("cache", json).apply();
    }

    String phonePosts() {
        return sp.getString("phone_posts", "{\"posts\":[]}");
    }

    void setPhonePosts(String json) {
        sp.edit().putString("phone_posts", json).apply();
    }

    long lastPhoneCheck() {
        return sp.getLong("phone_checked", 0);
    }

    void setPhoneCheck(long when, String status) {
        sp.edit().putLong("phone_checked", when).putString("phone_status", status).apply();
    }

    String phoneStatus() {
        return sp.getString("phone_status", null);
    }

    Set<String> set(String key) {
        return new HashSet<>(sp.getStringSet(key, Collections.<String>emptySet()));
    }

    void putSet(String key, Set<String> value) {
        sp.edit().putStringSet(key, new HashSet<>(value)).apply();
    }

    boolean isSaved(String id) {
        return set("saved").contains(id);
    }

    /** Returns true if the post is now saved. */
    boolean toggleSaved(String id) {
        Set<String> s = set("saved");
        boolean nowSaved;
        if (s.contains(id)) {
            s.remove(id);
            nowSaved = false;
        } else {
            s.add(id);
            nowSaved = true;
        }
        putSet("saved", s);
        return nowSaved;
    }

    String customDate(String id) {
        return sp.getString("date_" + id, null);
    }

    void setCustomDate(String id, String isoDate) {
        sp.edit().putString("date_" + id, isoDate).apply();
    }

    /** The last date to use: the one you typed in, otherwise the checker's. */
    String effectiveDate(Post p) {
        String c = customDate(p.id);
        return c != null ? c : p.lastDate;
    }

    boolean initialized() {
        return sp.getBoolean("initialized", false);
    }

    void setInitialized() {
        sp.edit().putBoolean("initialized", true).apply();
    }
}

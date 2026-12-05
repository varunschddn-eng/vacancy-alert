package com.veer.vacancyalert;

import android.text.Html;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks the government websites that block GitHub's (foreign) computers.
 * Runs on the phone, which is in India, so those sites answer.
 * Simpler than the GitHub checker: it reads link text only (no PDFs).
 */
final class PhoneChecker {

    static final class Result {
        List<Post> posts = new ArrayList<>();
        int reached = 0;
        int total = 0;
    }

    private static final int F = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final Pattern ANCHOR = Pattern.compile("<a\\b([^>]*)>(.*?)</a>", F | Pattern.DOTALL);
    private static final Pattern HREF = Pattern.compile("href\\s*=\\s*[\"']([^\"']+)[\"']", F);
    private static final Pattern TITLE = Pattern.compile("title\\s*=\\s*[\"']([^\"']+)[\"']", F);
    private static final Pattern TAGS = Pattern.compile("<[^>]+>");

    private static final Pattern POST = Pattern.compile(
            "assistant\\s*professor|asst\\.?\\s*prof|asstt\\.?\\s*prof|lecturer|guest\\s*faculty|"
            + "contractual\\s*faculty|teaching\\s*faculty|सहायक\\s*आचार्य|सहायक\\s*प्राध्यापक|"
            + "असिस्टेंट\\s*प्रोफेसर|अतिथि\\s*(विद्वान|प्राध्यापक|शिक्षक)", F);
    private static final Pattern SCHOOL = Pattern.compile(
            "\\b(tgt|pgt|prt)\\b|school|inter\\s*college|intermediate|\\bgic\\b|polytechnic|\\biti\\b|"
            + "nursing|medical\\s*college|\\baiims\\b|विद्यालय|इंटर\\s*कॉलेज", F);
    private static final Pattern NOT_VACANCY = Pattern.compile(
            "result|answer\\s*key|admit\\s*card|call\\s*letter|cut\\s*-?\\s*off|merit\\s*list|syllabus|"
            + "exam\\s*(date|schedule|city)|interview\\s*(schedule|programme|program|letter)|"
            + "document\\s*verification|score\\s*card|\\bmarks\\b|परिणाम|उत्तर\\s*कुंजी|प्रवेश\\s*पत्र", F);
    private static final Pattern NEWS = Pattern.compile(
            "\\bjoins?\\b|appointed|alumn|congratulat|award|felicitat|story|obituary|condolence|"
            + "seminar|conference|workshop|webinar|\\blecture\\b|memorial|newsletter|achievement", F);
    private static final Pattern VACANCY = Pattern.compile(
            "advertisement|advt|recruitment|vacanc|application|apply|walk[\\s-]*in|notification|"
            + "engagement|empanel|invit|online\\s*form|\\bposts?\\b|विज्ञापन|भर्ती|रिक्त|आवेदन", F);
    private static final Pattern ENGLISH = Pattern.compile("\\benglish\\b|अंग्रेजी|अंग्रेज़ी", F);
    private static final Pattern OTHER = Pattern.compile(
            "\\b(hindi|sanskrit|urdu|history|geography|economics|political science|sociology|"
            + "psychology|philosophy|mathematics|physics|chemistry|botany|zoology|commerce|"
            + "education|home science|music|computer|law|biotechnology|statistics|"
            + "physical education|fine arts|geology)\\b", F);
    private static final Pattern MANY = Pattern.compile(
            "various\\s*subjects|different\\s*subjects|multiple\\s*subjects|all\\s*subjects|विभिन्न\\s*विषय", F);
    private static final Pattern CONTRACT = Pattern.compile(
            "guest|ad[\\s-]?hoc|contract|temporary|visiting|part[\\s-]?time|on\\s*tenure|अतिथि|संविदा|अस्थायी", F);
    private static final Pattern WALKIN = Pattern.compile("walk[\\s-]*in", F);
    private static final Pattern YEAR = Pattern.compile("\\b(20[0-4]\\d)\\b");
    private static final Pattern LAST = Pattern.compile(
            "last\\s*date|closing\\s*date|end\\s*date|अंतिम\\s*तिथि|अन्तिम\\s*तिथि", F);
    private static final Pattern NUM_DATE = Pattern.compile("(\\d{1,2})[./-](\\d{1,2})[./-](\\d{4})");

    static Result run(JSONArray sources) {
        Result res = new Result();
        if (sources == null || sources.length() == 0) return res;
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<List<Post>>> jobs = new ArrayList<>();
        for (int i = 0; i < sources.length(); i++) {
            JSONObject s = sources.optJSONObject(i);
            if (s == null) continue;
            final String name = s.optString("name");
            final JSONArray urls = s.optJSONArray("urls");
            if (urls == null) continue;
            res.total++;
            jobs.add(pool.submit(() -> {
                List<Post> found = null;
                for (int j = 0; j < urls.length(); j++) {
                    try {
                        String page = urls.getString(j);
                        String html = fetch(page);
                        if (found == null) found = new ArrayList<>();
                        found.addAll(scan(name, page, html));
                    } catch (Exception ignored) {
                        // site unreachable; try the next address
                    }
                }
                return found;   // null means the site couldn't be reached
            }));
        }
        Map<String, Post> unique = new LinkedHashMap<>();
        for (Future<List<Post>> f : jobs) {
            try {
                List<Post> found = f.get(90, TimeUnit.SECONDS);
                if (found != null) {
                    res.reached++;
                    for (Post p : found) unique.put(p.id, p);
                }
            } catch (Exception ignored) {
                f.cancel(true);
            }
        }
        pool.shutdownNow();
        res.posts.addAll(unique.values());
        return res;
    }

    static String fetch(String address) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(address).openConnection();
        con.setConnectTimeout(20000);
        con.setReadTimeout(30000);
        con.setInstanceFollowRedirects(true);
        con.setRequestProperty("User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36");
        con.setRequestProperty("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8");
        try {
            int code = con.getResponseCode();
            if (code >= 400) throw new Exception("HTTP " + code);
            try (InputStream in = con.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0 && out.size() < 3_000_000) out.write(buf, 0, n);
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            con.disconnect();
        }
    }

    private static String clean(String html) {
        String t = TAGS.matcher(html).replaceAll(" ");
        t = Html.fromHtml(t, Html.FROM_HTML_MODE_LEGACY).toString();
        return t.replaceAll("\\s+", " ").trim();
    }

    static List<Post> scan(String source, String page, String html) {
        List<Post> out = new ArrayList<>();
        int oldYear = Calendar.getInstance().get(Calendar.YEAR) - 1;
        String today = LocalDate.now().toString();
        Matcher m = ANCHOR.matcher(html);
        while (m.find()) {
            Matcher h = HREF.matcher(m.group(1));
            if (!h.find()) continue;
            String href = h.group(1).trim();
            if (href.startsWith("javascript:") || href.startsWith("mailto:") || href.startsWith("#")) continue;
            String text = clean(m.group(2));
            Matcher t = TITLE.matcher(m.group(1));
            if (t.find()) text = (text + " " + clean(t.group(1))).trim();
            if (text.length() < 8) continue;

            if (!POST.matcher(text).find()) continue;
            if (!VACANCY.matcher(text).find()) continue;
            if (SCHOOL.matcher(text).find() || NOT_VACANCY.matcher(text).find()
                    || NEWS.matcher(text).find()) continue;
            Matcher y = YEAR.matcher(text);
            int maxYear = 0;
            while (y.find()) maxYear = Math.max(maxYear, Integer.parseInt(y.group(1)));
            if (maxYear > 0 && maxYear < oldYear) continue;

            boolean english = ENGLISH.matcher(text).find();
            boolean others = OTHER.matcher(text).find();
            boolean many = MANY.matcher(text).find();
            if (!english && others && !many) continue;   // a specific other subject

            String url;
            try {
                url = new URL(new URL(page), href).toString();
            } catch (Exception e) {
                continue;
            }
            Post p = new Post();
            p.id = sha12(url);
            p.title = text.length() > 220 ? text.substring(0, 220) : text;
            p.source = source;
            p.url = url;
            p.type = CONTRACT.matcher(text).find() ? "contractual" : "permanent";
            p.multi = english ? (others || many) : false;
            p.unconfirmed = !english;
            p.english = english ? "yes" : "unknown";
            p.selection = WALKIN.matcher(text).find() ? "Interview only (walk-in)" : null;
            p.qualification = null;
            p.lastDate = lastDate(text);
            p.firstSeen = today;
            p.fromPhone = true;
            out.add(p);
        }
        return out;
    }

    private static String lastDate(String text) {
        Matcher k = LAST.matcher(text);
        while (k.find()) {
            String after = text.substring(k.end(), Math.min(text.length(), k.end() + 50));
            Matcher d = NUM_DATE.matcher(after);
            if (d.find()) {
                try {
                    LocalDate date = LocalDate.of(Integer.parseInt(d.group(3)),
                            Integer.parseInt(d.group(2)), Integer.parseInt(d.group(1)));
                    if (!date.isBefore(LocalDate.now().minusDays(7))) return date.toString();
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    static String sha12(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}

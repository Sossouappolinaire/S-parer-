package com.stemnotes;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Paroles officielles, gratuites et sans clé API :
 * 1) LRCLIB (https://lrclib.net) : paroles synchronisées (ou simples) ;
 * 2) Lyrics.ovh (https://api.lyrics.ovh) : paroles simples, en secours.
 * Le texte synchronisé est converti au format de l'appli : « m:ss.s  phrase », une phrase par ligne.
 */
final class LyricsClient {

    private static final String LRCLIB = "https://lrclib.net/api/";
    private static final String OVH = "https://api.lyrics.ovh/v1/";
    private static final String UA = "StemNotes/1.7 (Android)";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final Pattern TS = Pattern.compile("\\[(\\d+):(\\d{1,2}(?:[.:]\\d+)?)\\]");

    static final class Result {
        final String text;
        final boolean synced;
        final String source;

        Result(String text, boolean synced, String source) {
            this.text = text;
            this.synced = synced;
            this.source = source;
        }
    }

    private LyricsClient() {}

    /** Cherche les paroles ; renvoie null si aucune source n'a le morceau. */
    static Result fetch(String title, String artist, int durationSec) {
        String t = clean(title);
        String a = clean(artist);
        if (t.isEmpty()) return null;

        Result r = null;
        try {
            r = lrclib(t, a, durationSec);
        } catch (Exception ignored) {
        }
        if (r != null) return r;

        if (!a.isEmpty()) {
            try {
                r = ovh(a, t);
            } catch (Exception ignored) {
            }
        }
        return r;
    }

    /** Sépare « Artiste - Titre » (nom de fichier) ; sans tiret, l'artiste reste vide. */
    static String[] splitName(String name) {
        String n = name == null ? "" : name.replace('_', ' ').trim();
        int i = n.indexOf(" - ");
        if (i > 0) return new String[]{n.substring(0, i).trim(), n.substring(i + 3).trim()};
        return new String[]{"", n};
    }

    // ------------------------------------------------------------------ LRCLIB
    private static Result lrclib(String title, String artist, int dur) throws Exception {
        // 1) correspondance exacte (artiste + titre + durée)
        if (!artist.isEmpty()) {
            String url = LRCLIB + "get?artist_name=" + enc(artist) + "&track_name=" + enc(title)
                    + (dur > 0 ? "&duration=" + dur : "");
            String body = get(url, true);
            if (body != null) {
                Result r = fromEntry(new JSONObject(body));
                if (r != null) return r;
            }
        }
        // 2) recherche libre, on garde la meilleure entrée (synchronisée, durée la plus proche)
        String q = artist.isEmpty() ? title : artist + " " + title;
        String body = get(LRCLIB + "search?q=" + enc(q), true);
        if (body == null) return null;
        JSONArray arr = new JSONArray(body);
        JSONObject best = null;
        double bestScore = -1e9;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.getJSONObject(i);
            if (o.optBoolean("instrumental", false)) continue;
            boolean sy = !o.isNull("syncedLyrics") && !o.optString("syncedLyrics", "").isEmpty();
            boolean pl = !o.isNull("plainLyrics") && !o.optString("plainLyrics", "").isEmpty();
            if (!sy && !pl) continue;
            double score = sy ? 100 : 0;
            if (dur > 0 && o.has("duration")) {
                double d = Math.abs(o.optDouble("duration", 0) - dur);
                if (d > 8) continue; // autre version du morceau : paroles décalées
                score -= d * 5;
            }
            if (!artist.isEmpty() && o.optString("artistName", "").toLowerCase(Locale.ROOT)
                    .contains(artist.toLowerCase(Locale.ROOT))) score += 30;
            if (score > bestScore) {
                bestScore = score;
                best = o;
            }
        }
        return best == null ? null : fromEntry(best);
    }

    private static Result fromEntry(JSONObject o) {
        if (o.optBoolean("instrumental", false)) return null;
        String synced = o.isNull("syncedLyrics") ? "" : o.optString("syncedLyrics", "");
        if (!synced.isEmpty()) {
            String conv = convertLrc(synced);
            if (!conv.isEmpty()) return new Result(conv, true, "LRCLIB");
        }
        String plain = o.isNull("plainLyrics") ? "" : o.optString("plainLyrics", "").trim();
        if (!plain.isEmpty()) return new Result(plain, false, "LRCLIB");
        return null;
    }

    /** « [01:23.45] texte » devient « 1:23.5  texte ». Les lignes vides sont ignorées. */
    static String convertLrc(String lrc) {
        StringBuilder sb = new StringBuilder();
        for (String line : lrc.split("\n")) {
            Matcher m = TS.matcher(line);
            int end = 0;
            java.util.ArrayList<Double> times = new java.util.ArrayList<>();
            while (m.find() && m.start() == end) {
                double sec = Integer.parseInt(m.group(1)) * 60
                        + Double.parseDouble(m.group(2).replace(':', '.'));
                times.add(sec);
                end = m.end();
            }
            if (times.isEmpty()) continue;
            String text = line.substring(end).trim();
            if (text.isEmpty()) continue;
            for (double sec : times) {
                int min = (int) (sec / 60);
                sb.append(String.format(Locale.US, "%d:%04.1f  %s\n", min, sec - min * 60, text));
            }
        }
        return sb.toString().trim();
    }

    // -------------------------------------------------------------- Lyrics.ovh
    private static Result ovh(String artist, String title) throws Exception {
        String body = get(OVH + enc(artist) + "/" + enc(title), true);
        if (body == null) return null;
        String l = new JSONObject(body).optString("lyrics", "").replace("\r\n", "\n").trim();
        return l.isEmpty() ? null : new Result(l, false, "Lyrics.ovh");
    }

    // ------------------------------------------------------------------ utils
    /** Retire les mentions parasites : « (Official Video) », « [Lyrics] », « ft. … » n'est pas touché. */
    private static String clean(String s) {
        if (s == null) return "";
        String r = s.replace('_', ' ')
                .replaceAll("(?i)[\\(\\[][^\\)\\]]*(official|video|clip|lyrics|audio|hd|hq|remaster)[^\\)\\]]*[\\)\\]]", "")
                .replaceAll("\\s+", " ").trim();
        return r;
    }

    private static String enc(String s) throws IOException {
        return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
    }

    /** Renvoie le corps, ou null en cas de 404 (morceau inconnu). Les autres erreurs lèvent une exception. */
    private static String get(String url, boolean allow404) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000);
        c.setReadTimeout(25000);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "application/json");
        int code = c.getResponseCode();
        if (code == 404 && allow404) return null;
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = "";
        if (is != null) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] b = new byte[8192];
            int r;
            while ((r = is.read(b)) > 0) bo.write(b, 0, r);
            is.close();
            body = new String(bo.toByteArray(), UTF8);
        }
        if (code >= 400) throw new IOException("HTTP " + code);
        return body;
    }
}

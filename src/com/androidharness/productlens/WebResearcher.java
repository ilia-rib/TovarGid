package com.androidharness.productlens;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Ищет информацию о товаре в открытых источниках без API-ключей:
 * Википедия, поисковая выдача (Bing RSS / DuckDuckGo), чтение страниц,
 * извлечение описания, характеристик, цен и картинок.
 */
public final class WebResearcher {

    public interface Logger { void log(String line); }

    public static class Price {
        public String source, amount, currency, url;
    }

    public static class FoundImage {
        public String url, source;
        public Bitmap bitmap;
    }

    public static class Research {
        public String name = "";
        public String summary = "";
        public final List<String> facts = new ArrayList<>();
        public final List<String> characteristics = new ArrayList<>();
        public final List<Price> prices = new ArrayList<>();
        public final List<FoundImage> images = new ArrayList<>();
        public final List<String> sources = new ArrayList<>();
        public int pagesRead = 0;
    }

    private static class Hit {
        final String title, url, snippet;
        Hit(String t, String u, String s) { title = t; url = u; snippet = s; }
    }

    private static final String UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36";

    private static final Pattern RUB_RE = Pattern.compile(
            "(?<![\\d.,])(\\d{1,3}(?:[ \\u00A0\\u202F]\\d{3})+|\\d{3,7})(?:[.,]\\d{1,2})?\\s?"
                    + "(?:₽|руб\\.?|рублей|рубля|рубль|р\\.|RUB\\b)");
    private static final Pattern USD_RE = Pattern.compile(
            "(?:\\$|USD\\s?)\\s?(\\d{1,3}(?:[ ,\\u00A0]\\d{3})*(?:[.,]\\d{1,2})?)");
    private static final Pattern EUR_RE = Pattern.compile(
            "(\\d{1,3}(?:[ ,\\u00A0]\\d{3})*(?:[.,]\\d{1,2})?)\\s?(?:€|EUR\\b)");
    private static final Pattern CHAR_RE = Pattern.compile(
            "(?m)^[ \\t>•·*\\-]*([А-ЯЁA-Z][А-ЯЁа-яёA-Za-z0-9 \\-/()]{1,32}?)[ \\t]*[:—–][ \\t]*(.{1,70}?)[ \\t]*$");
    private static final Pattern IMG_RE = Pattern.compile(
            "(?is)<img[^>]+?(?:data-src|data-original|src)\\s*=\\s*[\"']([^\"']+)[\"']");
    private static final Pattern OG_RE1 = Pattern.compile(
            "(?is)<meta[^>]+?(?:property|name)\\s*=\\s*[\"']og:image[\"'][^>]*>");
    private static final Pattern OG_RE2 = Pattern.compile(
            "(?is)content\\s*=\\s*[\"']([^\"']+)[\"'][^>]*?(?:property|name)\\s*=\\s*[\"']og:image[\"']");
    private static final Pattern CONTENT_ATTR = Pattern.compile(
            "(?is)content\\s*=\\s*[\"']([^\"']+)[\"']");

    /** Слова категорий товаров и поисковых запросов — не считаются отличительными признаками модели. */
    private static final Set<String> GENERIC_WORDS = new LinkedHashSet<>(Arrays.asList(
            "кофемашина", "кофеварка", "кофемолка", "смартфон", "телефон", "ноутбук", "планшет", "телевизор",
            "пылесос", "наушники", "колонка", "камера", "фотоаппарат", "робот", "чайник", "миксер", "блендер",
            "утюг", "холодильник", "стиральная", "посудомоечная", "микроволновка", "духовка", "плита", "тостер",
            "мультиварка", "монитор", "клавиатура", "мышь", "принтер", "куртка", "обувь", "кроссовки", "сумка",
            "рюкзак", "стол", "стул", "диван", "кровать", "шкаф", "лампа", "светильник", "игрушка", "конструктор",
            "велосипед", "самокат", "автомобиль", "дрель", "шуруповерт", "перфоратор", "газонокосилка", "часы",
            "умные", "беспроводные", "беспроводная", "автоматическая", "автоматическая", "ручная", "профессиональная",
            "купить", "цена", "цены", "характеристики", "отзывы", "интернет", "магазин", "доставка", "каталог",
            "модель", "новый", "новая", "черный", "чёрный", "белый", "серый", "серебристый", "цвет", "для", "дома"));

    private WebResearcher() {}

    // ------------------------------------------------------------------ main

    public static Research research(String name, Logger log) {
        Research r = new Research();
        r.name = name;
        long deadline = System.currentTimeMillis() + 170000L;

        // 1. Википедия
        log.log("Википедия: поиск статьи…");
        List<String> wikiSources = new ArrayList<>();
        String wiki = wikipedia(name, log, wikiSources);
        if (wiki.length() > 0) {
            r.summary = wiki;
            r.sources.addAll(wikiSources);
            log.log("Википедия: статья найдена");
        } else {
            log.log("Википедия: статья не найдена");
        }

        // 2. Поиск
        List<String> queries = new ArrayList<>();
        queries.add(name + " характеристики");
        queries.add(name + " цена купить");
        Map<String, Hit> seen = new LinkedHashMap<>();
        List<Hit> hits = new ArrayList<>();
        for (int qi = 0; qi < queries.size(); qi++) {
            String q = queries.get(qi);
            if (qi > 0 && hits.size() >= 10) break;
            if (System.currentTimeMillis() > deadline - 80000L) break;
            log.log("Поиск в сети: «" + q + "»");
            List<Hit> found = searchDdg(q, log);
            if (found.size() < 5) {
                List<Hit> bing = searchBing(q, log);
                for (Hit h : bing) {
                    if (!hasUrl(found, h.url)) found.add(h);
                }
            }
            found = filterScheme(found, log);
            int added = 0;
            for (Hit h : found) {
                if (skipUrl(h.url)) continue;
                String key = normalizeUrl(h.url);
                if (seen.containsKey(key)) continue;
                seen.put(key, h);
                hits.add(h);
                added++;
                if (hits.size() >= 16) break;
            }
            log.log("  новых результатов: " + added);
            if (hits.size() >= 16) break;
        }
        if (hits.isEmpty()) log.log("  поисковики не вернули результатов");

        // 3. Чтение страниц
        List<String> keys = distinctiveTokens(name);
        if (!keys.isEmpty()) log.log("Отличительные слова: " + keys);
        int pages = 0;
        List<String> imageCandidates = new ArrayList<>();
        for (Hit h : hits) {
            if (pages >= 5) break;
            if (System.currentTimeMillis() > deadline - 45000L) break;
            log.log("Чтение: " + shortHost(h.url));
            try {
                String html = http(h.url, null, 900000, "text/html,application/xhtml+xml");
                pages++;
                r.pagesRead++;
                String text = htmlToText(html);
                int need = keys.isEmpty() ? 0 : Math.min(2, keys.size());
                int titleKeys = distinctKeys(pageTitle(html) + " " + h.title, keys);
                boolean titleMatch = keys.isEmpty() || titleKeys >= need;
                String head = text.length() > 20000 ? text.substring(0, 20000) : text;
                boolean relevant = titleMatch || distinctKeys(head, keys) >= need;
                String host = host(h.url);
                if (relevant) {
                    extractPrices(text, host, h.url, r.prices, keys);
                    r.sources.add(clean(h.title) + " — " + h.url);
                }
                if (titleMatch) {
                    extractChars(text, r.characteristics);
                    extractFacts(text, name, r.facts, keys);
                } else if (relevant) {
                    extractFacts(text, name, r.facts, keys);
                    log.log("  характеристики пропущены: страница не карточка товара");
                } else {
                    log.log("  страница не про этот товар: всё пропущено");
                }
                collectImages(html, h.url, imageCandidates, 12);
            } catch (Exception e) {
                log.log("  не удалось прочитать: " + e.getMessage());
            }
        }

        // 4. Сниппеты выдачи
        for (Hit h : hits) {
            if (h.snippet == null || h.snippet.isEmpty()) continue;
            int need = keys.isEmpty() ? 0 : Math.min(2, keys.size());
            if (!keys.isEmpty() && distinctKeys(h.snippet + " " + h.title, keys) < need) continue;
            extractPrices(h.snippet, host(h.url), h.url, r.prices, keys);
            extractFacts(h.snippet, name, r.facts, keys);
        }
        if (r.sources.isEmpty() && !hits.isEmpty()) {
            for (Hit h : hits) {
                if (r.sources.size() >= 6) break;
                if (!keys.isEmpty() && distinctKeys(h.title + " " + h.snippet, keys) < Math.min(2, keys.size())) continue;
                r.sources.add(clean(h.title) + " — " + h.url);
            }
        }

        // 5. Картинки
        if (imageCandidates.isEmpty()) {
            log.log("Изображения на страницах не найдены");
        } else {
            log.log("Загрузка изображений из интернета (кандидатов: " + imageCandidates.size() + ")…");
            Set<String> tried = new LinkedHashSet<>();
            for (String imgUrl : imageCandidates) {
                if (r.images.size() >= 6) break;
                if (!tried.add(imgUrl)) continue;
                if (System.currentTimeMillis() > deadline) break;
                Bitmap bm = downloadImage(imgUrl);
                if (bm == null) continue;
                FoundImage fi = new FoundImage();
                fi.url = imgUrl;
                fi.source = host(imgUrl);
                fi.bitmap = bm;
                r.images.add(fi);
                log.log("  изображение " + r.images.size() + ": " + fi.source);
            }
        }

        // 6. Сводное описание
        r.summary = buildSummary(r);
        log.log("Итог поиска: страниц прочитано — " + r.pagesRead + ", по теме — " + r.sources.size()
                + ", характеристик — " + r.characteristics.size()
                + ", цен — " + r.prices.size() + ", фото из сети — " + r.images.size());
        return r;
    }

    // ------------------------------------------------------------- HTTP

    private static String http(String url, String postBody, int maxBytes, String accept) throws IOException {
        return http(url, postBody, maxBytes, accept, 9000, 13000);
    }

    private static String http(String url, String postBody, int maxBytes, String accept,
                               int connectMs, int readMs) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connectMs);
        c.setReadTimeout(readMs);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.7");
        c.setRequestProperty("Accept", accept);
        if (postBody != null) {
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] bytes = postBody.getBytes("UTF-8");
            c.setFixedLengthStreamingMode(bytes.length);
            OutputStream os = c.getOutputStream();
            try {
                os.write(bytes);
            } finally {
                os.close();
            }
        }
        int code;
        try {
            code = c.getResponseCode();
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
        if (code / 100 != 2) {
            c.disconnect();
            throw new IOException("HTTP " + code);
        }
        String enc = "UTF-8";
        String ct = c.getContentType();
        if (ct != null) {
            String low = ct.toLowerCase(Locale.ROOT);
            int i = low.indexOf("charset=");
            if (i >= 0) {
                String cs = ct.substring(i + 8).trim();
                int semi = cs.indexOf(';');
                if (semi >= 0) cs = cs.substring(0, semi);
                cs = cs.replace("\"", "").replace("'", "").trim();
                if (cs.equalsIgnoreCase("windows-1251") || cs.equalsIgnoreCase("cp1251")) enc = "windows-1251";
                else if (cs.equalsIgnoreCase("koi8-r")) enc = "KOI8-R";
                else enc = "UTF-8";
            }
        }
        InputStream in;
        try {
            in = c.getInputStream();
        } catch (IOException e) {
            c.disconnect();
            throw e;
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        try {
            int n;
            while ((n = in.read(buf)) > 0) {
                int take = Math.min(n, maxBytes - total);
                if (take > 0) bos.write(buf, 0, take);
                total += take;
                if (total >= maxBytes) break;
            }
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
            c.disconnect();
        }
        return new String(bos.toByteArray(), enc);
    }

    private static byte[] httpBytes(String url, int maxBytes) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(9000);
        c.setReadTimeout(15000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Accept", "image/avif,image/webp,image/jpeg,image/png,image/*;q=0.8,*/*;q=0.5");
        try {
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new IOException("HTTP " + code);
            String ct = c.getContentType();
            if (ct != null && !ct.toLowerCase(Locale.ROOT).startsWith("image/")) {
                throw new IOException("не изображение");
            }
            InputStream in = c.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            try {
                int n;
                while ((n = in.read(buf)) > 0) {
                    int take = Math.min(n, maxBytes - total);
                    if (take > 0) bos.write(buf, 0, take);
                    total += take;
                    if (total >= maxBytes) break;
                }
            } finally {
                try {
                    in.close();
                } catch (IOException ignored) {
                }
            }
            return bos.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    // ------------------------------------------------------------- Wikipedia

    private static String wikipedia(String name, Logger log, List<String> sources) {
        long budgetEnd = System.currentTimeMillis() + 22000L;
        String[] langs = {"ru", "en"};
        for (String lang : langs) {
            String base = "https://" + lang + ".wikipedia.org";
            // 1) точное название статьи
            String s = trySummary(base, name, lang, log, sources);
            if (s != null) return s;
            if (System.currentTimeMillis() > budgetEnd) continue;
            // 2) поиск статьи через REST
            String found = restSearch(base, name, log);
            if (found != null) {
                s = trySummary(base, found, lang, log, sources);
                if (s != null) return s;
            }
            if (System.currentTimeMillis() > budgetEnd) continue;
            // 3) классический api.php
            s = legacySearch(base, name, lang, log, sources);
            if (s != null) return s;
        }
        return "";
    }

    private static String trySummary(String base, String title, String lang, Logger log, List<String> sources) {
        String enc;
        try {
            enc = URLEncoder.encode(title, "UTF-8").replace("+", "_");
        } catch (Exception e) {
            return null;
        }
        String url = base + "/api/rest_v1/page/summary/" + enc;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String sj = http(url, null, 400000, "application/json", 6000, 8000);
                JSONObject o = new JSONObject(sj);
                if ("disambiguation".equals(o.optString("type"))) return null;
                String extract = o.optString("extract", "");
                if (extract.length() < 40) return null;
                String page = url;
                JSONObject cu = o.optJSONObject("content_urls");
                if (cu != null) {
                    JSONObject desktop = cu.optJSONObject("desktop");
                    if (desktop != null) page = desktop.optString("page", page);
                }
                sources.add("Википедия: " + o.optString("title", title) + " — " + page);
                return extract.trim();
            } catch (Exception e) {
                if (attempt == 1) log.log("Википедия (" + lang + "): " + e.getMessage());
                else sleep(1000);
            }
        }
        return null;
    }

    private static String restSearch(String base, String name, Logger log) {
        try {
            String json = http(base + "/w/rest.php/v1/search/title?limit=1&q=" + URLEncoder.encode(name, "UTF-8"),
                    null, 300000, "application/json", 6000, 8000);
            JSONObject root = new JSONObject(json);
            JSONArray pages = root.optJSONArray("pages");
            if (pages == null || pages.length() == 0) return null;
            String key = pages.getJSONObject(0).optString("key", "");
            return key.isEmpty() ? null : key;
        } catch (Exception e) {
            log.log("Википедия (поиск): " + e.getMessage());
            return null;
        }
    }

    private static String legacySearch(String base, String name, String lang, Logger log, List<String> sources) {
        try {
            String api = base + "/w/api.php?action=query&list=search&format=json&srlimit=1&srsearch="
                    + URLEncoder.encode(name, "UTF-8");
            String json = http(api, null, 300000, "application/json", 6000, 8000);
            JSONObject root = new JSONObject(json);
            JSONObject query = root.optJSONObject("query");
            if (query == null) return null;
            JSONArray arr = query.optJSONArray("search");
            if (arr == null || arr.length() == 0) return null;
            String title = arr.getJSONObject(0).getString("title");
            return trySummary(base, title, lang, log, sources);
        } catch (Exception e) {
            log.log("Википедия (" + lang + ", api.php): " + e.getMessage());
            return null;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    // ------------------------------------------------------------- Search

    private static List<Hit> searchBing(String q, Logger log) {
        List<Hit> out = new ArrayList<>();
        try {
            String url = "https://www.bing.com/search?format=rss&count=15&setlang=ru&cc=ru&q="
                    + URLEncoder.encode(q, "UTF-8");
            String xml = http(url, null, 900000, "application/rss+xml, application/xml, text/xml", 7000, 10000);
            Matcher m = Pattern.compile("(?is)<item>(.*?)</item>").matcher(xml);
            while (m.find() && out.size() < 12) {
                String item = m.group(1);
                String title = tag(item, "title");
                String link = tag(item, "link");
                String desc = tag(item, "description");
                if (link.startsWith("http")) out.add(new Hit(title, link, desc));
            }
            log.log("Bing: " + out.size() + " результатов");
        } catch (Exception e) {
            log.log("Bing: " + e.getMessage());
        }
        return out;
    }

    private static List<Hit> searchDdg(String q, Logger log) {
        List<Hit> hits = new ArrayList<>();
        String body;
        String getUrl;
        try {
            String enc = URLEncoder.encode(q, "UTF-8");
            body = "q=" + enc + "&kl=ru-ru";
            getUrl = "https://lite.duckduckgo.com/lite/?q=" + enc + "&kl=ru-ru";
        } catch (Exception e) {
            return hits;
        }
        // lite-версия — основной источник; при пустом ответе (лимит/проверка) повторяем и пробуем GET
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                String html = http("https://lite.duckduckgo.com/lite/", body, 700000, "text/html", 7000, 10000);
                parseDdgLite(html, hits);
                if (!hits.isEmpty()) {
                    log.log("DuckDuckGo (lite): " + hits.size() + " результатов");
                    return hits;
                }
            } catch (Exception e) {
                if (attempt == 1) log.log("DuckDuckGo (lite): " + e.getMessage());
            }
            if (attempt == 0) sleep(1400);
        }
        try {
            String html = http(getUrl, null, 700000, "text/html", 7000, 10000);
            parseDdgLite(html, hits);
            if (!hits.isEmpty()) {
                log.log("DuckDuckGo (lite GET): " + hits.size() + " результатов");
                return hits;
            }
        } catch (Exception e) {
            log.log("DuckDuckGo (lite GET): " + e.getMessage());
        }
        try {
            String html = http("https://html.duckduckgo.com/html/", body, 700000, "text/html", 7000, 10000);
            parseDdgHtml(html, hits);
            if (!hits.isEmpty()) log.log("DuckDuckGo (html): " + hits.size() + " результатов");
        } catch (Exception e) {
            log.log("DuckDuckGo (html): " + e.getMessage());
        }
        return hits;
    }

    private static void parseDdgLite(String html, List<Hit> out) {
        List<String> titles = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        Matcher links = Pattern.compile(
                "(?is)href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*class\\s*=\\s*[\"']result-link[\"'][^>]*>(.*?)</a>")
                .matcher(html);
        while (links.find()) {
            String u = resolveDdg(links.group(1));
            if (u != null) {
                urls.add(u);
                titles.add(clean(links.group(2)));
            }
        }
        List<String> snips = new ArrayList<>();
        Matcher sn = Pattern.compile(
                "(?is)class\\s*=\\s*[\"']result-snippet[\"'][^>]*>(.*?)</td>").matcher(html);
        while (sn.find()) snips.add(clean(sn.group(1)));
        int n = Math.min(urls.size(), titles.size());
        for (int i = 0; i < n && out.size() < 12; i++) {
            out.add(new Hit(titles.get(i), urls.get(i), i < snips.size() ? snips.get(i) : ""));
        }
    }

    private static void parseDdgHtml(String html, List<Hit> out) {
        List<String> titles = new ArrayList<>();
        List<String> urls = new ArrayList<>();
        Matcher links = Pattern.compile(
                "(?is)class\\s*=\\s*[\"']result__a[\"'][^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>")
                .matcher(html);
        if (!links.find()) {
            links = Pattern.compile(
                    "(?is)href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*class\\s*=\\s*[\"']result__a[\"'][^>]*>(.*?)</a>")
                    .matcher(html);
        }
        while (links.find()) {
            String u = resolveDdg(links.group(1));
            if (u != null) {
                urls.add(u);
                titles.add(clean(links.group(2)));
            }
        }
        List<String> snips = new ArrayList<>();
        Matcher sn = Pattern.compile(
                "(?is)class\\s*=\\s*[\"']result__snippet[\"'][^>]*>(.*?)</a>").matcher(html);
        while (sn.find()) snips.add(clean(sn.group(1)));
        int n = Math.min(urls.size(), titles.size());
        for (int i = 0; i < n && out.size() < 12; i++) {
            out.add(new Hit(titles.get(i), urls.get(i), i < snips.size() ? snips.get(i) : ""));
        }
    }

    private static String resolveDdg(String href) {
        try {
            String u = href;
            if (u.startsWith("//")) u = "https:" + u;
            if (u.contains("uddg=")) {
                int i = u.indexOf("uddg=") + 5;
                int amp = u.indexOf('&', i);
                String enc = amp > 0 ? u.substring(i, amp) : u.substring(i);
                u = URLDecoder.decode(enc, "UTF-8");
            }
            if (!u.startsWith("http://") && !u.startsWith("https://")) return null;
            return u;
        } catch (Exception e) {
            return null;
        }
    }

    private static String tag(String xml, String name) {
        Matcher m = Pattern.compile("(?is)<" + name + ">(.*?)</" + name + ">").matcher(xml);
        if (!m.find()) return "";
        String s = m.group(1);
        s = s.replaceAll("(?s)^\\s*<!\\[CDATA\\[", "").replaceAll("(?s)\\]\\]>\\s*$", "");
        return clean(s);
    }

    // ------------------------------------------------------------- Page parsing

    private static String htmlToText(String html) {
        if (html == null) return "";
        String s = html;
        s = s.replaceAll("(?is)<script[^>]*>.*?</script>", " ");
        s = s.replaceAll("(?is)<style[^>]*>.*?</style>", " ");
        s = s.replaceAll("(?is)<noscript[^>]*>.*?</noscript>", " ");
        s = s.replaceAll("(?is)<svg[^>]*>.*?</svg>", " ");
        s = s.replaceAll("(?is)<template[^>]*>.*?</template>", " ");
        s = s.replaceAll("(?is)<!--.*?-->", " ");
        s = s.replaceAll("(?is)<br\\s*/?>", "\n");
        s = s.replaceAll("(?is)</(p|div|li|tr|h[1-6]|section|article|ul|ol|table|dd|dt)>", "\n");
        s = s.replaceAll("(?is)</t[dh]>", " | ");
        s = s.replaceAll("(?is)<[^>]+>", " ");
        s = decodeEntities(s);
        s = s.replace('\u00A0', ' ');
        s = s.replaceAll("[ \\t\\x0B\\f\\r]+", " ");
        s = s.replaceAll(" *\\n *", "\n");
        s = s.replaceAll("\\n{2,}", "\n");
        return s.trim();
    }

    private static void extractPrices(String text, String source, String url, List<Price> out, List<String> keys) {
        if (text == null || text.isEmpty() || out.size() >= 30) return;
        Matcher m = RUB_RE.matcher(text);
        while (m.find() && out.size() < 30) {
            if (priceContextOk(text, m.start(), m.end(), keys)) addPrice(out, source, m.group(1), "RUB", url);
        }
        m = USD_RE.matcher(text);
        while (m.find() && out.size() < 30) {
            if (priceContextOk(text, m.start(), m.end(), keys)) addPrice(out, source, m.group(1), "USD", url);
        }
        m = EUR_RE.matcher(text);
        while (m.find() && out.size() < 30) {
            if (priceContextOk(text, m.start(), m.end(), keys)) addPrice(out, source, m.group(1), "EUR", url);
        }
    }

    /** Цена принимается, если рядом (около 140 символов) есть признаки модели из названия товара. */
    private static boolean priceContextOk(String text, int start, int end, List<String> keys) {
        if (keys == null || keys.isEmpty()) return true;
        int a = Math.max(0, start - 140);
        int b = Math.min(text.length(), end + 140);
        int need = keys.size() >= 2 ? 2 : 1;
        return distinctKeys(text.substring(a, b), keys) >= need;
    }

    private static void addPrice(List<Price> out, String source, String raw, String currency, String url) {
        if (raw == null) return;
        String amount = raw.replace('\u00A0', ' ').replace('\u202F', ' ').replaceAll("\\s+", " ").trim();
        String num = amount.replace(" ", "").replace(',', '.');
        double v;
        try {
            v = Double.parseDouble(num);
        } catch (Exception e) {
            return;
        }
        if (v < 10 || v > 10000000) return;
        String key = source + "|" + num + "|" + currency;
        for (Price p : out) {
            String pn = p.amount.replace(" ", "").replace(',', '.');
            if ((p.source + "|" + pn + "|" + p.currency).equals(key)) return;
        }
        Price p = new Price();
        p.source = source;
        p.amount = amount;
        p.currency = currency;
        p.url = url;
        out.add(p);
    }

    private static void extractChars(String text, List<String> out) {
        if (text == null || text.isEmpty() || out.size() >= 24) return;
        Matcher m = CHAR_RE.matcher(text);
        int added = 0;
        Set<String> keys = new LinkedHashSet<>();
        for (String line : out) {
            int i = line.indexOf(':');
            if (i > 0) keys.add(line.substring(0, i).toLowerCase(Locale.ROOT).trim());
        }
        while (m.find() && out.size() < 24 && added < 10) {
            String key = clean(m.group(1));
            String val = clean(m.group(2));
            if (key.length() < 2 || key.length() > 32) continue;
            if (val.length() < 1 || val.length() > 70) continue;
            if (val.endsWith(".") || val.contains(". ")) continue;
            if (key.contains(",") || key.contains(".")) continue;
            if (key.matches(".*\\d.*")) continue;
            String kl = key.toLowerCase(Locale.ROOT);
            String vl = val.toLowerCase(Locale.ROOT);
            if (vl.contains("₽") || vl.contains("руб") || vl.contains("$") || vl.contains("€")) continue;
            if (kl.matches(".*(интернет-магазин|магазин|телефон|время|чтени|выбрано|выбери|ежедневно|адрес|почт|"
                    + "email|сайт|код товара|звоните|контакт|график|работы|цена|стоимост|наличи|доставк|"
                    + "купить|заказ|корзин|отзыв|рейтинг|артикул|скидк|оплат|бонус|промокод|ссылк|категори|"
                    + "рубрик|раздел|просмотр|поделит|коммент|автор|дата|источник|новост|статьи|меню|навигац).*")) continue;
            if (vl.matches(".*\\d{1,2}[:.]\\d{2}.*")) continue;
            if (vl.matches(".*\\d[\\d\\s\\-()]{8,}.*")) continue;
            if (val.matches("[\\d\\s\\-()+]+")) continue;
            boolean hasDigit = vl.matches(".*\\d.*");
            boolean unit = vl.matches(".*(?:вт|вт·ч|в\\b|мм|см|кг|г\\b|гр|мл|л\\b|ггц|мач|дюйм|мп|ом|гц|бар|°|%|шт|ч\\b|мин|м\\b|м2|м²).*");
            boolean keyOk = kl.matches(".*(характеристик|материал|цвет|тип|бренд|производител|модель|назначен|"
                    + "мощност|объ[её]м|вес|масса|габарит|размер|комплектац|страна|питани|аккумулятор|экран|"
                    + "диагонал|память|процессор|ось|резьб|покрыти|форма|стиль|коллекц|сезон|состав|"
                    + "рабоч|температур|давлени|расход|ёмкост|емкост|количество|длина|ширина|высота|толщин).*");
            if (!hasDigit && !unit && !keyOk) continue;
            if (keys.contains(kl)) continue;
            keys.add(kl);
            out.add(key + ": " + val);
            added++;
        }
    }

    private static void extractFacts(String text, String name, List<String> out, List<String> keys) {
        if (text == null || text.isEmpty() || out.size() >= 20) return;
        List<String> tokens = new ArrayList<>();
        for (String t : name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (t.length() >= 4) tokens.add(t);
        }
        String[] keywords = {"характеристик", "материал", "мощност", "объём", "объем", "вес ", "габарит",
                "модель", "производител", "бренд", "комплект", "назначен", "подходит", "используетс",
                "отличн", "оснащ", "позволяет", "ёмкост", "емкост"};
        String[] sentences = text.split("(?<=[.!?])\\s+|\\n+");
        int added = 0;
        for (String raw : sentences) {
            if (added >= 6 || out.size() >= 20) break;
            String s = clean(raw);
            if (s.length() < 70 || s.length() > 320) continue;
            if (!(s.endsWith(".") || s.endsWith("!") || s.endsWith("?"))) continue;
            if (s.split(" ").length < 8) continue;
            String low = s.toLowerCase(Locale.ROOT);
            if (low.contains("₽") || low.contains(" руб") || low.contains("купить") || low.contains("в наличии")
                    || low.contains("доставка") || low.contains("интернет-магазин") || low.contains("корзину")
                    || low.contains("рассрочк") || low.contains("оплатить")) continue;
            if (s.equals(s.toUpperCase(Locale.ROOT))) continue;
            // Факт принимается, только если в самом предложении есть бренд/модель товара
            if (keys != null && !keys.isEmpty() && !containsAny(s, keys)) continue;
            int score = 0;
            for (String t : tokens) if (low.contains(t)) score += 2;
            for (String k : keywords) if (low.contains(k)) score++;
            if (score < 2) continue;
            if (looksSame(join(out), s)) continue;
            out.add(s);
            added++;
        }
    }

    private static void collectImages(String html, String baseUrl, List<String> out, int maxNew) {
        if (html == null || out.size() >= 60) return;
        List<String> raw = new ArrayList<>();
        Matcher og = OG_RE1.matcher(html);
        while (og.find()) {
            Matcher c = CONTENT_ATTR.matcher(og.group());
            if (c.find()) raw.add(c.group(1));
        }
        Matcher og2 = OG_RE2.matcher(html);
        while (og2.find()) raw.add(og2.group(1));
        Matcher img = IMG_RE.matcher(html);
        while (img.find()) raw.add(img.group(1));
        int added = 0;
        for (String u0 : raw) {
            if (added >= maxNew || out.size() >= 60) break;
            String u = decodeEntities(u0).replace("\\/", "/").trim();
            String abs = absoluteUrl(baseUrl, u);
            if (abs == null) continue;
            if (!plausibleImage(abs)) continue;
            if (out.contains(abs)) continue;
            out.add(abs);
            added++;
        }
    }

    private static String absoluteUrl(String base, String u) {
        try {
            u = u.trim();
            if (u.isEmpty() || u.startsWith("data:") || u.startsWith("javascript:")) return null;
            URL url = new URL(new URL(base), u);
            String s = url.toString();
            if (s.startsWith("http://")) s = "https://" + s.substring(7);
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean plausibleImage(String url) {
        String low = url.toLowerCase(Locale.ROOT);
        int q = low.indexOf('?');
        String path = q >= 0 ? low.substring(0, q) : low;
        if (!(path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp"))) {
            // допускаем CDN-ссылки без расширения, если есть графические маркеры
            if (!(low.contains("/img") || low.contains("/image") || low.contains("/photo") || low.contains("/media"))) return false;
        }
        String[] bad = {"logo", "icon", "sprite", "avatar", "pixel", "spacer", "blank", "banner", "advert",
                "button", "badge", "star", "rating", "emoji", "gravatar", "doubleclick", "counter",
                "1x1", "spinner", "loader", "placeholder", "favicon", "share", "social", "whatsapp",
                "telegram", "vk.com", "facebook", "twitter"};
        for (String b : bad) if (low.contains(b)) return false;
        if (path.endsWith(".svg") || path.endsWith(".gif")) return false;
        return true;
    }

    private static Bitmap downloadImage(String url) {
        try {
            byte[] data = httpBytes(url, 5000000);
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, b);
            if (b.outWidth < 120 || b.outHeight < 120) return null;
            if (Math.max(b.outWidth, b.outHeight) < 200) return null;
            int sample = 1;
            while (Math.max(b.outWidth, b.outHeight) / sample > 1500) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o);
        } catch (Throwable t) {
            return null;
        }
    }

    // ------------------------------------------------------------- Summary

    private static String buildSummary(Research r) {
        StringBuilder sb = new StringBuilder();
        String wiki = r.summary == null ? "" : r.summary.trim();
        if (wiki.length() > 1400) {
            int cut = wiki.lastIndexOf(". ", 1400);
            wiki = wiki.substring(0, cut > 500 ? cut + 1 : 1400);
        }
        if (wiki.length() > 0) sb.append(wiki);
        int added = 0;
        for (String f : r.facts) {
            if (added >= 5 || sb.length() + f.length() > 1900) break;
            if (looksSame(sb.toString(), f)) continue;
            if (sb.length() > 0) sb.append("\n\n");
            sb.append(f);
            added++;
        }
        return sb.toString();
    }

    private static boolean looksSame(String a, String b) {
        if (a == null || b == null) return false;
        String x = b.length() > 45 ? b.substring(0, 45) : b;
        return x.length() >= 20 && a.contains(x);
    }

    // ------------------------------------------------------------- Utils

    /** Оставляет только https-ссылки (приложение не читает http и показывает это в журнале). */
    private static List<Hit> filterScheme(List<Hit> src, Logger log) {
        List<Hit> out = new ArrayList<>(src.size());
        for (Hit h : src) {
            if (h.url == null) continue;
            String low = h.url.toLowerCase(Locale.ROOT);
            if (low.startsWith("https://")) out.add(h);
            else if (low.startsWith("http://")) log.log("  пропуск http-ссылки: " + shortHost(h.url));
        }
        return out;
    }

    private static List<String> distinctiveTokens(String name) {
        List<String> out = new ArrayList<>();
        for (String t : name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (t.isEmpty()) continue;
            boolean latin = t.matches("[a-z0-9]+");
            if ((latin && t.length() < 3) || (!latin && t.length() < 4)) continue;
            if (GENERIC_WORDS.contains(t)) continue;
            if (!out.contains(t)) out.add(t);
        }
        return out;
    }

    private static boolean containsAny(String text, List<String> keys) {
        if (text == null || keys == null || keys.isEmpty()) return false;
        String low = text.toLowerCase(Locale.ROOT);
        for (String k : keys) if (low.contains(k)) return true;
        return false;
    }

    /** Сколько разных отличительных слов из названия товара встречается в тексте. */
    private static int distinctKeys(String text, List<String> keys) {
        if (text == null || keys == null || keys.isEmpty()) return 0;
        String low = text.toLowerCase(Locale.ROOT);
        int n = 0;
        for (String k : keys) {
            if (low.contains(k)) n++;
        }
        return n;
    }

    private static String pageTitle(String html) {
        if (html == null) return "";
        Matcher m = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
        return m.find() ? clean(m.group(1)) : "";
    }

    private static boolean hasUrl(List<Hit> hits, String url) {
        for (Hit h : hits) if (h.url.equals(url)) return true;
        return false;
    }

    private static boolean skipUrl(String url) {
        if (url == null) return true;
        String low = url.toLowerCase(Locale.ROOT);
        if (!low.startsWith("http://") && !low.startsWith("https://")) return true;
        // Приложение читает страницы только по HTTPS (usesCleartextTraffic=false).
        if (low.startsWith("http://")) return true;
        String[] bad = {"youtube.com", "youtu.be", "instagram.com", "facebook.com", "pinterest.", "tiktok.com",
                "twitter.com", "rutube.ru", "translate.google", "yandex.ru/video", "yandex.ru/images",
                "google.com/search", "yandex.ru/search", "maps.google", "2gis.", "/video/", ".mp4", ".avi",
                ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".zip", ".rar", ".apk", ".exe", "mail.google",
                "accounts.google", "login.", "/search?"};
        for (String b : bad) if (low.contains(b)) return true;
        return false;
    }

    private static String normalizeUrl(String url) {
        String u = url;
        int hash = u.indexOf('#');
        if (hash >= 0) u = u.substring(0, hash);
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u.toLowerCase(Locale.ROOT);
    }

    private static String host(String url) {
        try {
            String h = new URL(url).getHost();
            if (h == null) return "интернет";
            if (h.toLowerCase(Locale.ROOT).startsWith("www.")) h = h.substring(4);
            return h;
        } catch (Exception e) {
            return "интернет";
        }
    }

    private static String shortHost(String url) {
        String h = host(url);
        return h.length() > 28 ? h.substring(0, 28) + "…" : h;
    }

    private static String clean(String s) {
        if (s == null) return "";
        String out = s.replaceAll("(?is)<[^>]+>", " ");
        out = decodeEntities(out);
        out = out.replace('\u00A0', ' ').replace('\u202F', ' ');
        out = out.replaceAll("\\s+", " ").trim();
        return out;
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) sb.append(s).append('\n');
        return sb.toString();
    }

    private static String decodeEntities(String s) {
        if (s == null) return "";
        String out = s.replace("&nbsp;", " ").replace("&laquo;", "«").replace("&raquo;", "»")
                .replace("&mdash;", "—").replace("&ndash;", "–").replace("&hellip;", "…")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
                .replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&");
        Matcher m = Pattern.compile("&#(x?)([0-9a-fA-F]+);").matcher(out);
        if (!m.find()) return out;
        m.reset();
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            try {
                int cp = Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16);
                m.appendReplacement(sb, Matcher.quoteReplacement(new String(Character.toChars(cp))));
            } catch (Exception e) {
                m.appendReplacement(sb, "");
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }
}

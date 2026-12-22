package com.androidharness.productlens;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Решает, говорит ли текст именно об этом товаре, а не о соседней модели.
 * Номер модели («15» в «iPhone 15»), её обозначение («S24») и версия («Pro») обязательны,
 * а «iPhone 15 Pro» не считается упоминанием «iPhone 15».
 */
final class ProductMatcher {

    /** Слова категорий товаров и поисковых запросов — не считаются отличительными признаками модели. */
    private static final Set<String> GENERIC_WORDS = new HashSet<>(Arrays.asList(
            "кофемашина", "кофеварка", "кофемолка", "смартфон", "телефон", "ноутбук", "планшет", "телевизор",
            "пылесос", "наушники", "колонка", "камера", "фотоаппарат", "робот", "чайник", "миксер", "блендер",
            "утюг", "холодильник", "стиральная", "посудомоечная", "микроволновка", "духовка", "плита", "тостер",
            "мультиварка", "монитор", "клавиатура", "мышь", "принтер", "куртка", "обувь", "кроссовки", "сумка",
            "рюкзак", "стол", "стул", "диван", "кровать", "шкаф", "лампа", "светильник", "игрушка", "конструктор",
            "велосипед", "самокат", "автомобиль", "дрель", "шуруповерт", "перфоратор", "газонокосилка", "часы",
            "умные", "беспроводные", "беспроводная", "автоматическая", "ручная", "профессиональная", "машина",
            "купить", "цена", "цены", "характеристики", "отзывы", "интернет", "магазин", "доставка", "каталог",
            "модель", "новый", "новая", "черный", "белый", "серый", "серебристый", "цвет", "для", "дома"));

    private static final Set<String> VARIANTS = new HashSet<>(Arrays.asList(
            "pro", "max", "plus", "ultra", "mini", "lite", "air", "fe", "se"));

    private static final String UNIT = "(?:gb|гб|tb|тб|mb|мб|мм|mm|см|cm|м|кг|kg|г|вт|w|квт|в|v|л|l|мл|ml|mah|мач|шт|гц|hz|дюйм\\p{L}*|мп|mp)";
    private static final String GAP = "[^\\p{L}\\p{N}]{0,3}";
    private static final String LEFT = "(?<![\\p{L}\\p{N}])";

    private final List<String> labels = new ArrayList<>();
    private final List<Pattern> keys = new ArrayList<>();
    private final List<Pattern> required = new ArrayList<>();
    private final int need;
    private Pattern anchor;
    private Pattern numberGlue;

    ProductMatcher(String name) {
        List<String> tokens = new ArrayList<>();
        for (String t : norm(name).split("[^\\p{L}\\p{N}]+")) if (!t.isEmpty()) tokens.add(t);

        for (int i = 0; i < tokens.size(); i++) {
            String t = tokens.get(i);
            String prev = i > 0 ? tokens.get(i - 1) : null;
            String next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;
            boolean digits = t.matches(".*\\d.*");
            boolean latin = t.matches("[a-z0-9]+");

            if (digits) {
                // «128 ГБ», «2л» — объём или размер, а не модель
                if (t.matches("\\d+" + UNIT)) continue;
                if (t.matches("\\d+") && next != null && next.matches(UNIT)) {
                    i++;
                    continue;
                }
                Pattern p = modelPattern(t, prev, next);
                add(t, p, true);
                if (anchor == null && prev != null && !prev.matches(".*\\d.*") && !GENERIC_WORDS.contains(prev)) {
                    anchor = Pattern.compile(LEFT + Pattern.quote(prev) + "(?!\\p{L})");
                }
                if (t.matches("\\d+") && prev != null) {
                    numberGlue = Pattern.compile("(" + LEFT + Pattern.quote(prev) + GAP + t + ")(?=[ \\u00A0\\u202F]\\d)",
                            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
                }
            } else if (VARIANTS.contains(t) && prev != null) {
                add(t, Pattern.compile(LEFT + t + "(?!\\p{L})" + noOtherVariant(next)), true);
            } else if (latin && t.length() < 3) {
                // «Magnifica S»: короткое обозначение ищем только рядом с предыдущим словом
                boolean nextDigits = next != null && next.matches(".*\\d.*");
                if (prev != null && prev.matches("[a-z0-9]+") && !nextDigits) add(t, modelPattern(t, prev, next), true);
            } else if (!GENERIC_WORDS.contains(t) && (latin || t.length() >= 4)) {
                add(t, wordPattern(t, latin), false);
            }
        }
        if (keys.isEmpty()) {
            // Название только из общих слов («Стул белый») — требуем их все
            for (String t : tokens) if (t.length() >= 3) add(t, wordPattern(t, false), true);
        }
        need = Math.min(2, keys.size());
    }

    private void add(String label, Pattern p, boolean must) {
        if (labels.contains(label)) return;
        labels.add(label);
        keys.add(p);
        if (must) required.add(p);
    }

    private static Pattern wordPattern(String t, boolean latin) {
        if (latin) return Pattern.compile(LEFT + Pattern.quote(t) + "(?!\\p{L})");
        // Русские слова склоняются — сравниваем основу
        String stem = t.length() >= 6 ? t.substring(0, t.length() - 2) : t.length() == 5 ? t.substring(0, 4) : t;
        return Pattern.compile(LEFT + Pattern.quote(stem));
    }

    private static Pattern modelPattern(String t, String prev, String next) {
        boolean code = t.matches(".*\\d.*") && t.matches(".*\\p{L}.*");
        String left;
        if (prev == null) left = LEFT;
        else if (code) left = "(?:" + LEFT + "|" + Pattern.quote(prev) + ")"; // «S24» узнаваем и сам по себе
        else left = (prev.matches("\\d+") ? "(?<!\\d)" : LEFT) + Pattern.quote(prev) + GAP;                          // просто «15» — нет
        return Pattern.compile(left + Pattern.quote(t) + "(?![\\p{L}\\p{N}])" + noOtherVariant(next));
    }

    private static String noOtherVariant(String next) {
        StringBuilder sb = new StringBuilder("(?!\\+)(?![ \\u00A0-]{0,2}(?:");
        boolean first = true;
        for (String v : VARIANTS) {
            if (v.equals(next)) continue;
            if (!first) sb.append('|');
            sb.append(v);
            first = false;
        }
        return sb.append(")(?![\\p{L}\\p{N}]))").toString();
    }

    static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replace('ё', 'е').replaceAll("['’‘`´ʼ]", "");
    }

    List<String> keyLabels() {
        return labels;
    }

    /** Текст упоминает именно эту модель. */
    boolean matches(String text) {
        if (keys.isEmpty()) return true;
        String low = norm(text);
        for (Pattern p : required) if (!p.matcher(low).find()) return false;
        return count(low) >= need;
    }

    /** Есть бренд или модель, и при этом текст не о другой модели той же линейки. */
    boolean mentions(String text) {
        if (keys.isEmpty()) return true;
        String low = norm(text);
        if (count(low) == 0) return false;
        return anchor == null || !anchor.matcher(low).find() || requiredIn(low);
    }

    /** Цена относится к товару: учитывается ближайшее к ней упоминание линейки. */
    boolean priceContext(String text, int start, int end) {
        if (keys.isEmpty()) return true;
        String before = norm(text.substring(Math.max(0, start - 140), start));
        String after = norm(text.substring(end, Math.min(text.length(), end + 140)));
        if (!matches(before + " | " + after)) return false;
        if (anchor == null) return true;
        int last = -1;
        Matcher m = anchor.matcher(before);
        while (m.find()) last = m.start();
        if (last >= 0) return requiredIn(before.substring(last));
        m = anchor.matcher(after);
        if (!m.find()) return true;
        int from = m.start();
        return requiredIn(m.find() ? after.substring(from, m.start()) : after.substring(from));
    }

    /** «iPhone 15 999 €» — отделяет номер модели от цены, чтобы не получилось 15 999. */
    String separateModelNumber(String text) {
        return numberGlue == null ? text : numberGlue.matcher(text).replaceAll("$1 |");
    }

    private boolean requiredIn(String low) {
        for (Pattern p : required) if (!p.matcher(low).find()) return false;
        return true;
    }

    private int count(String low) {
        int n = 0;
        for (Pattern p : keys) if (p.matcher(low).find()) n++;
        return n;
    }
}

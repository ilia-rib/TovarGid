package com.androidharness.productlens;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Находит в тексте цены в рублях, долларах и евро в разных форматах записи. */
final class PriceParser {

    static final class Found {
        final int start, end;
        final double value;
        final String currency;

        Found(int start, int end, double value, String currency) {
            this.start = start;
            this.end = end;
            this.value = value;
            this.currency = currency;
        }
    }

    // Сначала число с разделителями тысяч (1 299,00 / 1,299.00 / 1.299), затем слитное (1299.00)
    private static final String NUM = "(\\d{1,3}(?:[ \\u00A0\\u202F.,]\\d{3})+(?:[.,]\\d{1,2})?(?!\\d)|\\d{1,8}(?:[.,]\\d{1,2})?(?!\\d))";
    private static final String BEFORE_NUM = "(?<![\\p{L}\\d])(?<!\\d[.,])";
    private static final String END = "(?![\\p{L}\\p{N}])";
    private static final String SP = "[ \\u00A0\\u202F]?";
    private static final Pattern RUB = Pattern.compile(BEFORE_NUM + NUM + SP
            + "(?:₽|(?:рублей|рубля|рубль|руб|р|RUB)" + END + ")");
    private static final Pattern USD = Pattern.compile(
            prefix("(?:\\$|USD)") + "|" + BEFORE_NUM + NUM + SP + "(?:\\$(?!" + SP + "\\d)|USD" + END + ")");
    private static final Pattern EUR = Pattern.compile(
            prefix("(?:€|EUR)") + "|" + BEFORE_NUM + NUM + SP + "(?:€|EUR" + END + ")");

    private PriceParser() {}

    /** Знак валюты перед числом: «$1299», «$ 1299». Но «50 € 128 ГБ» не должно дать 128 €. */
    private static String prefix(String sign) {
        return "(?<!\\d)(?:" + sign + "|(?<!\\d[ \\u00A0\\u202F])" + sign + SP + ")" + NUM;
    }

    static List<Found> find(String text) {
        List<Found> out = new ArrayList<>();
        collect(RUB, text, "RUB", 100, out);
        collect(USD, text, "USD", 10, out);
        collect(EUR, text, "EUR", 10, out);
        return out;
    }

    private static void collect(Pattern p, String text, String currency, double min, List<Found> out) {
        Matcher m = p.matcher(text);
        while (m.find()) {
            String raw = m.group(1);
            if (raw == null && m.groupCount() > 1) raw = m.group(2);
            double v = parse(raw);
            if (v >= min && v <= 10000000) out.add(new Found(m.start(), m.end(), v, currency));
        }
    }

    /** Последний разделитель с 1–2 цифрами после него — дробная часть, все остальные — тысячи. */
    static double parse(String raw) {
        int sep = Math.max(raw.lastIndexOf('.'), raw.lastIndexOf(','));
        String whole = raw;
        String cents = "";
        if (sep >= 0 && raw.length() - sep - 1 <= 2) {
            whole = raw.substring(0, sep);
            cents = "." + raw.substring(sep + 1);
        }
        return Double.parseDouble(whole.replaceAll("\\D", "") + cents);
    }

    /** Единый вид для таблицы: «12 990» или «1 299,50». */
    static String format(double v) {
        long kop = Math.round(v * 100);
        String s = String.format(Locale.US, "%,d", kop / 100).replace(',', ' ');
        return kop % 100 == 0 ? s : s + String.format(Locale.US, ",%02d", kop % 100);
    }
}

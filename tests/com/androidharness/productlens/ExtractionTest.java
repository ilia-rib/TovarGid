package com.androidharness.productlens;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Тесты извлечения данных. Запуск: sh run-tests.sh (без сторонних библиотек). */
public final class ExtractionTest {

    private static int failed, total;

    private static void eq(String what, Object expected, Object actual) {
        total++;
        if (expected.equals(actual)) return;
        failed++;
        System.out.println("FAIL " + what + "\n  ожидалось: " + expected + "\n  получено:  " + actual);
    }

    private static List<String> prices(String name, String text) {
        List<WebResearcher.Price> out = new ArrayList<>();
        WebResearcher.extractPrices(text, "shop", "https://shop", out, new ProductMatcher(name));
        List<String> r = new ArrayList<>();
        for (WebResearcher.Price p : out) r.add(p.amount + " " + p.currency);
        return r;
    }

    private static void price(String text, String... expected) {
        List<String> r = new ArrayList<>();
        for (PriceParser.Found f : PriceParser.find(text)) r.add(PriceParser.format(f.value) + " " + f.currency);
        eq("цена: " + text, Arrays.asList(expected), r);
    }

    private static void match(String name, String text, boolean expected) {
        eq("«" + name + "» в «" + text + "»", expected, new ProductMatcher(name).matches(text));
    }

    public static void main(String[] args) {
        // 1. Форматы цен
        price("$1299", "1 299 USD");
        price("$1,299.00", "1 299 USD");
        price("$1,299", "1 299 USD");
        price("$99.99", "99,99 USD");
        price("1299 USD", "1 299 USD");
        price("was $100 $80", "100 USD", "80 USD");
        price("1299 €", "1 299 EUR");
        price("1.299 €", "1 299 EUR");
        price("1.299,50 €", "1 299,50 EUR");
        price("€1299", "1 299 EUR");
        price("50 € 128 ГБ", "50 EUR");
        price("12 990 ₽", "12 990 RUB");
        price("12\u00A0990\u00A0₽", "12 990 RUB");
        price("12990 р", "12 990 RUB");
        price("12990 р.", "12 990 RUB");
        price("12.990 руб.", "12 990 RUB");
        price("1 234,50 рублей", "1 234,50 RUB");
        price("Galaxy S24 128 990 ₽", "128 990 RUB");
        price("250 разных, 300 розеток");

        // 2. Характеристики из вёрстки
        List<String> ch = new ArrayList<>();
        WebResearcher.extractTableChars("<table><tr><th>Характеристика</th><th>Значение</th></tr>"
                + "<tr><td>Мощность</td><td>1450 Вт</td></tr><tr><th>Вес:</th><td><b>9</b> кг</td></tr>"
                + "<tr><td>Цена</td><td>45 990 ₽</td></tr><tr><td>a1</td><td>b</td><td>c</td></tr></table>"
                + "<dl><dt>Материал</dt><dd>Сталь</dd><dt>Вес</dt><dd>10 кг</dd></dl>", ch);
        eq("таблица и dl", Arrays.asList("Мощность: 1450 Вт", "Вес: 9 кг", "Материал: Сталь"), ch);
        WebResearcher.extractChars(WebResearcher.htmlToText("<ul><li>Объём: 2 л</li><li>Вес: 11 кг</li></ul>"), ch);
        eq("текст дополняет таблицу", 4, ch.size());

        // 3. Модели
        match("iPhone 15", "Apple iPhone 15 128 ГБ", true);
        match("iPhone 15", "Apple iPhone15 чёрный", true);
        match("iPhone 15", "Apple iPhone 13, чип A15", false);
        match("iPhone 15", "iPhone 13 за 15 990", false);
        match("iPhone 15", "Apple iPhone 15 Pro", false);
        match("iPhone 15 Pro", "iPhone 15 Pro 256GB", true);
        match("iPhone 15 Pro", "iPhone 15 Pro Max", false);
        match("iPhone 15 Pro", "iPhone 15, product", false);
        match("Смартфон Apple iPhone 15 128 ГБ", "iPhone 15 Apple 256 ГБ", true);
        match("Samsung Galaxy S24", "Samsung Galaxy S23", false);
        match("Samsung Galaxy S24", "Samsung Galaxy S24+", false);
        match("Наушники Sony WH-1000XM5", "Sony WH1000XM5", true);
        match("Наушники Sony WH-1000XM5", "Sony WH-1000XM4", false);
        match("Кофемашина De'Longhi Magnifica S", "DeLonghi Magnifica S ECAM", true);
        match("Кофемашина DeLonghi Magnifica S", "De’Longhi Magnifica Evo", false);
        match("Кофемашина DeLonghi ECAM 22.110", "DeLonghi ECAM22.110.B", true);
        match("Кофемашина DeLonghi ECAM 22.110", "DeLonghi ECAM 22.360", false);
        match("Стул белый", "Белые стулья", true);
        match("Стул белый", "Стол чёрный", false);

        eq("цена своей модели", Arrays.asList("79 990 RUB"),
                prices("iPhone 15", "iPhone 13 — 49 990 ₽ | iPhone 15 — 79 990 ₽ | iPhone 15 Pro — 99 990 ₽"));
        eq("номер модели не склеен с ценой", Arrays.asList("999 EUR"), prices("iPhone 15", "Apple iPhone 15 999 €"));

        // 4. Фото
        List<String> img = new ArrayList<>();
        WebResearcher.collectImages("<meta property=\"og:image\" content=\"/main.jpg\">"
                + "<img src=\"/a.jpg\" alt=\"Apple iPhone 15 чёрный\"><img src=\"/b.jpg\">"
                + "<img alt=\"Чехол для Samsung Galaxy\" src=\"/c.jpg\">", "https://s.ru/p", img, 12, new ProductMatcher("iPhone 15"));
        eq("фото похожих товаров пропущены",
                Arrays.asList("https://s.ru/main.jpg", "https://s.ru/a.jpg", "https://s.ru/b.jpg"), img);

        // 5. Википедия
        ProductMatcher coffee = new ProductMatcher("Кофемашина DeLonghi Magnifica S");
        eq("статья о бренде", false, WebResearcher.wikiRelevant(coffee, "De’Longhi", "Итальянский производитель бытовой техники."));
        ProductMatcher iphone = new ProductMatcher("iPhone 15");
        eq("статья о модели", true, WebResearcher.wikiRelevant(iphone, "iPhone 15", "Смартфон корпорации Apple."));
        eq("статья о другой модели", false, WebResearcher.wikiRelevant(iphone, "iPhone 14", "Предшественник iPhone 15."));

        System.out.println((total - failed) + " из " + total + " проверок пройдено");
        if (failed > 0) System.exit(1);
    }
}

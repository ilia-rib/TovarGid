package com.androidharness.productlens;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.util.Linkify;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * ТоварГид: фотографии + наименование -> выделение товара, поиск в интернете
 * и папка с карточкой (описание, обработанные фото, фото из сети, таблица цен).
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;
    private static final int MAX_PHOTOS = 12;

    private static final int BG = 0xFFF3F5F9;
    private static final int TEXT = 0xFF101828;
    private static final int MUTED = 0xFF667085;
    private static final int ACCENT = 0xFF2563EB;
    private static final int CARD_STROKE = 0xFFE4E7EC;

    private EditText nameInput;
    private LinearLayout thumbsRow;
    private TextView thumbsHint;
    private Button pickBtn, runBtn, exportBtn, showDescBtn;
    private ProgressBar progress;
    private ScrollView logScroll;
    private TextView logView;
    private LinearLayout resultBox;
    private TextView resultView;
    private ScrollView mainScroll;

    private final List<Uri> photoUris = new ArrayList<>();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private boolean running;
    private int thumbGen;
    private String lastFolderName;
    private String lastDescription;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (getActionBar() != null) getActionBar().hide();
        getWindow().setBackgroundDrawable(rounded(BG, 0));
        buildUi();
    }

    // ============================================================ UI

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private GradientDrawable cardBg() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.WHITE);
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), CARD_STROKE);
        return g;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView caption(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(13);
        t.setTextColor(MUTED);
        t.setPadding(0, dp(10), 0, dp(4));
        return t;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(cardBg());
        c.setPadding(dp(14), dp(14), dp(14), dp(14));
        return c;
    }

    private Button accentButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(rounded(ACCENT, 12));
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        return b;
    }

    private Button ghostButton(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(ACCENT);
        b.setTextSize(14);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFFEAF1FF);
        g.setCornerRadius(dp(10));
        b.setBackground(g);
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        return b;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(18), dp(16), dp(32));
        scroll.addView(root, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        mainScroll = scroll;

        TextView title = new TextView(this);
        title.setText("ТоварГид");
        title.setTextSize(27);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Фото + наименование → выделение товара → поиск в интернете → папка с карточкой");
        sub.setTextSize(13);
        sub.setTextColor(MUTED);
        sub.setPadding(0, dp(3), 0, dp(14));
        root.addView(sub);

        // --- наименование
        root.addView(caption("Наименование товара"));
        nameInput = new EditText(this);
        nameInput.setHint("Например: Кофемашина DeLonghi Magnifica S");
        nameInput.setHintTextColor(0xFF98A2B3);
        nameInput.setTextColor(TEXT);
        nameInput.setSingleLine(true);
        nameInput.setTextSize(16);
        nameInput.setBackground(rounded(Color.WHITE, 12));
        nameInput.setPadding(dp(14), dp(12), dp(14), dp(12));
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        root.addView(nameInput, matchWrap());

        // --- фотографии
        root.addView(caption("Фотографии товара (до " + MAX_PHOTOS + ", фон лучше однотонный)"));
        LinearLayout photoCard = card();
        pickBtn = ghostButton("Выбрать фотографии");
        pickBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickPhotos();
            }
        });
        photoCard.addView(pickBtn, matchWrap());

        thumbsHint = new TextView(this);
        thumbsHint.setText("Фотографии не выбраны");
        thumbsHint.setTextSize(13);
        thumbsHint.setTextColor(MUTED);
        thumbsHint.setPadding(dp(2), dp(8), 0, dp(2));
        photoCard.addView(thumbsHint);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        thumbsRow = new LinearLayout(this);
        thumbsRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(thumbsRow);
        photoCard.addView(hs, matchWrap());
        root.addView(photoCard, matchWrap());

        // --- запуск
        runBtn = accentButton("Создать карточку товара");
        runBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startPipeline();
            }
        });
        LinearLayout.LayoutParams runLp = matchWrap();
        runLp.topMargin = dp(16);
        root.addView(runBtn, runLp);

        // --- прогресс
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams pLp = matchWrap();
        pLp.topMargin = dp(12);
        root.addView(progress, pLp);

        // --- журнал
        logScroll = new ScrollView(this);
        logScroll.setBackground(rounded(0xFFEEF2F7, 12));
        logScroll.setPadding(dp(12), dp(10), dp(12), dp(10));
        logScroll.setVisibility(View.GONE);
        logView = new TextView(this);
        logView.setTextSize(11);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextColor(0xFF344054);
        logView.setTextIsSelectable(true);
        logScroll.addView(logView);
        LinearLayout.LayoutParams lLp = matchWrap();
        lLp.topMargin = dp(12);
        lLp.height = dp(170);
        root.addView(logScroll, lLp);

        // --- результат
        resultBox = card();
        resultBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams rbLp = matchWrap();
        rbLp.topMargin = dp(14);
        root.addView(resultBox, rbLp);

        resultView = new TextView(this);
        resultView.setTextSize(14);
        resultView.setTextColor(TEXT);
        resultView.setLineSpacing(dp(2), 1f);
        resultBox.addView(resultView, matchWrap());

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setPadding(0, dp(12), 0, 0);
        exportBtn = ghostButton("Экспорт в «Загрузки»");
        exportBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doExport();
            }
        });
        showDescBtn = ghostButton("Показать описание");
        showDescBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDescription();
            }
        });
        btnRow.addView(exportBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        btnRow.addView(showDescBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        resultBox.addView(btnRow, matchWrap());

        // --- ИИ-фон
        Button fluxBtn = ghostButton("Новый фон с помощью ИИ (эксперимент)");
        fluxBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, FluxActivity.class));
            }
        });
        LinearLayout.LayoutParams fLp = matchWrap();
        fLp.topMargin = dp(14);
        root.addView(fluxBtn, fLp);

        // --- примечание
        TextView note = new TextView(this);
        note.setText("Как это работает: фон отделяется автоматически по цвету фона (лучше всего — однотонный фон), "
                + "описание, характеристики, цены и фото ищутся в открытых источниках: Википедия, поисковая выдача Bing/DuckDuckGo "
                + "и страницы магазинов. Результаты поиска зависят от того, что найдено в сети; перед публикацией проверьте данные.");
        note.setTextSize(12);
        note.setTextColor(MUTED);
        note.setPadding(0, dp(18), 0, 0);
        root.addView(note, matchWrap());
    }

    // ============================================================ photos

    private void pickPhotos() {
        if (running) {
            toast("Идёт обработка, подождите");
            return;
        }
        if (photoUris.size() >= MAX_PHOTOS) {
            toast("Уже выбрано " + MAX_PHOTOS + " фото — максимум");
            return;
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            Intent fallback = new Intent(Intent.ACTION_GET_CONTENT);
            fallback.setType("image/*");
            fallback.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(Intent.createChooser(fallback, "Выберите фотографии"), REQ_PICK);
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        List<Uri> picked = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                picked.add(clip.getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            picked.add(data.getData());
        }
        int added = 0;
        for (Uri u : picked) {
            if (u == null) continue;
            if (photoUris.contains(u)) continue;
            if (photoUris.size() >= MAX_PHOTOS) {
                toast("Можно не больше " + MAX_PHOTOS + " фотографий");
                break;
            }
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            photoUris.add(u);
            added++;
        }
        if (added > 0) rebuildThumbs();
    }

    private void rebuildThumbs() {
        thumbsHint.setVisibility(photoUris.isEmpty() ? View.VISIBLE : View.GONE);
        thumbsHint.setText(photoUris.isEmpty() ? "Фотографии не выбраны"
                : "Выбрано: " + photoUris.size() + " — нажмите на фото, чтобы убрать");
        final int gen = ++thumbGen;
        final List<Uri> snapshot = new ArrayList<>(photoUris);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final List<Bitmap> bmps = new ArrayList<>();
                for (Uri u : snapshot) bmps.add(decodeThumb(u));
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != thumbGen) return;
                        thumbsRow.removeAllViews();
                        for (int i = 0; i < snapshot.size(); i++) {
                            final Uri u = snapshot.get(i);
                            ImageView iv = new ImageView(MainActivity.this);
                            int sz = dp(84);
                            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
                            lp.rightMargin = dp(8);
                            iv.setLayoutParams(lp);
                            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                            if (bmps.get(i) != null) iv.setImageBitmap(bmps.get(i));
                            iv.setBackground(rounded(0xFFE2E8F0, 10));
                            iv.setClipToOutline(true);
                            iv.setOnClickListener(new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    photoUris.remove(u);
                                    rebuildThumbs();
                                }
                            });
                            thumbsRow.addView(iv);
                        }
                    }
                });
            }
        }, "thumbs").start();
    }

    private Bitmap decodeThumb(Uri uri) {
        try {
            ContentResolver cr = getContentResolver();
            BitmapFactory.Options b = new BitmapFactory.Options();
            b.inJustDecodeBounds = true;
            InputStream in = cr.openInputStream(uri);
            if (in == null) return null;
            try {
                BitmapFactory.decodeStream(in, null, b);
            } finally {
                in.close();
            }
            int sample = 1;
            while (Math.max(b.outWidth, b.outHeight) / sample > 320) sample *= 2;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            in = cr.openInputStream(uri);
            if (in == null) return null;
            try {
                return BitmapFactory.decodeStream(in, null, o);
            } finally {
                in.close();
            }
        } catch (Exception e) {
            return null;
        }
    }

    // ============================================================ pipeline

    private void startPipeline() {
        if (running) return;
        final String name = nameInput.getText().toString().trim().replaceAll("\\s+", " ");
        if (name.isEmpty()) {
            toast("Введите наименование товара");
            nameInput.requestFocus();
            return;
        }
        if (photoUris.isEmpty()) {
            toast("Добавьте хотя бы одну фотографию");
            return;
        }
        if (photoUris.size() > 8) {
            toast("Фото много — обработка может занять несколько минут");
        }
        final String folderName = sanitizeFolder(name);
        final List<Uri> uris = new ArrayList<>(photoUris);
        running = true;
        progress.setVisibility(View.VISIBLE);
        resultBox.setVisibility(View.GONE);
        logView.setText("");
        logScroll.setVisibility(View.VISIBLE);
        runBtn.setEnabled(false);
        pickBtn.setEnabled(false);
        logLine("Товар: " + name);
        logLine("Фотографий: " + uris.size());

        new Thread(new Runnable() {
            @Override
            public void run() {
                String summary = null;
                try {
                    summary = runPipeline(MainActivity.this, name, folderName, uris);
                } catch (Throwable t) {
                    logLine("Ошибка: " + t);
                }
                final String s = summary;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        running = false;
                        progress.setVisibility(View.GONE);
                        runBtn.setEnabled(true);
                        pickBtn.setEnabled(true);
                        if (s != null) showResult(s);
                    }
                });
            }
        }, "card-builder").start();
    }

    private void logLine(String line) {
        final String t = line;
        ui.post(new Runnable() {
            @Override
            public void run() {
                logView.append(t + "\n");
                logScroll.post(new Runnable() {
                    @Override
                    public void run() {
                        logScroll.fullScroll(View.FOCUS_DOWN);
                    }
                });
            }
        });
    }

    private String runPipeline(Context app, String name, String folderName, List<Uri> uris) throws IOException {
        ContentResolver cr = app.getContentResolver();
        if (uris.isEmpty()) return "Не передано ни одной фотографии.";
        WebResearcher.Logger logger = new WebResearcher.Logger() {
            @Override
            public void log(String line) {
                logLine(line);
            }
        };

        File baseDir = cardsDir(app);
        if (!baseDir.exists() && !baseDir.mkdirs()) baseDir = new File(app.getFilesDir(), "ТоварГид");
        File cardDir = new File(baseDir, folderName);
        if (cardDir.exists()) deleteChildren(cardDir);
        if (!cardDir.exists() && !cardDir.mkdirs()) throw new IOException("не удалось создать папку " + cardDir);

        File photosDir = new File(cardDir, "Фото_товара");
        File webDir = new File(cardDir, "Фото_из_интернета");
        photosDir.mkdirs();
        webDir.mkdirs();
        logLine("Папка карточки: " + cardDir.getAbsolutePath());

        // 1. Обработка фотографий
        int processed = 0;
        int cutouts = 0;
        String mainColor = "";
        for (int i = 0; i < uris.size(); i++) {
            logLine("Обработка фото " + (i + 1) + " из " + uris.size() + "…");
            Bitmap src = null;
            try {
                src = ImageProcessor.decode(cr, uris.get(i));
                ImageProcessor.Result r = ImageProcessor.process(src);
                String base = String.format(Locale.US, "%02d", i + 1);
                saveBitmap(r.bitmap, Bitmap.CompressFormat.PNG, 100, new File(photosDir, base + ".png"));
                if (r.cutout) {
                    Bitmap white = onWhite(r.bitmap);
                    saveBitmap(white, Bitmap.CompressFormat.JPEG, 90, new File(photosDir, base + "_white.jpg"));
                    white.recycle();
                    cutouts++;
                }
                if (mainColor.isEmpty() && r.dominantColor != null) mainColor = r.dominantColor;
                processed++;
                logLine("  фото " + base + ": " + r.note
                        + (r.dominantColor != null ? ", основной цвет: " + r.dominantColor : ""));
                r.bitmap.recycle();
            } catch (Throwable e) {
                logLine("  фото " + (i + 1) + ": ошибка — " + e);
            } finally {
                if (src != null) src.recycle();
            }
        }

        // 2. Поиск в интернете
        logLine("Ищу информацию о товаре в интернете…");
        WebResearcher.Research rs = WebResearcher.research(name, logger);

        int savedWeb = 0;
        for (WebResearcher.FoundImage fi : rs.images) {
            if (fi.bitmap == null) continue;
            try {
                savedWeb++;
                saveBitmap(fi.bitmap, Bitmap.CompressFormat.JPEG, 88,
                        new File(webDir, String.format(Locale.US, "web_%02d.jpg", savedWeb)));
            } catch (IOException e) {
                savedWeb--;
                logLine("  не удалось сохранить изображение: " + e.getMessage());
            }
            fi.bitmap.recycle();
        }

        // 3. Описание
        String stamp = new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault()).format(new Date());
        StringBuilder d = new StringBuilder();
        d.append("ТОВАР: ").append(name).append('\n');
        d.append("Карточка создана: ").append(stamp).append('\n');
        d.append("Обработано фотографий: ").append(processed).append(" (фон удалён: ").append(cutouts).append(")\n");
        if (!mainColor.isEmpty()) d.append("Основной цвет товара: ").append(mainColor).append('\n');
        d.append('\n');

        d.append("ОПИСАНИЕ\n");
        d.append("=========\n");
        String desc = rs.summary == null ? "" : rs.summary.trim();
        if (desc.isEmpty()) {
            StringBuilder fb = new StringBuilder();
            fb.append("Сведения о товаре в открытых источниках найти не удалось.\n");
            fb.append("Описание сформировано по наименованию и фотографиям: «").append(name).append("».");
            if (!mainColor.isEmpty()) fb.append(" Основной цвет — ").append(mainColor).append(".");
            fb.append("\nДополните описание вручную: назначение, материал, комплектация, особенности.");
            desc = fb.toString();
        }
        d.append(desc).append('\n');

        d.append("\nОСНОВНЫЕ ХАРАКТЕРИСТИКИ\n");
        d.append("=======================\n");
        if (rs.characteristics.isEmpty()) {
            d.append("— в открытых источниках не найдены (добавьте вручную)\n");
        } else {
            for (String c : rs.characteristics) d.append("• ").append(c).append('\n');
        }

        d.append("\nЦЕНЫ\n");
        d.append("====\n");
        if (rs.prices.isEmpty()) {
            d.append("— предложения с ценами не найдены (таблица — в файле Цены.csv)\n");
        } else {
            d.append("Найдено предложений: ").append(rs.prices.size())
                    .append(". Полная таблица — в файле Цены.csv.\n");
            int shown = Math.min(8, rs.prices.size());
            for (int i = 0; i < shown; i++) {
                WebResearcher.Price p = rs.prices.get(i);
                d.append("  • ").append(p.source).append(" — ").append(p.amount).append(' ').append(p.currency).append('\n');
            }
        }

        d.append("\nИСТОЧНИКИ\n");
        d.append("==========\n");
        if (rs.sources.isEmpty()) {
            d.append("— нет\n");
        } else {
            int shown = Math.min(14, rs.sources.size());
            for (int i = 0; i < shown; i++) d.append(i + 1).append(". ").append(rs.sources.get(i)).append('\n');
        }

        d.append("\nСОДЕРЖИМОЕ ПАПКИ\n");
        d.append("=================\n");
        d.append("Фото_товара/ — обработанные фото: ").append(processed)
                .append(" (PNG с прозрачным фоном");
        if (cutouts > 0) d.append(" + версия на белом фоне *_white.jpg");
        d.append(")\n");
        d.append("Фото_из_интернета/ — найденные в сети: ").append(savedWeb).append(" шт.\n");
        d.append("Цены.csv — таблица цен из разных источников\n");
        d.append("Источники.txt — ссылки на использованные страницы\n");

        String descriptionText = d.toString();
        writeText(new File(cardDir, "Описание.txt"), descriptionText, false);

        StringBuilder csv = new StringBuilder();
        csv.append("Источник;Цена;Валюта;Ссылка\r\n");
        if (rs.prices.isEmpty()) {
            csv.append("не найдено;;;\r\n");
        } else {
            for (WebResearcher.Price p : rs.prices) {
                csv.append(csvField(p.source)).append(';')
                        .append(csvField(p.amount)).append(';')
                        .append(csvField(p.currency)).append(';')
                        .append(csvField(p.url)).append("\r\n");
            }
        }
        writeText(new File(cardDir, "Цены.csv"), csv.toString(), true);

        StringBuilder src = new StringBuilder();
        src.append("Источники для товара: ").append(name).append("\n\n");
        if (rs.sources.isEmpty()) src.append("— ссылок нет\n");
        else {
            for (int i = 0; i < rs.sources.size(); i++) src.append(i + 1).append(". ").append(rs.sources.get(i)).append('\n');
        }
        writeText(new File(cardDir, "Источники.txt"), src.toString(), false);

        lastDescription = descriptionText;
        lastFolderName = folderName;

        // 4. Экспорт в общую папку «Загрузки»
        String exportLine = "Папка с карточкой: " + cardDir.getAbsolutePath();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                int n = exportCardToDownloads(app, cardDir, folderName);
                if (n > 0) {
                    logLine("Скопировано в «Загрузки/ТоварГид/" + folderName + "»: " + n + " файлов");
                    exportLine = "Папка в «Загрузках»: Download/ТоварГид/" + folderName + "/\n"
                            + "Рабочая копия: " + cardDir.getAbsolutePath();
                }
            } catch (Exception e) {
                logLine("Не удалось скопировать в «Загрузки»: " + e.getMessage());
            }
        }

        StringBuilder sum = new StringBuilder();
        sum.append("Карточка товара «").append(name).append("» готова.\n\n");
        sum.append(exportLine).append("\n\n");
        sum.append("• Описание.txt — описание и основные характеристики").append('\n');
        sum.append("• Цены.csv — таблица цен, предложений: ").append(rs.prices.size()).append('\n');
        sum.append("• Фото_товара/ — обработанных фото: ").append(processed)
                .append(" (фон удалён у ").append(cutouts).append(")").append('\n');
        sum.append("• Фото_из_интернета/ — фото из сети: ").append(savedWeb).append('\n');
        sum.append("• Источники.txt — прочитанные страницы: ").append(Math.min(14, rs.sources.size())).append('\n');
        if (!mainColor.isEmpty()) sum.append("\nОсновной цвет товара: ").append(mainColor).append('\n');
        if (rs.characteristics.isEmpty() && rs.prices.isEmpty() && rs.summary.trim().isEmpty()) {
            sum.append("\nПоиск в интернете не дал данных. Проверьте подключение к сети или уточните наименование")
                    .append(" (бренд + модель дают лучший результат).");
        }
        return sum.toString();
    }

    private void showResult(String text) {
        resultView.setText(text);
        resultBox.setVisibility(View.VISIBLE);
        resultBox.post(new Runnable() {
            @Override
            public void run() {
                if (mainScroll != null) mainScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    // ============================================================ files

    static File cardsDir(Context app) {
        File ext = app.getExternalFilesDir(null);
        return new File(ext != null ? ext : app.getFilesDir(), "ТоварГид");
    }

    private static int exportCardToDownloads(Context app, File cardDir, String folderName) {
        List<File> files = new ArrayList<>();
        collectFiles(cardDir, files);
        return exportFiles(app, cardDir, folderName, files);
    }

    /** Копирует файлы карточки в Download/ТоварГид; возвращает число скопированных или -1 до Android 10. */
    static int exportFiles(Context app, File cardDir, String folderName, List<File> files) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1;
        ContentResolver cr = app.getContentResolver();
        int count = 0;
        for (File f : files) {
            String rel = cardDir.toURI().relativize(f.toURI()).getPath();
            int slash = rel.lastIndexOf('/');
            String sub = slash > 0 ? rel.substring(0, slash) : "";
            String relativePath = "Download/ТоварГид/" + folderName + "/" + (sub.isEmpty() ? "" : sub + "/");
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, f.getName());
            v.put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(f.getName()));
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath);
            Uri uri = null;
            try {
                uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) continue;
                OutputStream os = cr.openOutputStream(uri);
                if (os == null) continue;
                FileInputStream fis = new FileInputStream(f);
                try {
                    copyStream(fis, os);
                } finally {
                    fis.close();
                    os.close();
                }
                count++;
            } catch (Exception e) {
                if (uri != null) {
                    try {
                        cr.delete(uri, null, null);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return count;
    }

    private void doExport() {
        if (lastFolderName == null) {
            toast("Сначала создайте карточку товара");
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            toast("Экспорт в «Загрузки» доступен на Android 10+");
            return;
        }
        final String folder = lastFolderName;
        exportBtn.setEnabled(false);
        new Thread(new Runnable() {
            @Override
            public void run() {
                int n;
                String err = null;
                try {
                    n = exportCardToDownloads(MainActivity.this, new File(cardsDir(MainActivity.this), folder), folder);
                } catch (Exception e) {
                    n = 0;
                    err = e.getMessage();
                }
                final int count = n;
                final String error = err;
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        exportBtn.setEnabled(true);
                        if (error != null) toast("Ошибка экспорта: " + error);
                        else toast(count > 0 ? "Скопировано файлов: " + count + " → Загрузки/ТоварГид/" + folder
                                : "Не удалось скопировать файлы");
                    }
                });
            }
        }, "export").start();
    }

    private void showDescription() {
        if (lastDescription == null) {
            toast("Описание ещё не готово");
            return;
        }
        TextView tv = new TextView(this);
        tv.setText(lastDescription);
        tv.setTextSize(13);
        tv.setTextColor(TEXT);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(16), dp(12), dp(16), dp(12));
        tv.setAutoLinkMask(Linkify.WEB_URLS);
        ScrollView sv = new ScrollView(this);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("Описание.txt")
                .setView(sv)
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private static void saveBitmap(Bitmap bm, Bitmap.CompressFormat fmt, int quality, File out) throws IOException {
        FileOutputStream fos = new FileOutputStream(out);
        try {
            if (!bm.compress(fmt, quality, fos)) throw new IOException("не удалось сохранить " + out.getName());
        } finally {
            fos.close();
        }
    }

    private static Bitmap onWhite(Bitmap src) {
        Bitmap out = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(Color.WHITE);
        c.drawBitmap(src, 0f, 0f, null);
        return out;
    }

    private static void writeText(File f, String text, boolean bom) throws IOException {
        FileOutputStream fos = new FileOutputStream(f);
        try {
            if (bom) fos.write(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
            fos.write(text.getBytes(Charset.forName("UTF-8")));
        } finally {
            fos.close();
        }
    }

    private static String csvField(String v) {
        if (v == null) return "";
        return v.replace(";", ",").replace("\r", " ").replace("\n", " ").trim();
    }

    private static void collectFiles(File dir, List<File> out) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collectFiles(f, out);
            else if (f.isFile()) out.add(f);
        }
    }

    private static void deleteChildren(File dir) {
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) deleteChildren(f);
            f.delete();
        }
    }

    private static String mimeOf(String fileName) {
        String low = fileName.toLowerCase(Locale.ROOT);
        if (low.endsWith(".txt")) return "text/plain";
        if (low.endsWith(".csv")) return "text/csv";
        if (low.endsWith(".png")) return "image/png";
        if (low.endsWith(".jpg") || low.endsWith(".jpeg")) return "image/jpeg";
        return "application/octet-stream";
    }

    private static String sanitizeFolder(String name) {
        String s = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1).trim();
        // Имена устройств и зарезервированные имена Windows — опасная папка.
        String low = s.toLowerCase(Locale.ROOT);
        if (low.equals("con") || low.equals("prn") || low.equals("aux") || low.equals("nul")) {
            s = s + "_товар";
        }
        if (s.length() > 80) s = s.substring(0, 80).trim();
        while (s.endsWith(".")) s = s.substring(0, s.length() - 1).trim();
        if (s.isEmpty()) s = "Товар";
        return s;
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    // ============================================================ unused helper guard

    @SuppressWarnings("unused")
    private static void copyStream(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}

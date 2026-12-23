package com.androidharness.productlens;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Экран «Новый фон с помощью ИИ»: загрузка модели, выбор фото и стиля, запуск и результат. */
public class FluxActivity extends Activity {

    private static final String KEEP_PRODUCT =
            " Keep the product exactly the same: same position, size, shape, colors and text.";

    /** Название стиля и запрос. FLUX обучали в основном на английском. */
    private static final String[][] STYLES = {
            {"Белая студия с тенью", "Professional product photo on a clean white studio background with a soft natural shadow under the product."},
            {"Деревянный стол, кухня", "Place this product on a wooden table in a cozy kitchen, soft morning light, blurred background."},
            {"Светлая гостиная", "Place this product on a table in a bright modern living room, daylight from a window, blurred background."},
            {"Мрамор, премиум", "Place this product on a white marble surface, elegant dark background, soft studio light."},
            {"На природе", "Place this product on a flat stone outdoors, green garden in the background, sunny day, blurred background."},
            {"Свой запрос", ""}};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final List<File> cards = new ArrayList<>();
    private final List<File> photos = new ArrayList<>();
    private File modelDir;
    private Spinner cardSpinner, photoSpinner, styleSpinner, engineSpinner;
    private EditText promptInput;
    private ImageView sourceView, resultView;
    private TextView modelText, statusText;
    private Button modelBtn, runBtn, stopBtn;
    private ProgressBar progress;
    private String shownResult = "";
    private long startRequested;

    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            refresh();
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        modelDir = FluxModel.dir(this);
        buildUi();
        loadCards();
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        poll.run();
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(poll);
    }

    // ------------------------------------------------------------------- UI

    private void buildUi() {
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad * 2);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = text(root, "Новый фон с помощью ИИ", 22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        text(root, "Эксперимент. FLUX.2 klein работает прямо на телефоне, фото никуда не отправляются. Одно фото "
                + "обрабатывается несколько минут, телефон может нагреться.", 13);

        modelText = text(root, "", 14);
        modelBtn = button(root, "");
        modelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (FluxModel.isReady(modelDir)) confirmDelete();
                else confirmDownload();
            }
        });

        text(root, "Карточка товара", 13);
        cardSpinner = spinner(root);
        text(root, "Фото", 13);
        photoSpinner = spinner(root);
        sourceView = image(root, 160);
        text(root, "Стиль", 13);
        styleSpinner = spinner(root);
        String[] names = new String[STYLES.length];
        for (int i = 0; i < names.length; i++) names[i] = STYLES[i][0];
        setItems(styleSpinner, Arrays.asList(names));
        promptInput = new EditText(this);
        promptInput.setHint("Запрос, лучше на английском: Place this product on…");
        promptInput.setTextSize(14);
        root.addView(promptInput);
        text(root, "Чем считать", 13);
        engineSpinner = spinner(root);
        setItems(engineSpinner, Arrays.asList("Видеоядро (GPU)", "Процессор (если GPU не справляется)"));

        runBtn = button(root, "Создать фото");
        runBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startEdit();
            }
        });
        stopBtn = button(root, "Остановить");
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                stopBtn.setEnabled(false);
                startService(new Intent(FluxActivity.this, FluxService.class).setAction(FluxService.STOP));
            }
        });
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);
        root.addView(progress, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        statusText = text(root, "", 14);
        statusText.setTextIsSelectable(true);
        resultView = image(root, 340);

        cardSpinner.setOnItemSelectedListener(new Selected() {
            @Override
            void at(int i) {
                loadPhotos(cards.get(i));
            }
        });
        photoSpinner.setOnItemSelectedListener(new Selected() {
            @Override
            void at(int i) {
                show(sourceView, photos.get(i));
            }
        });
        styleSpinner.setOnItemSelectedListener(new Selected() {
            @Override
            void at(int i) {
                promptInput.setVisibility(STYLES[i][1].isEmpty() ? View.VISIBLE : View.GONE);
            }
        });
    }

    private abstract static class Selected implements AdapterView.OnItemSelectedListener {
        abstract void at(int i);

        @Override
        public void onItemSelected(AdapterView<?> p, View v, int i, long id) {
            at(i);
        }

        @Override
        public void onNothingSelected(AdapterView<?> p) {
        }
    }

    private TextView text(LinearLayout root, String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, 16, 0, 8);
        root.addView(t);
        return t;
    }

    private Button button(LinearLayout root, String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        root.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return b;
    }

    private Spinner spinner(LinearLayout root) {
        Spinner s = new Spinner(this);
        root.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return s;
    }

    private ImageView image(LinearLayout root, int dp) {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setVisibility(View.GONE);
        root.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.round(dp * getResources().getDisplayMetrics().density)));
        return v;
    }

    private void setItems(Spinner s, List<String> items) {
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        s.setAdapter(a);
    }

    private static void show(ImageView v, File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = 2;
        Bitmap b = BitmapFactory.decodeFile(f.getAbsolutePath(), f.getName().endsWith("_256.jpg") ? null : o);
        v.setImageBitmap(b);
        v.setVisibility(b == null ? View.GONE : View.VISIBLE);
    }

    // --------------------------------------------------------------- данные

    private void loadCards() {
        File[] list = MainActivity.cardsDir(this).listFiles();
        if (list != null) {
            for (File f : list) if (f.isDirectory()) cards.add(f);
        }
        java.util.Collections.sort(cards, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        List<String> names = new ArrayList<>();
        for (File f : cards) names.add(f.getName());
        setItems(cardSpinner, names);
    }

    private void loadPhotos(File card) {
        photos.clear();
        List<String> names = new ArrayList<>();
        File[] list = new File(card, "Фото_товара").listFiles();
        if (list != null) {
            Arrays.sort(list);
            for (File f : list) {
                if (!f.getName().endsWith(".png")) continue;
                photos.add(f);
                names.add(f.getName() + (FluxImages.isCutout(f) ? "" : " — фон не удалён"));
            }
        }
        sourceView.setVisibility(View.GONE);
        setItems(photoSpinner, names);
    }

    // -------------------------------------------------------------- действия

    private void confirmDownload() {
        ActivityManager.MemoryInfo mem = new ActivityManager.MemoryInfo();
        ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).getMemoryInfo(mem);
        ConnectivityManager net = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        String msg = "Будет загружено " + FluxModel.gb(FluxModel.totalBytes() - FluxModel.readyBytes(modelDir))
                + " ГБ с сайта Hugging Face. Загрузку можно прервать и продолжить. При удалении приложения модель тоже удалится.";
        if (net.isActiveNetworkMetered()) msg += "\n\nСейчас используется платная или мобильная сеть. Лучше подключиться к Wi-Fi.";
        if (mem.totalMem < 7000000000L) {
            msg += "\n\nВ телефоне " + FluxModel.gb(mem.totalMem) + " ГБ оперативной памяти. Модель проверяли на телефонах "
                    + "от 8 ГБ, здесь она может не запуститься.";
        }
        dialog("Загрузить модель?", msg, "Загрузить", new Runnable() {
            @Override
            public void run() {
                launch(new Intent().setAction(FluxService.DOWNLOAD));
            }
        });
    }

    private void confirmDelete() {
        dialog("Удалить модель?", "Освободится " + FluxModel.gb(FluxModel.totalBytes())
                + " ГБ. Готовые фото останутся.", "Удалить", new Runnable() {
            @Override
            public void run() {
                FluxModel.delete(modelDir);
                refresh();
            }
        });
    }

    private void dialog(String title, String msg, String ok, final Runnable action) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(msg).setNegativeButton("Отмена", null)
                .setPositiveButton(ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        action.run();
                    }
                }).show();
    }

    private void startEdit() {
        int p = photoSpinner.getSelectedItemPosition();
        if (p < 0 || p >= photos.size()) {
            statusText.setText("Сначала создайте карточку товара с фото на главном экране.");
            return;
        }
        String prompt = STYLES[styleSpinner.getSelectedItemPosition()][1];
        if (prompt.isEmpty()) prompt = promptInput.getText().toString().trim();
        if (prompt.isEmpty()) {
            statusText.setText("Введите запрос.");
            return;
        }
        final File photo = photos.get(p);
        final boolean keep = FluxImages.isCutout(photo);
        final Intent i = new Intent().setAction(FluxService.EDIT)
                .putExtra(FluxService.PHOTO, photo.getAbsolutePath())
                .putExtra(FluxService.PROMPT, prompt + KEEP_PRODUCT)
                .putExtra(FluxService.KEEP, keep)
                .putExtra(FluxService.GPU, engineSpinner.getSelectedItemPosition() == 0);
        if (keep) {
            launch(i);
            return;
        }
        dialog("Фон не удалён", "На этом фото товар не вырезан, поэтому модель перерисует его целиком: результат будет "
                + "256×256, надписи и мелкие детали могут исказиться.", "Всё равно создать", new Runnable() {
            @Override
            public void run() {
                launch(i);
            }
        });
    }

    private void launch(Intent i) {
        startRequested = System.currentTimeMillis();
        resultView.setVisibility(View.GONE);
        shownResult = "";
        FluxService.start(this, i);
        refresh();
    }

    private void refresh() {
        FluxStatus s = FluxStatus.read(this);
        // Служба запускается не мгновенно: до её первой записи показываем ожидание, а не прошлый итог
        boolean starting = s.started < startRequested && System.currentTimeMillis() - startRequested < 10000;
        boolean busy = s.running() || starting;
        boolean ready = FluxModel.isReady(modelDir);

        modelText.setText(ready ? "Модель загружена (" + FluxModel.gb(FluxModel.totalBytes()) + " ГБ)"
                : "Модель: " + FluxModel.gb(FluxModel.readyBytes(modelDir)) + " из " + FluxModel.gb(FluxModel.totalBytes()) + " ГБ");
        modelBtn.setText(ready ? "Удалить модель" : FluxModel.readyBytes(modelDir) > 0 ? "Продолжить загрузку" : "Загрузить модель");
        modelBtn.setEnabled(!busy);
        runBtn.setEnabled(ready && !busy);
        stopBtn.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (!busy) stopBtn.setEnabled(true);
        progress.setVisibility(busy ? View.VISIBLE : View.GONE);
        progress.setProgress(starting ? 0 : s.progress);

        if (busy) {
            long sec = (System.currentTimeMillis() - s.started) / 1000;
            statusText.setText(starting ? "Запуск…" : s.text + "\nПрошло " + sec / 60 + " мин " + sec % 60 + " с");
        } else if (!s.state.isEmpty() && s.updated != 0 && !s.text.contentEquals(statusText.getText())
                && (s.started >= startRequested || startRequested == 0)) {
            statusText.setText(s.text);
        } else if (startRequested > 0 && s.started < startRequested) {
            statusText.setText("Служба обработки не запустилась. Попробуйте ещё раз.");
        }
        if (FluxStatus.DONE.equals(s.state) && !starting && !s.result.isEmpty() && !s.result.equals(shownResult)) {
            shownResult = s.result;
            show(resultView, new File(s.result));
        }
    }
}

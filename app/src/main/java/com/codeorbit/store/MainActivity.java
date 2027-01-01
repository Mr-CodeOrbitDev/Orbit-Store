package com.codeorbit.store;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.view.animation.LayoutAnimationController;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    private static final int PICK = 1, SAVE = 2, BACKUP = 3, RESTORE = 4;
    private static final String[] CATEGORIES = {"All", "Favorites", "Apps", "Source Code", "Images", "Videos", "Documents", "Tools & Other", "Trash"};
    private static final String[] SORTS = {"Newest", "Oldest", "Name", "Size"};

    private interface Task { String run() throws Exception; }

    private final List<File> items = new ArrayList<>();
    private final Set<File> selected = new HashSet<>();
    private File vault, trash;
    private SharedPreferences favorites, notes, settings;
    private BaseAdapter adapter;
    private LinearLayout root;
    private EditText search;
    private Spinner category, sort;
    private TextView summary;
    private Button bulk;
    private String pendingSave;
    private int dp;

    @Override
    protected void onCreate(Bundle state) {
        settings = getSharedPreferences("settings", MODE_PRIVATE);
        if (settings.getBoolean("dark", true)) setTheme(android.R.style.Theme_Material_NoActionBar);
        super.onCreate(state);
        dp = (int) getResources().getDisplayMetrics().density;
        vault = new File(getFilesDir(), "vault");
        trash = new File(getFilesDir(), "trash");
        vault.mkdirs();
        trash.mkdirs();
        favorites = getSharedPreferences("favorites", MODE_PRIVATE);
        notes = getSharedPreferences("notes", MODE_PRIVATE);
        if (state != null) pendingSave = state.getString("pendingSave");
        long limit = System.currentTimeMillis() - 30L * 24 * 3600 * 1000;
        for (File f : list(trash)) if (f.lastModified() < limit) f.delete();
        buildUi();
        refresh();
        String pin = settings.getString("pin", null);
        if (pin == null) handleShare(state);
        else {
            root.setVisibility(View.INVISIBLE);
            ask("Enter PIN", "", true, value -> {
                if (pin.equals(value)) {
                    root.setVisibility(View.VISIBLE);
                    handleShare(state);
                } else {
                    toast("Wrong PIN");
                    finish();
                }
            }).setOnCancelListener(d -> finish());
        }
    }

    private void handleShare(Bundle state) {
        if (state == null && Intent.ACTION_SEND.equals(getIntent().getAction())) {
            Uri shared = getIntent().getParcelableExtra(Intent.EXTRA_STREAM);
            if (shared != null && "content".equals(shared.getScheme())) importFiles(Collections.singletonList(shared));
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("pendingSave", pendingSave);
    }

    private Button button(LinearLayout parent, String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(v -> {
            v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(80)
                    .withEndAction(() -> v.animate().scaleX(1).scaleY(1).setDuration(80));
            action.run();
        });
        parent.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        return b;
    }

    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(16 * dp, 16 * dp, 16 * dp, 16 * dp);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        logo.animate().rotationBy(360).setDuration(900);
        header.addView(logo, 48 * dp, 48 * dp);
        TextView title = new TextView(this);
        title.setText("  Orbit Store");
        title.setTextSize(24);
        header.addView(title);
        root.addView(header);

        summary = new TextView(this);
        root.addView(summary);
        search = new EditText(this);
        search.setHint("Smart search: name, note, today, week, large");
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { refresh(); }
            public void afterTextChanged(Editable s) {}
        });
        root.addView(search);

        LinearLayout filters = new LinearLayout(this);
        category = spinner(filters, CATEGORIES);
        sort = spinner(filters, SORTS);
        root.addView(filters);
        LinearLayout buttons = new LinearLayout(this);
        button(buttons, "Add files", () -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(pick, PICK);
        });
        button(buttons, "Menu", this::menu);
        bulk = button(buttons, "", this::bulkActions);
        root.addView(buttons);

        adapter = new BaseAdapter() {
            public int getCount() { return items.size(); }
            public Object getItem(int i) { return items.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View reuse, ViewGroup parent) {
                File f = items.get(i);
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setPadding(0, 10 * dp, 0, 10 * dp);
                row.setGravity(Gravity.CENTER_VERTICAL);
                ImageView icon = new ImageView(MainActivity.this);
                Bitmap thumb = categoryOf(f).equals("Images") ? decode(f, 96) : null;
                if (thumb != null) icon.setImageBitmap(thumb);
                else icon.setImageResource(R.mipmap.ic_launcher);
                row.addView(icon, 48 * dp, 48 * dp);
                TextView text = new TextView(MainActivity.this);
                text.setPadding(12 * dp, 0, 0, 0);
                text.setText((selected.contains(f) ? "\u2714 " : "") + (favorites.getBoolean(f.getName(), false) ? "\u2605 " : "")
                        + f.getName() + "\n" + categoryOf(f) + "  \u2022  " + size(f.length()) + "  \u2022  " + DateFormat.format("dd MMM yyyy", f.lastModified()));
                row.addView(text);
                return row;
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setLayoutAnimation(new LayoutAnimationController(AnimationUtils.loadAnimation(this, android.R.anim.slide_in_left), 0.15f));
        list.setOnItemClickListener((p, v, i, id) -> {
            if (!selected.isEmpty()) toggle(items.get(i));
            else if (items.get(i).getParentFile().equals(trash)) trashActions(items.get(i));
            else fileActions(items.get(i));
        });
        list.setOnItemLongClickListener((p, v, i, id) -> {
            if (!items.get(i).getParentFile().equals(trash)) toggle(items.get(i));
            return true;
        });
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private Spinner spinner(LinearLayout parent, String[] values) {
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, values));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { selected.clear(); refresh(); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        parent.addView(s, new LinearLayout.LayoutParams(0, -2, 1));
        return s;
    }

    private static File[] list(File dir) {
        File[] files = dir.listFiles();
        return files == null ? new File[0] : files;
    }

    private void refresh() {
        if (adapter == null || sort == null || bulk == null) return;
        String query = search.getText().toString().toLowerCase(Locale.ROOT).trim();
        String wanted = CATEGORIES[category.getSelectedItemPosition()];
        long now = System.currentTimeMillis(), day = 24L * 3600 * 1000, total = 0;
        for (File f : list(vault)) total += f.length();
        items.clear();
        for (File f : list(wanted.equals("Trash") ? trash : vault)) {
            boolean inCategory = wanted.equals("All") || wanted.equals("Trash") || wanted.equals(categoryOf(f))
                    || (wanted.equals("Favorites") && favorites.getBoolean(f.getName(), false));
            boolean match = query.equals("large") ? f.length() > 50_000_000L
                    : query.equals("today") ? now - f.lastModified() < day
                    : query.equals("week") ? now - f.lastModified() < 7 * day
                    : (f.getName() + " " + notes.getString(f.getName(), "")).toLowerCase(Locale.ROOT).contains(query);
            if (inCategory && match) items.add(f);
        }
        int order = sort.getSelectedItemPosition();
        items.sort((a, b) -> order == 2 ? a.getName().compareToIgnoreCase(b.getName())
                : order == 3 ? Long.compare(b.length(), a.length())
                : order == 1 ? Long.compare(a.lastModified(), b.lastModified())
                : Long.compare(b.lastModified(), a.lastModified()));
        summary.setText(list(vault).length + " files  \u2022  " + size(total) + " used  \u2022  " + size(vault.getUsableSpace()) + " free");
        bulk.setText("Selected (" + selected.size() + ")");
        bulk.setVisibility(selected.isEmpty() ? View.GONE : View.VISIBLE);
        adapter.notifyDataSetChanged();
    }

    private void toggle(File f) {
        if (!selected.remove(f)) selected.add(f);
        refresh();
    }

    private void choose(String title, String[] options, java.util.function.IntConsumer action) {
        new AlertDialog.Builder(this).setTitle(title).setItems(options, (d, i) -> action.accept(i)).show();
    }

    private AlertDialog show(String title, String message) {
        return new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("OK", null).show();
    }

    private void confirm(String message, Runnable action) {
        new AlertDialog.Builder(this).setMessage(message)
                .setPositiveButton("Yes", (d, w) -> { action.run(); refresh(); })
                .setNegativeButton("Cancel", null).show();
    }

    private AlertDialog ask(String title, String initial, boolean pin, java.util.function.Consumer<String> action) {
        EditText input = new EditText(this);
        input.setText(initial);
        if (pin) input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        return new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton("OK", (d, w) -> action.accept(input.getText().toString()))
                .setNegativeButton("Cancel", (d, w) -> d.cancel()).show();
    }

    private void menu() {
        String[] options = {"Storage report", "Find duplicates", "Backup all to ZIP", "Restore from ZIP", "Toggle dark mode", "Set or remove PIN", "Empty trash", "Select all shown"};
        choose("Menu", options, i -> {
            if (i == 0) report();
            else if (i == 1) duplicates();
            else if (i == 2) create("orbit-backup.zip", BACKUP);
            else if (i == 3) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip"), RESTORE);
            else if (i == 4) {
                settings.edit().putBoolean("dark", !settings.getBoolean("dark", true)).apply();
                recreate();
            } else if (i == 5) ask("New PIN (leave empty to remove)", "", true, pin -> {
                if (pin.isEmpty()) settings.edit().remove("pin").apply();
                else settings.edit().putString("pin", pin).apply();
                toast("PIN updated");
            });
            else if (i == 6) confirm("Permanently delete everything in Trash?", () -> { for (File f : list(trash)) f.delete(); });
            else if (!CATEGORIES[category.getSelectedItemPosition()].equals("Trash")) {
                selected.addAll(items);
                refresh();
            }
        });
    }

    private void report() {
        Map<String, Long> sizes = new TreeMap<>();
        for (File f : list(vault)) sizes.merge(categoryOf(f), f.length(), Long::sum);
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, Long> e : sizes.entrySet()) text.append(e.getKey()).append(": ").append(size(e.getValue())).append('\n');
        show("Storage report", text.length() == 0 ? "No files yet" : text.toString());
    }

    private void duplicates() {
        toast("Scanning...");
        new Thread(() -> {
            Map<String, String> seen = new HashMap<>();
            StringBuilder found = new StringBuilder();
            for (File f : list(vault)) {
                try {
                    String first = seen.putIfAbsent(sha256(f), f.getName());
                    if (first != null) found.append(f.getName()).append("\n  same as ").append(first).append("\n\n");
                } catch (Exception ignored) {}
            }
            runOnUiThread(() -> show("Duplicates", found.length() == 0 ? "No duplicates found" : found.toString()));
        }).start();
    }

    private static String sha256(File f) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) > 0; ) digest.update(buffer, 0, n);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b));
        return hex.toString();
    }

    private void fileActions(File f) {
        boolean favorite = favorites.getBoolean(f.getName(), false);
        String[] options = {"Save to device", "Preview", favorite ? "Remove favorite" : "Add favorite", "Note / tags", "Rename", "Duplicate", "Details", "Checksum", "Move to Trash"};
        choose(f.getName(), options, i -> {
            if (i == 0) {
                pendingSave = f.getName();
                create(f.getName(), SAVE);
            } else if (i == 1) preview(f);
            else if (i == 2) {
                favorites.edit().putBoolean(f.getName(), !favorite).apply();
                refresh();
            } else if (i == 3) ask("Note / tags", notes.getString(f.getName(), ""), false, note -> {
                notes.edit().putString(f.getName(), note).apply();
                refresh();
            });
            else if (i == 4) ask("Rename", f.getName(), false, value -> rename(f, clean(value)));
            else if (i == 5) run(() -> {
                Files.copy(f.toPath(), unique(vault, f.getName()).toPath());
                return "Duplicated";
            });
            else if (i == 6) details(f);
            else if (i == 7) run(() -> {
                String hash = sha256(f);
                runOnUiThread(() -> show("SHA-256", hash));
                return "Done";
            });
            else {
                moveToTrash(f);
                refresh();
            }
        });
    }

    private void trashActions(File f) {
        choose(f.getName(), new String[]{"Restore", "Delete forever"}, i -> {
            if (i == 0) {
                f.renameTo(unique(vault, f.getName()));
                refresh();
            } else confirm("Delete forever?", f::delete);
        });
    }

    private void bulkActions() {
        choose(selected.size() + " selected", new String[]{"Add to favorites", "Move to Trash", "Clear selection"}, i -> {
            for (File f : selected) {
                if (i == 0) favorites.edit().putBoolean(f.getName(), true).apply();
                else if (i == 1) moveToTrash(f);
            }
            selected.clear();
            refresh();
        });
    }

    private void moveToTrash(File f) {
        File target = unique(trash, f.getName());
        if (f.renameTo(target)) target.setLastModified(System.currentTimeMillis());
    }

    private void rename(File f, String name) {
        File target = new File(vault, name);
        boolean favorite = favorites.getBoolean(f.getName(), false);
        String note = notes.getString(f.getName(), "");
        if (!target.exists() && f.renameTo(target)) {
            favorites.edit().remove(f.getName()).putBoolean(name, favorite).apply();
            notes.edit().remove(f.getName()).putString(name, note).apply();
        } else toast("That name is not available");
        refresh();
    }

    private Bitmap decode(File f, int max) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = Math.max(1, Math.max(o.outWidth, o.outHeight) / max);
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    private void preview(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        try {
            if (categoryOf(f).equals("Images")) {
                ImageView image = new ImageView(this);
                image.setImageBitmap(decode(f, 1200));
                new AlertDialog.Builder(this).setView(image).show();
            } else if (name.endsWith(".zip") || name.endsWith(".apk")) {
                StringBuilder text = new StringBuilder();
                try (ZipFile zip = new ZipFile(f)) {
                    Enumeration<? extends ZipEntry> entries = zip.entries();
                    for (int i = 0; i < 200 && entries.hasMoreElements(); i++) text.append(entries.nextElement().getName()).append('\n');
                }
                show("Contents", text.toString());
            } else if (name.endsWith(".txt") || name.endsWith(".md") || name.endsWith(".json")) {
                try (InputStream in = new FileInputStream(f)) {
                    byte[] buffer = new byte[8192];
                    int n = in.read(buffer);
                    show(f.getName(), n > 0 ? new String(buffer, 0, n, "UTF-8") : "Empty file");
                }
            } else toast("No preview for this type. Use Save to device.");
        } catch (Exception e) {
            toast("Preview failed");
        }
    }

    private void details(File f) {
        String text = "Category: " + categoryOf(f) + "\nSize: " + size(f.length())
                + "\nAdded: " + DateFormat.format("dd MMM yyyy, HH:mm", f.lastModified())
                + "\nNote: " + notes.getString(f.getName(), "");
        PackageInfo info = f.getName().toLowerCase(Locale.ROOT).endsWith(".apk")
                ? getPackageManager().getPackageArchiveInfo(f.getPath(), 0) : null;
        if (info != null) text += "\nPackage: " + info.packageName + "\nVersion: " + info.versionName;
        show(f.getName(), text);
    }

    private void create(String name, int request) {
        Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream");
        save.putExtra(Intent.EXTRA_TITLE, name);
        startActivityForResult(save, request);
    }

    private void run(Task task) {
        toast("Working...");
        new Thread(() -> {
            String result;
            try {
                result = task.run();
            } catch (Exception e) {
                result = "Failed";
            }
            String message = result;
            runOnUiThread(() -> { toast(message); refresh(); });
        }).start();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (request == PICK) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            } else if (uri != null) uris.add(uri);
            importFiles(uris);
        } else if (request == SAVE && pendingSave != null) {
            File source = new File(vault, pendingSave);
            run(() -> {
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    Files.copy(source.toPath(), out);
                }
                return "Saved";
            });
        } else if (request == BACKUP) {
            run(() -> {
                try (ZipOutputStream zip = new ZipOutputStream(getContentResolver().openOutputStream(uri))) {
                    for (File f : list(vault)) {
                        zip.putNextEntry(new ZipEntry(f.getName()));
                        Files.copy(f.toPath(), zip);
                        zip.closeEntry();
                    }
                }
                return "Backup complete";
            });
        } else if (request == RESTORE) {
            run(() -> {
                int count = 0;
                try (ZipInputStream zip = new ZipInputStream(getContentResolver().openInputStream(uri))) {
                    for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                        if (e.isDirectory()) continue;
                        Files.copy(zip, unique(vault, clean(e.getName())).toPath());
                        count++;
                    }
                }
                return count + " files restored";
            });
        }
    }

    private void importFiles(List<Uri> uris) {
        run(() -> {
            int failed = 0;
            for (Uri uri : uris) {
                File target = null;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    target = unique(vault, displayName(uri));
                    Files.copy(in, target.toPath());
                } catch (Exception e) {
                    failed++;
                    if (target != null) target.delete();
                }
            }
            return failed == 0 ? "Files added" : failed + " file(s) could not be added";
        });
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return clean(c.getString(0));
        }
        return "file";
    }

    private static String clean(String name) {
        String safe = name.replace('/', '_').replace('\\', '_').trim();
        return safe.isEmpty() || safe.equals(".") || safe.equals("..") ? "file" : safe;
    }

    private static File unique(File dir, String name) {
        File f = new File(dir, name);
        for (int i = 1; f.exists(); i++) f = new File(dir, "(" + i + ") " + name);
        return f;
    }

    private String size(long bytes) {
        return Formatter.formatShortFileSize(this, bytes);
    }

    private static String categoryOf(File f) {
        String ext = f.getName().substring(f.getName().lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (Arrays.asList("apk", "apks", "xapk", "aab").contains(ext)) return "Apps";
        if (Arrays.asList("zip", "rar", "7z", "tar", "gz").contains(ext)) return "Source Code";
        if (Arrays.asList("jpg", "jpeg", "png", "gif", "webp", "svg").contains(ext)) return "Images";
        if (Arrays.asList("mp4", "mkv", "mov", "webm", "3gp").contains(ext)) return "Videos";
        if (Arrays.asList("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "json").contains(ext)) return "Documents";
        return "Tools & Other";
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}

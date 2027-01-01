package com.codeorbit.store;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;

public class MainActivity extends Activity {
    private static final int PICK = 1, SAVE = 2;
    private static final String[] CATEGORIES = {"All", "Favorites", "Apps", "Source Code", "Images", "Videos", "Documents", "Tools & Other"};
    private static final String[] SORTS = {"Newest", "Name", "Size"};

    private final List<File> items = new ArrayList<>();
    private File vault;
    private SharedPreferences favorites;
    private ArrayAdapter<File> adapter;
    private EditText search;
    private Spinner category, sort;
    private TextView summary;
    private String pendingSave;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        vault = new File(getFilesDir(), "vault");
        vault.mkdirs();
        favorites = getSharedPreferences("favorites", MODE_PRIVATE);
        if (state != null) pendingSave = state.getString("pendingSave");
        buildUi();
        refresh();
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

    private void buildUi() {
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.mipmap.ic_launcher);
        header.addView(logo, pad * 3, pad * 3);
        TextView title = new TextView(this);
        title.setText("  Orbit Store");
        title.setTextSize(24);
        header.addView(title);
        root.addView(header);

        summary = new TextView(this);
        root.addView(summary);

        search = new EditText(this);
        search.setHint("Search files");
        search.setSingleLine(true);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { refresh(); }
            public void afterTextChanged(Editable s) {}
        });
        root.addView(search);

        LinearLayout filters = new LinearLayout(this);
        category = spinner(CATEGORIES);
        sort = spinner(SORTS);
        filters.addView(category, new LinearLayout.LayoutParams(0, -2, 2));
        filters.addView(sort, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(filters);

        Button add = new Button(this);
        add.setText("Add files");
        add.setOnClickListener(v -> {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("*/*");
            pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(pick, PICK);
        });
        root.addView(add);

        adapter = new ArrayAdapter<File>(this, android.R.layout.simple_list_item_2, android.R.id.text1, items) {
            @Override
            public View getView(int position, View reuse, ViewGroup parent) {
                View row = super.getView(position, reuse, parent);
                File f = items.get(position);
                String star = favorites.getBoolean(f.getName(), false) ? "\u2605 " : "";
                ((TextView) row.findViewById(android.R.id.text1)).setText(star + f.getName());
                ((TextView) row.findViewById(android.R.id.text2)).setText(
                        categoryOf(f) + "  \u2022  " + size(f.length()) + "  \u2022  " + DateFormat.format("dd MMM yyyy", f.lastModified()));
                return row;
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, position, id) -> showActions(items.get(position)));
        root.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    private Spinner spinner(String[] values) {
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, values));
        s.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { refresh(); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        return s;
    }

    private void refresh() {
        if (adapter == null) return;
        File[] all = vault.listFiles();
        if (all == null) all = new File[0];
        String query = search.getText().toString().toLowerCase(Locale.ROOT);
        String wanted = CATEGORIES[category.getSelectedItemPosition()];
        long total = 0;
        items.clear();
        for (File f : all) {
            total += f.length();
            boolean inCategory = wanted.equals("All")
                    || (wanted.equals("Favorites") && favorites.getBoolean(f.getName(), false))
                    || wanted.equals(categoryOf(f));
            if (inCategory && f.getName().toLowerCase(Locale.ROOT).contains(query)) items.add(f);
        }
        int order = sort.getSelectedItemPosition();
        items.sort((a, b) -> order == 1 ? a.getName().compareToIgnoreCase(b.getName())
                : order == 2 ? Long.compare(b.length(), a.length())
                : Long.compare(b.lastModified(), a.lastModified()));
        summary.setText(all.length + " files  \u2022  " + size(total) + " used");
        adapter.notifyDataSetChanged();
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
        if (Arrays.asList("pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md").contains(ext)) return "Documents";
        return "Tools & Other";
    }

    private void showActions(File f) {
        boolean favorite = favorites.getBoolean(f.getName(), false);
        String[] actions = {"Save to device", favorite ? "Remove from favorites" : "Add to favorites", "Rename", "Details", "Delete"};
        new AlertDialog.Builder(this).setTitle(f.getName()).setItems(actions, (d, which) -> {
            if (which == 0) {
                pendingSave = f.getName();
                Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                save.addCategory(Intent.CATEGORY_OPENABLE);
                save.setType("application/octet-stream");
                save.putExtra(Intent.EXTRA_TITLE, f.getName());
                startActivityForResult(save, SAVE);
            } else if (which == 1) {
                favorites.edit().putBoolean(f.getName(), !favorite).apply();
                refresh();
            } else if (which == 2) {
                rename(f);
            } else if (which == 3) {
                details(f);
            } else {
                new AlertDialog.Builder(this).setMessage("Delete " + f.getName() + "? This cannot be undone.")
                        .setPositiveButton("Delete", (x, y) -> {
                            if (f.delete()) favorites.edit().remove(f.getName()).apply();
                            refresh();
                        })
                        .setNegativeButton("Cancel", null).show();
            }
        }).show();
    }

    private void rename(File f) {
        EditText input = new EditText(this);
        input.setText(f.getName());
        new AlertDialog.Builder(this).setTitle("Rename").setView(input)
                .setPositiveButton("Save", (d, w) -> {
                    String name = clean(input.getText().toString());
                    File target = new File(vault, name);
                    boolean favorite = favorites.getBoolean(f.getName(), false);
                    if (!target.exists() && f.renameTo(target)) {
                        favorites.edit().remove(f.getName()).putBoolean(name, favorite).apply();
                    } else {
                        toast("That name is not available");
                    }
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void details(File f) {
        String text = "Category: " + categoryOf(f) + "\nSize: " + size(f.length())
                + "\nAdded: " + DateFormat.format("dd MMM yyyy, HH:mm", f.lastModified());
        PackageInfo info = f.getName().toLowerCase(Locale.ROOT).endsWith(".apk")
                ? getPackageManager().getPackageArchiveInfo(f.getPath(), 0) : null;
        if (info != null) text += "\nPackage: " + info.packageName + "\nVersion: " + info.versionName;
        new AlertDialog.Builder(this).setTitle(f.getName()).setMessage(text).setPositiveButton("OK", null).show();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null) return;
        if (request == PICK) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            importFiles(uris);
        } else if (request == SAVE && pendingSave != null) {
            File source = new File(vault, pendingSave);
            Uri target = data.getData();
            toast("Saving...");
            new Thread(() -> {
                String message = "Saved";
                try (OutputStream out = getContentResolver().openOutputStream(target)) {
                    Files.copy(source.toPath(), out);
                } catch (Exception e) {
                    message = "Save failed";
                }
                String done = message;
                runOnUiThread(() -> toast(done));
            }).start();
        }
    }

    private void importFiles(List<Uri> uris) {
        toast("Adding files...");
        new Thread(() -> {
            int failed = 0;
            for (Uri uri : uris) {
                File target = null;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    target = uniqueFile(displayName(uri));
                    Files.copy(in, target.toPath());
                } catch (Exception e) {
                    failed++;
                    if (target != null) target.delete();
                }
            }
            String message = failed == 0 ? "Files added" : failed + " file(s) could not be added";
            runOnUiThread(() -> {
                toast(message);
                refresh();
            });
        }).start();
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

    private File uniqueFile(String name) {
        File f = new File(vault, name);
        for (int i = 1; f.exists(); i++) f = new File(vault, "(" + i + ") " + name);
        return f;
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}

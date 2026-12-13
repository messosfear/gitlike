package com.gitlike.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.gitlike.app.data.FileEntry;
import com.gitlike.app.data.ProjectMeta;
import com.gitlike.app.data.ProjectStore;
import com.gitlike.app.data.RepoManager;
import com.gitlike.app.ui.FileAdapter;
import com.gitlike.app.ui.FileExplorerDialog;
import com.gitlike.app.util.Async;
import com.gitlike.app.util.Prefs;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Shows the working tree of one project and exposes pull/commit/push actions. */
public class ProjectActivity extends Activity {

    public static final String EXTRA_SLUG = "slug";

    private static final int REQ_IMPORT = 1001;

    private ProjectStore store;
    private ProjectMeta meta;
    private String slug;
    private String currentPath = "";
    private String pendingImportPath = "";

    private FileAdapter adapter;
    private TextView titleView;
    private TextView statusView;
    private TextView breadcrumbView;
    private AlertDialog busyDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        slug = getIntent().getStringExtra(EXTRA_SLUG);
        if (slug == null) {
            finish();
            return;
        }
        store = new ProjectStore(this);
        setContentView(R.layout.activity_project);

        titleView = findViewById(R.id.project_title);
        statusView = findViewById(R.id.project_status);
        breadcrumbView = findViewById(R.id.breadcrumb);

        ListView list = findViewById(R.id.file_list);
        TextView empty = findViewById(R.id.file_empty);
        list.setEmptyView(empty);
        adapter = new FileAdapter(this);
        list.setAdapter(adapter);

        list.setOnItemClickListener((parent, view, position, id) -> onEntryClicked(adapter.getItem(position)));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            onEntryLongClicked(adapter.getItem(position));
            return true;
        });

        bindButton(R.id.btn_new_file, v -> promptName("New file", this::createFile));
        bindButton(R.id.btn_new_folder, v -> promptName("New folder", this::createFolder));
        bindButton(R.id.btn_import, v -> launchImport(currentPath));
        bindButton(R.id.btn_explorer, v -> openExplorer(currentPath));
        bindButton(R.id.btn_stage_all, v -> stageAll());
        bindButton(R.id.btn_pull, v -> pull());
        bindButton(R.id.btn_commit, v -> promptCommit());
        bindButton(R.id.btn_push, v -> push());
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void bindButton(int id, View.OnClickListener listener) {
        Button button = findViewById(id);
        button.setOnClickListener(listener);
    }

    // ---------------------------------------------------------------- loading

    private void reload() {
        try {
            meta = store.load(slug);
            if (!currentPath.isEmpty() && !store.resolve(meta, currentPath).exists()) {
                currentPath = "";
            }
        } catch (IOException e) {
            toast("Could not open project: " + e.getMessage());
            finish();
            return;
        }
        updateHeader();
        loadEntries();
    }

    private void updateHeader() {
        titleView.setText(meta.fullName());
        StringBuilder status = new StringBuilder(meta.branch);
        status.append("  •  ").append(meta.staged.size()).append(" staged");
        if (meta.hasPendingCommit()) {
            status.append("  •  unpushed ").append(RepoManager.shortSha(meta.pendingCommit));
        }
        statusView.setText(status.toString());
        breadcrumbView.setText("/" + currentPath);
    }

    private void loadEntries() {
        try {
            List<FileEntry> entries = store.listEntries(meta, currentPath);
            adapter.setData(meta, entries);
        } catch (IOException e) {
            toast("Could not list files: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- navigation

    private void onEntryClicked(FileEntry entry) {
        if (entry.directory) {
            currentPath = entry.path;
            updateHeader();
            loadEntries();
        } else {
            openEditor(entry.path);
        }
    }

    private void onEntryLongClicked(FileEntry entry) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        labels.add("Open");
        actions.add(() -> onEntryClicked(entry));

        if (!entry.directory) {
            boolean staged = meta.isStaged(entry.path);
            labels.add(staged ? "Unstage" : "Stage");
            actions.add(() -> toggleStage(entry.path, !staged));
        }

        labels.add("Delete");
        actions.add(() -> confirmDelete(entry));

        new AlertDialog.Builder(this)
                .setTitle(entry.name)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .show();
    }

    private void toggleStage(String path, boolean stage) {
        try {
            if (stage) {
                new RepoManager(store, Prefs.client(this)).stage(meta, path);
            } else {
                new RepoManager(store, Prefs.client(this)).unstage(meta, path);
            }
            reload();
        } catch (IOException e) {
            toast("Could not update staging: " + e.getMessage());
        }
    }

    private void confirmDelete(FileEntry entry) {
        new AlertDialog.Builder(this)
                .setTitle("Delete " + entry.name + "?")
                .setMessage(entry.directory ? "The folder and its contents will be deleted." : "The file will be deleted.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    try {
                        new RepoManager(store, Prefs.client(this)).deletePath(meta, entry.path);
                        reload();
                    } catch (IOException e) {
                        toast("Could not delete: " + e.getMessage());
                    }
                })
                .show();
    }

    private void openEditor(String path) {
        Intent intent = new Intent(this, EditorActivity.class);
        intent.putExtra(EditorActivity.EXTRA_SLUG, slug);
        intent.putExtra(EditorActivity.EXTRA_PATH, path);
        startActivity(intent);
    }

    private void openExplorer(String startPath) {
        FileExplorerDialog dialog = new FileExplorerDialog(this, store, meta,
                new RepoManager(store, Prefs.client(this)), startPath, new FileExplorerDialog.Listener() {
            @Override
            public void onOpenFile(String path) {
                openEditor(path);
            }

            @Override
            public void onImportRequested(String folder) {
                launchImport(folder);
            }

            @Override
            public void onChanged() {
                reload();
            }
        });
        dialog.show();
    }

    // ---------------------------------------------------------------- create / import

    private void promptName(String title, NameCallback callback) {
        EditText input = new EditText(this);
        input.setHint("Name");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", (dialog, which) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) {
                        toast("Name is required");
                        return;
                    }
                    callback.onName(name);
                })
                .show();
    }

    private interface NameCallback {
        void onName(String name);
    }

    private void createFile(String name) {
        String path = joinPath(currentPath, name);
        try {
            File file = store.resolve(meta, path);
            if (file.exists()) {
                toast("Already exists");
                return;
            }
            ProjectStore.writeText(file, "");
            openEditor(path);
        } catch (IOException e) {
            toast("Could not create file: " + e.getMessage());
        }
    }

    private void createFolder(String name) {
        String path = joinPath(currentPath, name);
        try {
            File dir = store.resolve(meta, path);
            if (dir.exists()) {
                toast("Already exists");
                return;
            }
            if (!dir.mkdirs()) {
                toast("Could not create folder");
                return;
            }
            reload();
        } catch (IOException e) {
            toast("Could not create folder: " + e.getMessage());
        }
    }

    private void launchImport(String folder) {
        pendingImportPath = folder == null ? "" : folder;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQ_IMPORT);
        } catch (Exception e) {
            toast("No file picker available");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) {
            return;
        }
        final List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                uris.add(data.getClipData().getItemAt(i).getUri());
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (uris.isEmpty()) {
            return;
        }
        final String folder = pendingImportPath;
        showBusy("Importing " + uris.size() + " file(s)…");
        Async.run(this, () -> {
            int copied = 0;
            for (Uri uri : uris) {
                String name = displayName(uri);
                if (name == null || name.isEmpty()) {
                    name = "imported-" + System.currentTimeMillis();
                }
                name = uniqueName(folder, name);
                byte[] bytes = readAll(getContentResolver().openInputStream(uri));
                ProjectStore.writeBytes(store.resolve(meta, joinPath(folder, name)), bytes);
                copied++;
            }
            return copied;
        }, new Async.Callback<Integer>() {
            @Override
            public void onSuccess(Integer result) {
                hideBusy();
                toast("Imported " + result + " file(s)");
                reload();
            }

            @Override
            public void onError(Exception error) {
                hideBusy();
                showError("Import failed", error);
            }
        });
    }

    private String displayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                    null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        } catch (Exception ignored) {
            // Fall through to null.
        } finally {
            if (cursor != null) {
                cursor.close();
            }
        }
        return null;
    }

    private String uniqueName(String folder, String name) throws IOException {
        String candidate = name;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        int counter = 1;
        while (store.resolve(meta, joinPath(folder, candidate)).exists()) {
            candidate = base + " (" + counter + ")" + ext;
            counter++;
        }
        return candidate;
    }

    private static byte[] readAll(InputStream in) throws IOException {
        if (in == null) {
            throw new IOException("Could not read selected file");
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    // ---------------------------------------------------------------- git actions

    private void stageAll() {
        showBusy("Staging files…");
        Async.run(this, () -> new RepoManager(store, Prefs.client(this)).stageAll(meta),
                new Async.Callback<Integer>() {
                    @Override
                    public void onSuccess(Integer result) {
                        hideBusy();
                        toast("Staged " + result + " file(s)");
                        reload();
                    }

                    @Override
                    public void onError(Exception error) {
                        hideBusy();
                        showError("Could not stage files", error);
                    }
                });
    }

    private void pull() {
        showBusy("Pulling…");
        Async.run(this, () -> new RepoManager(store, Prefs.client(this)).pull(meta),
                new Async.Callback<String>() {
                    @Override
                    public void onSuccess(String result) {
                        hideBusy();
                        toast(result);
                        reload();
                    }

                    @Override
                    public void onError(Exception error) {
                        hideBusy();
                        showError("Pull failed", error);
                    }
                });
    }

    private void promptCommit() {
        if (meta.staged.isEmpty()) {
            toast("Nothing staged. Stage files first (long-press a file or use Stage all).");
            return;
        }
        EditText input = new EditText(this);
        input.setHint("Commit message");
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("Commit " + meta.staged.size() + " file(s)")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Commit", (dialog, which) -> commit(input.getText().toString().trim()))
                .show();
    }

    private void commit(String message) {
        showBusy("Creating commit…");
        Async.run(this, () -> new RepoManager(store, Prefs.client(this)).commit(meta, message),
                new Async.Callback<String>() {
                    @Override
                    public void onSuccess(String result) {
                        hideBusy();
                        toast(result);
                        reload();
                    }

                    @Override
                    public void onError(Exception error) {
                        hideBusy();
                        showError("Commit failed", error);
                    }
                });
    }

    private void push() {
        showBusy("Pushing…");
        Async.run(this, () -> new RepoManager(store, Prefs.client(this)).push(meta),
                new Async.Callback<String>() {
                    @Override
                    public void onSuccess(String result) {
                        hideBusy();
                        toast(result);
                        reload();
                    }

                    @Override
                    public void onError(Exception error) {
                        hideBusy();
                        showError("Push failed", error);
                    }
                });
    }

    // ---------------------------------------------------------------- menu

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, 1, 0, "Refresh");
        menu.add(0, 2, 1, "Unstage all");
        menu.add(0, 3, 2, "Open on GitHub");
        menu.add(0, 4, 3, "Remove local copy");
        menu.add(0, 5, 4, "Settings");
        menu.add(0, 6, 5, "Discard pending commit");
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case 1:
                reload();
                return true;
            case 2:
                try {
                    meta.staged.clear();
                    store.save(meta);
                    reload();
                } catch (IOException e) {
                    toast("Could not unstage: " + e.getMessage());
                }
                return true;
            case 3:
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(meta.remoteUrl)));
                } catch (Exception e) {
                    toast("No browser available");
                }
                return true;
            case 4:
                new AlertDialog.Builder(this)
                        .setTitle("Remove local copy?")
                        .setMessage("Local files for " + meta.fullName() + " will be deleted. The GitHub repository is not affected.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Remove", (dialog, which) -> {
                            store.delete(meta);
                            finish();
                        })
                        .show();
                return true;
            case 5:
                startActivity(new Intent(this, SettingsActivity.class));
                return true;
            case 6:
                if (!meta.hasPendingCommit()) {
                    toast("There is no pending commit");
                    return true;
                }
                new AlertDialog.Builder(this)
                        .setTitle("Discard pending commit?")
                        .setMessage("The commit was never pushed. Local files stay on disk; you can then pull and commit again.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Discard", (dialog, which) -> {
                            try {
                                new RepoManager(store, Prefs.client(this)).discardPending(meta);
                                reload();
                                toast("Pending commit discarded");
                            } catch (IOException e) {
                                toast("Could not discard: " + e.getMessage());
                            }
                        })
                        .show();
                return true;
            default:
                return super.onOptionsItemSelected(item);
        }
    }

    @Override
    public void onBackPressed() {
        if (!currentPath.isEmpty()) {
            int slash = currentPath.lastIndexOf('/');
            currentPath = slash > 0 ? currentPath.substring(0, slash) : "";
            updateHeader();
            loadEntries();
            return;
        }
        super.onBackPressed();
    }

    // ---------------------------------------------------------------- helpers

    private static String joinPath(String dir, String name) {
        if (dir == null || dir.isEmpty()) {
            return name;
        }
        return dir.endsWith("/") ? dir + name : dir + "/" + name;
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void showError(String title, Exception error) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(Async.message(error))
                .setPositiveButton("OK", null)
                .show();
    }

    private void showBusy(String message) {
        hideBusy();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        int pad = dp(20);
        box.setPadding(pad, pad, pad, pad);
        ProgressBar progress = new ProgressBar(this);
        box.addView(progress);
        TextView text = new TextView(this);
        text.setText(message);
        text.setPadding(dp(16), 0, 0, 0);
        box.addView(text);
        busyDialog = new AlertDialog.Builder(this).setView(box).setCancelable(false).create();
        busyDialog.show();
    }

    private void hideBusy() {
        if (busyDialog != null) {
            if (busyDialog.isShowing()) {
                busyDialog.dismiss();
            }
            busyDialog = null;
        }
    }
}

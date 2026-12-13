package com.gitlike.app.ui;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import com.gitlike.app.R;
import com.gitlike.app.data.FileEntry;
import com.gitlike.app.data.ProjectMeta;
import com.gitlike.app.data.ProjectStore;
import com.gitlike.app.data.RepoManager;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * A dialog-based local file explorer for a project. It can browse folders,
 * create new files and folders, import files from the device, and stage or
 * delete entries.
 */
public class FileExplorerDialog extends Dialog {

    public interface Listener {
        void onOpenFile(String path);

        void onImportRequested(String folder);

        void onChanged();
    }

    private final ProjectStore store;
    private final ProjectMeta meta;
    private final RepoManager manager;
    private final Listener listener;
    private final List<FileEntry> entries = new ArrayList<>();

    private String currentPath;
    private ArrayAdapter<String> adapter;
    private TextView pathView;
    private TextView emptyView;

    public FileExplorerDialog(Context context, ProjectStore store, ProjectMeta meta,
                              RepoManager manager, String startPath, Listener listener) {
        super(context);
        this.store = store;
        this.meta = meta;
        this.manager = manager;
        this.listener = listener;
        this.currentPath = startPath == null ? "" : startPath;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setTitle("File explorer");
        setContentView(R.layout.dialog_file_explorer);

        pathView = findViewById(R.id.explorer_path);
        emptyView = findViewById(R.id.explorer_empty);
        ListView list = findViewById(R.id.explorer_list);
        adapter = new ArrayAdapter<>(getContext(), android.R.layout.simple_list_item_1,
                new ArrayList<String>());
        list.setAdapter(adapter);
        list.setEmptyView(emptyView);

        list.setOnItemClickListener((parent, view, position, id) -> {
            FileEntry entry = entries.get(position);
            if (entry.directory) {
                currentPath = entry.path;
                refresh();
            } else {
                listener.onOpenFile(entry.path);
                dismiss();
            }
        });
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            showEntryOptions(entries.get(position));
            return true;
        });

        ((Button) findViewById(R.id.explorer_up)).setOnClickListener(v -> {
            currentPath = parentOf(currentPath);
            refresh();
        });
        ((Button) findViewById(R.id.explorer_new_file)).setOnClickListener(v -> promptName("New file", this::createFile));
        ((Button) findViewById(R.id.explorer_new_folder)).setOnClickListener(v -> promptName("New folder", this::createFolder));
        ((Button) findViewById(R.id.explorer_import)).setOnClickListener(v -> {
            listener.onImportRequested(currentPath);
            dismiss();
        });
        ((Button) findViewById(R.id.explorer_done)).setOnClickListener(v -> dismiss());

        refresh();
    }

    private void refresh() {
        try {
            entries.clear();
            entries.addAll(store.listEntries(meta, currentPath));
        } catch (IOException e) {
            toast("Could not list files: " + e.getMessage());
        }
        List<String> labels = new ArrayList<>();
        for (FileEntry entry : entries) {
            if (entry.directory) {
                labels.add("📁  " + entry.name);
            } else if (meta.isStaged(entry.path)) {
                labels.add("●  " + entry.name);
            } else {
                labels.add("📄  " + entry.name);
            }
        }
        adapter.clear();
        adapter.addAll(labels);
        adapter.notifyDataSetChanged();
        pathView.setText("/" + currentPath);
    }

    private void showEntryOptions(FileEntry entry) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        if (!entry.directory) {
            boolean staged = meta.isStaged(entry.path);
            labels.add(staged ? "Unstage" : "Stage");
            actions.add(() -> {
                try {
                    if (staged) {
                        manager.unstage(meta, entry.path);
                    } else {
                        manager.stage(meta, entry.path);
                    }
                    refresh();
                    listener.onChanged();
                } catch (IOException e) {
                    toast("Could not update staging: " + e.getMessage());
                }
            });
        }

        labels.add("Delete");
        actions.add(() -> confirmDelete(entry));

        new AlertDialog.Builder(getContext())
                .setTitle(entry.name)
                .setItems(labels.toArray(new String[0]), (dialog, which) -> actions.get(which).run())
                .show();
    }

    private void confirmDelete(FileEntry entry) {
        new AlertDialog.Builder(getContext())
                .setTitle("Delete " + entry.name + "?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (dialog, which) -> {
                    try {
                        manager.deletePath(meta, entry.path);
                        refresh();
                        listener.onChanged();
                    } catch (IOException e) {
                        toast("Could not delete: " + e.getMessage());
                    }
                })
                .show();
    }

    private void promptName(String title, NameCallback callback) {
        EditText input = new EditText(getContext());
        input.setHint("Name");
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(input);

        new AlertDialog.Builder(getContext())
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
        try {
            File file = store.resolve(meta, joinPath(currentPath, name));
            if (file.exists()) {
                toast("Already exists");
                return;
            }
            ProjectStore.writeText(file, "");
            refresh();
            listener.onChanged();
        } catch (IOException e) {
            toast("Could not create file: " + e.getMessage());
        }
    }

    private void createFolder(String name) {
        try {
            File dir = store.resolve(meta, joinPath(currentPath, name));
            if (dir.exists() || !dir.mkdirs()) {
                toast("Could not create folder");
                return;
            }
            refresh();
            listener.onChanged();
        } catch (IOException e) {
            toast("Could not create folder: " + e.getMessage());
        }
    }

    private static String joinPath(String dir, String name) {
        if (dir == null || dir.isEmpty()) {
            return name;
        }
        return dir.endsWith("/") ? dir + name : dir + "/" + name;
    }

    private static String parentOf(String path) {
        if (path == null || path.isEmpty()) {
            return "";
        }
        int slash = path.lastIndexOf('/');
        return slash > 0 ? path.substring(0, slash) : "";
    }

    private int dp(int value) {
        return Math.round(getContext().getResources().getDisplayMetrics().density * value);
    }

    private void toast(String message) {
        Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
    }
}

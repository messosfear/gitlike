package com.gitlike.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import com.gitlike.app.data.ProjectMeta;
import com.gitlike.app.data.ProjectStore;
import com.gitlike.app.data.RepoManager;
import com.gitlike.app.util.Prefs;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** A small plain-text editor for a single project file. */
public class EditorActivity extends Activity {

    public static final String EXTRA_SLUG = "slug";
    public static final String EXTRA_PATH = "path";

    private ProjectStore store;
    private ProjectMeta meta;
    private String path;
    private EditText editor;
    private String originalText = "";
    private boolean binary;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String slug = getIntent().getStringExtra(EXTRA_SLUG);
        path = getIntent().getStringExtra(EXTRA_PATH);
        if (slug == null || path == null) {
            finish();
            return;
        }
        store = new ProjectStore(this);
        try {
            meta = store.load(slug);
        } catch (IOException e) {
            Toast.makeText(this, "Could not open project: " + e.getMessage(), Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        setContentView(R.layout.activity_editor);
        setTitle(path.substring(path.lastIndexOf('/') + 1));

        TextView pathView = findViewById(R.id.editor_path);
        pathView.setText("/" + path);

        editor = findViewById(R.id.editor);
        Button save = findViewById(R.id.btn_save);
        Button stage = findViewById(R.id.btn_stage);
        Button revert = findViewById(R.id.btn_revert);

        loadFile();

        save.setOnClickListener(v -> saveFile(true));
        stage.setOnClickListener(v -> stageFile());
        revert.setOnClickListener(v -> {
            if (!binary) {
                editor.setText(originalText);
            }
        });
    }

    private void loadFile() {
        try {
            File file = store.resolve(meta, path);
            if (!file.exists()) {
                editor.setText("");
                originalText = "";
                return;
            }
            byte[] data = ProjectStore.readBytes(file);
            int limit = Math.min(data.length, 8000);
            for (int i = 0; i < limit; i++) {
                if (data[i] == 0) {
                    binary = true;
                    break;
                }
            }
            String text = new String(data, StandardCharsets.UTF_8);
            originalText = text;
            if (binary) {
                editor.setEnabled(false);
                editor.setText("[Binary file – editing is disabled]");
            } else {
                editor.setText(text);
                editor.setSelection(editor.getText().length());
            }
        } catch (IOException e) {
            Toast.makeText(this, "Could not read file: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void saveFile(boolean showToast) {
        if (binary) {
            return;
        }
        try {
            File file = store.resolve(meta, path);
            String text = editor.getText().toString();
            ProjectStore.writeText(file, text);
            originalText = text;
            new RepoManager(store, Prefs.client(this)).stage(meta, path);
            if (showToast) {
                Toast.makeText(this, "Saved and staged", Toast.LENGTH_SHORT).show();
            }
        } catch (IOException e) {
            Toast.makeText(this, "Could not save: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void stageFile() {
        try {
            new RepoManager(store, Prefs.client(this)).stage(meta, path);
            Toast.makeText(this, "Staged", Toast.LENGTH_SHORT).show();
        } catch (IOException e) {
            Toast.makeText(this, "Could not stage: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onBackPressed() {
        if (!binary && !editor.getText().toString().equals(originalText)) {
            new AlertDialog.Builder(this)
                    .setTitle("Unsaved changes")
                    .setMessage("Save your changes before leaving?")
                    .setPositiveButton("Save", (dialog, which) -> {
                        saveFile(false);
                        finish();
                    })
                    .setNegativeButton("Discard", (dialog, which) -> finish())
                    .setNeutralButton("Cancel", null)
                    .show();
            return;
        }
        super.onBackPressed();
    }
}

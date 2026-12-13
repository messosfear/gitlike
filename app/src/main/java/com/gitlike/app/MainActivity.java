package com.gitlike.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.gitlike.app.data.GitHubClient;
import com.gitlike.app.data.ProjectMeta;
import com.gitlike.app.data.ProjectStore;
import com.gitlike.app.data.RepoManager;
import com.gitlike.app.ui.ProjectAdapter;
import com.gitlike.app.util.Async;
import com.gitlike.app.util.Prefs;

import org.json.JSONObject;

import java.net.URI;
import java.util.List;

/** Home screen: lists local projects and lets the user create or clone repositories. */
public class MainActivity extends Activity {

    private ProjectStore store;
    private ProjectAdapter adapter;
    private TextView subtitle;
    private AlertDialog busyDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        store = new ProjectStore(this);

        subtitle = findViewById(R.id.subtitle);
        ListView list = findViewById(R.id.project_list);
        TextView empty = findViewById(R.id.empty_view);
        list.setEmptyView(empty);

        adapter = new ProjectAdapter(this);
        list.setAdapter(adapter);

        list.setOnItemClickListener((parent, view, position, id) -> openProject(adapter.getItem(position)));
        list.setOnItemLongClickListener((parent, view, position, id) -> {
            showProjectOptions(adapter.getItem(position));
            return true;
        });

        Button newRepo = findViewById(R.id.btn_new_repo);
        Button clone = findViewById(R.id.btn_clone);
        Button settings = findViewById(R.id.btn_settings);
        newRepo.setOnClickListener(v -> showNewRepositoryDialog());
        clone.setOnClickListener(v -> showCloneDialog());
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
    }

    @Override
    protected void onResume() {
        super.onResume();
        reloadProjects();
        String login = Prefs.login(this);
        subtitle.setText(login.isEmpty() ? "Local projects" : "Signed in as " + login);
    }

    private void reloadProjects() {
        Async.run(this, store::listProjects, new Async.Callback<List<ProjectMeta>>() {
            @Override
            public void onSuccess(List<ProjectMeta> result) {
                adapter.setItems(result);
            }

            @Override
            public void onError(Exception error) {
                toast("Could not load projects: " + Async.message(error));
            }
        });
    }

    private void openProject(ProjectMeta meta) {
        Intent intent = new Intent(this, ProjectActivity.class);
        intent.putExtra(ProjectActivity.EXTRA_SLUG, meta.slug);
        startActivity(intent);
    }

    private void showProjectOptions(ProjectMeta meta) {
        String[] options = {"Open on GitHub", "Remove local copy"};
        new AlertDialog.Builder(this)
                .setTitle(meta.fullName())
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        try {
                            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(meta.remoteUrl)));
                        } catch (Exception e) {
                            toast("No browser available");
                        }
                    } else {
                        confirmDelete(meta);
                    }
                })
                .show();
    }

    private void confirmDelete(ProjectMeta meta) {
        new AlertDialog.Builder(this)
                .setTitle("Remove local copy?")
                .setMessage("The local files for " + meta.fullName()
                        + " will be deleted. The GitHub repository is not affected.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Remove", (dialog, which) -> {
                    store.delete(meta);
                    reloadProjects();
                    toast("Removed local copy");
                })
                .show();
    }

    // ---------------------------------------------------------------- create

    private void showNewRepositoryDialog() {
        if (Prefs.token(this).isEmpty()) {
            toast("Set a GitHub token in Settings first");
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }

        LinearLayout box = dialogBox();
        EditText name = new EditText(this);
        name.setHint("Repository name (e.g. my-project)");
        EditText description = new EditText(this);
        description.setHint("Description (optional)");
        CheckBox isPrivate = new CheckBox(this);
        isPrivate.setText("Private repository");
        CheckBox autoInit = new CheckBox(this);
        autoInit.setText("Initialize with a README");
        autoInit.setChecked(true);
        box.addView(name);
        box.addView(description);
        box.addView(isPrivate);
        box.addView(autoInit);

        new AlertDialog.Builder(this)
                .setTitle("New GitHub repository")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Create", (dialog, which) -> createRepository(
                        name.getText().toString().trim(),
                        description.getText().toString().trim(),
                        isPrivate.isChecked(),
                        autoInit.isChecked()))
                .show();
    }

    private void createRepository(String name, String description, boolean isPrivate, boolean autoInit) {
        if (name.isEmpty()) {
            toast("Repository name is required");
            return;
        }
        final GitHubClient client = Prefs.client(this);
        showBusy("Creating repository…");
        Async.run(this, () -> {
            JSONObject repo = client.createRepo(name, description, isPrivate, autoInit);
            String owner = repo.getJSONObject("owner").getString("login");
            String repoName = repo.getString("name");
            String branch = repo.optString("default_branch", "main");

            ProjectMeta meta = new ProjectMeta();
            meta.slug = store.makeSlug(owner, repoName);
            meta.name = repoName;
            meta.owner = owner;
            meta.repo = repoName;
            meta.branch = branch;
            meta.isPrivate = isPrivate;
            meta.remoteUrl = "https://github.com/" + owner + "/" + repoName;

            RepoManager manager = new RepoManager(store, client);
            if (!autoInit) {
                manager.initializeRepository(meta);
            }
            manager.cloneRepository(meta);
            return meta;
        }, new Async.Callback<ProjectMeta>() {
            @Override
            public void onSuccess(ProjectMeta result) {
                hideBusy();
                reloadProjects();
                toast("Repository created");
                openProject(result);
            }

            @Override
            public void onError(Exception error) {
                hideBusy();
                showError("Could not create repository", error);
            }
        });
    }

    // ---------------------------------------------------------------- clone

    private void showCloneDialog() {
        EditText input = new EditText(this);
        input.setHint("owner/repo or https://github.com/owner/repo");
        LinearLayout box = dialogBox();
        box.addView(input);

        new AlertDialog.Builder(this)
                .setTitle("Clone repository")
                .setMessage("Import an existing GitHub repository")
                .setView(box)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clone", (dialog, which) -> {
                    String[] parsed = parseRepo(input.getText().toString().trim());
                    if (parsed == null) {
                        toast("Enter a repository as owner/repo");
                        return;
                    }
                    cloneRepository(parsed[0], parsed[1]);
                })
                .show();
    }

    private void cloneRepository(String owner, String repo) {
        final GitHubClient client = Prefs.client(this);
        showBusy("Cloning " + owner + "/" + repo + "…");
        Async.run(this, () -> {
            JSONObject info = client.getRepo(owner, repo);
            String actualOwner = info.getJSONObject("owner").getString("login");
            String actualRepo = info.getString("name");
            String branch = info.optString("default_branch", "main");
            boolean isPrivate = info.optBoolean("private", false);

            ProjectMeta meta = new ProjectMeta();
            meta.slug = store.makeSlug(actualOwner, actualRepo);
            meta.name = actualRepo;
            meta.owner = actualOwner;
            meta.repo = actualRepo;
            meta.branch = branch;
            meta.isPrivate = isPrivate;
            meta.remoteUrl = "https://github.com/" + actualOwner + "/" + actualRepo;

            if (store.exists(meta.slug)) {
                throw new java.io.IOException("This repository is already imported.");
            }

            new RepoManager(store, client).cloneRepository(meta);
            return meta;
        }, new Async.Callback<ProjectMeta>() {
            @Override
            public void onSuccess(ProjectMeta result) {
                hideBusy();
                reloadProjects();
                toast("Repository cloned");
                openProject(result);
            }

            @Override
            public void onError(Exception error) {
                hideBusy();
                showError("Could not clone repository", error);
            }
        });
    }

    private static String[] parseRepo(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        String value = raw.trim();
        if (value.startsWith("http://") || value.startsWith("https://") || value.startsWith("git@")) {
            try {
                if (value.startsWith("git@")) {
                    // git@github.com:owner/repo.git
                    int colon = value.indexOf(':');
                    value = colon >= 0 ? value.substring(colon + 1) : value;
                } else {
                    String path = URI.create(value).getPath();
                    value = path == null ? "" : path;
                }
            } catch (Exception e) {
                return null;
            }
        }
        value = value.replaceAll("^/+", "").replaceAll("/+$", "");
        if (value.endsWith(".git")) {
            value = value.substring(0, value.length() - 4);
        }
        String[] parts = value.split("/");
        if (parts.length < 2 || parts[0].isEmpty() || parts[1].isEmpty()) {
            return null;
        }
        return new String[]{parts[0], parts[1]};
    }

    // ---------------------------------------------------------------- helpers

    private LinearLayout dialogBox() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        box.setPadding(pad, dp(8), pad, 0);
        return box;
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
